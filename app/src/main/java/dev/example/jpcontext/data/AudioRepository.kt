package dev.example.jpcontext.data

import android.content.Context
import android.system.ErrnoException
import android.system.OsConstants
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.example.jpcontext.data.remote.QwenSpeech
import dev.example.jpcontext.data.remote.SpeechFailure
import dev.example.jpcontext.data.settings.QwenProfile
import dev.example.jpcontext.data.settings.QwenSettings
import dev.example.jpcontext.domain.KanaCatalog
import dev.example.jpcontext.domain.KanaText
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val SENTENCE_AUDIO = "sentence"
internal fun wordAudio(ordinal: Int) = "word:$ordinal"
internal fun kanjiAudio(ordinal: Int) = "kanji:$ordinal"
internal fun kanaAudio(kana: String): String {
    val hiragana = kana.map { if (it in 'ァ'..'ヶ') it - 0x60 else it }.joinToString("")
    return "kana:" + hiragana.takeIf { it in KanaCatalog.definitions }.orEmpty().ifEmpty { kana }
}
internal fun hasIndependentKanaAudio(kana: String): Boolean =
    kana in KanaCatalog.definitions && kanaAudio(kana).removePrefix("kana:") !in nonIsolatedKana

private val nonIsolatedKana = "っぁぃぅぇぉゃゅょゎゕゖー".map(Char::toString).toSet()
internal fun EntryToken.isSingleKanji() = surface.codePointCount(0, surface.length) == 1 &&
    Character.UnicodeScript.of(surface.codePointAt(0)) == Character.UnicodeScript.HAN

internal fun synthesisAsset(profile: QwenProfile, kind: AudioKind, original: String, reading: String?): AudioAsset {
    val text = Normalizer.normalize(original, Normalizer.Form.NFC)
    val kana = reading?.takeIf(String::isNotBlank)?.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
    // The HTTP API has no separate reading override. Use explicit kana for isolated readings.
    val synthesis = if (kind == AudioKind.SENTENCE) text else kana ?: text
    val request = buildJsonObject {
        put("schema_version", 1)
        put("provider", "dashscope")
        put("region", profile.region.name)
        put("language", "ja-JP")
        put("kind", kind.name)
        put("text", text)
        put("reading", kana)
        put("synthesis_text", synthesis)
        put("model", profile.speech.model)
        put("voice", profile.speech.voice)
    }
    val id = MessageDigest.getInstance("SHA-256").digest(request.toString().encodeToByteArray()).hex()
    return AudioAsset(id, kind, synthesis, profile.region.name, profile.speech.model, profile.speech.voice)
}

internal class AudioRepository(context: Context, private val database: LearningDatabase = LearningDatabase.open(context)) {
    private val app = context.applicationContext
    private val dao = database.audioDao()
    private val learning = database.learningDao()

    suspend fun register(entries: List<Long>, profile: QwenProfile, version: Long? = null) {
        if (!profile.configured || !profile.speech.enabled) throw SpeechFailure("请在 Qwen 设置中启用云端音频。")
        database.withTransaction {
            for (entryId in entries.distinct()) {
                val entry = learning.entry(entryId) ?: continue
                val selected = (if (version == null) learning.latestVersion(entryId) else learning.version(version))
                    ?.takeIf { it.entryId == entryId } ?: continue
                val linked = dao.links(selected.id).associateBy { it.target }
                suspend fun register(target: String, kind: AudioKind, text: String, reading: String?) {
                    val asset = synthesisAsset(profile, kind, text, reading)
                    if (version == null && target in linked) return
                    dao.insert(asset)
                    dao.link(PronunciationAudio(selected.id, target, asset.id))
                    if (version != null) dao.requeue(asset.id)
                }
                register(SENTENCE_AUDIO, AudioKind.SENTENCE, entry.text, selected.readingKana)
                for (token in learning.tokens(selected.id)) {
                    if (token.kind != TokenKind.WORD || token.readingKana.isNullOrBlank()) continue
                    register(wordAudio(token.ordinal), AudioKind.WORD, token.surface, token.readingKana)
                    if (token.isSingleKanji())
                        register(kanjiAudio(token.ordinal), AudioKind.KANJI_READING, token.surface, token.readingKana)
                }
                val kana = KanaText.occurrences(entry.text).map { it.key }.filter(::hasIndependentKanaAudio)
                    .map(::kanaAudio).distinct()
                for (target in kana) {
                    val spelling = target.removePrefix("kana:")
                    register(target, AudioKind.KANA, spelling, null)
                }
            }
        }
    }

    suspend fun resume() {
        if (dao.next() == null) return
        val work = OneTimeWorkRequestBuilder<AudioGenerationWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        withContext(Dispatchers.IO) {
            WorkManager.getInstance(app)
                .enqueueUniqueWork("prepare-learning-audio", ExistingWorkPolicy.APPEND_OR_REPLACE, work).result.get()
        }
    }

    fun observe(version: Long?, target: String) =
        if (version == null) dao.observeKana(target) else dao.observe(version, target)

    fun observeVersion(version: Long) = dao.observeVersion(version)

    suspend fun retry(id: String) {
        if (dao.requeue(id) > 0) resume()
    }

    suspend fun localPath(asset: AudioAsset): File? = withContext(Dispatchers.IO) {
        val file = audioFile(app, asset.id)
        val valid = asset.status == AudioStatus.READY && asset.filePath == "audio/${file.name}" &&
            runCatching { inspectWave(file) }.getOrNull()?.let {
                it.size == asset.fileSize && it.sha256 == asset.fileSha256
            } == true
        if (valid) return@withContext file
        dao.transition(asset.id, AudioStatus.READY, AudioStatus.MISSING, "音频文件丢失或损坏。")
        null
    }

}

private fun audioFile(context: Context, id: String): File {
    require(id.matches(Regex("[0-9a-f]{64}")))
    return File(context.filesDir, "audio/$id.wav")
}

class AudioGenerationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val dao = LearningDatabase.open(context).audioDao()
    private val settings = QwenSettings(context)
    private val provider = QwenSpeech()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // All work is appended to one chain. Yield after each bounded batch so a large import
        // can continue in a fresh worker when the scheduler's time budget expires.
        repeat(3) {
            val asset = dao.next() ?: return@withContext Result.success()
            process(asset)
        }
        AudioRepository(applicationContext).resume()
        Result.success()
    }

    private suspend fun process(asset: AudioAsset) {
        val file = audioFile(applicationContext, asset.id)
        if (asset.status == AudioStatus.PENDING &&
            dao.transition(asset.id, AudioStatus.PENDING, AudioStatus.GENERATING) == 0) return
        try {
            // Recover a file atomically published before Room could commit READY.
            val recovered = runCatching { inspectWave(file) }.getOrNull()
                ?.takeIf { asset.fileSha256 == null || it.sha256 == asset.fileSha256 }
            val info = recovered ?: generate(asset, file)
            dao.ready(asset.id, "audio/${file.name}", info.sha256, info.size, info.durationMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = when (e) {
                is SpeechFailure -> e.message
                is IOException -> if (isStorageFull(e)) "手机存储空间不足，无法保存音频。"
                    else "无法写入本地音频，请重试。"
                else -> "准备音频时出错，请重试。"
            }
            dao.transition(asset.id, AudioStatus.GENERATING, AudioStatus.FAILED, message)
        }
    }

    private suspend fun generate(asset: AudioAsset, file: File): WaveAudio {
        val access = try {
            if (!settings.profile().speech.enabled) throw SpeechFailure("云端音频已关闭。")
            settings.access()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpeechFailure) {
            throw e
        } catch (_: Exception) {
            throw SpeechFailure("请检查 Qwen 设置中的 API Key。")
        }
        if (access.region.name != asset.region) throw SpeechFailure("语音任务的区域已变更，请按当前设置重新准备。")
        val temporary = File(applicationContext.filesDir, "audio_tmp/${asset.id}.part")
        for (directory in listOf(file.parentFile, temporary.parentFile)) {
            if (directory != null && !directory.isDirectory && !directory.mkdirs()) throw IOException()
        }
        val converted = File(temporary.parentFile, "${asset.id}.pcm16.part")
        try {
            var readyFile = temporary
            val info = runCatching { inspectWave(temporary) }.getOrNull()
                ?.takeIf { asset.fileSha256 == null || it.sha256 == asset.fileSha256 }
                ?: run {
                    temporary.outputStream().use { output ->
                        provider.download(asset, access.key, output)
                        output.fd.sync()
                    }
                    try {
                        readyFile = normalizeDownloadedWave(temporary, converted)
                        if (readyFile == converted) RandomAccessFile(converted, "rw").use { it.fd.sync() }
                        inspectWave(readyFile)
                    } catch (e: IllegalArgumentException) {
                        throw SpeechFailure("音频格式校验失败：${e.message}。")
                    }
                }
            Files.move(readyFile.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return info
        } finally {
            temporary.delete()
            converted.delete()
        }
    }
}


private fun isStorageFull(error: IOException): Boolean = generateSequence<Throwable>(error) { it.cause }.any {
    (it is ErrnoException && it.errno == OsConstants.ENOSPC) ||
        it.message?.contains("No space left on device", ignoreCase = true) == true
}
