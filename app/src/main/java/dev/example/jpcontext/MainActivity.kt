package dev.example.jpcontext

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.CompositionLocalProvider
import dev.example.jpcontext.platform.LocalAudioPlayer
import dev.example.jpcontext.ui.LearningApp
import dev.example.jpcontext.ui.LearningViewModel
import dev.example.jpcontext.ui.LocalPlayer

class MainActivity : ComponentActivity() {
    private lateinit var player: LocalAudioPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val model = ViewModelProvider(this)[LearningViewModel::class.java]
        player = LocalAudioPlayer(lifecycleScope) {
            android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show()
        }
        setContent {
            CompositionLocalProvider(LocalPlayer provides player) {
                LearningApp(model)
            }
        }
    }

    override fun onStop() {
        player.stop()
        super.onStop()
    }

}
