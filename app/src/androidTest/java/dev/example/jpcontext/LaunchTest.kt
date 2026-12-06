package dev.example.jpcontext

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

class LaunchTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test
    fun homeShowsTheImportFlow() {
        screen.waitForText("导入日文")
        screen.onNodeWithTag("japanese-input").assertIsDisplayed()
    }

    @Test
    fun settingsCanSaveOfflineAndDiscardAModelChange() {
        screen.waitForText("导入日文")
        screen.onNodeWithContentDescription("打开设置").performClick()
        screen.waitForText("文本模型名称")
        if (screen.onAllNodesWithText("更换密钥").fetchSemanticsNodes().isNotEmpty()) {
            screen.onNodeWithText("更换密钥").performClick()
        }
        screen.onNodeWithText("API Key").performTextReplacement("instrumentation-only-placeholder")
        screen.onNodeWithText("文本模型名称").performTextReplacement("sample-model")
        screen.onNodeWithText("保存配置").performScrollTo().performClick()
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Qwen 设置").fetchSemanticsNodes().isEmpty() }
        screen.onNodeWithContentDescription("打开设置").performClick()
        screen.waitForText("API Key 已配置")
        screen.onNodeWithText("sample-model").performTextReplacement("discard-me")
        screen.onNodeWithText("关闭").performScrollTo().performClick()
        screen.onNodeWithText("放弃修改").performClick()
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Qwen 设置").fetchSemanticsNodes().isEmpty() }
        screen.activityRule.scenario.recreate()
        screen.onNodeWithContentDescription("打开设置").performClick()
        screen.waitForText("sample-model")
        screen.onNodeWithText("API Key 已配置").assertExists()
    }

    @Test
    fun pastePreviewSaveStudyAndReview() {
        screen.waitForText("导入日文")
        screen.runOnIdle {
            screen.activity.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("smoke", "カノン\nカメラ"))
        }
        screen.onNodeWithText("粘贴日文").performScrollTo().performClick()
        screen.onNodeWithText("分析并预览").performScrollTo().performClick()
        screen.waitForText("核对并选择")
        screen.onNodeWithTag("choose-1").performScrollTo().performClick()
        screen.onNodeWithText("保存所选句子").performScrollTo().performClick()
        screen.waitForText("所选句子已存入知识库。")
        screen.onNodeWithText("カノン", substring = false).assertIsDisplayed()
        screen.onNodeWithText("カメラ", substring = false).assertDoesNotExist()

        screen.onNodeWithText("假名").performClick()
        screen.onNodeWithText("片假名").performScrollTo().performClick()
        screen.onNodeWithTag("kana-カ").performScrollTo().performClick()
        screen.waitForText("显示读音")
        screen.onNodeWithText("kanon").assertDoesNotExist()
        screen.onNodeWithText("显示读音").performScrollTo().performClick()
        screen.onNodeWithText("kanon").assertIsDisplayed()
        screen.onNodeWithText("翻译 · 隐藏 ▾").performScrollTo().performClick()
        screen.onNodeWithText("英文").performClick()
        screen.onNodeWithText("Canon").assertIsDisplayed()

        screen.activityRule.scenario.recreate()
        screen.waitForText("Canon")
        screen.onNodeWithText("刷新例句").performScrollTo().performClick()
        screen.waitForText("只有这一条例句。")
        screen.onNodeWithText("kanon").assertExists()
        screen.onNodeWithText("Canon").assertExists()

        screen.onNodeWithText("复习").performClick()
        screen.onNodeWithText("开始复习").performClick()
        screen.waitForText("标出的假名怎么读？")
        screen.onNodeWithText("Canon").assertDoesNotExist()
        screen.onNodeWithText("揭晓").performScrollTo().performClick()
        screen.waitForText("已揭晓")
        screen.onNodeWithTag("review-result").assertExists()
        screen.onNodeWithText("结束复习").performScrollTo().performClick()
        screen.onNodeWithText("复习结束").assertIsDisplayed()
    }
}

private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.waitForText(text: String) {
    waitUntil(10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}
