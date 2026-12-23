package com.oxzn.app.play

import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphMatrixManager
import com.nothing.ketchum.GlyphToy
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.PI

/**
 * oxzn as a Glyph Toy on the back of a Nothing phone (Phone (3), Phone (4a) Pro).
 * Pick it in Settings > Glyph Interface. While a song plays it shows the song's shape
 * (its loudness across the whole track) inside a ring that fills as the song goes.
 * With nothing playing it shows the oxzn mark. As an always-on toy it redraws once a minute.
 */
class OxToy : Service() {
    private var gm: GlyphMatrixManager? = null
    private var ready = false
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            // screen off, the phone's own once-a-minute nudge is enough; screen on, every 2 s
            val on = getSystemService(android.os.PowerManager::class.java)?.isInteractive ?: true
            if (on) draw()
            main.postDelayed(this, if (on) 2000 else 15_000)
        }
    }

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what == GlyphToy.MSG_GLYPH_TOY) {
                val ev = msg.data?.getString(GlyphToy.MSG_GLYPH_TOY_DATA)
                if (ev == GlyphToy.EVENT_AOD || ev == GlyphToy.EVENT_CHANGE) draw()
            } else super.handleMessage(msg)
        }
    }
    private val messenger = Messenger(handler)

    override fun onBind(intent: Intent?): IBinder {
        runCatching {
            val m = GlyphMatrixManager.getInstance(applicationContext)
            gm = m
            m.init(object : GlyphMatrixManager.Callback {
                override fun onServiceConnected(componentName: ComponentName) {
                    runCatching { m.register(if (Common.is23112()) Glyph.DEVICE_23112 else Glyph.DEVICE_25111p) }
                    ready = true
                    draw()
                    main.post(tick)
                }
                override fun onServiceDisconnected(componentName: ComponentName) { ready = false }
            })
        }
        return messenger.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        main.removeCallbacks(tick)
        ready = false
        runCatching { gm?.turnOff() }
        runCatching { gm?.unInit() }
        gm = null
        return false
    }

    private fun draw() {
        val m = gm ?: return
        if (!ready) return
        val len = runCatching { Common.getDeviceMatrixLength() }.getOrDefault(13).takeIf { it > 0 } ?: 13
        val out = IntArray(len * len)
        val c = (len - 1) / 2f
        val t = Now.track
        val map = Sonic.of(t?.uri)
        if (t != null && Now.playing) {
            val frac = if (Now.durMs > 0) (Now.posMs.toFloat() / Now.durMs).coerceIn(0f, 1f) else 0f
            for (y in 0 until len) for (x in 0 until len) {
                val r = hypot(x - c, y - c)
                // the ring: fills clockwise from the top as the song plays
                if (r > c - 0.9f && r <= c + 0.5f) {
                    var a = (atan2((x - c).toDouble(), -(y - c).toDouble()) / (2 * PI)).toFloat()
                    if (a < 0) a += 1f
                    out[y * len + x] = if (a <= frac) 4095 else 500
                }
            }
            // inside: the song's loudness across the whole track, as columns
            val inner = len - 4
            for (i in 0 until inner) {
                val x = 2 + i
                val v = map?.let { mp -> mp.env[(i * (Sonic.POINTS - 1)) / (inner - 1).coerceAtLeast(1)] } ?: 0.4f
                val h = (v * (inner - 1)).toInt().coerceAtLeast(1)
                val played = i.toFloat() / inner <= frac
                for (k in 0 until h) {
                    val y = len - 3 - k
                    if (y >= 2) out[y * len + x] = if (played) 3200 else 900
                }
            }
        } else {
            // the oxzn mark: an o with a slash through it
            for (y in 0 until len) for (x in 0 until len) {
                val r = hypot(x - c, y - c)
                val ring = r > c * 0.45f && r < c * 0.75f
                val slash = kotlin.math.abs((x - c) + (y - c)) < 0.8f && r < c * 0.95f
                if (ring || slash) out[y * len + x] = 2600
            }
        }
        runCatching { m.setMatrixFrame(out) }
    }
}
