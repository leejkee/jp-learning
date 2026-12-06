package dev.example.jpcontext.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.example.jpcontext.R

private val LearningColors = lightColorScheme(
    primary = Color(0xFF315A44),
    primaryContainer = Color(0xFFDCEBDD),
    onPrimaryContainer = Color(0xFF1D3C2B),
    secondary = Color(0xFF705847),
    secondaryContainer = Color(0xFFF0E4D5),
    onSecondaryContainer = Color(0xFF4D392B),
    background = Color(0xFFFBF7EF),
    onBackground = Color(0xFF222921),
    surface = Color(0xFFFFFBF5),
    onSurface = Color(0xFF222921),
    surfaceVariant = Color(0xFFECE9DB),
    onSurfaceVariant = Color(0xFF454B3F),
    outline = Color(0xFF727869),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LearningApp(model: LearningViewModel) {
    val title = when (model.screen) {
        Screen.IMPORT -> stringResource(R.string.app_name)
        Screen.LIBRARY -> "知识库"
        Screen.KANA -> "假名图"
        Screen.REVIEW -> "语境复习"
        Screen.STUDY -> "假名学习"
        Screen.DETAIL -> "句子详情"
    }
    BackHandler(enabled = model.screen != Screen.IMPORT || model.busy) {
        if (!model.busy) model.back()
    }
    MaterialTheme(colorScheme = LearningColors) {
        SettingsDrawer { openSettings -> LearningLayout(model, title, openSettings) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LearningLayout(model: LearningViewModel, title: String, openSettings: () -> Unit) {
    val context = LocalContext.current
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    navigationIcon = {
                        Row {
                            IconButton(onClick = openSettings) {
                                Icon(Icons.Filled.Menu, contentDescription = "打开设置")
                            }
                            if (model.screen == Screen.STUDY || model.screen == Screen.DETAIL) {
                                IconButton(onClick = model::back, enabled = !model.busy) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                }
                            }
                        }
                    },
                )
                if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        bottomBar = { LearningNavigation(model) },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).imePadding()) {
            model.notice?.let {
                Card(
                    modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Text(it, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (!model.initialized) {
                if (!model.busy) {
                    Box(Modifier.padding(20.dp)) {
                        Button(onClick = model::initialize) { Text("重试") }
                    }
                }
            } else {
                key(model.screen) {
                    when (model.screen) {
                        Screen.IMPORT -> ImportScreen(model) {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            model.paste(clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString())
                        }
                        Screen.LIBRARY -> LibraryScreen(model)
                        Screen.KANA -> KanaGridScreen(model)
                        Screen.REVIEW -> ReviewScreen(model)
                        Screen.STUDY -> StudyScreen(model)
                        Screen.DETAIL -> EntryDetailScreen(model)
                    }
                }
            }
        }
    }
}

@Composable
private fun LearningNavigation(model: LearningViewModel) {
    val tabs = listOf(
        Triple(Screen.IMPORT, "导入", Icons.Filled.Home),
        Triple(Screen.LIBRARY, "知识库", Icons.AutoMirrored.Filled.List),
        Triple(Screen.KANA, "假名", Icons.Filled.Star),
        Triple(Screen.REVIEW, "复习", Icons.Filled.Check),
    )
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        for ((route, label, icon) in tabs) {
            NavigationBarItem(
                selected = model.activeTab == route,
                onClick = { model.navigate(route) },
                enabled = model.initialized && !model.busy,
                icon = { Icon(icon, contentDescription = null) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
internal fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(20.dp, 8.dp, 20.dp, 24.dp)),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
internal fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun SupportingText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ProgressLine(model: LearningViewModel) {
    val basic = model.catalog.values.filter { it.kind == dev.example.jpcontext.domain.KanaKind.BASIC }
    val seen = basic.count { it.key in model.progress }
    val mastered = basic.count { model.progress[it.key]?.state == dev.example.jpcontext.domain.LearningState.MASTERED }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("已接触 $seen / 92", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        Text("已掌握 $mastered", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    }
}
