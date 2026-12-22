package com.oxzn.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Every sound in oxzn is synthesized on the phone the first time it runs
 * (FM bells, sub thumps, filtered noise, a small Schroeder reverb), so there
 * are no stock sample files and nothing licensed.
 */
object Sfx {
    private const val SR = 44100
    private const val VERSION = 3
    private var pool: SoundPool? = null
    private val ids = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile var enabled = true
    private var audio: AudioManager? = null

    // A minor pentatonic, low to high: hovering slots plays a little melody.
    private val scale = doubleArrayOf(440.0, 523.25, 587.33, 659.25, 783.99, 880.0, 1046.5)

    fun init(ctx: Context) {
        enabled = Prefs(ctx).sound
        audio = ctx.getSystemService(AudioManager::class.java)
        CoroutineScope(Dispatchers.Default).launch {
            val dir = File(ctx.cacheDir, "sfx$VERSION").apply { mkdirs() }
            val sounds = linkedMapOf<String, () -> FloatArray>(
                "tap" to ::tap, "grab" to ::grab, "drop" to ::drop, "done" to ::done, "nope" to ::nope,
                "on" to { blip(880.0, 1318.5) }, "off" to { blip(1318.5, 659.25) },
                "whoosh" to ::whoosh, "ping" to ::ping, "cancel" to ::cancel, "chip" to ::chip,
            )
            scale.forEachIndexed { i, f -> sounds["tick$i"] = { tick(f) } }
            for ((name, gen) in sounds) {
                val f = File(dir, "$name.wav")
                if (!f.exists() || f.length() < 100) runCatching { writeWav(f, gen()) }
            }
            val p = SoundPool.Builder()
                .setMaxStreams(10)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                ).build()
            // A cold device can time out decoding the first file; retry any that fail.
            val retried = HashSet<String>()
            p.setOnLoadCompleteListener { sp, sampleId, status ->
                if (status != 0) {
                    val name = ids.entries.firstOrNull { it.value == sampleId }?.key ?: return@setOnLoadCompleteListener
                    if (retried.add(name)) ids[name] = sp.load(File(dir, "$name.wav").absolutePath, 1)
                }
            }
            for (name in sounds.keys) ids[name] = p.load(File(dir, "$name.wav").absolutePath, 1)
            pool = p
        }
    }

    /** Respects the in-app switch and the phone's silent / vibrate mode. */
    fun play(name: String, vol: Float = 1f, rate: Float = 1f) {
        if (!enabled) return
        if (name == "whoosh") return  // retired: too loud and annoying
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val p = pool ?: return
        val id = ids[name] ?: return
        // quiet by design: UI sounds sit far under the music, quieter still while a song plays
        val v = vol * (if (com.oxzn.app.play.Hub.playing.value) 0.12f else 0.3f)
        p.play(id, v, v, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    /** Slot hover: position in the column picks the note; video sits a fifth higher. */
    fun tick(index: Int, video: Boolean) =
        play("tick${index.coerceIn(0, scale.size - 1)}", 0.55f, if (video) 1.4983f else 1f)

    /* ---------------------------------------------------------------- synthesis */

    private fun buf(sec: Double) = FloatArray((sec * SR).toInt())
    private fun t(i: Int) = i.toDouble() / SR

    /** Sub thump + glassy FM ping + a click. */
    private fun tap(): FloatArray {
        val o = buf(0.5)
        var ph = 0.0
        for (i in o.indices) {
            val s = t(i)
            val f = 48 + 110 * exp(-s * 38)
            ph += 2 * PI * f / SR
            val sub = sin(ph) * exp(-s * 14)
            val mod = sin(2 * PI * 1320 * 1.41 * s) * 2.4 * exp(-s * 18)
            val ping = sin(2 * PI * 1320 * s + mod) * exp(-s * 11) * 0.22
            val click = if (i < SR / 250) (Random.nextDouble() * 2 - 1) * (1 - i / (SR / 250.0)) * 0.5 else 0.0
            o[i] = (sub * 0.9 + ping + click).toFloat()
        }
        return finish(reverb(o, 0.14, 0.4), 0.85)
    }

    /** Wooden marimba-ish note with a soft attack click. */
    private fun tick(f: Double): FloatArray {
        val o = buf(0.22)
        for (i in o.indices) {
            val s = t(i)
            val body = sin(2 * PI * f * s) * exp(-s * 26) + sin(2 * PI * f * 3.93 * s) * 0.32 * exp(-s * 70)
            val att = 1 - exp(-s * 2200)
            o[i] = (body * att).toFloat()
        }
        return finish(reverb(o, 0.12, 0.25), 0.8)
    }

    /** Lift: noise sweeping up through a resonant band + a rising blip. */
    private fun grab(): FloatArray {
        val o = buf(0.32)
        val bp = Bandpass()
        for (i in o.indices) {
            val s = t(i)
            val env = (s / 0.05).coerceAtMost(1.0) * exp(-s * 9)
            val n = bp.next(Random.nextDouble() * 2 - 1, 500 + 5000 * (s / 0.32), 4.0)
            val blip = sin(2 * PI * (620 + 900 * s / 0.32) * s) * exp(-s * 20) * 0.35
            o[i] = (n * env * 0.9 + blip).toFloat()
        }
        return finish(o, 0.7)
    }

    /** Commit: sub drop + a bright A-major stab that closes like a filter. */
    private fun drop(): FloatArray {
        val o = buf(0.9)
        var ph = 0.0
        val notes = doubleArrayOf(110.0, 220.0, 277.18, 329.63, 440.0)
        for (i in o.indices) {
            val s = t(i)
            val f = 38 + 70 * exp(-s * 20)
            ph += 2 * PI * f / SR
            val sub = sin(ph) * exp(-s * 6) * 1.1
            val bright = 0.9 * exp(-s * 9) + 0.1
            var chord = 0.0
            for ((k, n) in notes.withIndex()) {
                for (h in 1..6) {
                    val amp = (1.0 / h) * bright.pow(h - 1.0)
                    chord += sin(2 * PI * n * h * s + k) * amp
                }
            }
            chord *= exp(-s * 5.5) * 0.16 * (1 - exp(-s * 900))
            o[i] = (sub + chord).toFloat()
        }
        return finish(reverb(o, 0.24, 0.9), 0.92)
    }

    /** Download finished: four FM bell notes climbing, with a long tail. */
    private fun done(): FloatArray {
        val o = buf(1.6)
        val notes = doubleArrayOf(659.25, 880.0, 1108.73, 1318.51)
        notes.forEachIndexed { k, f ->
            val start = (k * 0.075 * SR).toInt()
            for (i in start until o.size) {
                val s = t(i - start)
                val idx = 2.2 * exp(-s * 6)
                val v = sin(2 * PI * f * s + idx * sin(2 * PI * f * 3.5 * s)) * exp(-s * (3.2 + k * 0.4))
                o[i] += (v * (0.9 - k * 0.12)).toFloat()
            }
        }
        return finish(reverb(o, 0.32, 1.2), 0.8)
    }

    /** Error: two detuned saws sliding down through a closing lowpass. */
    private fun nope(): FloatArray {
        val o = buf(0.55)
        val lp = OnePole()
        var p1 = 0.0
        var p2 = 0.0
        for (i in o.indices) {
            val s = t(i)
            val f = 170 * exp(-s * 1.6)
            p1 += f / SR; p2 += (f * 1.012) / SR
            val saw = ((p1 % 1.0) * 2 - 1) + ((p2 % 1.0) * 2 - 1)
            val cut = 2600 * exp(-s * 5) + 200
            val v = lp.next(saw, cut) * (1 - exp(-s * 500)) * exp(-s * 4.5)
            o[i] = v.toFloat()
        }
        return finish(reverb(o, 0.1, 0.3), 0.75)
    }

    private fun blip(a: Double, b: Double): FloatArray {
        val o = buf(0.12)
        var ph = 0.0
        for (i in o.indices) {
            val s = t(i)
            val f = if (s < 0.045) a else b
            ph += 2 * PI * f / SR
            val env = if (s < 0.045) exp(-s * 60) else exp(-(s - 0.045) * 45)
            o[i] = (sin(ph) * env + sin(ph * 2) * env * 0.15).toFloat()
        }
        return finish(o, 0.55)
    }

    private fun whoosh(): FloatArray {
        val o = buf(0.42)
        val bp = Bandpass()
        for (i in o.indices) {
            val s = t(i)
            val x = s / 0.42
            val env = sin(PI * x).pow(1.6)
            val fc = 300 + 3800 * sin(PI * x)
            o[i] = (bp.next(Random.nextDouble() * 2 - 1, fc, 2.2) * env).toFloat()
        }
        return finish(o, 0.6)
    }

    /** Sonar ping with two echoes, for "listening…". */
    private fun ping(): FloatArray {
        val o = buf(0.9)
        for (echo in 0..2) {
            val start = (echo * 0.16 * SR).toInt()
            val g = 0.7.pow(echo.toDouble()) * (if (echo == 0) 1.0 else 0.6)
            for (i in start until o.size) {
                val s = t(i - start)
                o[i] += (sin(2 * PI * 1567.98 * s) * exp(-s * 16) * (1 - exp(-s * 3000)) * g).toFloat()
            }
        }
        return finish(reverb(o, 0.2, 0.5), 0.5)
    }

    private fun cancel(): FloatArray {
        val o = buf(0.2)
        for (i in o.indices) {
            val s = t(i)
            val f = if (s < 0.06) 784.0 else 523.25
            val ss = if (s < 0.06) s else s - 0.06
            o[i] = (sin(2 * PI * f * s) * exp(-ss * 40)).toFloat()
        }
        return finish(o, 0.5)
    }

    private fun chip(): FloatArray {
        val o = buf(0.06)
        val bp = Bandpass()
        for (i in o.indices) {
            val s = t(i)
            o[i] = (bp.next(Random.nextDouble() * 2 - 1, 3200.0, 6.0) * exp(-s * 120) + sin(2 * PI * 2093 * s) * exp(-s * 90) * 0.3).toFloat()
        }
        return finish(o, 0.45)
    }

    /* ---------------------------------------------------------------- dsp bits */

    private class OnePole {
        var z = 0.0
        fun next(x: Double, fc: Double): Double {
            val a = exp(-2 * PI * fc / SR)
            z = x * (1 - a) + z * a
            return z
        }
    }

    /** State-variable band-pass. */
    private class Bandpass {
        var low = 0.0; var band = 0.0
        fun next(x: Double, fc: Double, q: Double): Double {
            val f = 2 * sin(PI * (fc.coerceAtMost(SR / 6.0)) / SR)
            val high = x - low - band / q
            band += f * high
            low += f * band
            return band
        }
    }

    /** Small Schroeder reverb: 4 damped combs into 2 allpasses. */
    private fun reverb(x: FloatArray, wet: Double, tail: Double): FloatArray {
        val n = x.size + (tail * SR).toInt()
        val out = FloatArray(n)
        val combMs = doubleArrayOf(29.7, 37.1, 41.1, 43.7)
        val rev = DoubleArray(n)
        for (ms in combMs) {
            val d = (ms * SR / 1000).toInt()
            val line = DoubleArray(d)
            var idx = 0
            var damp = 0.0
            for (i in 0 until n) {
                val inp = if (i < x.size) x[i].toDouble() else 0.0
                val y = line[idx]
                damp = y * 0.6 + damp * 0.4
                line[idx] = inp + damp * 0.8
                idx = (idx + 1) % d
                rev[i] += y * 0.25
            }
        }
        for ((ms, g) in listOf(5.0 to 0.7, 1.7 to 0.7)) {
            val d = (ms * SR / 1000).toInt().coerceAtLeast(1)
            val line = DoubleArray(d)
            var idx = 0
            for (i in 0 until n) {
                val buf = line[idx]
                val y = -g * rev[i] + buf
                line[idx] = rev[i] + g * y
                idx = (idx + 1) % d
                rev[i] = y
            }
        }
        for (i in 0 until n) out[i] = ((if (i < x.size) x[i] else 0f) + (rev[i] * wet)).toFloat()
        return out
    }

    /** Fade the tail, then normalise to [peak]. */
    private fun finish(x: FloatArray, peak: Double): FloatArray {
        val fade = (0.02 * SR).toInt().coerceAtMost(x.size)
        for (k in 0 until fade) x[x.size - 1 - k] *= k / fade.toFloat()
        var m = 0f
        for (v in x) m = maxOf(m, abs(v))
        if (m > 0f) { val g = (peak / m).toFloat(); for (i in x.indices) x[i] *= g }
        return x
    }

    private fun writeWav(f: File, x: FloatArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        DataOutputStream(FileOutputStream(tmp).buffered()).use { o ->
            val dataLen = x.size * 2
            fun i32(v: Int) { o.write(v and 0xff); o.write(v shr 8 and 0xff); o.write(v shr 16 and 0xff); o.write(v shr 24 and 0xff) }
            fun i16(v: Int) { o.write(v and 0xff); o.write(v shr 8 and 0xff) }
            o.writeBytes("RIFF"); i32(36 + dataLen); o.writeBytes("WAVE")
            o.writeBytes("fmt "); i32(16); i16(1); i16(1); i32(SR); i32(SR * 2); i16(2); i16(16)
            o.writeBytes("data"); i32(dataLen)
            for (v in x) i16((v.coerceIn(-1f, 1f) * 32767).toInt())
        }
        tmp.renameTo(f)
    }
}
