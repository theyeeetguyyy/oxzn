package com.oxzn.app.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The picture Android puts behind its own media player card (quick settings, lock screen).
 * Android draws that card itself, so this is the one thing we control: a fresh frame,
 * rendered from the live audio, pushed about once a second. Eight looks, rotating on the music.
 */
object CardArt {
    const val W = 720
    const val H = 360
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val names = listOf("SLITSCAN", "HALFTONE", "SKYLINE", "TUNNEL", "SCOPE", "MOSAIC", "BURST", "TYPE")
    private val bold = Typeface.create("sans-serif-black", Typeface.BOLD)
    private val monoTf = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private var small: Bitmap? = null
    private var smallSrc: Bitmap? = null

    private fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
        )
    }

    /** map the cover's brightness onto two palette colours */
    private fun duo(dark: Int, light: Int, invert: Boolean = false): ColorMatrixColorFilter {
        val l = ColorMatrix().apply { setSaturation(0f) }
        val r0 = Color.red(dark) / 255f; val g0 = Color.green(dark) / 255f; val b0 = Color.blue(dark) / 255f
        val r1 = Color.red(light) / 255f; val g1 = Color.green(light) / 255f; val b1 = Color.blue(light) / 255f
        val s = if (invert) -1f else 1f
        val o = if (invert) 255f else 0f
        val m = ColorMatrix(floatArrayOf(
            (r1 - r0) * s, 0f, 0f, 0f, r0 * 255 + (r1 - r0) * o,
            (g1 - g0) * s, 0f, 0f, 0f, g0 * 255 + (g1 - g0) * o,
            (b1 - b0) * s, 0f, 0f, 0f, b0 * 255 + (b1 - b0) * o,
            0f, 0f, 0f, 1f, 0f,
        ))
        l.postConcat(m)
        return ColorMatrixColorFilter(l)
    }

    private fun tiny(cover: Bitmap): Bitmap {
        if (smallSrc !== cover) { smallSrc = cover; small = Bitmap.createScaledBitmap(cover, 48, 48, true) }
        return small!!
    }

    fun lookName(look: Int) = names[((look % names.size) + names.size) % names.size]

    @Synchronized
    fun render(out: Bitmap, f: Pulse.Frame, pal: List<Int>, t: Float, cover: Bitmap?, title: String, look: Int, calm: Boolean, badge: Boolean = true) {
        val c = Canvas(out)
        val w = out.width.toFloat(); val h = out.height.toFloat()
        val vivid = pal[0]; val deep = mix(Color.BLACK, pal[1], 0.55f); val light = pal[2]
        val k = if (calm) f.kick * 0.3f else f.kick
        val sn = if (calm) 0f else f.snare
        p.reset(); p.isAntiAlias = true
        c.drawColor(deep)
        when (((look % 8) + 8) % 8) {
            0 -> { // SLITSCAN: the cover, cut into strips that slide with their own band
                val src = cover
                val n = 30
                for (i in 0 until n) {
                    val band = f.bands[(i * Pulse.BANDS / n).coerceIn(0, Pulse.BANDS - 1)]
                    val dir = if (i % 2 == 0) 1 else -1
                    val off = dir * band * w * 0.35f + sin(t * 2f + i) * 8f
                    val y0 = i * h / n; val y1 = (i + 1) * h / n
                    p.colorFilter = duo(deep, if (i % 5 == 0 && sn > 0.4f) light else vivid, invert = sn > 0.5f && i % 3 == 0)
                    if (src != null) {
                        val sy0 = (i * src.height / n); val sy1 = ((i + 1) * src.height / n).coerceAtLeast(sy0 + 1)
                        c.drawBitmap(src, Rect(0, sy0, src.width, sy1), RectF(off - w * 0.1f, y0, w * 1.1f + off, y1), p)
                    } else {
                        p.colorFilter = null; p.color = if (i % 2 == 0) vivid else light
                        c.drawRect(w / 2 + off - band * w / 2, y0, w / 2 + off + band * w / 2, y1, p)
                    }
                }
                p.colorFilter = null
            }
            1 -> { // HALFTONE: dots from the cover, pushed out by a kick shockwave
                val step = 16f
                val cx = w * 0.62f; val cy = h / 2
                val ring = (t * 600f) % (w * 1.2f)
                val tb = cover?.let { tiny(it) }
                var y = step / 2
                while (y < h) {
                    var x = step / 2
                    while (x < w) {
                        val lum = if (tb != null) {
                            val px = tb.getPixel(((x / w) * 47).toInt().coerceIn(0, 47), ((y / h) * 47).toInt().coerceIn(0, 47))
                            (Color.red(px) * 0.3f + Color.green(px) * 0.59f + Color.blue(px) * 0.11f) / 255f
                        } else 0.5f + 0.5f * sin(x * 0.02f + t) * cos(y * 0.03f - t)
                        val d = kotlin.math.hypot(x - cx, y - cy)
                        val wave = max(0f, 1f - abs(d - ring) / 60f) * (0.4f + k)
                        val push = wave * 14f
                        val ang = kotlin.math.atan2(y - cy, x - cx)
                        val r = step * 0.5f * (lum * (0.55f + f.bass * 0.9f) + wave * 0.5f)
                        p.color = if (wave > 0.3f) light else vivid
                        c.drawCircle(x + cos(ang) * push, y + sin(ang) * push, r.coerceAtMost(step * 0.75f), p)
                        x += step
                    }
                    y += step
                }
            }
            2 -> { // SKYLINE: bands as towers, textured with slices of the cover
                val n = Pulse.BANDS
                val bw = w / n
                for (i in 0 until n) {
                    val v = f.bands[i]
                    val th = v * h * 0.9f
                    val x0 = i * bw
                    if (cover != null) {
                        p.colorFilter = duo(deep, vivid)
                        val sx = (i * cover.width / n)
                        c.drawBitmap(cover, Rect(sx, 0, (sx + cover.width / n).coerceAtLeast(sx + 1), cover.height), RectF(x0, h - th, x0 + bw - 2, h), p)
                        p.colorFilter = null
                    } else { p.color = mix(vivid, light, i / n.toFloat()); c.drawRect(x0, h - th, x0 + bw - 2, h, p) }
                    // mirrored ghost from the top
                    p.color = light; p.alpha = 70
                    c.drawRect(x0, 0f, x0 + bw - 2, th * 0.4f, p); p.alpha = 255
                    // peak caps
                    p.color = light
                    val py = h - f.peaks[i] * h * 0.9f
                    c.drawRect(x0, py - 5, x0 + bw - 2, py, p)
                }
                // hats spray sparks across the top
                val rnd = Random((t * 20).toInt())
                p.color = light
                repeat((f.hat * 60).toInt()) { c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.5f, 1.5f + rnd.nextFloat() * 2.5f, p) }
            }
            3 -> { // TUNNEL: rectangles rushing toward you, a spinning cover at the vanishing point
                val cx = w / 2; val cy = h / 2
                p.style = Paint.Style.STROKE
                for (i in 0 until 16) {
                    val z = ((i / 16f) + t * (0.25f + f.energy * 0.6f)) % 1f
                    val s = z * z * 1.6f
                    val b = f.bands[(i * 3) % Pulse.BANDS]
                    p.strokeWidth = 2f + b * 14f
                    p.color = if (i % 2 == 0) vivid else light
                    p.alpha = (255 * z).toInt().coerceIn(0, 255)
                    c.save(); c.rotate(sin(t * 0.5f) * 8f * z + k * 6f, cx, cy)
                    c.drawRect(cx - w * s / 2, cy - h * s / 2, cx + w * s / 2, cy + h * s / 2, p)
                    c.restore()
                }
                p.style = Paint.Style.FILL; p.alpha = 255
                if (cover != null) {
                    val sz = 70f + k * 40f
                    c.save(); c.rotate(t * 40f, cx, cy)
                    c.drawBitmap(cover, null, RectF(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2), null)
                    c.restore()
                }
            }
            4 -> { // SCOPE: left vs right as a neon figure, over a pixelated cover
                if (cover != null) {
                    p.colorFilter = duo(Color.BLACK, deep); p.isFilterBitmap = false
                    c.drawBitmap(tiny(cover), null, RectF(0f, -h / 2, w, h * 1.5f), p)
                    p.colorFilter = null; p.isFilterBitmap = true
                }
                p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
                for (pass in 2 downTo 0) {
                    val path = Path()
                    for (i in 0 until 256) {
                        val x = w / 2 + f.left[i] * w * 0.9f * (1f + pass * 0.08f)
                        val y = h / 2 + f.right[i] * h * 1.4f * (1f + pass * 0.08f)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    p.strokeWidth = if (pass == 0) 3f else 10f + pass * 8f
                    p.color = if (pass == 0) Color.WHITE else vivid
                    p.alpha = if (pass == 0) 255 else 60
                    c.drawPath(path, p)
                }
                p.alpha = 255; p.style = Paint.Style.FILL
            }
            5 -> { // MOSAIC: the cover in blocks; quiet = huge blocks, loud = fine; snare scrambles rows
                if (cover != null) {
                    val tb = tiny(cover)
                    val bs = (8 + (1f - f.level.coerceIn(0f, 1f)) * 40).toInt()
                    val cols = (w / bs).toInt() + 1; val rows = (h / bs).toInt() + 1
                    val rnd = Random((t * 4).toInt())
                    for (r in 0 until rows) {
                        val shift = if (sn > 0.4f && rnd.nextFloat() < 0.35f) rnd.nextInt(-4, 5) else 0
                        for (q in 0 until cols) {
                            val px = tb.getPixel(((q + shift).mod(cols) * 47 / cols).coerceIn(0, 47), (r * 47 / rows).coerceIn(0, 47))
                            val lum = (Color.red(px) * 0.3f + Color.green(px) * 0.59f + Color.blue(px) * 0.11f) / 255f
                            p.color = if (lum > 0.66f) light else if (lum > 0.33f) vivid else deep
                            c.drawRect(q * bs.toFloat(), r * bs.toFloat(), (q + 1) * bs - 1f, (r + 1) * bs - 1f, p)
                        }
                    }
                } else { p.color = vivid; c.drawRect(0f, 0f, w * f.level, h, p) }
                if (f.bpm > 0) {
                    p.typeface = bold; p.textSize = h * 0.62f; p.color = Color.BLACK
                    p.style = Paint.Style.STROKE; p.strokeWidth = 6f
                    c.drawText("${f.bpm.toInt()}", w * 0.48f, h * 0.82f, p)
                    p.style = Paint.Style.FILL; p.typeface = null
                }
            }
            6 -> { // BURST: a spoke per band out of the cover's eye
                val cx = w * 0.7f; val cy = h / 2
                val n = Pulse.BANDS
                p.strokeCap = Paint.Cap.ROUND
                for (i in 0 until n * 2) {
                    val b = f.bands[i % n]
                    val a = i / (n * 2f) * 2 * PI.toFloat() + t * 0.3f
                    val r0 = 50f + k * 30f; val r1 = r0 + b * w * 0.55f
                    p.strokeWidth = 4f + b * 6f
                    p.color = mix(vivid, light, b)
                    c.drawLine(cx + cos(a) * r0, cy + sin(a) * r0, cx + cos(a) * r1, cy + sin(a) * r1, p)
                }
                if (cover != null) {
                    val r = 46f + k * 26f
                    val path = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
                    c.save(); c.clipPath(path)
                    c.drawBitmap(cover, null, RectF(cx - r, cy - r, cx + r, cy + r), null)
                    c.restore()
                }
            }
            else -> { // TYPE: the title as stacked graffiti, each line stretched by its own band
                // moving hazard stripes behind
                p.color = vivid; p.alpha = 60
                val sw = 40f
                var s = -h + (t * 120f) % (sw * 2)
                while (s < w) { val path = Path().apply { moveTo(s, h); lineTo(s + sw, h); lineTo(s + sw + h, 0f); lineTo(s + h, 0f); close() }; c.drawPath(path, p); s += sw * 2 }
                p.alpha = 255
                val words = title.uppercase().split(' ').filter { it.isNotBlank() }.take(4).ifEmpty { listOf("OXZN") }
                p.typeface = bold
                val lh = h / words.size
                words.forEachIndexed { i, word ->
                    val band = f.six[(i * 2) % 6]
                    p.textSize = lh * 0.95f
                    val tw = p.measureText(word).coerceAtLeast(1f)
                    val sx = (w * 0.92f / tw) * (0.75f + band * 0.35f)
                    c.save()
                    c.translate(w * 0.04f + sin(t * 3f + i) * 6f * band, (i + 0.86f) * lh)
                    c.scale(sx, 1f)
                    p.style = Paint.Style.FILL; p.color = Color.BLACK
                    c.drawText(word, 5f, 5f, p)
                    p.color = if (i % 2 == 0) vivid else light
                    c.drawText(word, 0f, 0f, p)
                    p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f / sx; p.color = Color.BLACK
                    c.drawText(word, 0f, 0f, p)
                    c.restore()
                }
                p.style = Paint.Style.FILL; p.typeface = null
            }
        }

        // snare: tear a band of rows into the negative
        if (sn > 0.45f) {
            val rnd = Random((t * 10).toInt())
            val y = rnd.nextFloat() * h
            p.color = light; p.alpha = (150 * sn).toInt()
            c.drawRect(0f, y, w, y + 10f + rnd.nextFloat() * 30f, p); p.alpha = 255
        }
        // spray grain
        val rnd = Random((t * 25).toInt())
        p.color = light
        repeat(220) { p.alpha = rnd.nextInt(15, 70); c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, rnd.nextFloat() * 1.7f, p) }
        p.alpha = 255
        // a small live readout in the top-right, where Android leaves the art visible
        if (!badge) return
        p.typeface = monoTf; p.textSize = 15f; p.color = Color.BLACK
        val tag = "● ${if (f.bpm > 0) "${f.bpm.toInt()} BPM" else "LIVE"} · ${lookName(look)}"
        val tw = p.measureText(tag)
        p.color = vivid
        c.drawRect(w - tw - 28f, 14f, w - 10f, 38f, p)
        p.color = Color.BLACK
        c.drawText(tag, w - tw - 19f, 32f, p)
        p.typeface = null
        // kick: hard frame
        if (k > 0.25f) { p.style = Paint.Style.STROKE; p.strokeWidth = 14f * k; p.color = vivid; c.drawRect(0f, 0f, w, h, p); p.style = Paint.Style.FILL }
    }

    /** one designed frame per song (no audio needed): used where a still reads better than a slideshow */
    fun still(out: Bitmap, pal: List<Int>, cover: Bitmap?, title: String, seed: Int) {
        val f = Pulse.Frame()
        val rnd = Random(seed)
        for (i in 0 until Pulse.BANDS) {
            val v = (0.55f - i / 120f + 0.25f * sin(i * 0.45f + seed % 7)).coerceIn(0.05f, 0.95f)
            f.bands[i] = v; f.peaks[i] = (v + 0.08f).coerceAtMost(1f)
        }
        for (i in 0 until 256) { val w = 0.25f * sin(i * 0.11f + seed) * sin(i * 0.027f); f.wave[i] = w; f.left[i] = w; f.right[i] = 0.25f * cos(i * 0.09f + seed) }
        for (i in 0 until 6) f.six[i] = 0.3f + rnd.nextFloat() * 0.5f
        f.bass = 0.5f; f.mid = 0.4f; f.high = 0.35f; f.level = 0.5f; f.energy = 0.3f
        val looks = intArrayOf(0, 1, 2, 6, 7)
        render(out, f, pal, (seed and 0xff) / 10f, cover, title, looks[((seed % looks.size) + looks.size) % looks.size], calm = true, badge = false)
    }

    /** a text spectrum for the subtitle line, e.g. ▁▃▆█▆▃ */
    fun textMeter(f: Pulse.Frame): String {
        val blocks = "▁▂▃▄▅▆▇█"
        val sb = StringBuilder()
        for (i in 0 until 6) sb.append(blocks[(f.six[i].coerceIn(0f, 0.999f) * blocks.length).toInt()])
        return sb.toString()
    }
}
