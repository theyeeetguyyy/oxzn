package com.oxzn.app.play

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Taps the decoded PCM on its way to the speaker (no microphone permission),
 * keeps a short stereo ring, and turns it into features the visualisers use:
 * 48 log-spaced bands, bass / mid / high, loudness and a beat pulse.
 */
object Pulse {
    private const val RING = 1 shl 15
    private val ringL = FloatArray(RING)
    private val ringR = FloatArray(RING)
    @Volatile private var written = 0L
    @Volatile var sampleRate = 44100
    @Volatile private var lastFeedNanos = 0L

    /** How far the decoder runs ahead of what you actually hear. */
    var latencySec = 0.22f

    fun reset(sr: Int) {
        sampleRate = sr
    }

    /** Called on ExoPlayer's playback thread with interleaved PCM. */
    fun feed(buf: ByteBuffer, channels: Int, floatPcm: Boolean) {
        val b = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var w = written
        if (floatPcm) {
            val n = b.remaining() / 4 / channels
            for (i in 0 until n) {
                val l = b.float
                val r = if (channels > 1) b.float else l
                for (c in 2 until channels) b.float
                val idx = (w and (RING - 1).toLong()).toInt()
                ringL[idx] = l; ringR[idx] = r; w++
            }
        } else {
            val n = b.remaining() / 2 / channels
            for (i in 0 until n) {
                val l = b.short / 32768f
                val r = if (channels > 1) b.short / 32768f else l
                for (c in 2 until channels) b.short
                val idx = (w and (RING - 1).toLong()).toInt()
                ringL[idx] = l; ringR[idx] = r; w++
            }
        }
        written = w
        lastFeedNanos = System.nanoTime()
    }

    const val N = 1024
    const val BANDS = 48
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
    private val mag = FloatArray(N / 2)
    private var avgBass = 0.02f
    private var lastBeatNanos = 0L
    // anchor between decoder position and wall clock, so reads move smoothly between bursts
    private var anchorWritten = 0L
    private var anchorNanos = 0L

    class Frame {
        val bands = FloatArray(BANDS)
        val peaks = FloatArray(BANDS)
        val wave = FloatArray(256)
        val left = FloatArray(256)
        val right = FloatArray(256)
        var bass = 0f; var mid = 0f; var high = 0f; var level = 0f
        var beat = 0f
        var beats = 0
        var energy = 0f // slow loudness envelope 0..1
        var silent = true
    }

    /** Fill [f] with the features of what is audible right now. */
    @Synchronized
    fun analyze(f: Frame, playing: Boolean, calm: Boolean) {
        val now = System.nanoTime()
        val w = written
        // Decoder writes in bursts; follow it with a wall-clock estimate.
        if (w != anchorWritten) { anchorWritten = w; anchorNanos = lastFeedNanos }
        val since = ((now - anchorNanos) / 1e9 * sampleRate).toLong().coerceIn(0, sampleRate / 4L)
        val head = anchorWritten + since - (latencySec * sampleRate).toLong()
        val fresh = playing && now - lastFeedNanos < 1_500_000_000L && head > N
        if (!fresh) {
            decay(f, 0.86f)
            f.silent = true
            return
        }
        f.silent = false
        val start = head - N
        var rms = 0f
        for (i in 0 until N) {
            val idx = ((start + i) and (RING - 1).toLong()).toInt()
            val m = (ringL[idx] + ringR[idx]) * 0.5f
            re[i] = m * win[i]; im[i] = 0f
            rms += m * m
        }
        for (i in 0 until 256) {
            val idx = ((start + N - 512 + i * 2) and (RING - 1).toLong()).toInt()
            f.left[i] = ringL[idx]; f.right[i] = ringR[idx]
            f.wave[i] = (ringL[idx] + ringR[idx]) * 0.5f
        }
        fft(re, im)
        for (k in 0 until N / 2) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])

        // log-spaced bands from ~35 Hz to ~16 kHz
        val nyq = sampleRate / 2f
        val lo = ln(35f); val hi = ln(16000f)
        for (b in 0 until BANDS) {
            val f0 = kotlin.math.exp(lo + (hi - lo) * b / BANDS)
            val f1 = kotlin.math.exp(lo + (hi - lo) * (b + 1) / BANDS)
            val k0 = (f0 / nyq * (N / 2)).toInt().coerceIn(1, N / 2 - 1)
            val k1 = max(k0 + 1, (f1 / nyq * (N / 2)).toInt().coerceIn(1, N / 2))
            var s = 0f
            for (k in k0 until k1) s = max(s, mag[k])
            // dB-ish, with a gentle tilt so highs aren't invisible
            val v = ((20 * kotlin.math.log10(s + 1e-6f) + 34 + b * 0.55f) / 52f).coerceIn(0f, 1f)
            val prev = f.bands[b]
            f.bands[b] = if (v > prev) prev + (v - prev) * 0.6f else prev * 0.86f + v * 0.14f
            f.peaks[b] = if (f.bands[b] > f.peaks[b]) f.bands[b] else f.peaks[b] - 0.008f
        }
        fun avg(a: Int, b: Int): Float { var s = 0f; for (i in a until b) s += f.bands[i]; return s / (b - a) }
        val bass = avg(0, 9); val mid = avg(9, 30); val high = avg(30, BANDS)
        f.bass = f.bass * 0.5f + bass * 0.5f
        f.mid = f.mid * 0.6f + mid * 0.4f
        f.high = f.high * 0.6f + high * 0.4f
        val lvl = min(1f, sqrt(rms / N) * 3.2f)
        f.level = f.level * 0.6f + lvl * 0.4f
        f.energy = f.energy * 0.985f + lvl * 0.015f

        // beat: bass jumping clearly above its running average, with a refractory gap
        avgBass = avgBass * 0.96f + bass * 0.04f
        val gapOk = now - lastBeatNanos > 230_000_000L
        if (gapOk && bass > avgBass * 1.28f + 0.035f && bass > 0.22f) {
            lastBeatNanos = now
            f.beats++
            f.beat = if (calm) 0.35f else 1f
        } else {
            f.beat *= if (calm) 0.82f else 0.88f
        }
    }

    private fun decay(f: Frame, k: Float) {
        for (i in 0 until BANDS) { f.bands[i] *= k; f.peaks[i] = max(0f, f.peaks[i] - 0.01f) }
        for (i in 0 until 256) { f.wave[i] *= k; f.left[i] *= k; f.right[i] *= k }
        f.bass *= k; f.mid *= k; f.high *= k; f.level *= k; f.beat *= k; f.energy *= 0.995f
    }

    private fun fft(x: FloatArray, y: FloatArray) {
        val n = x.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = x[i]; x[i] = x[j]; x[j] = t
                t = y[i]; y[i] = y[j]; y[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = x[b] * cr - y[b] * ci
                    val ti = x[b] * ci + y[b] * cr
                    x[b] = x[a] - tr; y[b] = y[a] - ti
                    x[a] += tr; y[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
