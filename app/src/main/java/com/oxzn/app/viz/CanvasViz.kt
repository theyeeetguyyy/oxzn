package com.oxzn.app.viz

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.oxzn.app.play.Pulse
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Per-visualiser memory: spectrum history, trails, falling drops. */
class VizState {
    val history = Array(28) { FloatArray(Pulse.BANDS) }
    var histHead = 0
    var lastHist = 0L
    val trail = ArrayDeque<Offset>()
    val drops = ArrayList<FloatArray>() // x, y, vy, size
    val glyphs = HashMap<String, TextLayoutResult>()
    var lastBeats = 0
    val more = MoreState()
}

class Ink(val vivid: Color, val deep: Color, val light: Color)

object CanvasViz {
    private const val TAU = (2 * PI).toFloat()

    fun draw(
        s: DrawScope, p: Preset, f: Pulse.Frame, t: Float, ink: Ink, st: VizState,
        calm: Boolean, title: String, measurer: TextMeasurer, display: TextStyle, cover: ImageBitmap?,
    ) = with(s) {
        drawRect(ink.deep)
        val kick = if (calm) f.beat * 0.3f else f.beat * 0.7f
        val c = if (calm) 0.3f else 1f
        // kick punches the whole picture in, sub-bass sways it
        scale(1f + f.kick * 0.025f * c, center) {
        rotate(sin(t * 0.4f) * f.six[0] * 1.2f * c, center) {
        when (p.base) {
            Base.RBARS -> rbars(p, f, t, ink, kick)
            Base.LISSA -> lissa(p, f, t, ink)
            Base.RIDGE -> ridge(p, f, ink, st)
            Base.HARMONO -> harmono(p, f, t, ink)
            Base.SUPERF -> superf(p, f, t, ink, kick)
            Base.ATTRACT -> attract(p, f, t, ink)
            Base.PHYLLO -> phyllo(p, f, t, ink)
            Base.EPI -> epi(p, f, t, ink, st)
            Base.WILD -> wild(p, f, t, ink, st, title, measurer, display, cover, kick)
            Base.DRIPS -> drips(p, f, t, ink, st)
            Base.POLYTUN -> polytun(p, f, t, ink, kick)
            Base.SPECTRO -> with(MoreViz) { spectro(p, f, ink, st.more) }
            Base.SLIT -> with(MoreViz) { slit(p, f, ink, st.more) }
            Base.VSCOPE -> with(MoreViz) { vscope(p, f, ink, st.more) }
            Base.BEATGRID -> with(MoreViz) { beatgrid(p, f, ink, st.more) }
            Base.ORRERY -> with(MoreViz) { orrery(p, f, ink, st.more) }
            Base.LETTERS -> with(MoreViz) { letters(p, f, t, ink, title, measurer, display) }
            else -> rbars(p, f, t, ink, kick) // fallback for GPU presets on older phones
        }
        }
        }
        // hats: sparkles
        val n = ((f.hat * 18f + f.six[5] * 4f) * c).toInt()
        if (n > 0) {
            val rnd = Random((t * 8).toInt())
            repeat(n) {
                val o = Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height)
                val r = 1.5f + rnd.nextFloat() * 3f
                drawLine(ink.light, o - Offset(r * 2, 0f), o + Offset(r * 2, 0f), 1.5f)
                drawLine(ink.light, o - Offset(0f, r * 2), o + Offset(0f, r * 2), 1.5f)
            }
        }
    }

    private fun DrawScope.rbars(p: Preset, f: Pulse.Frame, t: Float, ink: Ink, kick: Float) {
        val c = center
        val m = size.minDimension
        val r0 = m * (0.14f + 0.05f * f.bass + 0.03f * kick)
        val sym = p.sym.toInt().coerceAtLeast(2)
        val wedge = TAU / sym
        val n = Pulse.BANDS
        val sun = p.k3 > 0.7f
        // one native call per band instead of one per spoke: up to ~1000 separate shapes a frame became 48 batches
        rotate(t * 8f * (p.k1 - 0.5f), c) {
            drawIntoCanvas { cv ->
                val nc = cv.nativeCanvas
                val b = rbBuf.get()!!
                val per = sym * 2
                if (b.lines.size < per * 4) b.lines = FloatArray(per * 4)
                if (b.dots.size < per * n * 2) b.dots = FloatArray(per * n * 2)
                val pt = b.paint
                var dk = 0
                for (i in 0 until n) {
                    val v = f.bands[i]
                    val len = m * 0.34f * v
                    pt.color = lerp(ink.vivid, ink.light, i / n.toFloat()).toArgb()
                    if (sun) b.path.reset()
                    var k = 0
                    val pk = r0 + m * 0.34f * f.peaks[i] + 6f
                    for (sIdx in 0 until sym) {
                        val base = sIdx * wedge
                        for (side in 0..1) {
                            val dir = if (side == 0) -1 else 1
                            val a = base + wedge / 2 + dir * (i + 0.5f) / n * (wedge / 2)
                            val dx = cos(a); val dy = sin(a)
                            if (sun) {
                                val a2 = a + dir * wedge / n / 2
                                b.path.moveTo(c.x + dx * r0, c.y + dy * r0)
                                b.path.lineTo(c.x + cos(a2) * (r0 + len), c.y + sin(a2) * (r0 + len))
                                b.path.lineTo(c.x + cos(a2) * r0, c.y + sin(a2) * r0)
                                b.path.close()
                            } else {
                                b.lines[k++] = c.x + dx * r0; b.lines[k++] = c.y + dy * r0
                                b.lines[k++] = c.x + dx * (r0 + len); b.lines[k++] = c.y + dy * (r0 + len)
                                b.dots[dk++] = c.x + dx * pk; b.dots[dk++] = c.y + dy * pk
                            }
                        }
                    }
                    if (sun) {
                        pt.style = android.graphics.Paint.Style.FILL
                        nc.drawPath(b.path, pt)
                    } else {
                        pt.style = android.graphics.Paint.Style.STROKE
                        pt.strokeCap = android.graphics.Paint.Cap.ROUND
                        pt.strokeWidth = (TAU * r0 / (sym * n * 2)) * 1.3f
                        nc.drawLines(b.lines, 0, k, pt)
                    }
                }
                if (!sun && dk > 0) {
                    pt.color = ink.light.toArgb()
                    pt.style = android.graphics.Paint.Style.STROKE
                    pt.strokeCap = android.graphics.Paint.Cap.ROUND
                    pt.strokeWidth = 4.4f
                    nc.drawPoints(b.dots, 0, dk, pt)
                }
            }
        }
        drawCircle(ink.vivid, r0 * 0.92f, c, style = Stroke(width = 3f + kick * 10f))
        drawCircle(ink.light.copy(alpha = 0.25f + 0.4f * f.level), r0 * 0.55f * (1f + kick * 0.3f), c)
    }

    private fun DrawScope.lissa(p: Preset, f: Pulse.Frame, t: Float, ink: Ink) {
        val c = center
        val m = size.minDimension * 0.42f
        val mode = (p.k3 * 2.99f).toInt()
        val path = Path()
        if (mode == 2) {
            // oscilloscope: the waveform, mirrored top and bottom
            for (i in 0 until 256) {
                val x = i / 255f * size.width
                val y = c.y + f.wave[i] * size.height * 0.4f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        } else {
            val rot = if (mode == 0) PI.toFloat() / 4 else t * 0.2f
            val cr = cos(rot); val sr = sin(rot)
            for (i in 0 until 256) {
                val x = f.left[i] * 2.2f; val y = f.right[i] * 2.2f
                val px = c.x + (x * cr - y * sr) * m
                val py = c.y + (x * sr + y * cr) * m
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }
        // phosphor glow: wide faint strokes under a thin bright one
        drawPath(path, ink.vivid.copy(alpha = 0.08f), style = Stroke(width = 26f, cap = StrokeCap.Round))
        drawPath(path, ink.vivid.copy(alpha = 0.22f), style = Stroke(width = 10f, cap = StrokeCap.Round))
        drawPath(path, ink.light, style = Stroke(width = 2.4f, cap = StrokeCap.Round))
        // graticule
        val g = ink.light.copy(alpha = 0.08f)
        for (k in -4..4) {
            drawLine(g, Offset(c.x + k * m / 4, 0f), Offset(c.x + k * m / 4, size.height), 1f)
            drawLine(g, Offset(0f, c.y + k * m / 4), Offset(size.width, c.y + k * m / 4), 1f)
        }
    }

    private fun DrawScope.ridge(p: Preset, f: Pulse.Frame, ink: Ink, st: VizState) {
        val now = System.nanoTime()
        if (now - st.lastHist > 55_000_000L) {
            st.lastHist = now
            st.histHead = (st.histHead + 1) % st.history.size
            val src = if (p.k3 > 0.5f) FloatArray(Pulse.BANDS) { abs(f.wave[it * 5 % 256]) * 2f } else f.bands
            src.copyInto(st.history[st.histHead])
        }
        val rows = st.history.size
        val top = size.height * 0.18f
        val gap = size.height * 0.64f / rows
        val margin = size.width * 0.12f
        for (r in 0 until rows) {
            val h = st.history[(st.histHead - r + rows * 4) % rows]
            val y0 = top + (rows - r) * gap
            val path = Path()
            path.moveTo(margin, y0)
            for (i in 0 until Pulse.BANDS) {
                val x = margin + (size.width - 2 * margin) * i / (Pulse.BANDS - 1f)
                val env = sin(PI * i / (Pulse.BANDS - 1)).toFloat().pow(1.5f)
                path.lineTo(x, y0 - h[i] * gap * 7f * env)
            }
            path.lineTo(size.width - margin, y0)
            drawPath(path, ink.deep, style = Fill)
            drawPath(path, lerp(ink.light, ink.vivid, r / rows.toFloat()), style = Stroke(width = 2f))
        }
    }

    private fun DrawScope.harmono(p: Preset, f: Pulse.Frame, t: Float, ink: Ink) {
        val c = center
        val m = size.minDimension * 0.4f * (0.85f + f.level * 0.3f)
        val path = Path()
        val mode = (p.k3 * 2.99f).toInt()
        val n = 1600
        if (mode == 1) {
            // spirograph (hypotrochoid)
            val R = 1f; val rr = 0.2f + p.k1 * 0.6f; val d = 0.3f + p.k2 * 0.7f + f.mid * 0.3f
            for (i in 0..n) {
                val a = i / n.toFloat() * TAU * 20f + t * 0.3f
                val x = (R - rr) * cos(a) + d * cos((R - rr) / rr * a)
                val y = (R - rr) * sin(a) - d * sin((R - rr) / rr * a)
                val px = c.x + x * m * 0.75f; val py = c.y + y * m * 0.75f
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        } else {
            val f1 = 2f + (p.k1 * 4).toInt(); val f2 = 3f + (p.k2 * 3).toInt()
            val damp = if (mode == 2) 0.06f else 0.02f
            for (i in 0..n) {
                val s = i / n.toFloat() * 60f
                val e = exp(-damp * s)
                val x = (sin(f1 * s * 0.5f + t * 0.4f) + sin(f2 * s * 0.5f + 1.3f + f.bass * 0.6f) * 0.5f) * e
                val y = (sin(f2 * s * 0.5f + t * 0.31f) + sin(f1 * s * 0.5f + 0.7f + f.mid * 0.6f) * 0.5f) * e
                val px = c.x + x * m * 0.66f; val py = c.y + y * m * 0.66f
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }
        drawPath(path, ink.vivid.copy(alpha = 0.18f), style = Stroke(width = 7f))
        drawPath(path, lerp(ink.light, ink.vivid, f.high), style = Stroke(width = 1.3f))
    }

    private fun DrawScope.superf(p: Preset, f: Pulse.Frame, t: Float, ink: Ink, kick: Float) {
        val c = center
        val mode = (p.k3 * 2.99f).toInt()
        val layers = 9
        for (L in layers downTo 1) {
            val scale = size.minDimension * 0.05f * L * (1f + f.bass * 0.25f + kick * 0.1f)
            val path = Path()
            val mm = if (mode == 1) p.sym else p.sym + (f.mid * 4f).toInt()
            val n1 = if (mode == 2) 0.3f + f.high else 1f + p.k1 * 6f
            val n2 = 1f + p.k2 * 4f + f.bands[L * 3 % Pulse.BANDS] * 3f
            val n3 = n2
            for (i in 0..360) {
                val phi = i / 360f * TAU
                val r = if (mode == 1) abs(cos(p.sym / 2f * phi + t * 0.2f)) + 0.15f else {
                    val a = abs(cos(mm * phi / 4f)).pow(n2) + abs(sin(mm * phi / 4f)).pow(n3)
                    a.pow(-1f / n1).coerceAtMost(3f)
                }
                val x = c.x + r * scale * cos(phi + t * 0.1f * L)
                val y = c.y + r * scale * sin(phi + t * 0.1f * L)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            val col = if (L % 2 == 0) ink.vivid else ink.light
            drawPath(path, col.copy(alpha = 0.85f), style = Stroke(width = 2f + (layers - L) * 0.3f))
        }
    }

    private fun DrawScope.attract(p: Preset, f: Pulse.Frame, t: Float, ink: Ink) {
        val c = center
        val m = size.minDimension * 0.22f
        val dj = p.k3 > 0.4f
        val a = 1.6f + 0.4f * sin(t * 0.07f) + f.bass * 0.06f
        val b = -0.6f + 0.3f * cos(t * 0.05f) + f.mid * 0.04f
        val cc = -1.2f + 0.2f * sin(t * 0.03f + p.k1 * 6)
        val d = 1.6f + 0.2f * cos(t * 0.04f + p.k2 * 6) + f.high * 0.06f
        var x = 0.1f; var y = 0.1f
        val pts = ArrayList<Offset>(3600)
        val pts2 = ArrayList<Offset>(1200)
        for (i in 0 until 4800) {
            val nx: Float; val ny: Float
            if (dj) { nx = sin(a * y) - cos(b * x); ny = sin(cc * x) - cos(d * y) }
            else { nx = sin(a * y) + cc * cos(a * x); ny = sin(b * x) + d * cos(b * y) }
            x = nx; y = ny
            if (i > 20) {
                val o = Offset(c.x + x * m, c.y + y * m)
                if (i % 4 == 0) pts2 += o else pts += o
            }
        }
        drawPoints(pts, PointMode.Points, ink.vivid.copy(alpha = 0.55f), strokeWidth = 2f)
        drawPoints(pts2, PointMode.Points, ink.light.copy(alpha = 0.8f), strokeWidth = 2.4f)
    }

    private fun DrawScope.phyllo(p: Preset, f: Pulse.Frame, t: Float, ink: Ink) {
        val c = center
        val n = 720
        val golden = (137.50776 * PI / 180).toFloat()
        val spread = size.minDimension * 0.016f * (1f + f.bass * 0.2f)
        if (p.k3 > 0.5f) {
            // golden spirals
            for (arm in 0 until 8) {
                val path = Path()
                for (i in 0..200) {
                    val th = i * 0.05f + arm * TAU / 8 + t * 0.2f
                    val r = 4f * exp(0.1759f * th) * (1f + f.bands[(i / 5) % Pulse.BANDS] * 0.4f)
                    val pt = Offset(c.x + cos(th) * r, c.y + sin(th) * r)
                    if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                }
                drawPath(path, if (arm % 2 == 0) ink.vivid else ink.light, style = Stroke(width = 2.5f))
            }
            return
        }
        for (i in 0 until n) {
            val a = i * golden + t * 0.05f
            val r = spread * sqrt(i.toFloat())
            val v = f.bands[i % Pulse.BANDS]
            val sz = 2f + v * 7f
            drawCircle(lerp(ink.vivid, ink.light, (i % 37) / 37f), sz, Offset(c.x + cos(a) * r, c.y + sin(a) * r))
        }
    }

    private fun DrawScope.epi(p: Preset, f: Pulse.Frame, t: Float, ink: Ink, st: VizState) {
        var x = center.x; var y = center.y * 0.9f
        val m = size.minDimension * 0.14f
        val terms = 14
        for (k in 1..terms) {
            val amp = m * (0.2f + f.bands[(k * 3) % Pulse.BANDS] * 1.2f) / k.toFloat().pow(0.6f)
            val freq = if (p.k3 > 0.5f) (2 * k - 1).toFloat() else k.toFloat()
            val a = t * freq * (0.5f + p.k1) + k
            drawCircle(ink.light.copy(alpha = 0.18f), amp, Offset(x, y), style = Stroke(width = 1f))
            val nx = x + cos(a) * amp; val ny = y + sin(a) * amp
            drawLine(ink.light.copy(alpha = 0.6f), Offset(x, y), Offset(nx, ny), 1.5f)
            x = nx; y = ny
        }
        st.trail.addLast(Offset(x, y))
        while (st.trail.size > 420) st.trail.removeFirst()
        val path = Path()
        st.trail.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, ink.vivid, style = Stroke(width = 3f, cap = StrokeCap.Round))
        drawCircle(ink.vivid, 7f, Offset(x, y))
    }

    private fun DrawScope.wild(
        p: Preset, f: Pulse.Frame, t: Float, ink: Ink, st: VizState, title: String,
        measurer: TextMeasurer, display: TextStyle, cover: ImageBitmap?, kick: Float,
    ) {
        if (cover != null) {
            val side = size.maxDimension
            drawImage(cover, srcOffset = IntOffset.Zero, srcSize = IntSize(cover.width, cover.height),
                dstOffset = IntOffset(((size.width - side) / 2).toInt(), ((size.height - side) / 2).toInt()),
                dstSize = IntSize(side.toInt(), side.toInt()), alpha = 0.22f)
        }
        val word = title.uppercase().filter { it.isLetterOrDigit() || it == ' ' }.ifBlank { "OXZN" }.take(16)
        val letters = word.split(' ').filter { it.isNotBlank() }.take(3)
        val big = size.width / (letters.maxOf { it.length } + 1.5f)
        var row = 0
        val throwUp = p.k3 > 0.5f
        for (wordStr in letters) {
            var x = size.width * 0.06f
            val y0 = size.height * (0.28f + row * 0.22f)
            wordStr.forEachIndexed { i, ch ->
                val key = "$ch|${big.toInt()}"
                val lay = st.glyphs.getOrPut(key) { measurer.measure(ch.toString(), display.copy(fontSize = (big / density).sp)) }
                val v = f.bands[(i * 5 + row * 11) % Pulse.BANDS]
                val jump = -v * big * 0.35f
                val rot = sin(t * 1.3f + i * 1.7f + row) * (6f + v * 14f)
                val pos = Offset(x, y0 + jump)
                rotate(rot, pos + Offset(lay.size.width / 2f, lay.size.height / 2f)) {
                    // extrusion
                    for (d in 6 downTo 1) drawText(lay, color = ink.deep.copy(alpha = 0.9f), topLeft = pos + Offset(d * 2.2f, d * 2.2f))
                    drawText(lay, color = if (throwUp) ink.light else ink.vivid, topLeft = pos)
                    drawText(lay, color = Color.Black, topLeft = pos, drawStyle = Stroke(width = 5f))
                    if (throwUp) drawText(lay, color = ink.vivid, topLeft = pos, drawStyle = Stroke(width = 2f))
                }
                // drips under each letter
                val rnd = Random(ch.code * 31 + i)
                val dripLen = (rnd.nextFloat() * 0.6f + v) * big * 0.5f
                drawLine(ink.vivid, Offset(x + lay.size.width * rnd.nextFloat(), y0 + lay.size.height * 0.85f), Offset(x + lay.size.width * 0.5f, y0 + lay.size.height * 0.85f + dripLen), 5f, cap = StrokeCap.Round)
                x += lay.size.width * 0.82f
            }
            row++
        }
        // overspray halo on kicks
        if (kick > 0.15f) {
            val rnd = Random((t * 20).toInt())
            repeat(140) {
                drawCircle(ink.vivid.copy(alpha = 0.5f * kick), rnd.nextFloat() * 3f, Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height))
            }
        }
    }

    private fun DrawScope.drips(p: Preset, f: Pulse.Frame, t: Float, ink: Ink, st: VizState) {
        val n = Pulse.BANDS
        val bw = size.width / n
        val spray = p.k3 > 0.5f
        for (i in 0 until n) {
            val v = f.bands[i]
            val h = v * size.height * 0.55f
            val x = i * bw
            val col = lerp(ink.vivid, ink.light, i / n.toFloat())
            drawRect(col, Offset(x + bw * 0.1f, 0f), Size(bw * 0.8f, h))
            drawCircle(col, bw * 0.45f, Offset(x + bw / 2, h))
            if (v > 0.55f && Random.nextFloat() < 0.08f + v * 0.1f && st.drops.size < 160) st.drops += floatArrayOf(x + bw / 2, h, 1f, bw * 0.28f)
            if (spray && v > 0.3f) {
                repeat(6) {
                    val a = Random.nextFloat() * TAU; val r = Random.nextFloat() * bw * 2.2f
                    drawCircle(col.copy(alpha = 0.45f), 1.6f, Offset(x + bw / 2 + cos(a) * r, h + sin(a) * r))
                }
            }
        }
        val it = st.drops.iterator()
        while (it.hasNext()) {
            val d = it.next()
            d[2] += 0.6f; d[1] += d[2]
            drawCircle(ink.vivid, d[3], Offset(d[0], d[1]))
            drawLine(ink.vivid, Offset(d[0], d[1] - d[2] * 4), Offset(d[0], d[1]), d[3] * 0.8f)
            if (d[1] > size.height + 20) it.remove()
        }
    }

    private fun DrawScope.polytun(p: Preset, f: Pulse.Frame, t: Float, ink: Ink, kick: Float) {
        val c = center
        val bauhaus = p.k3 > 0.5f
        if (bauhaus) {
            val cells = 4
            val cw = size.width / cells; val ch = size.height / (cells + 3)
            for (gy in 0 until cells + 3) for (gx in 0 until cells) {
                val k = (gx + gy * cells) % Pulse.BANDS
                val v = f.bands[(k * 3) % Pulse.BANDS]
                val o = Offset(gx * cw + cw / 2, gy * ch + ch / 2)
                val col = when ((gx + gy) % 3) { 0 -> ink.vivid; 1 -> ink.light; else -> Color(0xFF1F3BFF) }
                val r = min(cw, ch) * (0.18f + v * 0.3f)
                when ((gx * 7 + gy * 3) % 3) {
                    0 -> drawCircle(col, r, o)
                    1 -> rotate(t * 20f * (if (gx % 2 == 0) 1 else -1), o) { drawRect(col, o - Offset(r, r), Size(r * 2, r * 2)) }
                    else -> {
                        val path = scratch().apply { moveTo(o.x, o.y - r); lineTo(o.x + r, o.y + r); lineTo(o.x - r, o.y + r); close() }
                        drawPath(path, col)
                    }
                }
            }
            return
        }
        val sides = p.sym.toInt().coerceIn(3, 12)
        for (L in 0 until 22) {
            val z = ((L + t * 0.8f + f.bT * 2f) % 22f)
            val r = 8f * exp(z * 0.17f)
            if (r > size.maxDimension) continue
            val path = Path()
            val rot = z * 0.15f + t * 0.2f * (p.k1 - 0.5f)
            for (i in 0..sides) {
                val a = i / sides.toFloat() * TAU + rot
                val pt = Offset(c.x + cos(a) * r, c.y + sin(a) * r)
                if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
            }
            val v = f.bands[(L * 2) % Pulse.BANDS]
            drawPath(path, lerp(ink.light, ink.vivid, v), style = Stroke(width = 1.5f + v * 6f + kick * 3f))
        }
    }

    private class RbarsBuf {
        var lines = FloatArray(64); var dots = FloatArray(64)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val path = android.graphics.Path()
    }
    private val rbBuf = ThreadLocal.withInitial { RbarsBuf() }

    // one reusable path per drawing thread for shapes drawn hundreds of times a frame (the recording keeps its own copy)
    private val scratchTl = ThreadLocal.withInitial { Path() }
    private fun scratch(): Path = scratchTl.get()!!.also { it.reset() }

    @Suppress("unused") private fun mx(a: Float, b: Float) = max(a, b)
    @Suppress("unused") private val bm = BlendMode.Plus
    @Suppress("unused") private fun tr(s: DrawScope) = s.translate(0f, 0f) {}
}
