package dev.example.jpcontext.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import dev.example.jpcontext.data.AudioStatus
import dev.example.jpcontext.platform.LocalAudioPlayer

internal val LocalPlayer = staticCompositionLocalOf<LocalAudioPlayer?> { null }

@Composable
internal fun AudioControls(model: LearningViewModel, version: Long?, target: String, label: String) {
    val player = LocalPlayer.current ?: return
    val flow = remember(model, version, target) { model.audio.observe(version, target) }
    val resource by flow.collectAsState(initial = null)
    val asset = resource
    when (asset?.status) {
        null -> SupportingText("$label · 音频未准备")
        AudioStatus.PENDING -> SupportingText("$label · 等待联网或排队中")
        AudioStatus.GENERATING -> SupportingText("$label · 正在合成或下载")
        AudioStatus.FAILED, AudioStatus.MISSING -> {
            SupportingText("$label · ${asset.lastError ?: "音频不可用。"}")
            TextButton(onClick = { model.retryAudio(asset.id) }, enabled = !model.busy) { Text("重试$label") }
        }
        AudioStatus.READY -> {
            val active = player.activeId == asset.id
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { player.play(model.audio, asset) },
                    enabled = !active || !player.loading,
                ) {
                    Text(when {
                        !active -> label
                        player.loading -> "正在打开"
                        player.playing -> "暂停"
                        else -> "继续"
                    })
                }
                if (active && !player.loading) TextButton(onClick = { player.play(model.audio, asset, restart = true) }) {
                    Text("重播")
                }
            }
            if (active && !player.loading) {
                val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f)
                ChoiceMenu("${player.speed}×", speeds.map { "${it}×" }, true) { player.setPlaybackSpeed(speeds[it]) }
            }
        }
    }
}
