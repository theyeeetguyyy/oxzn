package com.oxzn.app.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * CPU-drawn generative frames for places the GPU visualisers can't reach:
 * the live notification strip and the artwork Android shows for the session.
 */
object Art {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverCache = HashMap<String, Bitmap?>()

    /** the cover if it's already in memory, without touching the disk */
    fun cachedCover(path: String?): Bitmap? = path?.let { synchronized(coverCache) { coverCache[it] } }

    fun cover(path: String?): Bitmap? {
        if (path == null) return null
        synchronized(coverCache) {
            if (coverCache.containsKey(path)) return coverCache[path]
            // a handful of covers, each shrunk to at most ~720 px: big thumbnails held at full size used
            // a lot of memory, and the garbage collector working to free it costs battery
            if (coverCache.size > 12) coverCache.clear()
            val b = runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 720) s *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
            coverCache[path] = b
            return b
        }
    }

    private fun lerp(a: Int, b: Int, t: Float): Int {
        val tt = t.coerceIn(0f, 1f)
        return Color.argb(
            255,
            (Color.red(a) + (Color.red(b) - Color.red(a)) * tt).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * tt).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * tt).toInt(),
        )
    }

    /** Live strip for the notification. Rotates through four looks every few seconds. */
    fun strip(out: Bitmap, f: Pulse.Frame, pal: List<Int>, t: Float, cover: Bitmap?, calm: Boolean) {
        val c = Canvas(out)
        val w = out.width.toFloat(); val h = out.height.toFloat()
        val vivid = pal[0]; val deep = pal[1]; val light = pal[2]
        c.drawColor(lerp(Color.BLACK, deep, 0.6f))
        val style = ((t / 7f).toInt()) % 4
        val kick = if (calm) f.beat * 0.3f else f.beat
        when (style) {
            0 -> { // mirrored spectrum mandala bars from a centre line
                p.style = Paint.Style.FILL
                val n = Pulse.BANDS
                val bw = w / 2f / n
                for (i in 0 until n) {
                    val v = f.bands[i]
                    val bh = v * h * 0.48f
                    p.color = lerp(vivid, light, i / n.toFloat())
                    val xL = w / 2 - (i + 1) * bw; val xR = w / 2 + i * bw
                    c.drawRect(xL, h / 2 - bh, xL + bw * 0.8f, h / 2 + bh, p)
                    c.drawRect(xR + bw * 0.2f, h / 2 - bh, xR + bw, h / 2 + bh, p)
                }
                p.color = light; p.strokeWidth = 2f
                c.drawLine(0f, h / 2, w, h / 2, p)
            }
            1 -> { // ridgelines of the waveform
                p.style = Paint.Style.STROKE; p.strokeWidth = 2.2f
                for (r in 0 until 7) {
                    val path = Path()
                    val base = h * (0.18f + r * 0.11f)
                    for (i in 0 until 128) {
                        val x = i / 127f * w
                        val env = sin(PI * i / 127.0).toFloat()
                        val y = base - abs(f.wave[(i * 2 + r * 9) % 256]) * h * 0.9f * env * (0.5f + f.level)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    p.color = lerp(vivid, light, r / 7f)
                    c.drawPath(path, p)
                }
            }
            2 -> { // pulsing ring field
                p.style = Paint.Style.STROKE
                for (k in 0 until 14) {
                    val rr = ((k * 22f + t * 60f * (0.5f + f.bass)) % 320f)
                    p.strokeWidth = 3f + kick * 6f
                    p.color = if (k % 2 == 0) vivid else light
                    p.alpha = (255 * (1f - rr / 320f)).toInt().coerceIn(0, 255)
                    c.drawCircle(w * (0.3f + 0.4f * sin(t * 0.7f)), h / 2, rr, p)
                }
                p.alpha = 255
            }
            else -> { // cover sliced and shifted by the spectrum
                if (cover != null) {
                    val slices = 24
                    val sh = cover.height / slices
                    for (i in 0 until slices) {
                        val v = f.bands[(i * 2) % Pulse.BANDS]
                        val off = (v * 140 * (if (i % 2 == 0) 1 else -1)).toInt()
                        val src = Rect(0, i * sh, cover.width, (i + 1) * sh)
                        val dst = RectF(off.toFloat(), i * h / slices, w + off, (i + 1) * h / slices)
                        c.drawBitmap(cover, src, dst, null)
                    }
                    p.style = Paint.Style.FILL; p.color = deep; p.alpha = 90
                    c.drawRect(0f, 0f, w, h, p); p.alpha = 255
                } else {
                    p.style = Paint.Style.FILL
                    val rnd = Random((t * 8).toInt())
                    repeat(40) {
                        p.color = if (rnd.nextBoolean()) vivid else light
                        val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
                        c.drawRect(x, y, x + rnd.nextFloat() * 80 * (0.3f + f.level), y + 6f, p)
                    }
                }
            }
        }
        // spray grain + beat flash border
        val rnd = Random((t * 30).toInt())
        p.style = Paint.Style.FILL
        repeat(160) {
            p.color = light; p.alpha = rnd.nextInt(20, 90)
            c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, rnd.nextFloat() * 1.8f, p)
        }
        p.alpha = 255
        if (kick > 0.2f) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 8f * kick; p.color = vivid
            c.drawRect(0f, 0f, w, h, p)
        }
    }

    /** A 512px poster for the system media card: duotoned cover, halftone, a tag. */
    fun poster(track: Track, f: Pulse.Frame?, seed: Int): Bitmap {
        val size = 512
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val pal = track.pal
        val vivid = pal[0]; val deep = pal[1]; val light = pal[2]
        val rnd = Random(seed * 7919 + track.uri.hashCode())
        val cov = cover(track.cover)
        c.drawColor(deep)
        if (cov != null) {
            // duotone: luminance mapped between deep and vivid
            val cm = ColorMatrix().apply { setSaturation(0f) }
            val dp = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
            val dx = (rnd.nextFloat() - 0.5f) * 40
            c.drawBitmap(cov, null, RectF(dx, 0f, size + dx, size.toFloat()), dp)
            val tint = Paint().apply {
                shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), vivid, deep, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            }
            c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), tint)
            // misregistered slice
            val y0 = rnd.nextInt(40, 400)
            val src = Rect(0, y0, cov.width, y0 + 60)
            c.drawBitmap(cov, src, RectF(30f, y0.toFloat(), size + 30f, y0 + 60f), Paint().apply { alpha = 200 })
        }
        // halftone dots in a corner field
        p.style = Paint.Style.FILL; p.color = light
        val cx = rnd.nextInt(0, size); val cy = rnd.nextInt(0, size)
        for (gy in 0 until size step 16) for (gx in 0 until size step 16) {
            val d = kotlin.math.hypot((gx - cx).toFloat(), (gy - cy).toFloat())
            val r = (1f - d / 380f).coerceIn(0f, 1f) * 7f
            if (r > 0.4f) c.drawCircle(gx.toFloat(), gy.toFloat(), r, p)
        }
        // generative geometry: spectrum rosette
        p.style = Paint.Style.STROKE; p.strokeWidth = 5f; p.color = vivid
        val path = Path()
        val k = rnd.nextInt(3, 9)
        for (i in 0..360) {
            val a = i / 360.0 * 2 * PI
            val v = f?.bands?.get(i % Pulse.BANDS) ?: 0.4f
            val r = 120 + 60 * cos(k * a) + v * 50
            val x = (size / 2 + r * cos(a)).toFloat(); val y = (size / 2 + r * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, p)
        // tag
        p.style = Paint.Style.FILL
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        p.textSize = 120f
        c.save(); c.rotate(-8f, 256f, 430f)
        p.color = Color.BLACK; c.drawText("oxzn", 46f, 466f, p)
        p.color = vivid; c.drawText("oxzn", 40f, 460f, p)
        c.restore()
        // drips
        p.color = vivid
        repeat(6) {
            val x = 60f + rnd.nextFloat() * 280f
            c.drawRect(x, 470f, x + 6f, 470f + rnd.nextFloat() * 42f, p)
        }
        return out
    }

    fun jpeg(b: Bitmap, q: Int = 86): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, q, bos)
        return bos.toByteArray()
    }

    /** Deterministic sigil for tracks without art: a tagged glyph from the title's hash. */
    fun sigil(title: String, pal: List<Int>, size: Int = 256): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val rnd = Random(title.hashCode())
        c.drawColor(pal[1])
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        val s = size.toFloat()
        repeat(5) { i ->
            p.color = if (i % 2 == 0) pal[0] else pal[2]
            p.strokeWidth = s * (0.02f + rnd.nextFloat() * 0.05f)
            val path = Path()
            path.moveTo(rnd.nextFloat() * s, rnd.nextFloat() * s)
            repeat(3) { path.quadTo(rnd.nextFloat() * s, rnd.nextFloat() * s, rnd.nextFloat() * s, rnd.nextFloat() * s) }
            c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL; p.color = pal[0]
        c.drawCircle(s * rnd.nextFloat(), s * rnd.nextFloat(), s * 0.08f, p)
        return out
    }

    @Suppress("unused") private fun clampMin(a: Float, b: Float) = min(a, b)
}
