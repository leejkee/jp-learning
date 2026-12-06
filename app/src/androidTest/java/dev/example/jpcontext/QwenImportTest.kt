package dev.example.jpcontext

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.example.jpcontext.data.remote.QwenClient
import dev.example.jpcontext.data.settings.QwenSettings
import dev.example.jpcontext.data.settings.Region
import dev.example.jpcontext.ui.LearningApp
import dev.example.jpcontext.ui.LearningViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class QwenImportTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun explicitConsentReadsNovelSentenceAndSavesForOfflineReuse() {
        val calls = AtomicInteger()
        val sentence = "雨宿り"
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            val messages = Json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("messages").jsonArray
            val user = messages.last().jsonObject.getValue("content").jsonPrimitive.content
            val task = Json.parseToJsonElement(user).jsonObject.getValue("items").jsonArray.single().jsonObject
            val id = task.getValue("id")
            val data = """{"schema_version":4,"items":[{"id":$id,"status":"ok","translations":{"zh":"避雨","en":"shelter from rain"},"analysis":{"reading_kana":"あまやどり","romaji":"amayadori","grammar_zh":null,"tokens":[{"surface":"雨宿り","kind":"word","reading_kana":"あまやどり","romaji":"amayadori","meaning_zh":"避雨","pos":"noun","origin":null}]}}]}"""
            val body = buildJsonObject {
                putJsonArray("choices") { addJsonObject {
                    put("finish_reason", "stop")
                    putJsonObject("message") { put("content", data) }
                } }
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toString().toResponseBody()).build()
        }.build()
        val app = screen.activity.application
        runBlocking { QwenSettings(app).save(Region.MAINLAND, "mock-model", "test-only") }
        screen.runOnIdle {
            val model = LearningViewModel(app, QwenClient(transport))
            screen.activity.setContent { LearningApp(model) }
        }
        fun waitText(text: String) = screen.waitUntil(10000) {
            screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        fun tap(text: String) = screen.onNodeWithText(text).performScrollTo().performClick()
        waitText("导入日文")
        screen.onNodeWithTag("japanese-input").performTextReplacement(sentence)
        tap("分析并预览")
        waitText("用 Qwen 分析句子读音")
        tap("用 Qwen 分析句子读音")
        assertEquals(0, calls.get())
        screen.onNodeWithText("确认发送").performClick()
        waitText("あまやどり")
        screen.onNodeWithText("amayadori").assertExists()
        tap("保存所选句子")
        waitText("所选句子已存入知识库。")
        tap(sentence)
        waitText("あまやどり")
        assertEquals(1, calls.get())
    }
}
