package com.jarvis.mobile.ui

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.mobile.data.EventKind
import com.jarvis.mobile.data.TimelineEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

object Hud {
    val Background = Color(0xFF090E16)
    val Panel = Color(0xCC0F1826)
    val Green = Color(0xFF3DDC97)
    val Blue = Color(0xFF1EA8FF)
    val Amber = Color(0xFFF59E0B)
    val Text = Color(0xFFD7E6F5)
    val Muted = Color(0xFF6F859E)
    val Error = Color(0xFFFF6B6B)
}

data class HudState(
    val wakeStatus: String = "WAKE: APAGADO",
    val wakeActive: Boolean = false,
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val voiceEnabled: Boolean = true
)

data class HudActions(
    val onSend: (String) -> Unit,
    val onMic: () -> Unit,
    val onToggleWake: () -> Unit,
    val onToggleVoice: () -> Unit,
    val onQuickApp: (String) -> Unit
)

/** Usa Space Mono si agregás res/font/space_mono_regular.ttf; si no, la monoespaciada del sistema. */
@SuppressLint("DiscouragedApi")
private fun monoFamily(context: Context): FontFamily {
    val id = context.resources.getIdentifier("space_mono_regular", "font", context.packageName)
    return if (id != 0) FontFamily(Font(id)) else FontFamily.Monospace
}

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val family = remember { monoFamily(context) }
    val body = TextStyle(fontFamily = family, fontSize = 13.sp, lineHeight = 19.sp)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Hud.Blue,
            secondary = Hud.Amber,
            background = Hud.Background,
            surface = Hud.Panel,
            onSurface = Hud.Text
        ),
        typography = Typography(
            bodyLarge = body,
            bodyMedium = body,
            bodySmall = body.copy(fontSize = 11.sp),
            titleLarge = body.copy(fontSize = 20.sp, lineHeight = 26.sp),
            labelLarge = body.copy(fontSize = 12.sp)
        ),
        content = content
    )
}

@Composable
fun HudScreen(events: List<TimelineEvent>, state: HudState, actions: HudActions) {
    var input by rememberSaveable { mutableStateOf("") }
    val send = {
        if (input.isNotBlank()) {
            actions.onSend(input)
            input = ""
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Hud.Background)
            .drawBehind { grid() }
            .safeDrawingPadding()
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        // Con el teclado abierto se oculta el núcleo para que el registro siga legible.
        val compact = maxHeight < 540.dp

        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                Modifier.fillMaxWidth().height(40.dp).background(Hud.Panel)
                    .border(1.dp, Hud.Blue.copy(alpha = 0.6f), CutCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("CORE CONTROL // JARVIS", color = Hud.Text, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val chip = Modifier.weight(1f)
                Chip("NÚCLEO LOCAL", Hud.Green, chip)
                Chip(
                    if (state.listening) "MIC ACTIVO" else "MIC EN REPOSO",
                    if (state.listening) Hud.Amber else Hud.Blue,
                    chip
                )
                Chip(
                    if (state.voiceEnabled) "VOZ ON" else "VOZ OFF",
                    if (state.voiceEnabled) Hud.Amber else Hud.Muted,
                    chip.clickable(onClick = actions.onToggleVoice)
                )
            }

            if (!compact) {
                EnergyCore(state, Modifier.fillMaxWidth().weight(1.25f))
            }

            HudButton(
                text = state.wakeStatus,
                color = if (state.wakeActive) Hud.Amber else Hud.Muted,
                modifier = Modifier.fillMaxWidth(),
                onClick = actions.onToggleWake
            )

            Timeline(events, Modifier.fillMaxWidth().weight(1f))

            if (!compact) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("WHATSAPP" to "whatsapp", "CHROME" to "chrome", "YOUTUBE" to "youtube")
                        .forEach { (title, query) ->
                            HudButton(title, modifier = Modifier.weight(1f)) { actions.onQuickApp(query) }
                        }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("CMD >>", color = Hud.Muted) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { send() })
                )
                HudButton(if (state.listening) "STOP" else "MIC", color = Hud.Amber, onClick = actions.onMic)
                HudButton("IR", onClick = send)
            }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.height(32.dp).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.7f)),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Timeline(events: List<TimelineEvent>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LaunchedEffect(events.lastOrNull()?.id) {
        if (events.isNotEmpty()) listState.animateScrollToItem(events.lastIndex)
    }

    Column(modifier.background(Hud.Panel).border(1.dp, Hud.Blue.copy(alpha = 0.35f), CutCornerShape(topEnd = 12.dp))) {
        Text(
            "TIMELINE // REGISTRO LOCAL",
            color = Hud.Text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (events.isEmpty()) {
                item { Text("Probá: abrí youtube, anotá comprar pan, mis notas", color = Hud.Muted) }
            }
            items(events, key = { it.id }) { event ->
                val (who, color) = when (event.kind) {
                    EventKind.USER -> "VOS" to Hud.Blue
                    EventKind.JARVIS -> "JARVIS" to Hud.Amber
                    EventKind.SYSTEM -> "SISTEMA" to Hud.Muted
                    EventKind.ERROR -> "ERROR" to Hud.Error
                }
                Column(
                    Modifier.fillMaxWidth().background(color.copy(alpha = 0.08f))
                        .border(1.dp, color.copy(alpha = 0.35f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        "[${timeFormat.format(Date(event.timestamp))}] $who",
                        color = color,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(event.text, color = Hud.Text)
                }
            }
        }
    }
}

@Composable
private fun HudButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Hud.Blue,
    onClick: () -> Unit
) {
    Box(
        modifier
            .height(48.dp)
            .background(color.copy(alpha = 0.08f), CutCornerShape(8.dp))
            .border(1.dp, color, CutCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, maxLines = 2, style = MaterialTheme.typography.labelLarge)
    }
}

private fun DrawScope.grid() {
    val step = 32.dp.toPx()
    val line = Hud.Blue.copy(alpha = 0.05f)
    var x = 0f
    while (x < size.width) {
        drawLine(line, Offset(x, 0f), Offset(x, size.height), 1f)
        x += step
    }
    var y = 0f
    while (y < size.height) {
        drawLine(line, Offset(0f, y), Offset(size.width, y), 1f)
        y += step
    }
}

/** Esfera ámbar, anillos orbitales y malla pentagonal. ~30 fps; se detiene fuera de pantalla. */
@Composable
private fun EnergyCore(state: HudState, modifier: Modifier = Modifier) {
    var time by remember { mutableLongStateOf(0L) }
    val owner = LocalLifecycleOwner.current
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val labelStyle = MaterialTheme.typography.bodySmall.copy(color = Hud.Text)
    val particles = remember {
        val random = Random(56)
        List(110) { Triple(random.nextFloat() * 6.283f, random.nextFloat(), random.nextFloat()) }
    }

    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            while (true) {
                withFrameMillis { now ->
                    if (now - last >= 33) {
                        last = now
                        time = now
                    }
                }
            }
        }
    }

    Canvas(modifier) {
        val t = (time % 1_000_000L) / 1000f
        val excited = state.listening || state.speaking
        val waveHeight = 26.dp.toPx()
        val areaHeight = size.height - waveHeight
        val c = Offset(size.width / 2f, areaHeight / 2f + 4.dp.toPx())
        val r = min(size.width / 2f - 44.dp.toPx(), areaHeight / 2f - 14.dp.toPx()).coerceAtLeast(1f)
        val pulse = 1f + (if (excited) 0.12f else 0.04f) * sin(t * if (excited) 7f else 1.8f)

        drawCircle(
            Brush.radialGradient(
                listOf(Hud.Amber.copy(alpha = 0.75f), Hud.Amber.copy(alpha = 0.18f), Color.Transparent),
                center = c,
                radius = r * pulse
            ),
            radius = r * pulse,
            center = c
        )
        drawCircle(Hud.Amber.copy(alpha = 0.5f), r * 0.96f, c, style = Stroke(1.dp.toPx()))

        particles.forEach { (angle, distance, phase) ->
            val a = angle + t * (0.08f + phase * 0.2f)
            val d = r * 0.95f * distance
            drawCircle(
                Hud.Amber.copy(alpha = 0.25f + 0.6f * abs(sin(t + phase * 6f))),
                radius = (0.6f + phase).dp.toPx(),
                center = Offset(c.x + cos(a) * d, c.y + sin(a) * d)
            )
        }

        // Anillos orbitales inclinados.
        repeat(6) { i ->
            val rx = r * (0.28f + i * 0.12f) * pulse
            val ry = rx * (0.32f + 0.08f * (i % 3))
            val turn = i * 31f + t * (if (i % 2 == 0) 22f else -16f)
            rotate(turn, c) {
                drawArc(
                    color = Hud.Amber.copy(alpha = 0.9f - i * 0.1f),
                    startAngle = i * 50f + t * 40f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = Offset(c.x - rx, c.y - ry),
                    size = Size(rx * 2f, ry * 2f),
                    style = Stroke((2.6f - i * 0.3f).dp.toPx())
                )
            }
        }
        drawCircle(
            Brush.radialGradient(listOf(Color.White, Hud.Amber, Color.Transparent), c, r * 0.2f * pulse),
            radius = r * 0.2f * pulse,
            center = c
        )

        mesh(c, r, t, state, measurer, labelStyle)

        // Onda animada (decorativa): ámbar cuando hay voz o escucha.
        val bars = 48
        val gap = size.width / bars
        val waveColor = if (excited) Hud.Amber else Hud.Blue.copy(alpha = 0.6f)
        repeat(bars) { i ->
            val level = abs(sin(t * (if (excited) 9f else 2f) + i * 0.7f) * sin(i * 0.23f + 0.4f))
            val h = 2.dp.toPx() + level * waveHeight * (if (excited) 0.85f else 0.35f)
            val x = gap * i + gap / 2f
            val mid = size.height - waveHeight / 2f
            drawLine(waveColor, Offset(x, mid - h / 2f), Offset(x, mid + h / 2f), 2.dp.toPx())
        }
    }
}

/** Cinco nodos unidos todos entre sí, como en la referencia. Se encienden según el estado real. */
private fun DrawScope.mesh(
    c: Offset,
    r: Float,
    t: Float,
    state: HudState,
    measurer: TextMeasurer,
    labelStyle: androidx.compose.ui.text.TextStyle
) {
    val labels = listOf("APPS", "VOZ", "NOTAS", "REGISTRO", "WAKE")
    val active = listOf(false, state.speaking, false, false, state.wakeActive)
    val nodes = List(5) { i ->
        val angle = (-90f + i * 72f) * (Math.PI.toFloat() / 180f)
        Offset(c.x + cos(angle) * r, c.y + sin(angle) * r)
    }
    for (i in 0 until 5) {
        for (j in i + 1 until 5) {
            drawLine(Hud.Blue.copy(alpha = 0.22f), nodes[i], nodes[j], 5.dp.toPx())
            drawLine(Hud.Blue.copy(alpha = 0.9f), nodes[i], nodes[j], 1.2f.dp.toPx())
        }
    }
    nodes.forEachIndexed { i, node ->
        val color = if (active[i]) Hud.Amber else Hud.Blue
        val halo = 11.dp.toPx() + 2.dp.toPx() * sin(t * 2f + i)
        drawCircle(color.copy(alpha = 0.25f), halo, node)
        drawCircle(Hud.Background, 7.dp.toPx(), node)
        drawCircle(color, 7.dp.toPx(), node, style = Stroke(2.dp.toPx()))
        drawCircle(Color.White, 2.5f.dp.toPx(), node)

        val text = measurer.measure(labels[i], labelStyle)
        val position = if (i == 0) {
            Offset(node.x + 15.dp.toPx(), node.y - text.size.height / 2f)
        } else {
            val maxX = (size.width - text.size.width).coerceAtLeast(0f)
            Offset((node.x - text.size.width / 2f).coerceIn(0f, maxX), node.y + 11.dp.toPx())
        }
        drawText(text, topLeft = position)
    }
}
