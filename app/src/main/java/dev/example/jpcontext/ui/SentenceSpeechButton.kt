package dev.example.jpcontext.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import dev.example.jpcontext.platform.SentenceSpeech

internal val LocalSentenceSpeech = staticCompositionLocalOf<SentenceSpeech?> { null }

@Composable
internal fun SentenceSpeechButton(original: String, readingKana: String?) {
    val speaker = LocalSentenceSpeech.current
    TextButton(enabled = speaker != null, onClick = { speaker?.speak(original, readingKana) }) {
        Text("朗读整句")
    }
}
