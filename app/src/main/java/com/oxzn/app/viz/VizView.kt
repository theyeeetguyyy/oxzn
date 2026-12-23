package com.oxzn.app.viz

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.rememberTextMeasurer
import com.oxzn.app.play.Art
import com.oxzn.app.play.Pulse
import com.oxzn.app.play.Track
import com.oxzn.app.ui.display
import androidx.compose.ui.unit.sp

object Gpu {
    @androidx.annotation.RequiresApi(33)
    private fun compile(src: String): Any = RuntimeShader(src)

    val ok = Build.VERSION.SDK_INT >= 33
    private val broken = java.util.Collections.synchronizedSet(HashSet<Base>())
    private val cache = java.util.concurrent.ConcurrentHashMap<Base, Any>()

    /** Compiles once per engine; a shader that fails to compile falls back to canvas. */
    @Synchronized
    fun shader(b: Base): Any? {
        if (!ok || !b.gpu || b in broken) return null
        cache[b]?.let { return it }
        val src = Shaders.src(b) ?: return null
        return try {
            compile(src).also { cache[b] = it }
        } catch (t: Throwable) {
            android.util.Log.w("oxzn", "shader ${b.name} failed: ${t.message}")
            broken += b
            null
        }
    }

    /** Compile every engine up front (used by the test run to catch typos). */
    fun selfTest(): List<String> = Base.values().filter { it.gpu }.mapNotNull { b -> if (shader(b) == null) b.name else null }

    fun isBroken(b: Base) = b in broken

    /** A private copy of an engine for another thread (the live wallpaper), so uniforms never collide. */
    fun fresh(b: Base): Any? {
        if (!ok || !b.gpu || b in broken) return null
        val src = Shaders.src(b) ?: return null
        return runCatching { compile(src) }.getOrNull()
    }
}

fun inkOf(p: Preset, track: Track?): Ink {
    val fixed = Palettes.list.getOrNull(p.pal)
    val ints = fixed?.toList() ?: track?.pal ?: Track.DEFAULT_PAL
    return Ink(Color(ints[0]), Color(ints[1]), Color(ints[2]))
}

/**
 * Draws one preset full-bleed. [still] renders a single frame (for the picker grid);
 * otherwise it runs at display rate with live audio features.
 */
@Composable
fun VizView(
    preset: Preset,
    track: Track?,
    playing: Boolean,
    calm: Boolean,
    modifier: Modifier = Modifier,
    still: Boolean = false,
    stillT: Float = 7f,
    /** hidden behind something opaque: keep the last frame and stop drawing */
    paused: Boolean = false,
) {
    var t by remember { mutableFloatStateOf(if (still) stillT else 0f) }
    val frame = remember { Pulse.Frame().also { fake(it, stillT) } }
    if (!still) LaunchedEffect(preset.base) { android.util.Log.i("oxzn", "viz ${preset.base.name}") }
    val state = remember(preset.id) { VizState() }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val display = remember { display(80.sp) }
    // the cover is read off the main thread, so a song change never waits on the disk
    val coverBmp by androidx.compose.runtime.produceState(Art.cachedCover(track?.cover), track?.cover) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Art.cover(track?.cover) }
    }
    val coverImg: ImageBitmap? = remember(coverBmp) { coverBmp?.asImageBitmap() }
    val ink = remember(preset.id, track?.uri) { inkOf(preset, track) }

    if (!still && !paused) {
        LaunchedEffect(playing, calm) {
            val t0 = withFrameNanos { it }
            val base = t
            while (true) {
                withFrameNanos { now ->
                    Pulse.analyze(frame, playing, calm)
                    if (frame.silent) fakeIdle(frame, (now - t0) / 1e9f) else Pulse.boost(frame, (if (calm) minOf(React.k, 1f) else React.k) * React.section)
                    t = base + (now - t0) / 1e9f
                }
            }
        }
    }

    // each wall view keeps its own small offscreen layer for the lower-resolution drawing
    val lowNode: Any? = remember { if (Build.VERSION.SDK_INT >= 33 && !still) android.graphics.RenderNode("oxzn-viz") else null }
    Canvas(modifier) {
        val tt = t
        val cb = coverBmp ?: Covers.fallback(track, ink)
        // live on the wall: drawn at a lower resolution unless SHARP VISUALS is on; still previews stay sharp
        val drewGpu = Gpu.ok && preset.base.gpu && (
            (!still && Viz.scale < 1f && !Viz.emulator && lowNode != null && GpuDraw.drawLow(this, preset, frame, tt, ink, calm, cb, Viz.scale, lowNode as android.graphics.RenderNode)) ||
                GpuDraw.draw(this, preset, frame, tt, ink, calm, cb))
        if (!drewGpu) {
            CanvasViz.draw(this, preset, frame, tt, ink, state, calm, track?.title ?: "oxzn", measurer, display, coverImg)
        }
    }
}

private val GpuDraw by lazy { GpuPainter(false) }

@androidx.annotation.RequiresApi(33)
class GpuPainter(private val own: Boolean) {
    private var lastBmp: android.graphics.Bitmap? = null
    private var lastShader: BitmapShader? = null
    private val mine = HashMap<Base, Any?>()

    fun draw(
        s: androidx.compose.ui.graphics.drawscope.DrawScope, preset: Preset, frame: Pulse.Frame, tt: Float,
        ink: Ink, calm: Boolean, cb: android.graphics.Bitmap,
    ): Boolean {
        val sh = prepare(preset, frame, tt, ink, calm, cb, s.size.width, s.size.height) ?: return false
        s.drawRect(ShaderBrush(sh))
        return true
    }

    private val lowPaint = android.graphics.Paint()

    /**
     * Draws the engine into a smaller offscreen layer and stretches it to fill [s]. The shader runs once per
     * pixel, so half the width and height is a quarter of the GPU work; the grain on top hides the softness.
     */
    fun drawLow(
        s: androidx.compose.ui.graphics.drawscope.DrawScope, preset: Preset, frame: Pulse.Frame, tt: Float,
        ink: Ink, calm: Boolean, cb: android.graphics.Bitmap, scale: Float, node: android.graphics.RenderNode,
    ): Boolean {
        var ok = false
        s.drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            if (!nc.isHardwareAccelerated) return@drawIntoCanvas
            val w = (s.size.width * scale).toInt().coerceAtLeast(1)
            val h = (s.size.height * scale).toInt().coerceAtLeast(1)
            val sh = prepare(preset, frame, tt, ink, calm, cb, w.toFloat(), h.toFloat()) ?: return@drawIntoCanvas
            node.setPosition(0, 0, w, h)
            node.setUseCompositingLayer(true, null)
            val rc = node.beginRecording(w, h)
            lowPaint.shader = sh
            rc.drawRect(0f, 0f, w.toFloat(), h.toFloat(), lowPaint)
            node.endRecording()
            nc.save()
            nc.scale(s.size.width / w, s.size.height / h)
            nc.drawRenderNode(node)
            nc.restore()
            ok = true
        }
        return ok
    }

    private fun prepare(
        preset: Preset, frame: Pulse.Frame, tt: Float, ink: Ink, calm: Boolean, cb: android.graphics.Bitmap, rw: Float, rh: Float,
    ): RuntimeShader? {
        val sh = (if (own) mine.getOrPut(preset.base) { Gpu.fresh(preset.base) } else Gpu.shader(preset.base)) as? RuntimeShader ?: return null
        fun u(name: String, vararg v: Float) = runCatching {
            when (v.size) { 1 -> sh.setFloatUniform(name, v[0]); 2 -> sh.setFloatUniform(name, v[0], v[1]); 3 -> sh.setFloatUniform(name, v[0], v[1], v[2]); else -> sh.setFloatUniform(name, v[0], v[1], v[2], v[3]) }
        }
        val b = frame.bands
        fun avg(a: Int, z: Int): Float { var x = 0f; for (i in a until z) x += b[i]; return x / (z - a) }
        u("iRes", rw, rh)
        u("iTime", tt * (if (calm) 0.7f else 1f))
        u("bass", frame.bass); u("mid", frame.mid); u("high", frame.high); u("level", frame.level)
        u("beat", if (calm) frame.beat * 0.25f else frame.beat); u("energy", frame.energy)
        u("bA", avg(0, 6), avg(6, 12), avg(12, 18), avg(18, 24))
        u("bB", avg(24, 30), avg(30, 36), avg(36, 42), avg(42, 48))
        u("cA", ink.vivid.red, ink.vivid.green, ink.vivid.blue)
        u("cB", ink.deep.red, ink.deep.green, ink.deep.blue)
        u("cC", ink.light.red, ink.light.green, ink.light.blue)
        u("k1", preset.k1); u("k2", preset.k2); u("k3", preset.k3); u("sym", preset.sym)
        u("calm", if (calm) 1f else 0f)
        u("sub", frame.six[0]); u("lowmid", frame.six[2]); u("himid", frame.six[4]); u("air", frame.six[5])
        u("kickI", frame.kick); u("snareI", frame.snare); u("hatI", frame.hat); u("phase", frame.phase)
        u("bT", frame.bT); u("mT", frame.mT); u("hT", frame.hT)
        if (cb !== lastBmp) {
            lastBmp = cb
            lastShader = BitmapShader(cb, android.graphics.Shader.TileMode.MIRROR, android.graphics.Shader.TileMode.MIRROR)
        }
        runCatching { sh.setInputShader("cover", lastShader!!) }
        u("coverRes", cb.width.toFloat(), cb.height.toFloat())
        return sh
    }
}

/** Gentle motion so still previews and paused screens never look dead. */
private fun fake(f: Pulse.Frame, t: Float) { repeat(40) { fakeIdle(f, t) } }

internal fun fakeIdle(f: Pulse.Frame, t: Float) {
    for (i in 0 until Pulse.BANDS) {
        val v = 0.25f + 0.2f * kotlin.math.sin(t * 0.8f + i * 0.35f) * kotlin.math.cos(t * 0.3f + i * 0.11f)
        f.bands[i] = f.bands[i] * 0.9f + v * (1f - i / 80f) * 0.1f
    }
    for (i in 0 until 256) {
        val w = 0.18f * kotlin.math.sin(i * 0.12f + t * 2f) * kotlin.math.sin(i * 0.031f + t)
        f.wave[i] = w; f.left[i] = w; f.right[i] = 0.18f * kotlin.math.cos(i * 0.1f + t * 1.7f)
    }
    f.bass = 0.25f; f.mid = 0.22f; f.high = 0.18f; f.level = 0.2f
}

/** A generated sigil stands in as the "cover" when a track has none. */
object Covers {
    private var last: Pair<String, android.graphics.Bitmap>? = null
    fun fallback(track: Track?, ink: Ink): android.graphics.Bitmap {
        val key = (track?.title ?: "oxzn") + ink.vivid.value
        last?.let { if (it.first == key) return it.second }
        val pal = listOf(ink.vivid, ink.deep, ink.light).map { android.graphics.Color.argb(255, (it.red * 255).toInt(), (it.green * 255).toInt(), (it.blue * 255).toInt()) }
        val b = Art.sigil(track?.title ?: "oxzn", pal, 384)
        last = key to b
        return b
    }
}

/** drawing quality for the live wall */
object Viz {
    /** GitHub's test emulator draws on a software GPU that dies on the half-size layer, so it draws full size */
    val emulator = android.os.Build.HARDWARE.let { it == "ranchu" || it == "goldfish" }
    /** fraction of the screen's resolution GPU engines are drawn at (1 = sharp) */
    @Volatile var scale = 0.5f
}

/** how hard the wall follows the music, set from the Desk */
object React {
    @Volatile var k = 1.25f
    /** set by the song's map: quieter in breakdowns, fuller just after a drop */
    @Volatile var section = 1f
    val names = listOf("SOFT", "MID", "PUNCHY", "WILD")
    fun set(i: Int) { k = when (i) { 0 -> 0.7f; 1 -> 1f; 3 -> 1.6f; else -> 1.25f } }
}
