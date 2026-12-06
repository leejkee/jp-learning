package dev.example.jpcontext

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import dev.example.jpcontext.ui.LearningApp
import dev.example.jpcontext.ui.LearningViewModel

class MainActivity : ComponentActivity() {
    private lateinit var speech: dev.example.jpcontext.platform.AndroidSentenceSpeech

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val model = ViewModelProvider(this)[LearningViewModel::class.java]
        speech = dev.example.jpcontext.platform.AndroidSentenceSpeech(this) {
            android.widget.Toast.makeText(this, it, android.widget.Toast.LENGTH_LONG).show()
        }
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(dev.example.jpcontext.ui.LocalSentenceSpeech provides speech) {
                LearningApp(model)
            }
        }
    }

    override fun onStop() {
        speech.stop()
        super.onStop()
    }

    override fun onDestroy() {
        speech.close()
        super.onDestroy()
    }
}
