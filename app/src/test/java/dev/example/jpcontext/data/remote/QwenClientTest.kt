package dev.example.jpcontext.data.remote

import dev.example.jpcontext.data.AnalysisDraft
import dev.example.jpcontext.data.settings.QwenAccess
import dev.example.jpcontext.data.settings.Region
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class QwenClientTest {
    private val task = SentenceTask("本", null, emptySet(), true, "a")
    private val item = """{"id":"a","status":"ok","translations":{"zh":"书","en":"book"},"analysis":{"reading_kana":"ほん","romaji":"hon","grammar_zh":null,"tokens":[{"surface":"本","kind":"word","pos":"noun","reading_kana":"ほん","romaji":"hon","meaning_zh":"书","origin":null}]}}"""
    private fun payload(item: String) = """{"schema_version":4,"items":[$item]}"""
    private fun reply(content: String) = buildJsonObject {
        putJsonArray("choices") { addJsonObject {
            put("finish_reason", "stop")
            putJsonObject("message") { put("content", content) }
        } }
    }.toString()
    private val config = QwenAccess(Region.MAINLAND, "example-model", "test-only")
    private fun client(server: MockWebServer, timeoutMs: Long = 5000) = QwenClient(OkHttpClient.Builder()
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .addInterceptor { chain ->
            val req = chain.request()
            assertEquals(Region.MAINLAND.endpoint + "/chat/completions", req.url.toString())
            chain.proceed(req.newBuilder().url(server.url(req.url.encodedPath)).build())
        }.build())

    @Test fun readsNovelSentenceWithConfiguredModel() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(reply(payload(item))))
            val result = client(server).analyze(config, task)
            assertEquals("ほん", result.analysis.readingKana)
            assertEquals("hon", result.analysis.romaji)
            assertEquals("书", result.analysis.translationZh)
            assertEquals("本", result.analysis.tokens.single().surface)
            val req = server.takeRequest()
            assertEquals("Bearer test-only", req.getHeader("Authorization"))
            val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
            assertEquals("example-model", body["model"]?.jsonPrimitive?.content)
            val sent = Json.parseToJsonElement(body.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content)
            assertEquals(task.json(), sent.jsonObject.getValue("items").jsonArray.single())
        }
    }

    @Test fun rejectsTruncationWrongIdsFieldsAndTokenCoverage() {
        for (bad in listOf(payload(item).dropLast(1), payload(item.replace("\"a\"", "\"b\"")),
            payload(item.replace("\"surface\":\"本\"", "\"surface\":\"字\"")), payload(item.replace("\"zh\"", "\"ja\"")),
            payload(item + "," + item), payload(item).replace("version\":4","version\":3"))) {
            assertTrue(runCatching { decodeSentence(bad, task, "m") }.isFailure)
        }
    }

    @Test fun requestsOnlyMissingFieldsAndKeepsHumanTranslation() {
        val t = SentenceTask("ヷ", AnalysisDraft("人工修订", ""), setOf("ヷ"), false, "x")
        val result = decodeSentence(payload("""{"id":"x","status":"ok","translations":{"en":"va"},"kana_resources":[{"kana_key":"ヷ","readings":[{"romaji":"va","usage_zh":"外来语"}]}]}"""), t, "m")
        assertEquals(setOf("en"), t.languages)
        assertEquals("人工修订", result.analysis.translationZh)
        assertEquals("va", result.kana.single().readings.single().romaji)
    }

    @Test fun reportsHttpErrorsWithoutEchoingBodyOrRetrying() = runBlocking {
        MockWebServer().use { server ->
            for (code in listOf(401, 429, 500, 503)) {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Retry-After", "0").setBody("private body"))
                val error = runCatching { client(server).analyze(config, task) }.exceptionOrNull()
                assertTrue(error is QwenFailure && !error.message.orEmpty().contains("private body"))
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun rejectsTruncatedCompletionAndTimesOutWithoutReplaying() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(reply(payload(item)).replace("stop", "length")))
            assertTrue(runCatching { client(server).analyze(config, task) }.exceptionOrNull() is QwenFailure)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            assertTrue(runCatching { client(server, 300).analyze(config, task) }.exceptionOrNull() is QwenFailure)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun cancelStopsPendingRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val job = launch(start = CoroutineStart.UNDISPATCHED) { client(server).analyze(config, task) }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            withTimeout(3000) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
        }
    }
}
