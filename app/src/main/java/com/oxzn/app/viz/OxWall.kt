package com.oxzn.app.viz

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.oxzn.app.Prefs
import com.oxzn.app.play.Art
import com.oxzn.app.play.Now
import com.oxzn.app.play.Pulse
import com.oxzn.app.ui.display

/**
 * Live wallpaper: the same engines as the player, drawn behind your home screen.
 * It follows the engine you picked in oxzn and listens to the music oxzn plays.
 */
class OxWall : WallpaperService() {
    override fun onCreateEngine(): Engine = Wall()

    inner class Wall : Engine() {
        private val thread = HandlerThread("oxzn-wall").apply { start() }
        private val h = Handler(thread.looper)
        private var visible = false
        private val frame = Pulse.Frame()
        private val state = VizState()
        private val cds = CanvasDrawScope()
        private val density = Density(this@OxWall)
        private val measurer = TextMeasurer(createFontFamilyResolver(this@OxWall), density, LayoutDirection.Ltr)
        private val style = display(80.sp)
        private val t0 = System.nanoTime()
        private val prefs = Prefs(this@OxWall)
        private var w = 1; private var hgt = 1
        private val painter: Any? = if (Build.VERSION.SDK_INT >= 33) GpuPainter(true) else null
        private var presetIdx = -1
        private var preset = Presets.all.first()
        private var lastPrefRead = 0L

        private val tick = object : Runnable {
            override fun run() {
                if (!visible) return
                drawOnce()
                h.postDelayed(this, if (Now.playing) 33L else 500L) // 30 fps with music, nearly still without
            }
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            h.removeCallbacks(tick)
            if (v) h.post(tick)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            w = width; hgt = height
            if (visible) { h.removeCallbacks(tick); h.post(tick) }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) { visible = false; h.removeCallbacks(tick) }

        override fun onDestroy() { visible = false; h.removeCallbacksAndMessages(null); thread.quitSafely() }

        private fun drawOnce() {
            val now = System.nanoTime()
            if (now - lastPrefRead > 2_000_000_000L) {
                lastPrefRead = now
                val i = prefs.viz
                if (i != presetIdx) {
                    presetIdx = i
                    val list = Presets.available(Gpu.ok)
                    preset = list[((i % list.size) + list.size) % list.size]
                }
            }
            val calm = prefs.calm
            val t = (now - t0) / 1e9f
            Pulse.analyze(frame, Now.playing, calm)
            if (frame.silent) fakeIdle(frame, t)
            val track = Now.track
            val ink = inkOf(preset, track)
            val holder = surfaceHolder
            val c = try { if (Build.VERSION.SDK_INT >= 26) holder.lockHardwareCanvas() else holder.lockCanvas() } catch (e: Throwable) { null } ?: return
            try {
                cds.draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(c), Size(w.toFloat(), hgt.toFloat())) {
                    val gp = painter
                    val drew = Build.VERSION.SDK_INT >= 33 && preset.base.gpu && gp is GpuPainter &&
                        gp.draw(this, preset, frame, t, ink, calm, Art.cover(track?.cover) ?: Covers.fallback(track, ink))
                    if (!drew) CanvasViz.draw(this, preset, frame, t, ink, state, calm, track?.title ?: "oxzn", measurer, style, null)
                }
            } catch (e: Throwable) {
                android.util.Log.w("oxzn", "wallpaper frame", e)
            } finally {
                runCatching { holder.unlockCanvasAndPost(c) }
            }
        }
    }
}
