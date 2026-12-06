package dev.example.jpcontext.data

import dev.example.jpcontext.data.remote.QwenSpeech
import dev.example.jpcontext.data.remote.SpeechFailure
import dev.example.jpcontext.data.remote.speechDownloadUrl
import dev.example.jpcontext.data.settings.QwenProfile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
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

    @Test fun onlyOfficialSignedAddressesCanBeUpgradedAndDownloaded() {
        val signed = "dashscope-result-bj.oss-cn-beijing.aliyuncs.com/a.wav?Signature=x%2By"
        assertEquals("https://$signed", speechDownloadUrl("http://$signed").toString())
        for (invalid in listOf("https://example.com/a.wav",
            "https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com.example.org/a", "ftp://$signed",
            "https://credential@$signed", "https://dashscope-result-bj.oss-cn-beijing.aliyuncs.com:8443/a.wav")) {
            assertThrows(SpeechFailure::class.java) { speechDownloadUrl(invalid) }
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
