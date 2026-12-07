package dev.example.jpcontext.data.remote

import dev.example.jpcontext.data.AudioAsset
import dev.example.jpcontext.data.settings.Region
import dev.example.jpcontext.data.MAX_WAVE_BYTES
import dev.example.jpcontext.data.writeQwenAudio
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

internal class SpeechFailure(message: String) : IOException(message)

private const val MAX_RESPONSE_BYTES = MAX_WAVE_BYTES * 4 / 3 + 128 * 1024

internal fun speechDownloadUrl(value: String): HttpUrl {
    val url = value.toHttpUrlOrNull() ?: throw SpeechFailure("语音下载地址无效。")
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port !in setOf(80, 443) ||
        !Regex("""dashscope-result(?:-[a-z0-9-]+)?\.oss-[a-z0-9-]+\.aliyuncs\.com""").matches(url.host)
    ) throw SpeechFailure("语音下载地址不受信任。")
    return url.newBuilder().scheme("https").port(443).fragment(null).build()
}

internal class QwenSpeech(
    private val client: OkHttpClient = http,
    private val apiUrl: (Region) -> HttpUrl = { region ->
        val host = region.endpoint.toHttpUrl().host
        "https://$host/api/v1/services/aigc/multimodal-generation/generation".toHttpUrl()
    },
    private val downloadUrl: (String) -> HttpUrl = ::speechDownloadUrl,
) {
    suspend fun download(asset: AudioAsset, key: String, destination: OutputStream) {
        if (asset.synthesisText.codePointCount(0, asset.synthesisText.length) > 600)
            throw SpeechFailure("这段读音文本超过语音模型的 600 字限制。")
        val bytes = buildJsonObject {
            put("model", asset.model)
            putJsonObject("input") {
                put("text", asset.synthesisText)
                put("voice", asset.voice)
                put("language_type", "Japanese")
            }
        }.toString().encodeToByteArray()
        val body = object : RequestBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = bytes.size.toLong()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
        }
        val request = Request.Builder().url(apiUrl(Region.valueOf(asset.region)))
            .header("Authorization", "Bearer $key").post(body).build()
        val audioResult = execute(request) { response ->
            if (!response.isSuccessful) throw SpeechFailure(when (response.code) {
                401, 403 -> "语音合成鉴权失败，请检查密钥、区域与模型权限。"
                400, 404 -> "语音合成请求被拒绝，请检查语音模型与音色。"
                429 -> "语音合成受限，请稍后重试。"
                else -> "语音合成服务暂不可用，请稍后重试。"
            })
            val source = requireNotNull(response.body).source()
            val raw = try {
                if (source.request(MAX_RESPONSE_BYTES)) throw SpeechFailure("语音服务返回的数据超过大小限制。")
                source.readUtf8()
            } catch (e: IOException) {
                throw e as? SpeechFailure ?: SpeechFailure("读取语音合成结果时连接中断，请重试。")
            }
            val result = Json.parseToJsonElement(raw).jsonObject
            val output = result.getValue("output").jsonObject
            require(output["finish_reason"]?.jsonPrimitive?.contentOrNull == "stop")
            output.getValue("audio").jsonObject
        }
        val url = audioResult["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (url == null) {
            val encoded = audioResult["data"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw SpeechFailure("语音服务未返回音频。")
            writeQwenAudio(encoded, asset.model, destination)
            return
        }
        // The signed download URL carries its own authorization.
        execute(Request.Builder().url(downloadUrl(url)).build()) { response ->
            if (!response.isSuccessful) throw SpeechFailure("语音文件下载失败，请重试。")
            if (response.code == 206) throw SpeechFailure("语音服务只返回了部分文件，请重试。")
            val audio = requireNotNull(response.body)
            if (audio.contentLength() > MAX_WAVE_BYTES) throw SpeechFailure("语音文件超过大小限制。")
            audio.byteStream().use { input ->
                val buffer = ByteArray(8192)
                var size = 0L
                while (true) {
                    val count = try {
                        input.read(buffer)
                    } catch (_: IOException) {
                        throw SpeechFailure("音频下载中断，请重试。")
                    }
                    if (count < 0) break
                    size += count
                    if (size > MAX_WAVE_BYTES) throw SpeechFailure("语音文件超过大小限制。")
                    destination.write(buffer, 0, count)
                }
            }
        }
    }

    private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(SpeechFailure("语音服务连接中断或超时，请重试。"))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        continuation.resume(response.use(read))
                    } catch (e: Exception) {
                        continuation.resumeWithException(if (e is IOException) e else SpeechFailure("语音服务返回的结果格式不正确。"))
                    }
                }
            })
        }

    companion object {
        private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    }
}
