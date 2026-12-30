package com.jarvis.mobile.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Único dueño del SpeechRecognizer. Usar siempre desde el hilo principal. */
class VoiceRecognizerController(context: Context) {

    sealed interface Event {
        data class Text(val alternatives: List<String>) : Event
        data class Failure(val code: Int, val message: String) : Event
    }

    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var session = 0
    private var languageIndex = 0
    private var destroyed = false

    var isListening = false
        private set

    fun listen(onEvent: (Event) -> Unit) {
        if (destroyed) return
        cancel()
        val id = session
        val engine = createOfflineRecognizer()
        if (engine == null) {
            onEvent(Event.Failure(UNAVAILABLE, "No hay reconocimiento de voz sin conexión en este equipo"))
            return
        }
        recognizer = engine
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                if (id != session) return
                isListening = false
                val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                onEvent(
                    if (texts.isEmpty()) Event.Failure(SpeechRecognizer.ERROR_NO_MATCH, "No entendí")
                    else Event.Text(texts)
                )
            }

            override fun onError(error: Int) {
                if (id != session) return
                isListening = false
                val languageProblem = error == ERROR_LANGUAGE_NOT_SUPPORTED_CODE ||
                    error == ERROR_LANGUAGE_UNAVAILABLE_CODE
                if (languageProblem && languageIndex < LANGUAGES.lastIndex) {
                    languageIndex++
                    listen(onEvent)
                } else {
                    onEvent(Event.Failure(error, describe(error)))
                }
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGES[languageIndex])
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        try {
            isListening = true
            engine.startListening(intent)
        } catch (e: RuntimeException) {
            isListening = false
            onEvent(Event.Failure(UNAVAILABLE, "No se pudo iniciar el micrófono"))
        }
    }

    /**
     * Android 12+: solo el motor on-device (garantía offline).
     * Android 8 a 11: no existe esa API, se pide modo offline al motor del sistema.
     */
    private fun createOfflineRecognizer(): SpeechRecognizer? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            val available = Build.VERSION.SDK_INT < 33 ||
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
            if (available) SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) else null
        } else if (SpeechRecognizer.isRecognitionAvailable(appContext)) {
            SpeechRecognizer.createSpeechRecognizer(appContext)
        } else null
    } catch (e: RuntimeException) {
        null
    }

    fun cancel() {
        session++
        isListening = false
        recognizer?.let {
            try {
                it.cancel()
                it.destroy()
            } catch (_: RuntimeException) {
                // El servicio de voz ya estaba desconectado.
            }
        }
        recognizer = null
    }

    fun destroy() {
        cancel()
        destroyed = true
    }

    private fun describe(code: Int) = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Error de audio"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Falta permiso de micrófono"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        ERROR_LANGUAGE_NOT_SUPPORTED_CODE, ERROR_LANGUAGE_UNAVAILABLE_CODE ->
            "Falta el paquete de voz en español sin conexión. Descargalo desde los ajustes de voz del teléfono"
        SpeechRecognizer.ERROR_NO_MATCH -> "No entendí"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No escuché nada"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Reconocedor ocupado"
        else -> "Error de voz $code"
    }

    companion object {
        const val UNAVAILABLE = -1
        const val ERROR_LANGUAGE_NOT_SUPPORTED_CODE = 12
        const val ERROR_LANGUAGE_UNAVAILABLE_CODE = 13
        private val LANGUAGES = listOf("es-AR", "es-US", "es-ES")
    }
}
