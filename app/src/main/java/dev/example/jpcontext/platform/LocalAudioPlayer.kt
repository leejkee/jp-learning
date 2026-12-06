package dev.example.jpcontext.platform

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.example.jpcontext.data.AudioAsset
import dev.example.jpcontext.data.AudioRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class LocalAudioPlayer(
    private val scope: CoroutineScope,
    private val feedback: (String) -> Unit,
) {
    private var media: MediaPlayer? = null
    private var lookup: Job? = null
    var activeId by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var speed by mutableStateOf(1f)
        private set

    fun play(repository: AudioRepository, asset: AudioAsset, restart: Boolean = false) {
        if (!restart && activeId == asset.id) {
            val player = media ?: return
            if (!loading) control(player) {
                if (playing) it.pause() else start(it)
                playing = it.isPlaying
            }
            return
        }
        stop()
        activeId = asset.id
        loading = true
        lookup = scope.launch {
            try {
                val file = repository.localPath(asset)
                if (file == null) {
                    stop()
                    return@launch
                }
                val player = MediaPlayer()
                media = player
                player.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                player.setDataSource(file.absolutePath)
                player.setOnPreparedListener {
                    if (media === it) control(it) { ready ->
                        loading = false
                        start(ready)
                        playing = true
                    }
                }
                player.setOnCompletionListener { if (media === it) stop() }
                player.setOnErrorListener { failed, _, _ ->
                    if (media === failed) fail()
                    true
                }
                player.prepareAsync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail()
            }
        }
    }

    fun setPlaybackSpeed(value: Float) {
        speed = value
        val player = media ?: return
        if (playing) control(player, ::start)
    }

    private fun start(player: MediaPlayer) {
        player.playbackParams = player.playbackParams.setSpeed(speed).setPitch(1f)
        player.start()
    }

    private inline fun control(player: MediaPlayer, action: (MediaPlayer) -> Unit) {
        try {
            action(player)
        } catch (_: RuntimeException) {
            fail()
        }
    }

    private fun fail() {
        stop()
        feedback("本地音频无法播放。")
    }

    fun stop() {
        lookup?.cancel()
        lookup = null
        media?.release()
        media = null
        activeId = null
        loading = false
        playing = false
    }
}
