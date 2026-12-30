package com.jarvis.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.jarvis.mobile.data.EventKind
import com.jarvis.mobile.data.InstalledApp
import com.jarvis.mobile.data.JarvisDao
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.data.LocalNote
import com.jarvis.mobile.data.TimelineEvent
import com.jarvis.mobile.domain.DynamicAppLauncher
import com.jarvis.mobile.domain.InstalledAppScanner
import com.jarvis.mobile.domain.normalized
import com.jarvis.mobile.service.JarvisForegroundService
import com.jarvis.mobile.ui.HudActions
import com.jarvis.mobile.ui.HudScreen
import com.jarvis.mobile.ui.HudState
import com.jarvis.mobile.ui.JarvisTheme
import com.jarvis.mobile.voice.TtsSpeakerController
import com.jarvis.mobile.voice.VoiceRecognizerController
import com.jarvis.mobile.voice.WakePhraseController
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PendingMicAction { NONE, START_PTT, START_WAKE }

class MainActivity : ComponentActivity() {

    private lateinit var dao: JarvisDao
    private lateinit var scanner: InstalledAppScanner
    private lateinit var launcher: DynamicAppLauncher

    // Nullables en vez de lateinit: pulsar antes de tiempo o tras destruir no rompe nada.
    private var voiceController: VoiceRecognizerController? = null
    private var wakeController: WakePhraseController? = null
    private var ttsController: TtsSpeakerController? = null

    private var hud by mutableStateOf(HudState())
    private var pendingAction = PendingMicAction.NONE
    private var permissionInFlight = false
    private val commandLock = Mutex()

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            permissionInFlight = false
            val action = pendingAction
            pendingAction = PendingMicAction.NONE
            if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                JarvisForegroundService.start(this)
                when (action) {
                    PendingMicAction.START_PTT -> startPushToTalk()
                    PendingMicAction.START_WAKE -> startWake()
                    PendingMicAction.NONE -> Unit
                }
            } else if (Manifest.permission.RECORD_AUDIO in result) {
                val hint = if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) ""
                else " Habilitalo en Ajustes > Apps > Jarvis Mobile > Permisos."
                log(EventKind.ERROR, "Sin permiso de micrófono.$hint")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)

        dao = JarvisDatabase.get(this).dao()
        scanner = InstalledAppScanner(this, dao)
        launcher = DynamicAppLauncher(this, dao)
        createVoiceStack()

        val events = dao.observeEvents()
        setContent {
            val timeline by events.collectAsStateWithLifecycle(initialValue = emptyList<TimelineEvent>())
            JarvisTheme {
                HudScreen(
                    events = timeline,
                    state = hud,
                    actions = HudActions(
                        onSend = ::processCommand,
                        onMic = ::onMicPressed,
                        onToggleWake = ::toggleWake,
                        onToggleVoice = ::toggleVoice,
                        onQuickApp = { processCommand("abrí $it") }
                    )
                )
            }
        }

        lifecycleScope.launch { if (dao.allApps().isEmpty()) scanner.sync() }

        if (savedInstanceState == null) {
            requestPermissions(PendingMicAction.NONE)
        } else {
            pendingAction = PendingMicAction.valueOf(
                savedInstanceState.getString(KEY_PENDING) ?: PendingMicAction.NONE.name
            )
        }
    }

    private fun createVoiceStack() {
        val voice = VoiceRecognizerController(this)
        val wake = WakePhraseController(
            voice = voice,
            onStatus = { status ->
                hud = hud.copy(
                    wakeStatus = status,
                    wakeActive = wakeController?.isActive == true,
                    listening = voice.isListening
                )
            },
            onCommand = ::processCommand
        )
        voiceController = voice
        wakeController = wake
        ttsController = TtsSpeakerController(
            context = this,
            onSpeaking = { speaking ->
                hud = hud.copy(speaking = speaking)
                // Evita que el micrófono escuche a Jarvis.
                if (speaking) {
                    wake.hold(WakePhraseController.Hold.SPEAKING)
                    if (hud.listening) {
                        voice.cancel()
                        endPushToTalk()
                    }
                } else {
                    wake.release(WakePhraseController.Hold.SPEAKING)
                }
            },
            onUnavailable = { log(EventKind.ERROR, it) }
        )
    }

    override fun onResume() {
        super.onResume()
        if (!permissionInFlight) JarvisForegroundService.start(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_PENDING, pendingAction.name)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        wakeController?.destroy()
        voiceController?.destroy()
        ttsController?.destroy()
        wakeController = null
        voiceController = null
        ttsController = null
        if (isFinishing) JarvisForegroundService.stop(this)
        super.onDestroy()
    }

    // ---------- Permisos y voz ----------

    private fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissions(action: PendingMicAction) {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::hasPermission)

        if (wanted.isEmpty() || permissionInFlight) return
        pendingAction = action
        permissionInFlight = true
        permissionRequest.launch(wanted.toTypedArray())
    }

    private fun onMicPressed() {
        val voice = voiceController ?: return
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(PendingMicAction.START_PTT)
        } else if (hud.listening && voice.isListening) {
            voice.cancel()
            endPushToTalk()
        } else {
            startPushToTalk()
        }
    }

    private fun startPushToTalk() {
        val voice = voiceController ?: return
        ttsController?.stop()
        wakeController?.hold(WakePhraseController.Hold.PUSH_TO_TALK)
        hud = hud.copy(listening = true)
        voice.listen { event ->
            endPushToTalk()
            when (event) {
                is VoiceRecognizerController.Event.Text -> processCommand(event.alternatives.first())
                is VoiceRecognizerController.Event.Failure -> log(EventKind.ERROR, event.message)
            }
        }
    }

    private fun endPushToTalk() {
        hud = hud.copy(listening = false)
        wakeController?.release(WakePhraseController.Hold.PUSH_TO_TALK)
    }

    private fun toggleWake() {
        if (wakeController?.isActive == true) wakeController?.stop()
        else if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(PendingMicAction.START_WAKE)
        } else startWake()
    }

    private fun startWake() {
        wakeController?.start()
        hud = hud.copy(wakeActive = wakeController?.isActive == true)
    }

    private fun toggleVoice() {
        val enabled = !hud.voiceEnabled
        if (!enabled) ttsController?.stop()
        hud = hud.copy(voiceEnabled = enabled)
    }

    // ---------- Comandos locales ----------

    private fun log(kind: EventKind, text: String) {
        lifecycleScope.launch { dao.insertEvent(TimelineEvent(kind = kind, text = text)) }
    }

    private suspend fun reply(text: String, spoken: String = text) {
        dao.insertEvent(TimelineEvent(kind = EventKind.JARVIS, text = text))
        if (hud.voiceEnabled) ttsController?.speak(spoken)
    }

    fun processCommand(input: String) {
        val raw = input.trim().trimStart('¡', '¿')
        if (raw.isEmpty()) return
        val clean = raw.trimEnd { it.isWhitespace() || it in ".,!?;:" }
        val plain = clean.normalized()

        lifecycleScope.launch {
            commandLock.withLock {
                dao.insertEvent(TimelineEvent(kind = EventKind.USER, text = raw))
                try {
                    dispatch(clean, plain)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log(EventKind.ERROR, "Falló el comando: ${e.message}")
                }
            }
        }
    }

    private suspend fun dispatch(command: String, plain: String) {
        val alias = ALIAS.matchEntire(command)
        val open = OPEN.matchEntire(command)
        val note = NOTE.matchEntire(command)
        when {
            plain in setOf("escanear apps", "actualizar apps") ->
                reply("Sincronicé ${scanner.sync()} apps.")

            alias != null -> assignAlias(alias.groupValues[1])
            open != null -> openApp(open.groupValues[1])

            note != null -> {
                dao.insertNote(LocalNote(text = note.groupValues[1].trim()))
                reply("Anotado.")
            }

            plain in setOf("mis notas", "ver notas") -> readNotes()

            plain == "limpiar historial" -> {
                dao.clearTimeline()
                reply("Historial limpio.")
            }

            plain == "activar escucha" -> toggleWakeTo(true)
            plain == "desactivar escucha" -> toggleWakeTo(false)

            else -> reply(
                "No conozco ese comando. Probá: abrí, anotá, mis notas, alias, escanear apps o limpiar historial."
            )
        }
    }

    private fun toggleWakeTo(active: Boolean) {
        if ((wakeController?.isActive == true) != active) toggleWake()
    }

    private suspend fun openApp(query: String) {
        if (dao.allApps().isEmpty()) scanner.sync()
        val app = launcher.resolve(query)
        if (app == null) {
            reply("No encontré la app \"$query\". Probá \"actualizar apps\".")
            return
        }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            if (launcher.launch(app.packageName)) reply("Abriendo ${app.label}.")
            else reply("No pude abrir ${app.label}.")
        } else {
            val intent = launcher.launchIntent(app.packageName)
            val notified = intent != null &&
                JarvisForegroundService.notifyLaunch(this, app.label, intent)
            reply(
                if (notified) "Tocá la notificación para abrir ${app.label}."
                else "Abrí Jarvis para poder lanzar ${app.label}."
            )
        }
    }

    /** Recibe "<app> a <alias>". Prueba cada " a " porque el nombre de la app puede incluirlo. */
    private suspend fun assignAlias(body: String) {
        if (dao.allApps().isEmpty()) scanner.sync()
        val splits = Regex("\\s+a\\s+", RegexOption.IGNORE_CASE).findAll(body).map {
            body.substring(0, it.range.first) to body.substring(it.range.last + 1).normalized()
        }.toList()

        var target: Pair<InstalledApp, String>? = null
        for ((name, alias) in splits) {
            val app = launcher.resolve(name) ?: continue
            val exact = name.normalized() in setOf(app.label.normalized(), app.alias.normalized())
            if (alias.isNotEmpty() && (exact || target == null)) target = app to alias
            if (exact) break
        }

        val found = target
        if (found == null) {
            reply("No encontré esa app. Usá: alias <app> a <alias>.")
            return
        }
        dao.assignAlias(found.first.packageName, found.second)
        reply("Listo: ${found.first.label} ahora también es \"${found.second}\".")
    }

    private suspend fun readNotes() {
        val notes = dao.latestNotes(5)
        if (notes.isEmpty()) {
            reply("No tenés notas. Decí \"anotá\" seguido del texto.")
        } else {
            reply(
                text = notes.joinToString("\n", prefix = "Últimas notas:\n") { "- ${it.text}" },
                spoken = notes.joinToString(". ", prefix = "Tus últimas notas. ") { it.text }
            )
        }
    }

    private companion object {
        const val KEY_PENDING = "pending_mic_action"
        val ALIAS = Regex("^(?:alias|renombrar)\\s+(.+)$", RegexOption.IGNORE_CASE)
        val OPEN = Regex("^(?:abr[ií]|abrir|abre)\\s+(.+)$", RegexOption.IGNORE_CASE)
        val NOTE = Regex(
            "^(?:anot[aá]|anotar)[\\s:,]+(.+)$",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
    }
}
