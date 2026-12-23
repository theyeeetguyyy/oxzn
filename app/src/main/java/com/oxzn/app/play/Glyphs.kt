package com.oxzn.app.play

import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphFrame
import com.nothing.ketchum.GlyphManager
import com.nothing.ketchum.GlyphMatrixManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Nothing phone Glyph lights, driven by the music.
 *
 * Matrix phones (Phone (3), Phone (4a) Pro) get a tiny live visualiser drawn
 * dot by dot on the Glyph Matrix: bars, ripples on the kick, an orbit on the
 * beat, or the waveform. A new look each song.
 * Strip phones: kick, snare and hats light their own zones, and the progress
 * strip shows how loud it is (Phone (4a): its six segments become a meter).
 */
object Glyphs {
    /** "off", "connecting", "on", or a short reason it can't run */
    val state = MutableStateFlow("off")
    private var gm: GlyphManager? = null
    private var mm: GlyphMatrixManager? = null
    private var device: String? = null
    @Volatile private var live = false
    /** true while the player screen is on top; the player service drives the matrix otherwise */
    @Volatile var uiActive = false
    private var lastSig = ""
    private var lastAt = 0L

    fun isNothing() = Build.MANUFACTURER.equals("Nothing", true) || Build.BRAND.equals("Nothing", true)
    fun matrixPhone() = isNothing() && runCatching { Common.is25111p() || Common.is23112() }.getOrDefault(false)
    fun running() = gm != null || mm != null

    /** which look the matrix draws: 0 bars, 1 ripples, 2 orbit, 3 scope. Changes each song. */
    @Volatile var look = 0
    val lookNames = listOf("BARS", "RIPPLE", "ORBIT", "SCOPE")

    fun start(ctx: Context) {
        if (running()) return
        if (!isNothing()) { state.value = "not a Nothing phone"; return }
        if (Build.VERSION.SDK_INT < 34) { state.value = "needs Android 14 or newer"; return }
        state.value = "connecting"
        if (matrixPhone()) startMatrix(ctx) else startStrip(ctx)
    }

    private fun startMatrix(ctx: Context) {
        try {
            val m = GlyphMatrixManager.getInstance(ctx.applicationContext)
            mm = m
            m.init(object : GlyphMatrixManager.Callback {
                override fun onServiceConnected(componentName: ComponentName) {
                    try {
                        device = if (Common.is25111p()) Glyph.DEVICE_25111p else Glyph.DEVICE_23112
                        val ok = m.register(device)
                        len = runCatching { Common.getDeviceMatrixLength() }.getOrDefault(0).takeIf { it > 0 }
                            ?: if (device == Glyph.DEVICE_25111p) 13 else 25
                        grid = FloatArray(len * len); out = IntArray(len * len)
                        live = true
                        dark = true
                        state.value = "on"
                        android.util.Log.i("oxzn", "glyph matrix on for $device len=$len registered=$ok")
                    } catch (e: Throwable) {
                        live = false
                        state.value = "Nothing blocked it (see the setup note)"
                        android.util.Log.w("oxzn", "glyph matrix register failed", e)
                    }
                }
                override fun onServiceDisconnected(componentName: ComponentName) {
                    live = false
                    if (state.value == "on") state.value = "off"
                }
            })
        } catch (e: Throwable) {
            mm = null
            state.value = "Glyph service not available"
            android.util.Log.w("oxzn", "glyph matrix init failed", e)
        }
    }

    private fun startStrip(ctx: Context) {
        try {
            val m = GlyphManager.getInstance(ctx.applicationContext)
            gm = m
            m.init(object : GlyphManager.Callback {
                override fun onServiceConnected(componentName: ComponentName) {
                    try {
                        device = when {
                            Common.is20111() -> Glyph.DEVICE_20111
                            Common.is22111() -> Glyph.DEVICE_22111
                            Common.is23111() -> Glyph.DEVICE_23111
                            Common.is23113() -> Glyph.DEVICE_23113
                            Common.is24111() -> Glyph.DEVICE_24111
                            Common.is25111() -> Glyph.DEVICE_25111
                            Common.is25131() -> Glyph.DEVICE_25131
                            else -> null
                        }
                        if (device == null) { state.value = "this model isn't supported yet"; return }
                        m.register(device)
                        m.openSession()
                        live = true
                        state.value = "on"
                        android.util.Log.i("oxzn", "glyphs on for $device")
                    } catch (e: Throwable) {
                        live = false
                        state.value = "Nothing blocked it (see the setup note)"
                        android.util.Log.w("oxzn", "glyph register/open failed", e)
                    }
                }
                override fun onServiceDisconnected(componentName: ComponentName) {
                    live = false
                    runCatching { m.closeSession() }
                    if (state.value == "on") state.value = "off"
                }
            })
        } catch (e: Throwable) {
            gm = null
            state.value = "Glyph service not available"
            android.util.Log.w("oxzn", "glyph init failed", e)
        }
    }

    // show() runs on a background thread and stop() on the main one; one at a time so a frame never lands on a closed session
    @Synchronized
    fun stop() {
        live = false
        gm?.let { m ->
            runCatching { m.turnOff() }
            runCatching { m.closeSession() }
            runCatching { m.unInit() }
        }
        mm?.let { m ->
            runCatching { m.closeAppMatrix() }
            runCatching { m.unInit() }
        }
        gm = null; mm = null
        lastSig = ""
        if (state.value == "on" || state.value == "connecting") state.value = "off"
    }

    /** called ~15x a second */
    @Synchronized
    fun show(f: Pulse.Frame, playing: Boolean) {
        if (!live) return
        if (mm != null) { showMatrix(f, playing); return }
        val m = gm ?: return
        try {
            if (!playing || f.silent) {
                if (lastSig != "off") { m.turnOff(); lastSig = "off" }
                return
            }
            if (device == Glyph.DEVICE_25111) { meter(m, f); return }
            val a = f.kick > 0.35f
            val b = f.snare > 0.3f
            val c = f.hat > 0.3f || f.six[5] > 0.75f
            val loud = (f.level * 140f).toInt().coerceIn(0, 100)
            val sig = "$a$b$c${loud / 8}"
            val now = System.currentTimeMillis()
            if (sig == lastSig && now - lastAt < 400) return
            lastSig = sig; lastAt = now
            val bld = m.glyphFrameBuilder
            var any = false
            if (a) { bld.buildChannelA(); any = true }
            if (b) { bld.buildChannelB(); any = true }
            if (c && device != Glyph.DEVICE_23111 && device != Glyph.DEVICE_23113) { runCatching { bld.buildChannelC() }; any = true }
            val frame: GlyphFrame = bld.build()
            // the progress strip doubles as a loudness meter
            if (any) m.displayProgressAndToggle(frame, loud, false) else m.displayProgress(frame, loud)
        } catch (e: Throwable) {
            android.util.Log.w("oxzn", "glyph frame failed", e)
            live = false
            state.value = "stopped after an error"
        }
    }

    /** Phone (4a): six segments A1 (top) to A6 (bottom) as a loudness meter that fills upward; a kick lights them all */
    private fun meter(m: GlyphManager, f: Pulse.Frame) {
        val n = if (f.kick > 0.6f) 6 else (f.level * 8f).toInt().coerceIn(0, 6)
        val sig = "m$n"
        val now = System.currentTimeMillis()
        if (sig == lastSig && now - lastAt < 400) return
        lastSig = sig; lastAt = now
        if (n == 0) { m.turnOff(); return }
        val bld = m.glyphFrameBuilder
        for (i in 0 until n) bld.buildChannel(5 - i)
        m.toggle(bld.build())
    }

    // ---------------- the matrix ----------------
    private var len = 13
    private var grid = FloatArray(13 * 13)
    private var out = IntArray(13 * 13)
    private val rings = FloatArray(6) { -1f }
    private var ringHead = 0
    private var lastKicks = -1
    private var orbitA = 0f
    private var lastNs = 0L
    private var dark = true

    private fun showMatrix(f: Pulse.Frame, playing: Boolean) {
        val m = mm ?: return
        try {
            if (!playing || f.silent) {
                if (!dark) { m.closeAppMatrix(); dark = true }
                return
            }
            dark = false
            val now = System.nanoTime()
            val dt = if (lastNs == 0L) 0.066f else ((now - lastNs) / 1e9f).coerceIn(0.01f, 0.2f)
            lastNs = now
            val L = len
            val g = grid
            // trails: everything fades a little each frame instead of blinking off
            for (i in g.indices) g[i] *= 0.55f
            val c = (L - 1) / 2f
            when (look) {
                0 -> { // spectrum bars, mirrored from the middle
                    for (x in 0 until L) {
                        val d = abs(x - c) / (c + 0.5f)
                        val bi = (d * (Pulse.BANDS - 1) * 0.8f).toInt().coerceIn(0, Pulse.BANDS - 1)
                        val v = (f.bands[bi] * 1.25f).coerceIn(0f, 1f)
                        val h = v * L
                        for (y in 0 until L) {
                            val fromBottom = L - 1 - y
                            if (fromBottom < h) g[y * L + x] = maxOf(g[y * L + x], 0.35f + 0.65f * (fromBottom / L.toFloat()))
                        }
                    }
                }
                1 -> { // ripples: every kick throws a ring out from the centre
                    if (f.kicks != lastKicks) { if (lastKicks >= 0) { rings[ringHead] = 0f; ringHead = (ringHead + 1) % rings.size }; lastKicks = f.kicks }
                    for (i in rings.indices) if (rings[i] >= 0f) { rings[i] += dt * L * 0.9f; if (rings[i] > L) rings[i] = -1f }
                    val core = 0.8f + f.bass * 2.2f
                    for (y in 0 until L) for (x in 0 until L) {
                        val r = hypot(x - c, y - c)
                        var v = if (r < core) 1f else 0f
                        for (rr in rings) if (rr >= 0f) { val k = 1f - abs(r - rr) / 1.1f; if (k > 0f) v = maxOf(v, k * (1f - rr / L)) }
                        if (v > 0f) g[y * L + x] = maxOf(g[y * L + x], v)
                    }
                }
                2 -> { // orbit: a comet circles at the song's tempo, ringed by the loudness
                    val bps = if (f.bpm > 40f) f.bpm / 60f else 2f
                    orbitA += dt * bps * Math.PI.toFloat() * 0.5f
                    val rad = c * (0.55f + 0.35f * f.mid)
                    val px = c + cos(orbitA) * rad; val py = c + sin(orbitA) * rad
                    val qx = c - cos(orbitA) * rad * 0.5f; val qy = c - sin(orbitA) * rad * 0.5f
                    for (y in 0 until L) for (x in 0 until L) {
                        val d1 = hypot(x - px, y - py); val d2 = hypot(x - qx, y - qy)
                        var v = maxOf(1f - d1 / 1.4f, (1f - d2 / 1.1f) * (0.4f + f.high))
                        val r = hypot(x - c, y - c)
                        val ringV = (1f - abs(r - (c - 0.3f)) / 0.9f) * f.level * 1.4f
                        v = maxOf(v, ringV, if (r < 1f) f.kick else 0f)
                        if (v > 0f) g[y * L + x] = maxOf(g[y * L + x], v.coerceAtMost(1f))
                    }
                }
                else -> { // scope: the actual waveform across the matrix
                    for (x in 0 until L) {
                        val s = f.wave[(x * (f.wave.size - 1)) / (L - 1)]
                        val yy = (c - s * c * 2.2f).coerceIn(0f, L - 1f)
                        val y0 = yy.toInt()
                        g[y0 * L + x] = 1f
                        if (y0 + 1 < L) g[(y0 + 1) * L + x] = maxOf(g[(y0 + 1) * L + x], (yy - y0))
                        if (f.kick > 0.5f) g[(L - 1) * L + x] = maxOf(g[(L - 1) * L + x], f.kick)
                    }
                }
            }
            for (i in g.indices) out[i] = (g[i].coerceIn(0f, 1f) * 4095f).toInt()
            m.setAppMatrixFrame(out)
        } catch (e: Throwable) {
            android.util.Log.w("oxzn", "glyph matrix frame failed", e)
            live = false
            state.value = "stopped after an error"
        }
    }

    /** a fresh matrix look for a new song */
    fun newSong(seed: Int) { look = ((seed % 4) + 4) % 4; for (i in rings.indices) rings[i] = -1f }
}
