package com.oxzn.app.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * The deck's editions: each one a different printed object, not a reskin.
 * Every edition owns its typeface, its layout, its shapes, how its buttons and
 * its progress are drawn, and how it uses the song's colours. All of them carry
 * the same small oxzn mark, and a new one is dealt for each song.
 *
 * Buttons sit in one of two places so the tap zones in the notification line up:
 * the bottom third (prev | play | next) or the right-hand column (prev / play / next).
 */
object DeckArt {
    const val W = 1000
    const val H = 450
    const val SW = 1000
    const val SH = 180

    enum class Zone { BOTTOM, RIGHT }

    class Ed(val name: String, val zone: Zone)
    val editions = listOf(
        Ed("SWISS", Zone.RIGHT),
        Ed("TICKET", Zone.RIGHT),
        Ed("NEON", Zone.BOTTOM),
        Ed("FRAKTUR", Zone.BOTTOM),
        Ed("8-BIT", Zone.BOTTOM),
        Ed("RISO", Zone.RIGHT),
        Ed("TERMINAL", Zone.BOTTOM),
        Ed("MAGAZINE", Zone.RIGHT),
    )

    class Song(
        val title: String, val artist: String, val cover: Bitmap?, val pal: List<Int>,
        val pos: Long, val dur: Long, val playing: Boolean, val seed: Int,
    )

    const val LIME = 0xFFCCFF00.toInt()

    private val faces = HashMap<String, Typeface>()
    private fun face(ctx: Context, res: String, fallback: Typeface): Typeface = faces.getOrPut(res) {
        val id = ctx.resources.getIdentifier(res, "font", ctx.packageName)
        if (id == 0) fallback else runCatching { ResourcesCompat.getFont(ctx, id) }.getOrNull() ?: fallback
    }
    private val black = Typeface.create("sans-serif-black", Typeface.BOLD)
    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val serifI = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)

    // ---------------------------------------------------------------- helpers
    private fun p(color: Int, tf: Typeface? = null, size: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; if (tf != null) typeface = tf; if (size > 0) textSize = size
    }

    /** break a title into at most [max] lines that fit [w], shrinking from [big] down to [small] first */
    private fun lines(text: String, paint: Paint, w: Float, big: Float, small: Float, max: Int): List<String> {
        var size = big
        while (true) {
            paint.textSize = size
            val out = ArrayList<String>()
            var cur = ""
            var overflow = false
            for (word in text.split(' ').filter { it.isNotBlank() }) {
                val t = if (cur.isEmpty()) word else "$cur $word"
                if (paint.measureText(t) <= w) cur = t
                else {
                    if (cur.isNotEmpty()) out.add(cur)
                    cur = word
                    if (out.size >= max) { overflow = true; break }
                }
            }
            if (!overflow && cur.isNotEmpty()) out.add(cur)
            val tooWide = out.any { paint.measureText(it) > w }
            if ((!overflow && out.size <= max && !tooWide) || size <= small) {
                val r = out.take(max).toMutableList()
                if (r.isEmpty()) r.add(text)
                // last resort: cut the last line to fit
                val i = r.lastIndex
                while (paint.measureText(r[i]) > w && r[i].length > 2) r[i] = r[i].dropLast(2) + "…"
                if (overflow) { var l = r[i]; while (paint.measureText("$l…") > w && l.length > 2) l = l.dropLast(1); r[i] = "$l…" }
                return r
            }
            size *= 0.9f
        }
    }

    private fun fmt(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
    private fun frac(s: Song) = if (s.dur > 0) (s.pos.toFloat() / s.dur).coerceIn(0f, 1f) else 0f

    private fun cover(c: Canvas, s: Song, dst: RectF, alpha: Int = 255) {
        val b = s.cover
        val pt = Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = alpha }
        if (b != null) {
            val ar = dst.width() / dst.height()
            val bw = b.width.toFloat(); val bh = b.height.toFloat()
            val src = if (bw / bh > ar) { val w = bh * ar; Rect(((bw - w) / 2).toInt(), 0, ((bw + w) / 2).toInt(), bh.toInt()) }
                else { val h = bw / ar; Rect(0, ((bh - h) / 2).toInt(), bw.toInt(), ((bh + h) / 2).toInt()) }
            c.drawBitmap(b, src, dst, pt)
        } else {
            pt.shader = LinearGradient(dst.left, dst.top, dst.right, dst.bottom, s.pal[1], s.pal[0], Shader.TileMode.CLAMP)
            c.drawRect(dst, pt)
        }
    }

    // glyphs for the buttons, drawn as shapes centred on (x, y), size r
    private fun playGlyph(c: Canvas, x: Float, y: Float, r: Float, playing: Boolean, paint: Paint) {
        if (playing) {
            val w = r * 0.32f
            c.drawRect(x - r * 0.55f, y - r * 0.7f, x - r * 0.55f + w, y + r * 0.7f, paint)
            c.drawRect(x + r * 0.55f - w, y - r * 0.7f, x + r * 0.55f, y + r * 0.7f, paint)
        } else {
            c.drawPath(Path().apply { moveTo(x - r * 0.5f, y - r * 0.75f); lineTo(x + r * 0.75f, y); lineTo(x - r * 0.5f, y + r * 0.75f); close() }, paint)
        }
    }
    private fun skipGlyph(c: Canvas, x: Float, y: Float, r: Float, next: Boolean, paint: Paint) {
        val d = if (next) 1f else -1f
        c.drawPath(Path().apply { moveTo(x - d * r * 0.6f, y - r * 0.6f); lineTo(x + d * r * 0.35f, y); lineTo(x - d * r * 0.6f, y + r * 0.6f); close() }, paint)
        c.drawRect(min(x + d * r * 0.4f, x + d * r * 0.6f), y - r * 0.6f, maxOf(x + d * r * 0.4f, x + d * r * 0.6f), y + r * 0.6f, paint)
    }

    /** centres of the three buttons for an edition's zone */
    private fun slots(z: Zone): List<Pair<Float, Float>> = when (z) {
        Zone.BOTTOM -> listOf(W / 6f to H * 0.83f, W / 2f to H * 0.83f, W * 5 / 6f to H * 0.83f)
        Zone.RIGHT -> listOf(W * 0.85f to H / 6f, W * 0.85f to H / 2f, W * 0.85f to H * 5 / 6f)
    }

    /** the oxzn mark every edition carries: a lime tab with the name */
    private fun mark(c: Canvas, x: Float, y: Float, size: Float, onDark: Boolean, rot: Float = 0f) {
        c.save(); c.rotate(rot, x, y)
        val t = p(Color.BLACK, mono, size)
        val w = t.measureText("oxzn") + size * 0.6f
        c.drawRect(x, y - size * 0.95f, x + w, y + size * 0.3f, p(LIME))
        c.drawText("oxzn", x + size * 0.3f, y, t)
        if (!onDark) c.drawRect(x, y - size * 0.95f, x + w, y + size * 0.3f, p(Color.BLACK).apply { style = Paint.Style.STROKE; strokeWidth = 2f })
        c.restore()
    }

    // ---------------------------------------------------------------- the big card
    fun render(ctx: Context, out: Bitmap, ed: Int, s: Song) {
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        when (editions[ed % editions.size].name) {
            "SWISS" -> swiss(ctx, c, s)
            "TICKET" -> ticket(ctx, c, s)
            "NEON" -> neon(ctx, c, s)
            "FRAKTUR" -> fraktur(ctx, c, s)
            "8-BIT" -> pixel(ctx, c, s)
            "RISO" -> riso(ctx, c, s)
            "TERMINAL" -> terminal(ctx, c, s)
            else -> magazine(ctx, c, s)
        }
    }

    /** Swiss punk poster: one flat colour, big overlapping circles, a ragged-right title, a grid of square buttons */
    private fun swiss(ctx: Context, c: Canvas, s: Song) {
        val bg = s.pal[0]; val ink = if (lum(bg) > 0.55f) Color.BLACK else Color.WHITE
        c.drawColor(bg)
        val rnd = java.util.Random(s.seed.toLong())
        val circ = p(s.pal[1]).apply { alpha = 230 }
        c.drawCircle(W * (0.35f + rnd.nextFloat() * 0.2f), H * 0.25f, H * 0.62f, circ)
        c.drawCircle(W * (0.05f + rnd.nextFloat() * 0.1f), H * 0.95f, H * 0.38f, p(s.pal[2]).apply { alpha = 220 })
        val tf = face(ctx, "dk_anton", black)
        val t = p(ink, tf)
        val ls = lines(s.title.lowercase(), t, W * 0.64f, 150f, 70f, 2)
        var y = H * 0.12f + t.textSize * 0.85f
        for (l in ls) { c.drawText(l, 40f, y, t); y += t.textSize * 0.92f }
        val m = p(ink, mono, 26f)
        c.drawText(s.artist.uppercase().take(32), 44f, H - 70f, m)
        // progress: a rule with a square marker
        val f = frac(s)
        c.drawRect(44f, H - 40f, W * 0.66f, H - 36f, p(ink))
        c.drawRect(44f + (W * 0.66f - 44f) * f - 10f, H - 48f, 44f + (W * 0.66f - 44f) * f + 10f, H - 28f, p(ink))
        // square buttons on a column
        val sq = p(Color.BLACK); val gl = p(bg)
        slots(Zone.RIGHT).forEachIndexed { i, (x, yy) ->
            c.drawRect(x - 52f, yy - 52f, x + 52f, yy + 52f, sq)
            when (i) { 0 -> skipGlyph(c, x, yy, 26f, false, gl); 1 -> playGlyph(c, x, yy, 30f, s.playing, gl); else -> skipGlyph(c, x, yy, 26f, true, gl) }
        }
        mark(c, W * 0.7f, H - 34f, 26f, true, -90f)
    }

    /** a gig ticket: cream paper, perforated stub on the right with the buttons as ink stamps, a barcode made from the title */
    private fun ticket(ctx: Context, c: Canvas, s: Song) {
        val paper = 0xFFF1EADA.toInt(); val ink = 0xFF1B1A17.toInt()
        c.drawColor(paper)
        // perforation
        val hole = p(Color.BLACK)
        var y = 18f
        while (y < H) { c.drawCircle(W * 0.7f, y, 7f, hole); y += 30f }
        // a strip of the song's colour down the left
        c.drawRect(0f, 0f, 28f, H.toFloat(), p(s.pal[0]))
        val big = p(ink, face(ctx, "dk_rubikmono", black))
        val m = p(ink, mono, 22f)
        c.drawText("ADMIT ONE  ·  NOW PLAYING  ·  NO. ${(abs(s.seed) % 9000) + 1000}", 60f, 52f, m)
        val ls = lines(s.title.uppercase(), big, W * 0.6f, 74f, 40f, 2)
        var yy = 90f + big.textSize
        for (l in ls) { c.drawText(l, 60f, yy, big); yy += big.textSize * 1.08f }
        c.drawText((s.artist.ifBlank { "oxzn" }).uppercase().take(40), 60f, yy + 10f, m)
        c.drawText(SimpleDateFormat("EEE dd MMM yyyy", Locale.US).format(Date()).uppercase() + "   DOORS ${fmt(s.pos)} / ${fmt(s.dur)}", 60f, H - 92f, m)
        // progress: punched holes, filled ones are torn out
        val n = 24; val f = frac(s)
        for (i in 0 until n) {
            val x = 66f + i * ((W * 0.6f - 20f) / n)
            val pnt = if (i < (f * n).toInt()) p(ink) else p(ink).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
            c.drawCircle(x, H - 50f, 8f, pnt)
        }
        // barcode
        val rnd = java.util.Random(s.title.hashCode().toLong())
        var bx = W * 0.4f
        while (bx < W * 0.66f) { val w = 2f + rnd.nextInt(6); c.drawRect(bx, H - 140f, bx + w, H - 104f, p(ink)); bx += w + 2f + rnd.nextInt(5) }
        // stamped buttons
        val stamp = p(s.pal[0].let { if (lum(it) > 0.7f) s.pal[1] else it }).apply { style = Paint.Style.STROKE; strokeWidth = 6f }
        slots(Zone.RIGHT).forEachIndexed { i, (x, yy2) ->
            c.save(); c.rotate(if (i % 2 == 0) -8f else 6f, x, yy2)
            c.drawCircle(x, yy2, 50f, stamp)
            val g = p(stamp.color)
            when (i) { 0 -> skipGlyph(c, x, yy2, 24f, false, g); 1 -> playGlyph(c, x, yy2, 28f, s.playing, g); else -> skipGlyph(c, x, yy2, 24f, true, g) }
            c.restore()
        }
        mark(c, W * 0.74f, H - 14f, 20f, false)
    }

    /** a neon sign at night: a tube-lit title, a glowing line for the song, outlined buttons */
    private fun neon(ctx: Context, c: Canvas, s: Song) {
        c.drawColor(0xFF07060A.toInt())
        // brick wall, barely there
        val brick = p(0xFF15121A.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        var row = 0; var y = 0f
        while (y < H) { var x = if (row % 2 == 0) 0f else -60f; while (x < W) { c.drawRect(x, y, x + 120f, y + 46f, brick); x += 120f }; y += 46f; row++ }
        val glow = s.pal[0]
        val tf = face(ctx, "dk_monoton", black)
        val t = p(glow, tf)
        val ls = lines(s.title.uppercase(), t, W * 0.9f, 110f, 54f, 2)
        val base = H * 0.13f
        var yy = base + t.textSize
        for (l in ls) {
            val x = (W - t.measureText(l)) / 2f
            c.drawText(l, x, yy, Paint(t).apply { maskFilter = BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL) })
            c.drawText(l, x, yy, Paint(t).apply { maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL) })
            c.drawText(l, x, yy, Paint(t).apply { color = mix(glow, Color.WHITE, 0.55f) })
            yy += t.textSize * 1.02f
        }
        val sub = p(0xFFFF4FA3.toInt(), face(ctx, "dk_syne", black), 28f)
        val a = s.artist.ifBlank { "oxzn" }.lowercase()
        c.drawText(a, (W - sub.measureText(a)) / 2f, yy - t.textSize * 0.4f + 26f, Paint(sub).apply { maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL) })
        c.drawText(a, (W - sub.measureText(a)) / 2f, yy - t.textSize * 0.4f + 26f, sub)
        // tube progress
        val f = frac(s)
        val tube = p(glow).apply { strokeWidth = 6f; strokeCap = Paint.Cap.ROUND }
        c.drawLine(60f, H * 0.66f, W - 60f, H * 0.66f, p(0xFF2A2630.toInt()).apply { strokeWidth = 6f; strokeCap = Paint.Cap.ROUND })
        c.drawLine(60f, H * 0.66f, 60f + (W - 120f) * f, H * 0.66f, Paint(tube).apply { maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL); strokeWidth = 14f })
        c.drawLine(60f, H * 0.66f, 60f + (W - 120f) * f, H * 0.66f, Paint(tube).apply { color = mix(glow, Color.WHITE, 0.6f) })
        val ring = p(glow).apply { style = Paint.Style.STROKE; strokeWidth = 5f }
        slots(Zone.BOTTOM).forEachIndexed { i, (x, y2) ->
            c.drawCircle(x, y2, 40f, Paint(ring).apply { maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL) })
            c.drawCircle(x, y2, 40f, ring)
            val g = p(mix(glow, Color.WHITE, 0.5f))
            when (i) { 0 -> skipGlyph(c, x, y2, 18f, false, g); 1 -> playGlyph(c, x, y2, 20f, s.playing, g); else -> skipGlyph(c, x, y2, 18f, true, g) }
        }
        mark(c, 24f, 40f, 22f, true)
    }

    /** blackletter on velvet: an ornate title between double rules, the song as a dagger, roman buttons */
    private fun fraktur(ctx: Context, c: Canvas, s: Song) {
        val deep = darken(s.pal[1], 0.55f)
        c.drawColor(deep)
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p(0).apply { shader = LinearGradient(0f, 0f, 0f, H.toFloat(), mix(deep, 0xFF5A0010.toInt(), 0.5f), deep, Shader.TileMode.CLAMP) })
        val gold = 0xFFE7C873.toInt()
        val rule = p(gold).apply { strokeWidth = 3f }
        c.drawLine(40f, 30f, W - 40f, 30f, rule); c.drawLine(40f, 40f, W - 40f, 40f, rule)
        val t = p(Color.WHITE, face(ctx, "dk_fraktur", serifI))
        val ls = lines(s.title, t, W * 0.88f, 104f, 54f, 2)
        var y = 52f + t.textSize
        for (l in ls) { c.drawText(l, (W - t.measureText(l)) / 2f, y, t); y += t.textSize * 0.98f }
        val a = p(gold, Typeface.create(Typeface.SERIF, Typeface.ITALIC), 30f)
        val at = "~ ${s.artist.ifBlank { "oxzn" }} ~"
        c.drawText(at, (W - a.measureText(at)) / 2f, y - 18f, a)
        // the dagger
        val f = frac(s); val y0 = H * 0.66f
        c.drawLine(60f, y0, W - 60f, y0, p(gold).apply { strokeWidth = 2f; alpha = 90 })
        val tip = 60f + (W - 120f) * f
        c.drawLine(60f, y0, tip, y0, p(gold).apply { strokeWidth = 5f })
        c.drawPath(Path().apply { moveTo(tip, y0 - 12f); lineTo(tip + 26f, y0); lineTo(tip, y0 + 12f); close() }, p(gold))
        c.drawRect(52f, y0 - 16f, 60f, y0 + 16f, p(gold))
        val num = p(gold, Typeface.create(Typeface.SERIF, Typeface.BOLD), 40f)
        val labels = listOf("‹ I", if (s.playing) "II" else "▶", "III ›")
        slots(Zone.BOTTOM).forEachIndexed { i, (x, y2) ->
            c.drawText(labels[i], x - num.measureText(labels[i]) / 2f, y2 + 14f, num)
        }
        c.drawLine(40f, H - 14f, W - 40f, H - 14f, rule)
        mark(c, W - 140f, H - 30f, 20f, true)
    }

    /** an 8-bit game screen: pixelated cover, a health bar for the song, A/B-style buttons */
    private fun pixel(ctx: Context, c: Canvas, s: Song) {
        c.drawColor(0xFF0F0F1E.toInt())
        // pixelated cover on the left
        val tiny = Bitmap.createBitmap(18, 18, Bitmap.Config.ARGB_8888)
        cover(Canvas(tiny), s, RectF(0f, 0f, 18f, 18f))
        c.drawBitmap(tiny, null, RectF(30f, 30f, 30f + H * 0.56f, 30f + H * 0.56f), Paint())
        val box = p(Color.WHITE).apply { style = Paint.Style.STROKE; strokeWidth = 6f }
        c.drawRect(30f, 30f, 30f + H * 0.56f, 30f + H * 0.56f, box)
        val tf = face(ctx, "dk_silkscreen", mono)
        val t = p(Color.WHITE, tf)
        val x0 = 60f + H * 0.56f
        val ls = lines(s.title.uppercase(), t, W - x0 - 30f, 56f, 30f, 2)
        var y = 40f + t.textSize
        for (l in ls) { c.drawText(l, x0, y, t); y += t.textSize * 1.1f }
        c.drawText("PLAYER 1: ${s.artist.ifBlank { "OXZN" }.uppercase().take(22)}", x0, y + 8f, p(s.pal[0], face(ctx, "dk_dotgothic", mono), 26f))
        // HP bar
        val f = frac(s); val bx = x0; val bw = W - x0 - 40f; val by = H * 0.5f
        c.drawText("HP", bx, by - 10f, p(Color.WHITE, tf, 24f))
        val seg = 20
        for (i in 0 until seg) {
            val sx = bx + i * (bw / seg)
            c.drawRect(sx + 2f, by, sx + bw / seg - 2f, by + 26f, p(if (i < ((1f - f) * seg).toInt()) s.pal[0] else 0xFF2A2A44.toInt()))
        }
        c.drawText("${fmt(s.dur - s.pos)} LEFT", bx, by + 60f, p(0xFFAAAACC.toInt(), tf, 22f))
        // chunky buttons
        slots(Zone.BOTTOM).forEachIndexed { i, (x, y2) ->
            val col = if (i == 1) s.pal[0] else 0xFF3A3A5C.toInt()
            c.drawRect(x - 70f, y2 - 34f, x + 70f, y2 + 34f, p(Color.BLACK))
            c.drawRect(x - 66f, y2 - 38f, x + 66f, y2 + 30f, p(col))
            val g = p(if (i == 1 && lum(col) > 0.6f) Color.BLACK else Color.WHITE)
            when (i) { 0 -> skipGlyph(c, x, y2 - 4f, 18f, false, g); 1 -> playGlyph(c, x, y2 - 4f, 20f, s.playing, g); else -> skipGlyph(c, x, y2 - 4f, 18f, true, g) }
        }
        mark(c, W - 120f, 40f, 20f, true)
    }

    /** risograph print: two inks slightly out of register, halftone dots, paper grain */
    private fun riso(ctx: Context, c: Canvas, s: Song) {
        c.drawColor(0xFFF4F0E6.toInt())
        val pink = 0xFFFF48B0.toInt(); val blue = 0xFF0078BF.toInt()
        val mul = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        // halftone of the cover in blue
        val tiny = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        cover(Canvas(tiny), s, RectF(0f, 0f, 40f, 20f))
        val dot = p(blue).apply { xfermode = mul }
        val cell = W * 0.68f / 40f
        for (yy in 0 until 20) for (xx in 0 until 40) {
            val px = tiny.getPixel(xx, yy)
            val d = 1f - lum(px)
            c.drawCircle(cell * xx + cell / 2, cell * yy + cell / 2 + 10f, cell * 0.5f * d, dot)
        }
        val tf = face(ctx, "dk_bowlby", black)
        val t = p(pink, tf).apply { xfermode = mul }
        val ls = lines(s.title.uppercase(), t, W * 0.64f, 120f, 56f, 2)
        var y = H * 0.18f + t.textSize * 0.9f
        for (l in ls) {
            c.drawText(l, 36f, y, t)
            c.drawText(l, 42f, y + 5f, Paint(t).apply { color = blue; alpha = 140 })
            y += t.textSize * 0.95f
        }
        c.drawText(s.artist.ifBlank { "oxzn" }.uppercase(), 40f, H - 60f, p(blue, face(ctx, "dk_syne", black), 30f).apply { xfermode = mul })
        // progress: a pink ink stripe that runs out
        val f = frac(s)
        c.drawRect(36f, H - 36f, 36f + (W * 0.66f - 36f) * f, H - 20f, p(pink).apply { xfermode = mul })
        c.drawRect(36f, H - 36f, W * 0.66f, H - 20f, p(blue).apply { style = Paint.Style.STROKE; strokeWidth = 2f })
        // buttons: blobs of pink with blue glyphs, off-register
        slots(Zone.RIGHT).forEachIndexed { i, (x, y2) ->
            c.drawCircle(x + 4f, y2 + 3f, 48f, p(pink).apply { xfermode = mul })
            val g = p(blue).apply { xfermode = mul }
            when (i) { 0 -> skipGlyph(c, x, y2, 22f, false, g); 1 -> playGlyph(c, x, y2, 26f, s.playing, g); else -> skipGlyph(c, x, y2, 22f, true, g) }
        }
        mark(c, W * 0.7f, 40f, 20f, false)
    }

    /** a terminal session: the song as a running command, an ASCII progress bar, bracketed buttons */
    private fun terminal(ctx: Context, c: Canvas, s: Song) {
        c.drawColor(0xFF0B0F0B.toInt())
        val green = 0xFF7CFF8A.toInt(); val dim = 0xFF3B6E43.toInt()
        val tf = face(ctx, "jetbrains_mono", mono)
        val m = p(green, tf, 26f)
        c.drawText("oxzn@deck:~$ play --loud", 30f, 50f, p(dim, tf, 24f))
        val big = p(green, face(ctx, "dk_majormono", tf))
        val ls = lines(s.title.lowercase(), big, W - 60f, 76f, 36f, 2)
        var y = 70f + big.textSize
        for (l in ls) { c.drawText(l, 30f, y, big); y += big.textSize * 1.1f }
        c.drawText("> by ${s.artist.ifBlank { "unknown" }.lowercase().take(40)}", 30f, y + 4f, m)
        val f = frac(s); val n = 40; val k = (f * n).toInt()
        val bar = "[" + "#".repeat(k) + "-".repeat(n - k) + "] ${(f * 100).toInt()}%  ${fmt(s.pos)}"
        c.drawText(bar, 30f, H * 0.66f, Paint(m).apply { textSize = 24f })
        val labels = listOf("[ << ]", if (s.playing) "[ || ]" else "[ |> ]", "[ >> ]")
        val bm = p(green, tf, 38f)
        slots(Zone.BOTTOM).forEachIndexed { i, (x, y2) -> c.drawText(labels[i], x - bm.measureText(labels[i]) / 2f, y2 + 12f, bm) }
        if (s.playing) c.drawRect(W - 60f, 30f, W - 40f, 56f, p(green))
        mark(c, W - 180f, 52f, 18f, true)
    }

    /** a magazine cover: the art full bleed, a Bodoni masthead, cover lines, buttons as small words */
    private fun magazine(ctx: Context, c: Canvas, s: Song) {
        cover(c, s, RectF(0f, 0f, W.toFloat(), H.toFloat()))
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), p(0).apply { shader = LinearGradient(0f, 0f, W * 0.8f, 0f, 0xCC000000.toInt(), 0x00000000, Shader.TileMode.CLAMP) })
        val bod = face(ctx, "dk_bodoni", serifI)
        val mast = p(Color.WHITE, bod, 120f)
        c.drawText("oxzn", 30f, 112f, Paint(mast).apply { color = s.pal[0] })
        val t = p(Color.WHITE, bod)
        val ls = lines(s.title, t, W * 0.66f, 64f, 34f, 2)
        var y = 150f + t.textSize
        for (l in ls) { c.drawText(l, 34f, y, t); y += t.textSize * 1.05f }
        val small = p(Color.WHITE, Typeface.create("sans-serif-condensed", Typeface.BOLD), 22f)
        c.drawText("THE ISSUE WITH ${s.artist.ifBlank { "NO NAME" }.uppercase().take(30)}", 36f, y + 10f, small)
        c.drawText("${fmt(s.pos)} IN  ·  ${fmt(s.dur - s.pos)} TO GO  ·  ${SimpleDateFormat("MMM yyyy", Locale.US).format(Date()).uppercase()}", 36f, H - 40f, Paint(small).apply { alpha = 200 })
        // a hairline for progress along the bottom
        val f = frac(s)
        c.drawRect(0f, H - 8f, W * f, H.toFloat(), p(s.pal[0]))
        // buttons as cover-line words in a white column
        c.drawRect(W * 0.72f, 0f, W.toFloat(), H.toFloat(), p(0xE6FFFFFF.toInt()))
        val w = p(Color.BLACK, bod, 40f)
        val labels = listOf("back", if (s.playing) "pause" else "play", "next")
        slots(Zone.RIGHT).forEachIndexed { i, (x, y2) ->
            c.drawText(labels[i], x - w.measureText(labels[i]) / 2f, y2 + 14f, if (i == 1) Paint(w).apply { textSize = 52f; color = darken(s.pal[0], 0.7f) } else w)
            if (i < 2) c.drawLine(W * 0.75f, y2 + H / 6f, W * 0.97f, y2 + H / 6f, p(Color.BLACK).apply { strokeWidth = 1.5f })
        }
        mark(c, W * 0.74f + 8f, H - 18f, 16f, false)
    }

    // ---------------------------------------------------------------- the small (collapsed) strip
    /** the folded card: the same edition, compressed into one line with play and next on the right */
    fun renderSmall(ctx: Context, out: Bitmap, ed: Int, s: Song) {
        val c = Canvas(out)
        val e = editions[ed % editions.size].name
        val (bg, ink, tf) = when (e) {
            "SWISS" -> Triple(s.pal[0], if (lum(s.pal[0]) > 0.55f) Color.BLACK else Color.WHITE, face(ctx, "dk_anton", black))
            "TICKET" -> Triple(0xFFF1EADA.toInt(), 0xFF1B1A17.toInt(), face(ctx, "dk_rubikmono", black))
            "NEON" -> Triple(0xFF07060A.toInt(), s.pal[0], face(ctx, "dk_monoton", black))
            "FRAKTUR" -> Triple(darken(s.pal[1], 0.55f), Color.WHITE, face(ctx, "dk_fraktur", serifI))
            "8-BIT" -> Triple(0xFF0F0F1E.toInt(), Color.WHITE, face(ctx, "dk_silkscreen", mono))
            "RISO" -> Triple(0xFFF4F0E6.toInt(), 0xFFFF48B0.toInt(), face(ctx, "dk_bowlby", black))
            "TERMINAL" -> Triple(0xFF0B0F0B.toInt(), 0xFF7CFF8A.toInt(), face(ctx, "dk_majormono", mono))
            else -> Triple(Color.BLACK, Color.WHITE, face(ctx, "dk_bodoni", serifI))
        }
        c.drawColor(bg)
        if (e == "MAGAZINE") { cover(c, s, RectF(0f, 0f, SW.toFloat(), SH.toFloat()), 150) }
        val t = p(ink, tf)
        val title = when (e) { "TERMINAL", "SWISS" -> s.title.lowercase(); "FRAKTUR", "MAGAZINE" -> s.title; else -> s.title.uppercase() }
        val l = lines(title, t, SW * 0.6f, 66f, 34f, 1).first()
        c.drawText(l, 30f, SH / 2f + t.textSize * 0.36f, if (e == "NEON") Paint(t).apply { color = mix(ink, Color.WHITE, 0.5f); setShadowLayer(14f, 0f, 0f, ink) } else t)
        val f = frac(s)
        c.drawRect(0f, SH - 6f, SW * f, SH.toFloat(), p(if (e == "SWISS") ink else s.pal[0]))
        val g = p(ink)
        playGlyph(c, SW * 0.73f, SH / 2f, 30f, s.playing, g)
        skipGlyph(c, SW * 0.91f, SH / 2f, 26f, true, g)
        mark(c, SW * 0.6f + 20f, 36f, 16f, lum(bg) < 0.5f)
    }

    // ---------------------------------------------------------------- colour bits
    private fun lum(c: Int) = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
    private fun mix(a: Int, b: Int, k: Float) = Color.rgb(
        (Color.red(a) * (1 - k) + Color.red(b) * k).toInt(), (Color.green(a) * (1 - k) + Color.green(b) * k).toInt(), (Color.blue(a) * (1 - k) + Color.blue(b) * k).toInt(),
    )
    private fun darken(c: Int, k: Float) = Color.rgb((Color.red(c) * k).toInt(), (Color.green(c) * k).toInt(), (Color.blue(c) * k).toInt())
}
