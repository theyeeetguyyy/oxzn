package com.oxzn.app.play

import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphFrame
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Nothing phone Glyph lights, driven by the music.
 * Kick lights zone A, snare zone B, hats/air zone C, and the progress strip
 * shows how loud the song is right now. Nothing only lets an app drive the
 * Glyphs while it's on screen, so this runs while oxzn is open.
 */
object Glyphs {
    /** "off", "connecting", "on", or a short reason it can't run */
    val state = MutableStateFlow("off")
    private var gm: GlyphManager? = null
    private var device: String? = null
    @Volatile private var live = false
    private var lastSig = ""
    private var lastAt = 0L

    fun isNothing() = Build.MANUFACTURER.equals("Nothing", true) || Build.BRAND.equals("Nothing", true)

    fun start(ctx: Context) {
        if (gm != null) return
        if (!isNothing()) { state.value = "not a Nothing phone"; return }
        if (Build.VERSION.SDK_INT < 34) { state.value = "needs Android 14 or newer"; return }
        state.value = "connecting"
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
                            Common.is25111p() -> Glyph.DEVICE_25111p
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

    fun stop() {
        val m = gm ?: return
        live = false
        runCatching { m.turnOff() }
        runCatching { m.closeSession() }
        runCatching { m.unInit() }
        gm = null
        if (state.value == "on" || state.value == "connecting") state.value = "off"
    }

    /** called ~15x a second from the player screen */
    fun show(f: Pulse.Frame, playing: Boolean) {
        val m = gm ?: return
        if (!live) return
        try {
            if (!playing || f.silent) {
                if (lastSig != "off") { m.turnOff(); lastSig = "off" }
                return
            }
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
}
