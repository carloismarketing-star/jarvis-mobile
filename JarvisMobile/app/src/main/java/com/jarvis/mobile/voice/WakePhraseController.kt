package com.jarvis.mobile.voice

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.SpeechRecognizer

/**
 * Frase de activación "Jarvis" mediante sesiones cortas encadenadas del reconocedor local.
 * No es un motor de wake word de bajo consumo: gasta más batería.
 */
class WakePhraseController(
    private val voice: VoiceRecognizerController,
    private val onStatus: (String) -> Unit,
    private val onCommand: (String) -> Unit
) {
    enum class Hold { PUSH_TO_TALK, SPEAKING }

    private val handler = Handler(Looper.getMainLooper())
    private val holds = mutableSetOf<Hold>()
    private var awaitingUntil = 0L
    private var consecutiveErrors = 0
    private var destroyed = false
    private val cycle = Runnable { listenOnce() }

    var isActive = false
        private set

    fun start() {
        if (destroyed || isActive) return
        isActive = true
        consecutiveErrors = 0
        awaitingUntil = 0L
        schedule(0)
    }

    fun stop(status: String = "WAKE: APAGADO") {
        val wasActive = isActive
        isActive = false
        handler.removeCallbacks(cycle)
        if (wasActive && Hold.PUSH_TO_TALK !in holds) voice.cancel()
        onStatus(status)
    }

    fun hold(reason: Hold) {
        holds += reason
        handler.removeCallbacks(cycle)
        if (isActive) {
            voice.cancel()
            onStatus("WAKE: EN PAUSA")
        }
    }

    fun release(reason: Hold) {
        if (holds.remove(reason) && holds.isEmpty() && isActive) schedule(400)
    }

    fun destroy() {
        destroyed = true
        isActive = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun schedule(delayMs: Long) {
        handler.removeCallbacks(cycle)
        if (!destroyed && isActive && holds.isEmpty()) handler.postDelayed(cycle, delayMs)
    }

    private fun listenOnce() {
        if (destroyed || !isActive || holds.isNotEmpty()) return
        val awaiting = SystemClock.elapsedRealtime() < awaitingUntil
        onStatus(if (awaiting) "WAKE: TE ESCUCHO" else "WAKE: DECÍ \"JARVIS\"")
        voice.listen { event ->
            when (event) {
                is VoiceRecognizerController.Event.Text -> handleText(event.alternatives)
                is VoiceRecognizerController.Event.Failure -> handleError(event)
            }
        }
    }

    private fun handleText(alternatives: List<String>) {
        consecutiveErrors = 0
        val hit = alternatives.firstNotNullOfOrNull { text ->
            WAKE_WORD.find(text)?.let { text to it }
        }
        var command: String? = null
        if (hit != null) {
            val (text, match) = hit
            val rest = text.substring(match.range.last + 1).trim { !it.isLetterOrDigit() }
            if (rest.isEmpty()) {
                awaitingUntil = SystemClock.elapsedRealtime() + COMMAND_WINDOW_MS
            } else {
                command = rest
            }
        } else if (SystemClock.elapsedRealtime() < awaitingUntil) {
            command = alternatives.first()
        }
        if (command != null) {
            awaitingUntil = 0L
            onCommand(command)
        }
        schedule(if (command != null) 1200 else 300)
    }

    private fun handleError(failure: VoiceRecognizerController.Event.Failure) {
        val silence = failure.code == SpeechRecognizer.ERROR_NO_MATCH ||
            failure.code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        if (silence) {
            consecutiveErrors = 0
            schedule(350)
            return
        }
        val fatal = failure.code == VoiceRecognizerController.UNAVAILABLE ||
            failure.code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
            failure.code == VoiceRecognizerController.ERROR_LANGUAGE_NOT_SUPPORTED_CODE ||
            failure.code == VoiceRecognizerController.ERROR_LANGUAGE_UNAVAILABLE_CODE
        if (fatal || ++consecutiveErrors >= 5) {
            stop("WAKE: ${failure.message.uppercase()}")
        } else {
            schedule(1000L * consecutiveErrors)
        }
    }

    private companion object {
        const val COMMAND_WINDOW_MS = 8000L
        val WAKE_WORD = Regex("\\b(jarvis|yarvis|yarbis|jarbis|charvis|harvis)\\b", RegexOption.IGNORE_CASE)
    }
}
