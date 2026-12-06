package dev.example.jpcontext.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.example.jpcontext.data.remote.QwenClient
import dev.example.jpcontext.data.remote.QwenFailure
import dev.example.jpcontext.data.remote.SentenceTask
import kotlinx.coroutines.Job
import dev.example.jpcontext.BuildConfig
import dev.example.jpcontext.data.settings.QwenProfile
import dev.example.jpcontext.data.settings.QwenSettings
import dev.example.jpcontext.data.settings.Region
import dev.example.jpcontext.data.settings.SpeechProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SettingsDrawer(content: @Composable (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val settings = remember { QwenSettings(context) }
    val scope = rememberCoroutineScope()
    var active by rememberSaveable { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed) { target ->
        when {
            target != DrawerValue.Closed -> true
            saving -> false
            dirty -> { discard = true; false }
            else -> true
        }
    }
    fun close() {
        if (saving) return
        if (dirty) discard = true else scope.launch { drawer.close(); active = false }
    }
    val open = {
        active = true
        scope.launch { drawer.open() }
        Unit
    }
    LaunchedEffect(drawer) {
        var wasOpen = drawer.isOpen
        snapshotFlow { drawer.currentValue }.collect { value ->
            if (wasOpen && value == DrawerValue.Closed) active = false
            wasOpen = value == DrawerValue.Open
        }
    }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = active && !saving,
        drawerContent = {
            ModalDrawerSheet {
                if (active) SettingsForm(settings, { dirty = it }, { saving = it }, ::close) {
                    dirty = false
                    saving = false
                    close()
                    Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
                }
            }
        },
    ) { content(open) }
    BackHandler(active) { close() }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("放弃未保存的修改？") },
        confirmButton = { TextButton(onClick = { discard = false; dirty = false; close() }) { Text("放弃修改") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } },
    )
}

@Composable
private fun SettingsForm(
    settings: QwenSettings,
    onDirty: (Boolean) -> Unit,
    onSaving: (Boolean) -> Unit,
    close: () -> Unit,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<QwenProfile?>(null) }
    var region by remember { mutableStateOf(Region.MAINLAND) }
    var baseUrl by remember { mutableStateOf(Region.MAINLAND.endpoint) }
    var model by remember { mutableStateOf("") }
    var speech by remember { mutableStateOf(SpeechProfile()) }
    var secret by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var testResult by remember(region, baseUrl, model, secret, replace) { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        error = null
        try {
            val stored = settings.profile()
            original = stored
            region = stored.region
            baseUrl = stored.baseUrl
            model = stored.model
            speech = stored.speech
            replace = !stored.configured
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "无法读取设置，请重试。" }
    }
    val dirty = original?.let {
        it.baseUrl != baseUrl || it.region != region || it.model != model || it.speech != speech || secret.isNotEmpty()
    } == true
    LaunchedEffect(dirty) { onDirty(dirty) }
    Column(
        Modifier.fillMaxHeight().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SectionTitle("Qwen 设置")
            TextButton(onClick = close, enabled = !saving) { Text("关闭") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val profile = original
        if (profile == null) {
            if (error == null) CircularProgressIndicator() else Button(onClick = { attempt++ }) { Text("重试") }
            return@Column
        }
        Text("API 区域")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Region.entries.forEach {
                FilterChip(selected = region == it, onClick = { region = it; baseUrl = it.endpoint }, label = { Text(it.label) }, enabled = testJob == null && !saving)
            }
        }
        OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("文本 Base URL") }, singleLine = true, enabled = !saving && testJob == null)
        val validUrl = runCatching { dev.example.jpcontext.data.settings.validatedEndpoint(baseUrl) }.isSuccess
        if (!validUrl) SupportingText("请填写阿里云百炼官方 HTTPS 地址，以 /compatible-mode/v1 结尾。")
        if (region != profile.region) SupportingText("请核对 API Key 是否属于所选区域。")
        if (replace) {
            OutlinedTextField(
                secret, { secret = it }, label = { Text("API Key") }, singleLine = true, enabled = testJob == null && !saving,
                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                trailingIcon = { TextButton(onClick = { reveal = !reveal }) { Text(if (reveal) "隐藏" else "显示") } },
            )
        } else {
            Text("API Key 已配置")
            TextButton(onClick = { replace = true }, enabled = testJob == null && !saving) { Text("更换密钥") }
        }
        OutlinedTextField(model, { model = it }, label = { Text("文本模型名称") }, singleLine = true, enabled = testJob == null && !saving)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Switch(speech.enabled, { speech = speech.copy(enabled = it) }, enabled = testJob == null && !saving)
            Text("保存时准备离线音频", Modifier.padding(start = 12.dp))
        }
        if (speech.enabled) {
            SupportingText("保存后会把缺少音频的日文和读音发送到百炼，可能产生费用。音频准备好后可离线播放。")
            OutlinedTextField(speech.model, { speech = speech.copy(model = it) }, label = { Text("语音模型") },
                singleLine = true, enabled = testJob == null && !saving)
            OutlinedTextField(speech.voice, { speech = speech.copy(voice = it) }, label = { Text("语音音色") },
                singleLine = true, enabled = testJob == null && !saving)
        }
        Button(enabled = testJob == null && !saving && validUrl && model.isNotBlank() &&
            speech.model.isNotBlank() && speech.voice.isNotBlank() && (!replace || secret.isNotBlank()), onClick = {
            saving = true
            onSaving(true)
            scope.launch {
                try {
                    settings.save(region, model, secret.takeIf { replace }, baseUrl, speech)
                    onSaved()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "保存失败，请重新输入密钥并重试。" }
                finally { saving = false; onSaving(false) }
            }
        }) { Text(if (saving) "保存中…" else "保存配置") }
        SupportingText("连接测试将发送固定日文「ねこ」，可能产生费用。")
        TextButton(enabled = !saving && validUrl && model.isNotBlank() && (!replace || secret.isNotBlank()), onClick = {
            if (testJob != null) {
                testJob?.cancel()
            } else {
                testJob = scope.launch {
                    try {
                        val access = settings.access(region, model, secret.takeIf { replace }, baseUrl)
                        QwenClient().analyze(access, SentenceTask("ねこ", null, emptySet(), false))
                        testResult = "文本 JSON 测试通过"
                    } catch (e: CancellationException) { throw e }
                    catch (e: QwenFailure) { testResult = e.message }
                    catch (_: Exception) { testResult = "请检查模型、区域并重新输入密钥。" }
                    finally { testJob = null }
                }
            }
        }) { Text(if (testJob == null) "测试连接" else "取消连接测试") }
        SupportingText((testResult ?: "文本未测试") + " · 图像未测试")
        SupportingText("学习记录保存在本机。清除应用数据或卸载会移除记录和配置。")
        SupportingText("版本 ${BuildConfig.VERSION_NAME}")
    }
}
