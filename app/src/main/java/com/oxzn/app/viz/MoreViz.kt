package com.oxzn.app.viz

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.sp
import com.oxzn.app.play.Pulse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** History the newer engines keep between frames. */
class MoreState {
    /** spectrogram / slit-scan columns, newest at [head] */
    val cols = Array(160) { FloatArray(Pulse.BANDS) }
    val waves = Array(160) { FloatArray(32) }
    var head = 0
    var lastCol = 0L
    /** vectorscope persistence: the last few traces */
    val traces = ArrayDeque<FloatArray>()
    /** beat rings: radius 0..1, -1 when free */
    val rings = FloatArray(12) { -1f }
    var ringHead = 0
    var lastKicks = -1
    var lastSnares = -1
    val sparks = ArrayList<FloatArray>() // x, y, vx, vy, life
    /** orrery: angle and trail per body */
    val ang = FloatArray(6)
    val bodyTrail = Array(6) { ArrayDeque<Offset>() }
    var lastNs = 0L
}

/**
 * The second wave of engines, built on the idea that a visual can show time, not only the moment:
 * a spectrogram that scrolls, a slit-scan that stretches the last seconds across the screen,
 * a phosphor vectorscope, rings laid on the beat grid, six planets for six bands, and the
 * song's own title shaken apart letter by letter.
 */
object MoreViz {
    private const val TAU = (2 * PI).toFloat()

    fun DrawScope.spectro(p: Preset, f: Pulse.Frame, ink: Ink, st: MoreState) {
        push(f, st)
        val n = st.cols.size
        val cw = size.width / n
        val bh = size.height / Pulse.BANDS
        val vertical = p.k3 > 0.5f
        for (c in 0 until n) {
            val col = st.cols[(st.head - c + n) % n]
            val x = size.width - (c + 1) * cw
            for (b in 0 until Pulse.BANDS) {
                val v = col[b]
                if (v < 0.06f) continue
                val color = if (v > 0.7f) lerp(ink.vivid, Color.White, (v - 0.7f) / 0.3f) else lerp(ink.deep, ink.vivid, v / 0.7f)
                if (vertical) drawRect(color, Offset(b * size.width / Pulse.BANDS, c * size.height / n), Size(size.width / Pulse.BANDS + 1f, size.height / n + 1f))
                else drawRect(color, Offset(x, size.height - (b + 1) * bh), Size(cw + 1f, bh + 1f))
            }
        }
        // a live line on the newest edge
        drawRect(Color.White.copy(alpha = 0.5f + f.kick * 0.5f), if (vertical) Offset(0f, 0f) else Offset(size.width - 3f, 0f), if (vertical) Size(size.width, 3f) else Size(3f, size.height))
    }

    fun DrawScope.slit(p: Preset, f: Pulse.Frame, ink: Ink, st: MoreState) {
        push(f, st)
        // every column is one past moment of the waveform: time laid out as space
        val n = st.cols.size
        val cw = size.width / n
        val mid = size.height / 2
        for (c in 0 until n) {
            val w = st.waves[(st.head - c + n) % n]
            val x = size.width - (c + 1) * cw
            val age = c / n.toFloat()
            for (k in 0 until w.size) {
                val y = mid + (k - w.size / 2f) * (size.height / w.size) * (0.6f + w[k] * 0.9f)
                val color = lerp(ink.vivid, ink.light, age).copy(alpha = (1f - age) * 0.9f)
                drawRect(color, Offset(x, y), Size(cw + 1f, size.height / w.size * (0.25f + abs(w[k]) * 2f)))
            }
        }
        if (p.k3 > 0.5f) drawLine(Color.White, Offset(size.width - 2f, 0f), Offset(size.width - 2f, size.height), 4f)
    }

    fun DrawScope.vscope(p: Preset, f: Pulse.Frame, ink: Ink, st: MoreState) {
        // stereo: left against right, rotated 45° like a real goniometer, with phosphor afterglow
        val pts = FloatArray(256 * 2)
        val r = min(size.width, size.height) * 0.42f * (0.9f + f.bass * 0.15f)
        val cx = size.width / 2; val cy = size.height / 2
        for (i in 0 until 256) {
            val l = f.left[i]; val rr = f.right[i]
            val m = (l + rr) * 0.7071f; val s = (l - rr) * 0.7071f
            pts[i * 2] = cx + s * r * 1.6f
            pts[i * 2 + 1] = cy - m * r * 1.6f
        }
        st.traces.addFirst(pts)
        while (st.traces.size > 10) st.traces.removeLast()
        // the graticule
        drawCircle(ink.light.copy(alpha = 0.12f), r, Offset(cx, cy), style = Stroke(1.5f))
        drawLine(ink.light.copy(alpha = 0.12f), Offset(cx - r, cy), Offset(cx + r, cy), 1f)
        drawLine(ink.light.copy(alpha = 0.12f), Offset(cx, cy - r), Offset(cx, cy + r), 1f)
        st.traces.forEachIndexed { k, tr ->
            val a = (1f - k / 10f).let { it * it }
            val list = ArrayList<Offset>(256)
            for (i in 0 until 256) list.add(Offset(tr[i * 2], tr[i * 2 + 1]))
            drawPoints(list, if (p.k3 > 0.5f) PointMode.Points else PointMode.Polygon, lerp(ink.vivid, Color.White, if (k == 0) 0.6f else 0f).copy(alpha = a), strokeWidth = if (k == 0) 3f else 2f, cap = StrokeCap.Round)
        }
    }

    fun DrawScope.beatgrid(p: Preset, f: Pulse.Frame, ink: Ink, st: MoreState) {
        val now = System.nanoTime()
        val dt = if (st.lastNs == 0L) 0.016f else ((now - st.lastNs) / 1e9f).coerceIn(0f, 0.1f)
        st.lastNs = now
        if (f.kicks != st.lastKicks) { if (st.lastKicks >= 0) { st.rings[st.ringHead] = 0f; st.ringHead = (st.ringHead + 1) % st.rings.size }; st.lastKicks = f.kicks }
        if (f.snares != st.lastSnares) {
            if (st.lastSnares >= 0) repeat(14) {
                val a = Math.random().toFloat() * TAU; val sp = 200f + Math.random().toFloat() * 500f
                st.sparks.add(floatArrayOf(size.width / 2, size.height / 2, cos(a) * sp, sin(a) * sp, 1f))
            }
            st.lastSnares = f.snares
        }
        val cx = size.width / 2; val cy = size.height / 2
        val maxR = size.height * 0.6f
        // the beat grid itself: a ring per beat, the current one filling with the phase
        val beatsShown = 4
        for (b in 0 until beatsShown) {
            val rr = maxR * (b + 1) / (beatsShown + 1)
            drawCircle(ink.light.copy(alpha = 0.10f), rr, Offset(cx, cy), style = Stroke(2f))
        }
        drawArc(ink.vivid, -90f, f.phase * 360f, false, Offset(cx - maxR * 0.2f, cy - maxR * 0.2f), Size(maxR * 0.4f, maxR * 0.4f), style = Stroke(8f, cap = StrokeCap.Round))
        for (i in st.rings.indices) {
            val r = st.rings[i]
            if (r < 0f) continue
            st.rings[i] = r + dt * (0.55f + p.k1 * 0.4f)
            if (st.rings[i] > 1f) { st.rings[i] = -1f; continue }
            drawCircle(lerp(ink.vivid, ink.light, r).copy(alpha = 1f - r), maxR * r * 1.6f, Offset(cx, cy), style = Stroke(10f * (1f - r) + 2f))
        }
        val it = st.sparks.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s[0] += s[2] * dt; s[1] += s[3] * dt; s[4] -= dt * 1.4f
            if (s[4] <= 0f) { it.remove(); continue }
            drawCircle(Color.White.copy(alpha = s[4]), 3f + s[4] * 4f, Offset(s[0], s[1]))
        }
        drawCircle(ink.vivid, 18f + f.kick * 30f, Offset(cx, cy))
    }

    fun DrawScope.orrery(p: Preset, f: Pulse.Frame, ink: Ink, st: MoreState) {
        val now = System.nanoTime()
        val dt = if (st.lastNs == 0L) 0.016f else ((now - st.lastNs) / 1e9f).coerceIn(0f, 0.1f)
        st.lastNs = now
        val cx = size.width / 2; val cy = size.height / 2
        val base = min(size.width, size.height) * 0.08f
        drawCircle(ink.vivid, base * (0.8f + f.six[0] * 0.8f), Offset(cx, cy))
        for (b in 0 until 6) {
            // each band is a planet: the higher the band the further and faster, its loudness its size
            val orbit = base * (1.6f + b * 0.95f)
            st.ang[b] += dt * (0.25f + b * 0.18f) * (0.6f + f.six[b] * 1.6f) * (if (p.k3 > 0.5f && b % 2 == 1) -1 else 1)
            val pos = Offset(cx + cos(st.ang[b]) * orbit, cy + sin(st.ang[b]) * orbit * (0.55f + p.k1 * 0.45f))
            val tr = st.bodyTrail[b]
            tr.addFirst(pos); while (tr.size > 40) tr.removeLast()
            drawOval(ink.light.copy(alpha = 0.08f), Offset(cx - orbit, cy - orbit * (0.55f + p.k1 * 0.45f)), Size(orbit * 2, orbit * 2 * (0.55f + p.k1 * 0.45f)), style = Stroke(1.5f))
            var prev: Offset? = null
            tr.forEachIndexed { i, q -> prev?.let { drawLine(lerp(ink.vivid, ink.light, b / 5f).copy(alpha = 1f - i / 40f), it, q, 3f * (1f - i / 40f) + 0.5f) }; prev = q }
            drawCircle(lerp(ink.vivid, Color.White, b / 6f), 6f + f.six[b] * 22f, pos)
        }
    }

    fun DrawScope.letters(p: Preset, f: Pulse.Frame, t: Float, ink: Ink, title: String, measurer: TextMeasurer, display: TextStyle) {
        // the title, each letter on its own band: low letters thump, high letters shiver
        val txt = title.uppercase().take(18).ifBlank { "OXZN" }
        val n = txt.length
        val fs = (size.width / (n * 0.68f)).coerceIn(26f, 220f)
        val style = display.copy(fontSize = (fs / density).sp, color = ink.light)
        val total = n * fs * 0.62f
        var x = (size.width - total) / 2
        val cy = size.height * 0.48f
        for ((i, ch) in txt.withIndex()) {
            val b = (i * (Pulse.BANDS - 1) / (n - 1).coerceAtLeast(1))
            val v = f.bands[b]
            // measured once per letter and size (the measurer caches it); the colour is given at draw time
            val lay = measurer.measure(ch.toString(), style)
            val dy = -v * fs * 0.9f * (if (p.k3 > 0.5f) sin(t * 3f + i) else 1f)
            rotate((v - 0.3f) * (if (i % 2 == 0) 18f else -18f), Offset(x + fs * 0.3f, cy)) {
                drawText(lay, color = if (v > 0.55f) ink.vivid else ink.light, topLeft = Offset(x, cy - lay.size.height / 2f + dy))
            }
            // a reflection, quieter
            drawText(lay, color = ink.vivid, alpha = 0.18f, topLeft = Offset(x, cy + lay.size.height * 0.55f - dy * 0.3f))
            x += fs * 0.62f
        }
    }

    private fun push(f: Pulse.Frame, st: MoreState) {
        val now = System.nanoTime()
        if (now - st.lastCol < 33_000_000L) return
        st.lastCol = now
        st.head = (st.head + 1) % st.cols.size
        f.bands.copyInto(st.cols[st.head])
        val w = st.waves[st.head]
        for (k in w.indices) w[k] = f.wave[k * f.wave.size / w.size]
    }
}
