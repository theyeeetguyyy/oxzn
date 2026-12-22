package com.oxzn.app.play

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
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
    @Volatile var written = 0L
        private set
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

        // ---- six-band split, each with its own envelope and its own loudness memory
        /** sub, bass, low-mid, mid, high-mid, air: 0..1, normalised per song */
        val six = FloatArray(6)
        internal val sixMax = FloatArray(6) { 1e-4f }
        internal val sixPrev = FloatArray(6)
        internal val fluxAvg = FloatArray(3)
        internal val fluxVar = FloatArray(3) { 0.01f }
        internal val lastOnset = LongArray(3)
        /** onset impulses that jump to 1 and decay: kick, snare, hat */
        var kick = 0f; var snare = 0f; var hat = 0f
        internal var kickT = 0f; internal var snareT = 0f; internal var hatT = 0f
        /** time that runs faster with the bass / mids / highs; use these instead of time * level so nothing jumps */
        var bT = 0f; var mT = 0f; var hT = 0f
        internal var lastNanos = 0L
        var kicks = 0; var snares = 0; var hats = 0
        /** tempo from the spacing of kicks, and where we are inside the current beat (0..1) */
        var bpm = 0f; var phase = 0f
        internal val kickTimes = LongArray(16)
        internal var kickHead = 0
        internal var lastKickNanos = 0L
    }

    // band edges in Hz for the six-way split
    private val sixEdges = floatArrayOf(20f, 60f, 250f, 500f, 2000f, 6000f, 16000f)
    // attack (rise) and release (fall) per band: lows move heavy, highs move fast
    private val atk = floatArrayOf(0.3f, 0.32f, 0.35f, 0.38f, 0.45f, 0.5f)
    private val rel = floatArrayOf(0.05f, 0.06f, 0.07f, 0.08f, 0.1f, 0.12f)

    private fun sixBands(f: Frame, now: Long, calm: Boolean) {
        val nyq = sampleRate / 2f
        val raw = FloatArray(6)
        for (b in 0 until 6) {
            val k0 = (sixEdges[b] / nyq * (N / 2)).toInt().coerceIn(1, N / 2 - 1)
            val k1 = max(k0 + 1, (sixEdges[b + 1] / nyq * (N / 2)).toInt().coerceIn(2, N / 2))
            var e = 0f
            for (k in k0 until k1) e += mag[k] * mag[k]
            raw[b] = sqrt(e / (k1 - k0))
        }
        val norm = FloatArray(6)
        for (b in 0 until 6) {
            // adaptive normalisation: remember this song's loudest moments, slowly forget
            f.sixMax[b] = max(raw[b], f.sixMax[b] * 0.9993f).coerceAtLeast(1e-4f)
            norm[b] = (raw[b] / f.sixMax[b]).coerceIn(0f, 1f)
            val prev = f.six[b]
            f.six[b] = if (norm[b] > prev) prev + (norm[b] - prev) * atk[b] else prev + (norm[b] - prev) * rel[b]
        }
        // onsets from positive spectral flux, each against its own running mean + deviation
        val flux = floatArrayOf(
            max(0f, norm[0] - f.sixPrev[0]) + max(0f, norm[1] - f.sixPrev[1]),          // kick: sub + bass
            max(0f, norm[2] - f.sixPrev[2]) + max(0f, norm[3] - f.sixPrev[3]) * 1.2f +
                max(0f, norm[4] - f.sixPrev[4]) * 0.8f,                                        // snare: body + crack
            max(0f, norm[5] - f.sixPrev[5]) * 1.5f + max(0f, norm[4] - f.sixPrev[4]) * 0.3f, // hats: air
        )
        for (b in 0 until 6) f.sixPrev[b] = norm[b]
        val gaps = longArrayOf(340_000_000L, 260_000_000L, 90_000_000L)
        val k = floatArrayOf(1.6f, 1.8f, 1.7f)
        for (i in 0 until 3) {
            val d = flux[i] - f.fluxAvg[i]
            val hit = d > k[i] * sqrt(f.fluxVar[i]) + 0.04f && now - f.lastOnset[i] > gaps[i]
            f.fluxAvg[i] += (flux[i] - f.fluxAvg[i]) * 0.05f
            f.fluxVar[i] += (d * d - f.fluxVar[i]) * 0.05f
            if (hit) {
                f.lastOnset[i] = now
                val amp = if (calm) 0.35f else 0.9f
                when (i) {
                    0 -> { f.kickT = amp; f.kicks++; tempo(f, now) }
                    1 -> { f.snareT = amp * 0.8f; f.snares++ }
                    else -> { f.hatT = amp * 0.7f; f.hats++ }
                }
            }
        }
        // hits ease in over a couple of frames and ease out, so nothing snaps
        f.kick += (f.kickT - f.kick) * 0.45f; f.kickT *= if (calm) 0.84f else 0.88f
        f.snare += (f.snareT - f.snare) * 0.45f; f.snareT *= 0.85f
        f.hat += (f.hatT - f.hat) * 0.5f; f.hatT *= 0.8f
        if (f.bpm > 0f) {
            val period = 60f / f.bpm
            f.phase = (((now - f.lastKickNanos) / 1e9f) / period) % 1f
        }
    }

    private fun tempo(f: Frame, now: Long) {
        f.lastKickNanos = now
        f.kickTimes[f.kickHead % 16] = now
        f.kickHead++
        if (f.kickHead < 6) return
        // histogram of inter-onset intervals folded into 70..180 BPM
        val votes = FloatArray(111)
        val n = min(16, f.kickHead)
        for (a in 0 until n) for (b in a + 1 until n) {
            val dt = abs(f.kickTimes[a] - f.kickTimes[b]) / 1e9f
            if (dt <= 0.2f || dt > 4f) continue
            var bpm = 60f / dt
            while (bpm < 70f) bpm *= 2f
            while (bpm > 180f) bpm /= 2f
            val i = (bpm - 70f).toInt().coerceIn(0, 110)
            votes[i] += 1f
            if (i > 0) votes[i - 1] += 0.5f
            if (i < 110) votes[i + 1] += 0.5f
        }
        var best = 0
        for (i in votes.indices) if (votes[i] > votes[best]) best = i
        if (votes[best] >= 2f) {
            val est = 70f + best
            f.bpm = if (f.bpm == 0f) est else f.bpm * 0.8f + est * 0.2f
        }
    }

    /** Fill [f] with the features of what is audible right now. */
    @Synchronized
    /** the sample position the shared spectrum was last computed for; callers in the same few ms reuse it */
    private var magHead = Long.MIN_VALUE

    // the player service, the screen, the notification and the Glyphs all ask for frames, from different
    // threads; the FFT buffers are shared, so one caller at a time, and the spectrum is reused within a block
    @Synchronized
    fun analyze(f: Frame, playing: Boolean, calm: Boolean) {
        val now = System.nanoTime()
        val w = written
        // Decoder writes in bursts; follow it with a wall-clock estimate.
        if (w != anchorWritten) { anchorWritten = w; anchorNanos = lastFeedNanos }
        val since = ((now - anchorNanos) / 1e9 * sampleRate).toLong().coerceIn(0, sampleRate / 4L)
        val head = (anchorWritten + since - (latencySec * sampleRate).toLong()) and 255L.inv()
        val fresh = playing && now - lastFeedNanos < 1_500_000_000L && head > N
        if (!fresh) {
            decay(f, 0.86f)
            f.silent = true
            return
        }
        f.silent = false
        val start = head - N
        var rms = 0f
        val reuse = head == magHead
        for (i in 0 until N) {
            val idx = ((start + i) and (RING - 1).toLong()).toInt()
            val m = (ringL[idx] + ringR[idx]) * 0.5f
            if (!reuse) { re[i] = m * win[i]; im[i] = 0f }
            rms += m * m
        }
        for (i in 0 until 256) {
            val idx = ((start + N - 512 + i * 2) and (RING - 1).toLong()).toInt()
            f.left[i] = ringL[idx]; f.right[i] = ringR[idx]
            f.wave[i] = (ringL[idx] + ringR[idx]) * 0.5f
        }
        if (!reuse) {
            fft(re, im)
            for (k in 0 until N / 2) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            magHead = head
        }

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
            f.bands[b] = if (v > prev) prev + (v - prev) * 0.35f else prev * 0.91f + v * 0.09f
            f.peaks[b] = if (f.bands[b] > f.peaks[b]) f.bands[b] else f.peaks[b] - 0.008f
        }
        fun avg(a: Int, b: Int): Float { var s = 0f; for (i in a until b) s += f.bands[i]; return s / (b - a) }
        val bass = avg(0, 9); val mid = avg(9, 30); val high = avg(30, BANDS)
        f.bass = f.bass * 0.78f + bass * 0.22f
        f.mid = f.mid * 0.82f + mid * 0.18f
        f.high = f.high * 0.82f + high * 0.18f
        val lvl = min(1f, sqrt(rms / N) * 3.2f)
        f.level = f.level * 0.8f + lvl * 0.2f
        f.energy = f.energy * 0.985f + lvl * 0.015f

        sixBands(f, now, calm)
        // "beat" stays as the kick impulse for everything that already listens to it
        f.beat = f.kick
        f.beats = f.kicks
        f.high = f.high * 0.5f + (f.six[4] + f.six[5]) * 0.25f
        val dt = if (f.lastNanos == 0L) 0f else ((now - f.lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        f.lastNanos = now
        f.bT += f.bass * dt; f.mT += f.mid * dt; f.hT += f.high * dt
    }

    private fun decay(f: Frame, k: Float) {
        for (i in 0 until BANDS) { f.bands[i] *= k; f.peaks[i] = max(0f, f.peaks[i] - 0.01f) }
        for (i in 0 until 256) { f.wave[i] *= k; f.left[i] *= k; f.right[i] *= k }
        f.bass *= k; f.mid *= k; f.high *= k; f.level *= k; f.beat *= k; f.energy *= 0.995f
        for (i in 0 until 6) f.six[i] *= k
        f.kick *= k; f.snare *= k; f.hat *= k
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

    /** make a frame hit harder (k > 1) or softer (k < 1) for the visuals; the integrated times stay as they are */
    fun boost(f: Frame, k: Float) {
        if (k == 1f) return
        fun b(x: Float) = (x * k).coerceIn(0f, 1.3f)
        for (i in 0 until BANDS) f.bands[i] = b(f.bands[i])
        for (i in 0 until 6) f.six[i] = b(f.six[i])
        f.bass = b(f.bass); f.mid = b(f.mid); f.high = b(f.high); f.level = b(f.level)
        f.beat = b(f.beat); f.energy = b(f.energy)
        f.kick = b(f.kick); f.snare = b(f.snare); f.hat = b(f.hat)
    }
}
