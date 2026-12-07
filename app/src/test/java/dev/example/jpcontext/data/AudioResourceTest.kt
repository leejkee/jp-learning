package dev.example.jpcontext.data

import dev.example.jpcontext.data.remote.QwenSpeech
import dev.example.jpcontext.data.remote.SpeechFailure
import dev.example.jpcontext.data.remote.speechDownloadUrl
import dev.example.jpcontext.data.settings.QwenProfile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioResourceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun independentResourcesIncludeReadingKindAndVoiceInIdentity() {
        val profile = QwenProfile()
        val word = synthesisAsset(profile, AudioKind.WORD, "生", "なま")
        assertEquals("なま", word.synthesisText)
        assertNotEquals(word.id, synthesisAsset(profile, AudioKind.WORD, "生", "せい").id)
        assertNotEquals(word.id, synthesisAsset(profile, AudioKind.KANJI_READING, "生", "なま").id)
        assertNotEquals(word.id, synthesisAsset(profile.copy(speech = profile.speech.copy(voice = "Serena")), AudioKind.WORD, "生", "なま").id)
        assertEquals("生", synthesisAsset(profile, AudioKind.SENTENCE, "生", "なま").synthesisText)
        assertEquals(kanaAudio("カ"), kanaAudio("か"))
        assertEquals(kanaAudio("キャ"), kanaAudio("きゃ"))
        assertTrue(!hasIndependentKanaAudio("ッ") && !hasIndependentKanaAudio("ー") && hasIndependentKanaAudio("キャ"))
    }

    @Test fun signedWavIsDownloadedWithoutForwardingApiKey() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"output":{"finish_reason":"stop","audio":{"url":"signed-url"}}}"""))
            server.enqueue(MockResponse().setBody(Buffer().write(wave())))
            val output = ByteArrayOutputStream()
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") }, {
                assertEquals("signed-url", it)
                server.url("/wav?signature=fixture")
            })
            provider.download(synthesisAsset(QwenProfile(), AudioKind.SENTENCE, "ねこです。", null), "fake-key", output)
            val synthesis = server.takeRequest()
            assertEquals("Bearer fake-key", synthesis.getHeader("Authorization"))
            val input = Json.parseToJsonElement(synthesis.body.readUtf8()).jsonObject.getValue("input").jsonObject
            assertEquals("Japanese", input.getValue("language_type").jsonPrimitive.content)
            assertEquals("ねこです。", input.getValue("text").jsonPrimitive.content)
            assertNull(server.takeRequest().getHeader("Authorization"))
            val file = temporary.newFile().apply { writeBytes(output.toByteArray()) }
            assertEquals(100L, inspectWave(file).durationMs)
        }
    }

    @Test fun qwenFlashBuildsWavFromCompletedStreamWithoutFetchingSignedUrl() = runBlocking {
        MockWebServer().use { server ->
            val samples = ByteArray(4800) { (it % 255).toByte() }
            val first = Base64.getEncoder().encodeToString(samples.copyOfRange(0, 2400))
            val second = Base64.getEncoder().encodeToString(samples.copyOfRange(2400, samples.size))
            val events = ": heartbeat\r\n\r\n" +
                "id: 1\r\nevent: result\r\ndata: " +
                """{"code":"","output":{"finish_reason":null,"audio":{"data":"$first","url":""}}}""" + "\r\n\r\n" +
                "data: " + """{"output":{"finish_reason":"null","audio":{"data":"$second","url":""}}}""" + "\n\n" +
                "data: " + """{"output":{"finish_reason":"stop","audio":{"data":"","url":"unused"}}}""" + "\n\n"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setChunkedBody(events, 71))
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") }, {
                throw AssertionError("Completed PCM stream must not download a WAV")
            })
            val file = temporary.newFile()
            file.outputStream().use { output ->
                provider.download(synthesisAsset(QwenProfile(), AudioKind.SENTENCE, "ソフトウェアの公式アカウントです", null), "fake-key", output)
            }
            assertEquals("enable", server.takeRequest().getHeader("X-DashScope-SSE"))
            assertEquals(1, server.requestCount)
            assertEquals(100L, inspectWave(file).durationMs)
            assertArrayEquals(samples, file.readBytes().copyOfRange(44, 4844))
        }
    }

    @Test fun interruptedOrFailedSpeechStreamsDoNotWritePartialWav() {
        MockWebServer().use { server ->
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") })
            val asset = synthesisAsset(QwenProfile(), AudioKind.KANA, "す", null)
            val samples = """{"output":{"finish_reason":null,"audio":{"data":"AQI="}}}"""
            val events = "data: $samples\n\n"
            for (body in listOf(
                events,
                events + "data: " + """{"code":"InternalError"}""" + "\n\n",
                events + "data: " + """{"output":{"finish_reason":"stop","audio":{"data":"AQ=="}}}""" + "\n\n",
            )) {
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
                val output = ByteArrayOutputStream()
                assertThrows(SpeechFailure::class.java) {
                    runBlocking { provider.download(asset, "fake-key", output) }
                }
                assertEquals(0, output.size())
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun inlinePcmLargerThanOldResponseLimitIsSavedAsWav() = runBlocking {
        MockWebServer().use { server ->
            val samples = ByteArray(144000)
            val encoded = Base64.getEncoder().encodeToString(samples)
            server.enqueue(MockResponse().setBody("""{"output":{"finish_reason":"stop","audio":{"url":"","data":"$encoded"}}}"""))
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") })
            val file = temporary.newFile()
            file.outputStream().use { output ->
                provider.download(synthesisAsset(QwenProfile(), AudioKind.SENTENCE, "ねこです。", null), "fake-key", output)
            }
            assertEquals(samples.size + 44L, inspectWave(file).size)
            assertEquals(3000L, inspectWave(file).durationMs)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun missingAudioAndBadResponsesHaveActionableErrors() {
        MockWebServer().use { server ->
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") })
            val asset = synthesisAsset(QwenProfile(), AudioKind.KANA, "す", null)
            for ((response, message) in listOf(
                """{"output":{"finish_reason":"stop","audio":{}}}""" to "语音服务未返回音频。",
                """{"output":{"finish_reason":"stop","audio":{"data":"!"}}}""" to "语音服务返回了无效的音频数据。",
                """{"unexpected":true}""" to "语音服务返回的结果格式不正确。",
            )) {
                server.enqueue(MockResponse().setBody(response))
                val error = assertThrows(SpeechFailure::class.java) {
                    runBlocking { provider.download(asset, "fake-key", ByteArrayOutputStream()) }
                }
                assertEquals(message, error.message)
            }
        }
    }

    @Test fun extensiblePcmHeaderIsValidButNonPcmGuidIsRejected() {
        val canonical = wave()
        val extensible = ByteBuffer.allocate(canonical.size + 24).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(canonical, 0, 36)
            putShort(20, 0xfffe.toShort())
            putInt(4, capacity() - 8)
            putInt(16, 40)
            putShort(22).putShort(16).putInt(4)
            put(byteArrayOf(1, 0, 0, 0, 0, 0, 16, 0, -128, 0, 0, -86, 0, 56, -101, 113))
            put(canonical, 36, canonical.size - 36)
        }.array()
        val file = temporary.newFile().apply { writeBytes(extensible) }
        assertEquals(100L, inspectWave(file).durationMs)
        extensible[44] = 3 // IEEE float GUID
        file.writeBytes(extensible)
        assertThrows(IllegalArgumentException::class.java) { inspectWave(file) }
    }

    @Test fun onlyOfficialSignedAddressesCanBeUpgradedAndDownloaded() {
        val signed = "dashscope-result-bj.oss-cn-beijing.aliyuncs.com/a.wav?Signature=x%2By"
        assertEquals("https://$signed", speechDownloadUrl("http://$signed").toString())
        for (invalid in listOf("https://example.com/a.wav",
            "https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com.example.org/a", "ftp://$signed",
            "https://credential@$signed", "https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com:8443/a.wav")) {
            assertThrows(SpeechFailure::class.java) { speechDownloadUrl(invalid) }
        }
    }

    @Test fun downloaded24BitPcmNormalizesToPlayable16BitWav() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"output":{"finish_reason":"stop","audio":{"url":"signed-url"}}}"""))
            val samples = byteArrayOf(0x03, 0x22, 0x11, -1, -1, -1, 0, 0, -128)
            server.enqueue(MockResponse().setBody(Buffer().write(wave24(samples, pad = true))))
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") }, { server.url("/sound.wav") })
            val downloaded = temporary.newFile()
            downloaded.outputStream().use { output ->
                provider.download(synthesisAsset(QwenProfile(), AudioKind.SENTENCE, "はなは赤い。", null), "fake-key", output)
            }

            val converted = temporary.newFile()
            assertEquals(converted, normalizeDownloadedWave(downloaded, converted))
            val result = converted.readBytes()
            val header = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(48000, header.getInt(24))
            assertEquals(16, header.getShort(34).toInt())
            assertArrayEquals(byteArrayOf(0x22, 0x11, -1, -1, 0, -128), result.copyOfRange(44, result.size))
            assertEquals(50L, inspectWave(converted).size)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun completeFinalOddChunkMayOmitPaddingButTruncatedFramesAreRejected() {
        val raw = temporary.newFile()
        val converted = temporary.newFile()
        val bytes = wave24(ByteArray(9), pad = false)
        raw.writeBytes(bytes)
        assertEquals(50L, inspectWave(normalizeDownloadedWave(raw, converted)).size)
        val truncated = bytes.copyOf(bytes.size - 1)
        ByteBuffer.wrap(truncated).order(ByteOrder.LITTLE_ENDIAN).putInt(4, truncated.size - 8)
        raw.writeBytes(truncated)
        assertThrows(IllegalArgumentException::class.java) { normalizeDownloadedWave(raw, converted) }
    }

    private fun wave24(samples: ByteArray, pad: Boolean): ByteArray {
        val size = 44 + samples.size + if (pad) samples.size % 2 else 0
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(wave(), 0, 44)
            putInt(4, size - 8)
            putInt(24, 48000)
            putInt(28, 144000)
            putShort(32, 3)
            putShort(34, 24)
            putInt(40, samples.size)
            put(samples)
        }.array()
    }

    @Test fun completedDownloadWithStreamingHeaderIsSavedWithFinalLengths() = runBlocking {
        MockWebServer().use { server ->
            val canonical = wave()
            val streaming = canonical.copyOf()
            ByteBuffer.wrap(streaming).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(4, -1)
                putInt(40, -1)
            }
            server.enqueue(MockResponse().setBody("""{"output":{"finish_reason":"stop","audio":{"url":"signed-url"}}}"""))
            server.enqueue(MockResponse().setChunkedBody(Buffer().write(streaming), 128))
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") }, { server.url("/sound.wav") })
            val downloaded = temporary.newFile()
            downloaded.outputStream().use { output ->
                provider.download(synthesisAsset(QwenProfile(), AudioKind.SENTENCE, "ソフトウェアの公式アカウントです", null), "fake-key", output)
            }

            val converted = temporary.newFile()
            assertThrows(IllegalArgumentException::class.java) { inspectWave(downloaded) }
            assertEquals(converted, normalizeDownloadedWave(downloaded, converted))
            assertArrayEquals(canonical, converted.readBytes())
            assertEquals(100L, inspectWave(converted).durationMs)
        }
    }

    @Test fun staleRiffLengthIsRewrittenOnlyWhenDeclaredChunksAreComplete() {
        val canonical = wave()
        val raw = temporary.newFile()
        val converted = temporary.newFile()
        for (declared in listOf(canonical.size - 16, canonical.size + 16)) {
            val input = canonical.copyOf()
            ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN).putInt(4, declared)
            raw.writeBytes(input)
            assertEquals(converted, normalizeDownloadedWave(raw, converted))
            assertArrayEquals(canonical, converted.readBytes())
            raw.writeBytes(input.copyOf(input.size - 2))
            assertThrows(IllegalArgumentException::class.java) { normalizeDownloadedWave(raw, converted) }
        }
    }

    @Test fun streamingLengthStillRequiresCompleteFrames() {
        val raw = temporary.newFile()
        val converted = temporary.newFile()
        val input = wave().dropLast(1).toByteArray()
        ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(4, 36)
            putInt(40, 0)
        }
        raw.writeBytes(input)
        assertThrows(IllegalArgumentException::class.java) { normalizeDownloadedWave(raw, converted) }
    }

    @Test fun partialHttpResponseIsRejectedBeforeReadingAudio() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"output":{"finish_reason":"stop","audio":{"url":"signed-url"}}}"""))
            server.enqueue(MockResponse().setResponseCode(206).setBody(Buffer().write(wave())))
            val provider = QwenSpeech(OkHttpClient(), { server.url("/synthesis") }, { server.url("/sound.wav") })
            val output = ByteArrayOutputStream()
            val error = assertThrows(SpeechFailure::class.java) {
                runBlocking { provider.download(synthesisAsset(QwenProfile(), AudioKind.KANA, "す", null), "fake-key", output) }
            }
            assertEquals("语音服务只返回了部分文件，请重试。", error.message)
            assertEquals(0, output.size())
        }
    }

    @Test fun truncatedOrMislabeledAudioCannotBecomeReady() {
        val file = temporary.newFile()
        file.writeBytes(wave().dropLast(1).toByteArray())
        assertThrows(IllegalArgumentException::class.java) { inspectWave(file) }
        file.writeText("<html>expired signed URL</html>".repeat(3))
        assertThrows(IllegalArgumentException::class.java) { inspectWave(file) }
    }

    private fun wave(): ByteArray {
        val bytes = 4800
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".encodeToByteArray()); putInt(36 + bytes); put("WAVEfmt ".encodeToByteArray())
            putInt(16); putShort(1); putShort(1); putInt(24000); putInt(48000); putShort(2); putShort(16)
            put("data".encodeToByteArray()); putInt(bytes)
        }.array()
    }
}
