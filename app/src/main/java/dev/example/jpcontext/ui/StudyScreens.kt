package dev.example.jpcontext.ui

import dev.example.jpcontext.data.SENTENCE_AUDIO
import dev.example.jpcontext.data.hasIndependentKanaAudio
import dev.example.jpcontext.data.kanaAudio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.example.jpcontext.domain.KanaKind
import dev.example.jpcontext.domain.KanaOccurrence
import dev.example.jpcontext.domain.KanaScript
import dev.example.jpcontext.domain.KanaText
import dev.example.jpcontext.domain.LearningState
import dev.example.jpcontext.domain.ReviewResult

private val HiraganaTint = Color(0xFFE1ECF6)
private val KatakanaTint = Color(0xFFEBE3F7)
private val KanjiTint = Color(0xFFF8EDCE)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KanaGridScreen(model: LearningViewModel) {
    var katakana by rememberSaveable { mutableStateOf(false) }
    val script = if (katakana) KanaScript.KATAKANA else KanaScript.HIRAGANA
    val definitions = model.catalog.values.filter { it.script == script || it.script == KanaScript.SHARED }
    val basics = definitions.filter { it.kind == KanaKind.BASIC }
        .sortedBy { it.key }

    Page {
        ProgressLine(model)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !katakana, onClick = { katakana = false }, label = { Text("平假名") })
            FilterChip(selected = katakana, onClick = { katakana = true }, label = { Text("片假名") })
        }
        SupportingText("点选假名查看读音和已保存的例句。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 6) {
            basics.forEach { KanaTile(it.key, model) }
        }
        SectionTitle("扩展假名")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 6) {
            definitions.filter { it.kind != KanaKind.BASIC }.forEach { KanaTile(it.key, model) }
        }
    }
}

@Composable
private fun KanaTile(key: String, model: LearningViewModel) {
    val state = model.progress[key]?.state
    val status = when (state) {
        null -> "未接触"
        LearningState.SEEN -> "已接触"
        LearningState.LEARNING -> "学习中"
        LearningState.MASTERED -> "已掌握"
    }
    val colors = MaterialTheme.colorScheme
    val fill = when (state) {
        null -> colors.surface
        LearningState.SEEN -> colors.surfaceVariant
        LearningState.LEARNING -> colors.secondaryContainer
        LearningState.MASTERED -> colors.primaryContainer
    }
    Surface(
        onClick = { model.openKana(key) },
        enabled = !model.busy,
        modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).testTag("kana-$key")
            .semantics { contentDescription = "$key，$status" },
        shape = MaterialTheme.shapes.medium,
        color = fill,
        border = BorderStroke(1.dp, if (state == null) colors.surfaceVariant else colors.outline),
    ) {
        Text(key, Modifier.padding(horizontal = 10.dp, vertical = 9.dp), style = MaterialTheme.typography.titleLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudyScreen(model: LearningViewModel) {
    val key = model.kanaKey ?: return
    val definition = model.catalog[key] ?: return
    val card = model.study ?: return
    Page {
        SectionCard {
            Text(key, style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.primary)
            for (reading in definition.readings) {
                Text(
                    listOfNotNull(reading.romaji, reading.usageZh).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (hasIndependentKanaAudio(key)) AudioControls(model, null, kanaAudio(key), "朗读独立读音")
        }
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitle("例句")
            TextButton(onClick = model::refreshExample, enabled = !model.busy) { Text("刷新例句") }
        }
        val example = card.example
        when {
            card.deleted -> SupportingText("例句已删除。点击刷新重新查找。")
            example == null -> SupportingText("还没有包含这个假名的例句。")
            else -> SectionCard {
                AudioControls(model, example.version.id, SENTENCE_AUDIO, "朗读例句")
                Text(coloredExample(example.entry.text, example.matches), style = MaterialTheme.typography.headlineSmall)
                SupportingText("浅蓝：平假名　浅紫：片假名　浅金：汉字")
                if (card.showReading) Text(example.version.romaji ?: "读音待补全")
                when (card.translation) {
                    Translation.HIDDEN -> Unit
                    Translation.CHINESE -> Text(example.version.translationZh)
                    Translation.ENGLISH -> Text(example.version.translationEn)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = model::toggleReading, enabled = !model.busy) {
                        Text(if (card.showReading) "隐藏读音" else "显示读音")
                    }
                    ChoiceMenu("翻译 · ${card.translation.label}", Translation.entries.map { it.label }, !model.busy) {
                        model.selectTranslation(Translation.entries[it])
                    }
                    TextButton(onClick = { model.openDetail(example.entry.id) }, enabled = !model.busy) {
                        Text("查看详情")
                    }
                }
            }
        }
    }
}

private fun coloredExample(text: String, matches: List<KanaOccurrence>): AnnotatedString = buildAnnotatedString {
    val kana = KanaText.characters(text).associateBy { it.startUtf16 }
    var offset = 0
    while (offset < text.length) {
        val character = kana[offset]
        val code = text.codePointAt(offset)
        val end = character?.endUtf16 ?: offset + Character.charCount(code)
        val tint = when {
            character != null && character.key.codePointAt(0) in 0x3041..0x309F -> HiraganaTint
            character != null -> KatakanaTint
            Character.UnicodeScript.of(code) == Character.UnicodeScript.HAN -> KanjiTint
            else -> Color.Transparent
        }
        val match = matches.any { offset >= it.startUtf16 && end <= it.endUtf16 }
        withStyle(SpanStyle(background = tint, fontWeight = if (match) FontWeight.Bold else null)) {
            append(text.substring(offset, end))
        }
        offset = end
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewScreen(model: LearningViewModel) {
    val session = model.review
    val question = session?.question
    val focus = LocalFocusManager.current
    Page {
        if (session == null) {
            SectionTitle("认出句子里的假名")
            SupportingText("从已保存的例句出题。作答后会显示该处的罗马音和译文。")
            Button(onClick = model::startReview, enabled = !model.busy) { Text("开始复习") }
        } else if (question == null) {
            SectionTitle("复习结束")
            val correct = session.results.count { it == ReviewResult.CORRECT }
            val wrong = session.results.count { it == ReviewResult.WRONG }
            val revealed = session.results.count { it == ReviewResult.REVEAL }
            Text("答对 $correct · 答错 $wrong · 揭晓 $revealed")
            Text("未作答 ${session.questions.size - session.results.size}")
            Button(onClick = model::startReview, enabled = !model.busy) { Text("再复习一轮") }
        } else {
            SupportingText("第 ${session.index + 1} / ${session.questions.size} 题")
            SectionCard {
                SectionTitle("标出的假名怎么读？")
                Text(
                    buildAnnotatedString {
                        append(question.entry.text)
                        addStyle(
                            SpanStyle(background = Color(0xFFDCEBDD), fontWeight = FontWeight.Bold),
                            question.position.startUtf16, question.position.endUtf16,
                        )
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics {
                        contentDescription = "${question.entry.text}。目标假名是 ${question.kanaKey}，原文第 ${question.entry.text.codePointCount(0, question.position.startUtf16) + 1} 个字符"
                    },
                )
                val result = session.result
                if (result == null) {
                    val canSubmit = session.answer.isNotBlank() && !model.busy
                    val submit = { focus.clearFocus(); model.submitAnswer(reveal = false) }
                    OutlinedTextField(
                        session.answer, model::editAnswer, Modifier.fillMaxWidth().testTag("review-answer"),
                        label = { Text("输入罗马音") },
                        enabled = !model.busy, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (canSubmit) submit() }),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = submit, enabled = canSubmit) { Text("提交答案") }
                        OutlinedButton(onClick = { focus.clearFocus(); model.submitAnswer(reveal = true) }, enabled = !model.busy) {
                            Text("揭晓")
                        }
                        TextButton(onClick = { focus.clearFocus(); model.nextQuestion() }, enabled = !model.busy) { Text("跳过") }
                    }
                } else {
                    Text(when (result.result) {
                        ReviewResult.CORRECT -> "答对了"
                        ReviewResult.WRONG -> "这次没有答对"
                        ReviewResult.REVEAL -> "已揭晓"
                    }, style = MaterialTheme.typography.titleMedium)
                    Text("这个位置读 ${result.expectedRomaji}", modifier = Modifier.testTag("review-result"))
                    model.reviewTranslations?.let { (chinese, english) ->
                        Text(chinese)
                        Text(english)
                    }
                    AudioControls(model, question.variantId, SENTENCE_AUDIO, "朗读例句")
                    Button(onClick = model::nextQuestion, enabled = !model.busy) {
                        Text(if (session.index + 1 == session.questions.size) "查看结果" else "下一题")
                    }
                }
            }
            TextButton(onClick = model::finishReview, enabled = !model.busy) { Text("结束复习") }
        }
    }
}
