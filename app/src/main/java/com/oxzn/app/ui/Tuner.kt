package com.oxzn.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oxzn.app.Sfx
import com.oxzn.app.fx.Fx
import com.oxzn.app.play.Crate
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Sonic
import com.oxzn.app.play.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * THE TUNER. Your crate laid out on an old radio dial, ordered by how the songs sound,
 * calm at the low end and loud at the top. Drag the needle: between stations it's hiss and a
 * thin AM signal; land on one and it comes in clear, already at its best part.
 */
@Composable
fun TunerScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val tracks by Crate.tracks.collectAsState()
    val maps by Sonic.maps.collectAsState()
    val now by Hub.now.collectAsState()
    // calm songs low on the dial, loud ones high; songs not read yet go at the far end
    // laid out once when the tuner opens, so stations don't shuffle around under the needle
    val stations: List<Track> = remember(tracks.size) {
        val (read, notYet) = tracks.partition { maps[it.uri] != null }
        read.sortedBy { maps[it.uri]!!.let { m -> m.energy * 0.7f + m.bright * 0.3f } } + notYet.sortedBy { it.title.lowercase() }
    }
    val n = stations.size
    fun freqAt(x: Float) = 87.5f + x * 20.5f
    fun posOf(i: Int) = if (n <= 1) 0.5f else 0.04f + 0.92f * i / (n - 1)
    val start = stations.indexOfFirst { it.uri == now?.uri }.let { if (it >= 0) posOf(it) else 0.5f }
    var needle by remember { mutableFloatStateOf(start) }
    var tuned by remember { mutableIntStateOf(stations.indexOfFirst { it.uri == now?.uri }) }
    var signal by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()

    // the station nearest the needle, and how far off we are (0 = dead on)
    fun nearest(x: Float): Pair<Int, Float> {
        if (n == 0) return -1 to 1f
        var best = 0; var bd = 9f
        for (i in 0 until n) { val d = abs(posOf(i) - x); if (d < bd) { bd = d; best = i } }
        val width = if (n <= 1) 0.2f else (0.92f / (n - 1)) * 0.38f
        return best to (bd / width).coerceIn(0f, 1f)
    }
    fun tuneTo(x: Float) {
        val (i, off) = nearest(x)
        signal = 1f - off
        // a little hiss near the edge of a station, all hiss between them
        Fx.radio = if (off >= 1f) 1f else off * off * 0.8f
        if (i >= 0 && off < 1f && i != tuned) {
            tuned = i
            val t = stations[i]
            val hook = maps[t.uri]?.hookMs ?: 0L
            Hub.play(ctx, stations, i, hook)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    DisposableEffect(Unit) { onDispose { Fx.radio = 0f } }

    Box(
        Modifier.fillMaxSize().background(Color(0xFF0E0C09))
            .clickable(remember { MutableInteractionSource() }, null) { }
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(18.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    BasicText("TUNER", style = display(44.sp, Color(0xFFFFB84D), w = 900))
                    BasicText("your crate on a radio dial: calm songs low, loud songs high. drag the needle and land on a station.", style = mono(9.sp, Ox.Dim))
                }
                BasicText("✕", style = display(26.sp, Ox.Bone), modifier = Modifier.clickable { Fx.radio = 0f; vm.tunerOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(16.dp))
            // the frequency readout
            val f = freqAt(needle)
            BasicText("%.1f".format(f), style = display(72.sp, Color(0xFFFFB84D), w = 900), maxLines = 1, softWrap = false)
            BasicText("FM OXZN", style = mono(10.sp, Color(0xFFFFB84D).copy(alpha = 0.7f), w = 800))
            Spacer(Modifier.height(10.dp))
            val st = stations.getOrNull(tuned)
            BasicText(
                if (st != null && signal > 0.15f) "ON AIR · ${Track.split(st.title, st.artist).first}" else "· · · searching · · ·",
                style = serif(24.sp, if (signal > 0.15f) Color.White else Ox.Dim),
                maxLines = 2,
            )
            Spacer(Modifier.height(8.dp))
            // signal strength
            Row {
                for (b in 0 until 10) {
                    Box(Modifier.padding(end = 4.dp).weight(1f).height(10.dp).background(if (b < (signal * 10).toInt()) Color(0xFFFFB84D) else Color(0xFF2A241B)))
                }
            }
            Spacer(Modifier.weight(1f))
            // the dial
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .pointerInput(n) {
                        detectDragGestures(
                            onDragStart = { o -> dragging = true; needle = (o.x / size.width).coerceIn(0f, 1f); tuneTo(needle) },
                            onDrag = { ch, d -> ch.consume(); needle = (needle + d.x / size.width * 0.6f).coerceIn(0f, 1f); tuneTo(needle) },
                            onDragEnd = {
                                dragging = false
                                // let go between stations: the needle drifts to the nearest one
                                val (i, _) = nearest(needle)
                                if (i >= 0) scope.launch {
                                    val target = posOf(i)
                                    repeat(12) { needle += (target - needle) * 0.35f; tuneTo(needle); delay(16) }
                                    needle = target; tuneTo(needle); Fx.radio = 0f
                                }
                            },
                        )
                    }
                    .pointerInput(n) { detectTapGestures { o -> needle = (o.x / size.width).coerceIn(0f, 1f); tuneTo(needle); val (i, _) = nearest(needle); if (i >= 0) { needle = posOf(i); tuneTo(needle); Fx.radio = 0f } } }
            ) {
                val w = size.width; val h = size.height
                drawRect(Brush.verticalGradient(listOf(Color(0xFF2B2216), Color(0xFF15110B))), size = size)
                // scale
                var fr = 88f
                while (fr <= 108f) {
                    val x = w * (fr - 87.5f) / 20.5f
                    val major = (fr % 2f) < 0.01f
                    drawLine(Color(0xFFEADBC0).copy(alpha = if (major) 0.8f else 0.35f), Offset(x, h * 0.12f), Offset(x, h * (if (major) 0.3f else 0.2f)), if (major) 2.5f else 1.2f)
                    if (major) {
                        val lay = measurer.measure(fr.toInt().toString(), mono(10.sp, Color(0xFFEADBC0), w = 800))
                        drawText(lay, topLeft = Offset(x - lay.size.width / 2f, h * 0.32f))
                    }
                    fr += 0.5f
                }
                // stations: one mark per song, tinted with its colour
                for (i in 0 until n) {
                    val x = w * posOf(i)
                    val c = Color(stations[i].pal[0])
                    drawLine(c, Offset(x, h * 0.55f), Offset(x, h * 0.78f), 4f, cap = StrokeCap.Round)
                    if (i == tuned) drawCircle(c, 7f, Offset(x, h * 0.85f))
                }
                // the needle, with a warm glow
                val nx = w * needle
                drawLine(Color(0xFFFF3B1F).copy(alpha = 0.3f), Offset(nx, 0f), Offset(nx, h), 16f)
                drawLine(Color(0xFFFF3B1F), Offset(nx, 0f), Offset(nx, h), 4f)
                drawRect(Color(0xFFEADBC0).copy(alpha = 0.25f), Offset(0f, 0f), Size(w, h), style = Stroke(3f))
            }
            Spacer(Modifier.height(10.dp))
            BasicText(
                if (maps.size < tracks.size) "oxzn is still listening to your songs (${maps.size}/${tracks.size}), so some stations sit at the far end for now." else "${n} stations. tap or drag anywhere on the dial.",
                style = mono(9.sp, Ox.Dim),
            )
        }
    }
    LaunchedEffect(Unit) { Sfx.play("chip") }
}
