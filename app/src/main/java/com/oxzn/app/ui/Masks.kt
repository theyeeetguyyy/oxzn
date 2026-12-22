package com.oxzn.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Shapes that cut a new visual engine into the old one while [p] goes 0 -> 1.
 * Each one reveals the screen in a different order.
 */
object Masks {
    const val COUNT = 7

    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    fun path(type: Int, p: Float, s: Size, origin: Offset): Path = when (type) {
        0 -> iris(p, s, origin)
        1 -> slats(p, s)
        2 -> blinds(p, s)
        3 -> shards(p, s)
        4 -> tear(p, s)
        5 -> pixels(p, s)
        else -> spiral(p, s)
    }

    /** a wobbling circle blooming from where you touched */
    private fun iris(p: Float, s: Size, o: Offset): Path {
        val far = listOf(Offset.Zero, Offset(s.width, 0f), Offset(0f, s.height), Offset(s.width, s.height)).maxOf { hypot(it.x - o.x, it.y - o.y) }
        val r = ease(p) * far * 1.15f
        val path = Path()
        for (i in 0..72) {
            val a = i / 72f * 2 * PI.toFloat()
            val rr = r * (1f + 0.09f * sin(a * 7f + p * 18f) * (1f - p))
            val pt = Offset(o.x + cos(a) * rr, o.y + sin(a) * rr)
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        path.close()
        return path
    }

    /** vertical slats dropping in, staggered left to right, alternating direction */
    private fun slats(p: Float, s: Size): Path {
        val n = 12
        val w = s.width / n
        val path = Path()
        for (i in 0 until n) {
            val k = ease(p * 1.7f - i / n.toFloat() * 0.7f)
            val h = s.height * k
            if (i % 2 == 0) path.addRect(androidx.compose.ui.geometry.Rect(i * w, 0f, (i + 1) * w + 1, h))
            else path.addRect(androidx.compose.ui.geometry.Rect(i * w, s.height - h, (i + 1) * w + 1, s.height))
        }
        return path
    }

    /** horizontal blinds sliding from alternating sides */
    private fun blinds(p: Float, s: Size): Path {
        val n = 18
        val h = s.height / n
        val path = Path()
        for (i in 0 until n) {
            val k = ease(p * 1.6f - (i % 5) / 5f * 0.6f)
            val w = s.width * k
            if (i % 2 == 0) path.addRect(androidx.compose.ui.geometry.Rect(0f, i * h, w, (i + 1) * h + 1))
            else path.addRect(androidx.compose.ui.geometry.Rect(s.width - w, i * h, s.width, (i + 1) * h + 1))
        }
        return path
    }

    /** broken-glass triangles flicking in one by one, each growing from its centre */
    private fun shards(p: Float, s: Size): Path {
        val cols = 6; val rows = 10
        val cw = s.width / cols; val ch = s.height / rows
        val rnd = Random(77)
        val path = Path()
        for (y in 0 until rows) for (x in 0 until cols) {
            val jx = { rnd.nextFloat() * 0.3f - 0.15f }
            val a = Offset((x + jx()) * cw, (y + jx()) * ch)
            val b = Offset((x + 1 + jx()) * cw, (y + jx()) * ch)
            val c = Offset((x + jx()) * cw, (y + 1 + jx()) * ch)
            val d = Offset((x + 1 + jx()) * cw, (y + 1 + jx()) * ch)
            for (tri in listOf(listOf(a, b, c), listOf(b, d, c))) {
                val start = rnd.nextFloat() * 0.6f
                val k = ease((p - start) / 0.35f) * 1.25f
                if (k <= 0f) continue
                val cx = (tri[0].x + tri[1].x + tri[2].x) / 3; val cy = (tri[0].y + tri[1].y + tri[2].y) / 3
                tri.forEachIndexed { i, v ->
                    val px = cx + (v.x - cx) * k; val py = cy + (v.y - cy) * k
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
        }
        return path
    }

    /** a jagged diagonal tear ripping across the screen */
    private fun tear(p: Float, s: Size): Path {
        val e = ease(p)
        val span = s.width + s.height
        val front = -s.height + e * (span + s.height)
        val rnd = Random(5)
        val path = Path()
        path.moveTo(-10f, -10f)
        var y = -10f
        val step = s.height / 26
        path.lineTo(front + s.height * 0.0f, -10f)
        while (y <= s.height + step) {
            val x = front - y * 0.6f + (rnd.nextFloat() - 0.5f) * 70f
            path.lineTo(x, y)
            y += step
        }
        path.lineTo(-10f, s.height + 10f)
        path.close()
        return path
    }

    /** blocky dissolve in a scattered order */
    private fun pixels(p: Float, s: Size): Path {
        val cols = 14; val rows = 26
        val cw = s.width / cols; val ch = s.height / rows
        val path = Path()
        val rnd = Random(11)
        for (y in 0 until rows) for (x in 0 until cols) {
            val th = rnd.nextFloat()
            if (th < p) path.addRect(androidx.compose.ui.geometry.Rect(x * cw, y * ch, (x + 1) * cw + 1, (y + 1) * ch + 1))
        }
        return path
    }

    /** a spiral arm sweeping out from the centre */
    private fun spiral(p: Float, s: Size): Path {
        val c = Offset(s.width / 2, s.height / 2)
        val far = hypot(s.width, s.height) * 0.6f
        val e = ease(p)
        val path = Path()
        path.moveTo(c.x, c.y)
        val turns = 2.2f
        val n = 180
        for (i in 0..n) {
            val f = i / n.toFloat()
            val a = f * turns * 2 * PI.toFloat()
            val r = f * far * (0.2f + e * 2.2f)
            path.lineTo(c.x + cos(a) * r, c.y + sin(a) * r)
        }
        for (i in n downTo 0) {
            val f = i / n.toFloat()
            val a = f * turns * 2 * PI.toFloat() + e * PI.toFloat() * 1.8f
            val r = f * far * (0.2f + e * 2.2f) * e
            path.lineTo(c.x + cos(a) * r, c.y + sin(a) * r)
        }
        path.close()
        if (e > 0.85f) path.addRect(androidx.compose.ui.geometry.Rect(0f, 0f, s.width, s.height).let {
            val k = (e - 0.85f) / 0.15f
            androidx.compose.ui.geometry.Rect(c.x - it.width / 2 * k, c.y - it.height / 2 * k, c.x + it.width / 2 * k, c.y + it.height / 2 * k)
        })
        return path
    }
}
