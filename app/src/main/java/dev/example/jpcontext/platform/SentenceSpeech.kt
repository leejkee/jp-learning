package dev.example.jpcontext.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/** A future model-backed speaker can own its voice/style configuration. */
internal interface SentenceSpeech {
    fun speak(original: String, readingKana: String?)
    fun stop()
    fun close()
}

internal class AndroidSentenceSpeech(context: Context, private val feedback: (String) -> Unit) : SentenceSpeech {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var closed = false
    private var pending: String? = null
    private var problem: String? = null
    private var current: String? = null
    private val engine = TextToSpeech(context.applicationContext) { status ->
        main.post { if (!closed) initialize(status) }
    }

    private fun initialize(status: Int) {
        val voice = if (status == TextToSpeech.SUCCESS) engine.voices.orEmpty().firstOrNull {
            it.locale.language == Locale.JAPANESE.language && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        } else null
        if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) {
            problem = "请在系统的文字转语音设置中安装并启用日语离线语音包。"
            if (pending != null) feedback(requireNotNull(problem))
        } else {
            engine.setSpeechRate(0.8f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = Unit
                @Deprecated("Android callback")
                override fun onError(id: String?) {
                    main.post { if (!closed && current == id) feedback("日语朗读失败，请检查系统语音设置。") }
                }
            })
            ready = true
            pending?.let(::play)
        }
        pending = null
    }

    override fun speak(original: String, readingKana: String?) {
        if (closed) return
        problem?.let { feedback(it); return }
        val text = readingKana?.takeIf { it.isNotBlank() } ?: original
        if (ready) play(text) else pending = text
    }

    private fun play(text: String) {
        current = UUID.randomUUID().toString()
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, current) == TextToSpeech.ERROR)
            feedback("日语朗读失败，请检查系统语音设置。")
    }

    override fun stop() {
        pending = null
        current = null
        if (ready) engine.stop()
    }

    override fun close() {
        closed = true
        stop()
        engine.shutdown()
    }
}
