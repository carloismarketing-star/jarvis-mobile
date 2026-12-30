package com.jarvis.mobile.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Solo usa voces instaladas que no requieren red. */
class TtsSpeakerController(
    context: Context,
    private val onSpeaking: (Boolean) -> Unit,
    private val onUnavailable: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var pending: String? = null
    private var currentId = ""
    private var counter = 0

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post { onInit(status) }
        }
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        val voice = if (status == TextToSpeech.SUCCESS) offlineSpanishVoice(engine) else null
        if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) {
            failed = true
            pending = null
            onSpeaking(false)
            onUnavailable("No hay una voz en español sin conexión instalada")
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)

            @Deprecated("Requerido por la API")
            override fun onError(utteranceId: String?) = finished(utteranceId)
        })
        ready = true
        pending?.let { speak(it) }
        pending = null
    }

    private fun offlineSpanishVoice(engine: TextToSpeech) = try {
        engine.voices.orEmpty()
            .filter {
                it.locale.language == "es" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }
            .minByOrNull {
                when (it.locale.country.uppercase(Locale.ROOT)) {
                    "AR" -> 0
                    "US" -> 1
                    else -> 2
                }
            }
    } catch (e: RuntimeException) {
        null
    }

    private fun finished(utteranceId: String?) {
        main.post { if (utteranceId == currentId) onSpeaking(false) }
    }

    fun speak(text: String) {
        if (failed) return
        if (!ready) {
            pending = text
            return
        }
        val engine = tts ?: return
        currentId = "jarvis-${++counter}"
        onSpeaking(true)
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, currentId) != TextToSpeech.SUCCESS) {
            onSpeaking(false)
        }
    }

    fun stop() {
        pending = null
        currentId = ""
        tts?.stop()
        onSpeaking(false)
    }

    fun destroy() {
        main.removeCallbacksAndMessages(null)
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
