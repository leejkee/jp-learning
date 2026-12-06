package dev.example.jpcontext.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.example.jpcontext.data.VariantDetail
import dev.example.jpcontext.data.AudioStatus
import dev.example.jpcontext.data.SENTENCE_AUDIO
import dev.example.jpcontext.data.isSingleKanji
import dev.example.jpcontext.data.kanjiAudio
import dev.example.jpcontext.data.wordAudio
import dev.example.jpcontext.domain.MockTextAnalyzer

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImportScreen(model: LearningViewModel, paste: () -> Unit) {
    val focus = LocalFocusManager.current
    Page {
        ProgressLine(model)
        SectionTitle("导入日文")
        SupportingText("粘贴日文后先查本地资料。在句子预览中可选择让 Qwen 翻译或分析读音。")
        OutlinedTextField(
            value = model.text,
            onValueChange = model::editText,
            modifier = Modifier.fillMaxWidth().testTag("japanese-input"),
            label = { Text("日文原文") },
            enabled = !model.busy,
            minLines = 3,
            maxLines = 5,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { focus.clearFocus(); paste() }, enabled = !model.busy) { Text("粘贴日文") }
            Button(onClick = { focus.clearFocus(); model.analyze() }, enabled = !model.busy) { Text("分析并预览") }
        }
        if (model.requesting) OutlinedButton(onClick = model::cancelRequest) { Text("取消请求") }
        if (model.preview.isEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("カノン / カメラ", "ねこです。", "はなは赤い。").zip(MockTextAnalyzer.sampleInputs).forEach { (label, sample) ->
                    FilterChip(
                        selected = model.text == sample,
                        onClick = { focus.clearFocus(); model.useSample(sample) },
                        label = { Text(label) },
                        enabled = !model.busy,
                    )
                }
            }
        } else {
            SectionTitle("核对并选择")
            for (item in model.preview) {
                key(item.ordinal) { PreviewCard(item, model) }
            }
            Button(
                onClick = { focus.clearFocus(); model.save() },
                enabled = !model.busy && model.preview.any { it.chosen },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("保存所选句子") }
        }
    }
}

@Composable
private fun PreviewCard(item: PreviewItem, model: LearningViewModel) {
    val analysis = item.analysis
    var confirm by rememberSaveable(item.text) { mutableStateOf<Boolean?>(null) }
    confirm?.let { reading ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("发送给 Qwen？") },
            text = { Text("将发送以下原文至已配置的百炼模型，可能产生费用。" +
                (if (reading) "请求句中读音、分词及缺少的译文或假名资料。" else "请求缺少的译文或假名资料。") + "\n\n" + item.text) },
            confirmButton = { TextButton(onClick = { confirm = null; model.requestSentence(item, reading) }) { Text("确认发送") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("返回") } })
    }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = item.chosen,
                onCheckedChange = { model.setChosen(item.ordinal, it) },
                enabled = !model.busy && analysis != null,
                modifier = Modifier.testTag("choose-${item.ordinal}"),
            )
            Text(item.text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        if (analysis == null) {
            TextButton(onClick = { confirm = false }, enabled = !model.busy) { Text("用 Qwen 翻译") }
        } else {
            if (item.choices.size > 1) {
                ChoiceMenu(item.choices[item.choiceIndex].label, item.choices.map(PreviewChoice::label), !model.busy) {
                    model.chooseAnalysis(item.ordinal, it)
                }
            } else {
                SupportingText(item.choices.single().label)
            }
            analysis.readingKana?.let { Text(it) }
            analysis.romaji?.let { SupportingText(it) }
            if (model.canEditPreview(item)) {
                TranslationsEditor(analysis.translationZh, analysis.translationEn, !model.busy) { zh, en ->
                    model.editPreviewTranslation(item.ordinal, zh, en)
                }
            } else {
                Text(analysis.translationZh)
                Text(analysis.translationEn)
                SupportingText("此句已入库，可在知识库编辑译文。")
            }
            for (word in analysis.tokens.filter { it.meaningZh != null }) {
                SupportingText(listOfNotNull(word.surface, word.readingKana, word.meaningZh).distinct().joinToString(" · "))
            }
        }
        if (analysis?.romaji == null || (analysis.model == "mock" && !item.choices[item.choiceIndex].cached)) {
            OutlinedButton(enabled = !model.busy, onClick = { confirm = true }) { Text("用 Qwen 分析句子读音") }
        }
        item.newKana.forEach { kana ->
            SupportingText(kana.key + " · " + kana.readings.joinToString("；") { listOfNotNull(it.romaji, it.usageZh).joinToString(" · ") })
        }

    }
}

@Composable
internal fun LibraryScreen(model: LearningViewModel) {
    val focus = LocalFocusManager.current
    val search = { focus.clearFocus(); model.search() }
    Page {
        OutlinedTextField(
            value = model.query,
            onValueChange = model::editQuery,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("搜索原文或译文") },
            enabled = !model.busy,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            trailingIcon = { TextButton(onClick = search, enabled = !model.busy) { Text("搜索") } },
        )
        if (model.entries.isEmpty() && !model.busy) {
            SupportingText(if (model.query.isBlank()) "知识库为空。请先导入并保存日文。" else "没有找到匹配记录。")
        }
        for (entry in model.entries) {
            SectionCard(Modifier.clickable(enabled = !model.busy) { model.openDetail(entry.id) }) {
                Text(entry.text, style = MaterialTheme.typography.titleLarge)
            }
        }
        if (model.canLoadMore) TextButton(onClick = model::loadMore, enabled = !model.busy) { Text("加载更多") }
    }
}

@Composable
internal fun EntryDetailScreen(model: LearningViewModel) {
    val detail = model.detail ?: return
    val variant = model.variant ?: return
    val current = variant.version
    val audio by remember(model, current.id) { model.audio.observeVersion(current.id) }.collectAsState(emptyList())
    var confirmDelete by rememberSaveable(detail.entry.id) { mutableStateOf(false) }
    var confirmAudio by rememberSaveable(current.id) { mutableStateOf(false) }
    var editing by rememberSaveable(current.id) { mutableStateOf(false) }
    var zh by rememberSaveable(current.id) { mutableStateOf(current.translationZh) }
    var en by rememberSaveable(current.id) { mutableStateOf(current.translationEn) }
    Page {
        SectionCard {
            Text(detail.entry.text, style = MaterialTheme.typography.headlineMedium)
            AudioControls(model, current.id, SENTENCE_AUDIO, "朗读整句")
            if (audio.isNotEmpty()) {
                val ready = audio.count { it.status == AudioStatus.READY }
                SupportingText(if (ready == audio.size) "离线音频已就绪" else "离线音频 $ready / ${audio.size} 已就绪")
            }
            TextButton(onClick = { confirmAudio = true }, enabled = !model.busy) {
                Text(if (audio.isEmpty()) "准备离线音频" else "按当前设置准备音频")
            }
            current.readingKana?.let { Text(it) }
            current.romaji?.let { SupportingText(it) }
            if (detail.variants.size > 1) {
                val names = detail.variants.mapIndexed { index, _ -> if (index == 0) "最新版本" else "历史版本 $index" }
                ChoiceMenu(names[detail.variants.indexOf(variant)], names, !model.busy) { model.selectVersion(detail.variants[it]) }
            }
            if (editing) {
                TranslationsEditor(zh, en, !model.busy) { cn, english -> zh = cn; en = english }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { editing = false; zh = current.translationZh; en = current.translationEn }) { Text("取消") }
                    Button(
                        onClick = { model.reviseTranslation(zh, en) },
                        enabled = !model.busy && zh.isNotBlank() && en.isNotBlank(),
                    ) { Text("保存修改") }
                }
            } else {
                Text(current.translationZh, style = MaterialTheme.typography.titleMedium)
                Text(current.translationEn)
                if (detail.variants.first().version.id == current.id) {
                    TextButton(onClick = { editing = true }, enabled = !model.busy) { Text("编辑译文") }
                }
            }
        }
        Words(variant, model)
        if (variant.sources.isNotEmpty()) {
            val sources = variant.sources.map {
                when (it.kind) {
                    dev.example.jpcontext.data.SourceKind.PASTE -> "粘贴"
                    dev.example.jpcontext.data.SourceKind.MANUAL -> "手动输入"
                    dev.example.jpcontext.data.SourceKind.IMAGE -> "图片"
                }
            }.distinct()
            SupportingText("来源  ${sources.joinToString("、")}")
        }
        OutlinedButton(onClick = { confirmDelete = true }, enabled = !model.busy) { Text("删除记录") }
    }
    if (confirmAudio) AlertDialog(
        onDismissRequest = { confirmAudio = false },
        title = { Text("准备离线音频？") },
        text = { Text("缺少音频的日文和读音会发送到百炼进行合成，可能产生费用。") },
        confirmButton = { TextButton(onClick = { confirmAudio = false; model.prepareAudio() }) { Text("确认准备") } },
        dismissButton = { TextButton(onClick = { confirmAudio = false }) { Text("取消") } },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这条记录？") },
            text = { Text(detail.entry.text) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; model.deleteEntry() }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun Words(variant: VariantDetail, model: LearningViewModel) {
    val words = variant.tokens.filter { it.meaningZh != null }
    if (words.isEmpty()) return
    SectionTitle("词汇")
    SectionCard {
        for (token in words) {
            Text(token.surface, style = MaterialTheme.typography.titleMedium)
            SupportingText(listOfNotNull(token.readingKana, token.romaji, token.meaningZh).joinToString(" · "))
            if (!token.readingKana.isNullOrBlank()) {
                AudioControls(model, variant.version.id, wordAudio(token.ordinal), "朗读单词")
                if (token.isSingleKanji())
                    AudioControls(model, variant.version.id, kanjiAudio(token.ordinal), "朗读汉字读音")
            }
        }
    }
}

@Composable
private fun TranslationsEditor(zh: String, en: String, enabled: Boolean, change: (String, String) -> Unit) {
    OutlinedTextField(zh, { change(it, en) }, Modifier.fillMaxWidth(), enabled = enabled, label = { Text("中文译文") })
    OutlinedTextField(en, { change(zh, it) }, Modifier.fillMaxWidth(), enabled = enabled, label = { Text("英文译文") })
}

@Composable
internal fun ChoiceMenu(label: String, options: List<String>, enabled: Boolean, choose: (Int) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text("$label ▾") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = { expanded = false; choose(index) })
            }
        }
    }
}
