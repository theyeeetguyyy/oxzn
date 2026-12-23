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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oxzn.app.play.Crate
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Sonic
import com.oxzn.app.play.Track
import kotlin.math.sin

/**
 * SKY MAP: the crate as a star chart. Each song is a star placed by how it sounds,
 * calm to loud across, dark to bright up the sky, sized by its bass. Lines join each star to the
 * songs that sound most like it. Touch a star to hear its best part; drag to wander the sky.
 */
@Composable
fun SkyMapScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val tracks by Crate.tracks.collectAsState()
    val maps by Sonic.maps.collectAsState()
    val now by Hub.now.collectAsState()
    val measurer = rememberTextMeasurer()
    class Star(val t: Track, val x: Float, val y: Float, val size: Float, val near: List<Int>)
    val stars = remember(tracks.size, maps.size) {
        val raw = tracks.mapNotNull { t -> maps[t.uri]?.let { m -> Triple(t, m.energy, m.bright) to m.low.average().toFloat() } }
        if (raw.isEmpty()) return@remember emptyList<Star>()
        // spread to fill the sky: rank both axes so songs don't pile into one corner
        val ex = raw.map { it.first.second }.sorted(); val bx = raw.map { it.first.third }.sorted()
        fun rank(v: Float, list: List<Float>) = if (list.size <= 1) 0.5f else list.indexOfFirst { it >= v }.coerceAtLeast(0) / (list.size - 1f)
        val pts = raw.map { (tr, low) -> Triple(tr.first, 0.06f + 0.88f * rank(tr.second, ex), 0.06f + 0.88f * (1f - rank(tr.third, bx))) to low }
        pts.mapIndexed { i, (p, low) ->
            val near = pts.indices.filter { it != i }.sortedBy { j -> val q = pts[j].first; (q.second - p.second).let { it * it } + (q.third - p.third).let { it * it } }.take(2)
            Star(p.first, p.second, p.third, 0.5f + low, near)
        }
    }
    var tuned by remember { mutableStateOf<String?>(now?.uri) }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { tick = it } }

    fun touch(o: Offset, w: Float, h: Float) {
        val s = stars.minByOrNull { val dx = it.x * w - o.x; val dy = it.y * h - o.y; dx * dx + dy * dy } ?: return
        if (s.t.uri != tuned) {
            tuned = s.t.uri
            Hub.play(ctx, listOf(s.t) + s.near.map { stars[it].t }, 0, maps[s.t.uri]?.hookMs ?: 0L)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF04050C)).clickable(remember { MutableInteractionSource() }, null) { }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText("SKY MAP", display(44.sp, Color(0xFFDDE6FF), w = 900), fill = 0.95f, maxSp = 44f)
                    BasicText("your crate as stars, placed by how they sound. touch one to hear it, drag to wander.", style = mono(9.sp, Ox.Dim))
                }
                BasicText("✕", style = display(26.sp, Ox.Bone), modifier = Modifier.clickable { vm.skyOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(10.dp))
            val playingT = tracks.firstOrNull { it.uri == tuned }
            BasicText(playingT?.let { "★ " + Track.split(it.title, it.artist).first } ?: "pick a star", style = serif(24.sp, Color.White), maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Canvas(
                Modifier.fillMaxWidth().weight(1f)
                    .pointerInput(stars) { detectTapGestures { o -> touch(o, size.width.toFloat(), size.height.toFloat()) } }
                    .pointerInput(stars) { detectDragGestures { ch, _ -> ch.consume(); touch(ch.position, size.width.toFloat(), size.height.toFloat()) } }
            ) {
                val w = size.width; val h = size.height
                val tt = tick / 1e9f
                // faint background stars
                for (k in 0 until 120) {
                    val x = ((k * 97) % 1000) / 1000f * w; val y = ((k * 61 + 13) % 1000) / 1000f * h
                    drawCircle(Color.White.copy(alpha = 0.08f + 0.06f * sin(tt * 0.8f + k)), 1.2f, Offset(x, y))
                }
                // the axes, in words
                fun label(s: String, x: Float, y: Float) { val l = measurer.measure(s, mono(8.sp, Color(0xFF8090B0), w = 800)); drawText(l, topLeft = Offset(x, y)) }
                label("CALM", 4f, h - 18f); label("LOUD →", w - 60f, h - 18f); label("BRIGHT ↑", 4f, 4f); label("DARK", 4f, h - 34f)
                // constellation lines
                for (s in stars) for (j in s.near) {
                    val q = stars[j]
                    drawLine(Color(0xFF8FA6FF).copy(alpha = 0.13f), Offset(s.x * w, s.y * h), Offset(q.x * w, q.y * h), 1.2f)
                }
                for (s in stars) {
                    val c = Color(s.t.pal[0])
                    val p = Offset(s.x * w, s.y * h)
                    val on = s.t.uri == tuned
                    val r = 3f + s.size * 5f
                    drawCircle(c.copy(alpha = 0.18f), r * 3.2f, p)
                    drawCircle(if (on) Color.White else c, r * (if (on) 1.6f + 0.3f * sin(tt * 6f) else 1f), p)
                    if (on) drawCircle(Color.White.copy(alpha = 0.6f), r * 4f + 8f * sin(tt * 3f).let { it * it }, p, style = Stroke(2f))
                }
                if (stars.isEmpty()) label("oxzn is still listening to your songs. the stars come out as it finishes each one.", 20f, h / 2)
            }
            BasicText("${stars.size} of ${tracks.size} songs read so far", style = mono(9.sp, Ox.Dim), modifier = Modifier.padding(top = 6.dp))
        }
    }
}
