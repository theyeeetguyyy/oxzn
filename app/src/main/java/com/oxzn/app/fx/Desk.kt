package com.oxzn.app.fx

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * oxzn's own mixing desk, running on the audio thread before the visualiser
 * listens: six-band EQ, stereo width, 8D orbit, crusher, small reverb, master gain.
 */
@UnstableApi
class Desk : BaseAudioProcessor() {
    private var ch = 2
    private var sr = 44100
    private var float = false

    // RBJ biquads: [band][channel] state, shared coefficients per band
    private val b0 = DoubleArray(6); private val b1 = DoubleArray(6); private val b2 = DoubleArray(6)
    private val a1 = DoubleArray(6); private val a2 = DoubleArray(6)
    private val z1 = Array(6) { DoubleArray(2) }; private val z2 = Array(6) { DoubleArray(2) }
    private var seenVersion = -1
    private val centers = doubleArrayOf(40.0, 125.0, 360.0, 1000.0, 3400.0, 10000.0)

    private var t = 0L
    private var gain = 1f
    private var holdL = 0f; private var holdR = 0f; private var holdN = 0
    private var rLp = 0f; private var rHp = 0f; private var rSeed = 22222; private var rCrackle = 0f

    // reverb: 4 combs + 2 allpasses per channel (Schroeder), sized at 44.1k
    private val combLen = intArrayOf(1116, 1188, 1277, 1356)
    private val apLen = intArrayOf(556, 441)
    private var combs = Array(2) { c -> Array(4) { FloatArray(combLen[it] + c * 23) } }
    private var combPos = Array(2) { IntArray(4) }
    private var aps = Array(2) { c -> Array(2) { FloatArray(apLen[it] + c * 11) } }
    private var apPos = Array(2) { IntArray(2) }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        ch = inputAudioFormat.channelCount
        sr = inputAudioFormat.sampleRate
        float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        seenVersion = -1
        return inputAudioFormat
    }

    private fun coeffs() {
        for (b in 0 until 6) {
            val g = if (Fx.eqOn) Fx.eq[b].toDouble() else 0.0
            val a = 10.0.pow(g / 40.0)
            val w0 = 2 * PI * centers[b] / sr
            val cw = cos(w0); val sw = sin(w0)
            val q = 0.9
            val alpha = sw / (2 * q)
            var nb0: Double; var nb1: Double; var nb2: Double; var na0: Double; var na1: Double; var na2: Double
            when (b) {
                0 -> { // low shelf
                    val sa = 2 * sqrt(a) * alpha
                    nb0 = a * ((a + 1) - (a - 1) * cw + sa); nb1 = 2 * a * ((a - 1) - (a + 1) * cw); nb2 = a * ((a + 1) - (a - 1) * cw - sa)
                    na0 = (a + 1) + (a - 1) * cw + sa; na1 = -2 * ((a - 1) + (a + 1) * cw); na2 = (a + 1) + (a - 1) * cw - sa
                }
                5 -> { // high shelf
                    val sa = 2 * sqrt(a) * alpha
                    nb0 = a * ((a + 1) + (a - 1) * cw + sa); nb1 = -2 * a * ((a - 1) + (a + 1) * cw); nb2 = a * ((a + 1) + (a - 1) * cw - sa)
                    na0 = (a + 1) - (a - 1) * cw + sa; na1 = 2 * ((a - 1) - (a + 1) * cw); na2 = (a + 1) - (a - 1) * cw - sa
                }
                else -> { // peaking
                    nb0 = 1 + alpha * a; nb1 = -2 * cw; nb2 = 1 - alpha * a
                    na0 = 1 + alpha / a; na1 = -2 * cw; na2 = 1 - alpha / a
                }
            }
            b0[b] = nb0 / na0; b1[b] = nb1 / na0; b2[b] = nb2 / na0; a1[b] = na1 / na0; a2[b] = na2 / na0
        }
    }

    private fun eqSample(x: Float, c: Int): Float {
        var y = x.toDouble()
        for (b in 0 until 6) {
            val out = b0[b] * y + z1[b][c]
            z1[b][c] = b1[b] * y - a1[b] * out + z2[b][c]
            z2[b][c] = b2[b] * y - a2[b] * out
            y = out
        }
        return y.toFloat()
    }

    private fun verb(x: Float, c: Int): Float {
        var s = 0f
        val cb = combs[c]; val cp = combPos[c]
        for (i in 0 until 4) {
            val buf = cb[i]; val p = cp[i]
            val o = buf[p]
            buf[p] = x + o * 0.82f
            cp[i] = if (p + 1 >= buf.size) 0 else p + 1
            s += o
        }
        s *= 0.25f
        val ab = aps[c]; val ap = apPos[c]
        for (i in 0 until 2) {
            val buf = ab[i]; val p = ap[i]
            val o = buf[p]
            val y = -s + o
            buf[p] = s + o * 0.5f
            ap[i] = if (p + 1 >= buf.size) 0 else p + 1
            s = y
        }
        return s
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        if (Fx.eqVersion != seenVersion) { seenVersion = Fx.eqVersion; coeffs() }
        val out = replaceOutputBuffer(bytes)
        val inb = inputBuffer.order(ByteOrder.nativeOrder())
        val frameBytes = (if (float) 4 else 2) * ch
        val frames = bytes / frameBytes
        val wide = Fx.wide; val orbit = Fx.orbit; val crush = Fx.crush; val space = Fx.space; val radio = Fx.radio
        val aLp = 1f - kotlin.math.exp(-2.0 * PI * 2800.0 / sr).toFloat()
        val aHp = 1f - kotlin.math.exp(-2.0 * PI * 350.0 / sr).toFloat()
        val target = Fx.master
        val holdEvery = 1 + (crush * 7).toInt()
        val steps = if (crush > 0.01f) 2f.pow(16 - crush * 11) else 0f
        for (f in 0 until frames) {
            var l = if (float) inb.float else inb.short / 32768f
            var r = if (ch > 1) (if (float) inb.float else inb.short / 32768f) else l
            val extra = ch - 2
            // keep extra channels as they are
            val extras = if (extra > 0) FloatArray(extra) { if (float) inb.float else inb.short / 32768f } else null

            l = eqSample(l, 0); if (ch > 1) r = eqSample(r, 1) else r = l

            if (wide > 0.001f) {
                val m = (l + r) * 0.5f; val s = (l - r) * 0.5f * (1f + wide * 2f)
                l = m + s; r = m - s
            }
            if (space > 0.001f) {
                val vl = verb(l * 0.3f, 0); val vr = verb(r * 0.3f, 1)
                l = l * (1f - space * 0.35f) + vl * space * 1.6f
                r = r * (1f - space * 0.35f) + vr * space * 1.6f
            }
            if (orbit > 0.001f) {
                val a = (t.toDouble() / sr * 2 * PI * 0.13).toFloat()
                val pan = sin(a) * orbit
                val mono = (l + r) * 0.5f
                val back = (1f - cos(a) * 0.5f * orbit)   // a little darker/quieter "behind" your head
                l = (l * (1f - orbit) + mono * orbit * (1f - pan)) * back
                r = (r * (1f - orbit) + mono * orbit * (1f + pan)) * back
            }
            if (radio > 0.001f) {
                // between stations: the song thins to an AM band and sinks under hiss and crackle
                val mono = (l + r) * 0.5f
                rLp += aLp * (mono - rLp); rHp += aHp * (rLp - rHp)
                val band = (rLp - rHp) * 1.8f
                rSeed = rSeed * 1103515245 + 12345
                val hiss = ((rSeed ushr 9) and 0xFFFF) / 32768f - 1f
                if (((rSeed ushr 3) and 0x3FFF) == 0) rCrackle = 0.6f
                rCrackle *= 0.97f
                val noise = hiss * 0.22f + rCrackle * (if (hiss > 0) 1f else -1f)
                val sig = band * (1f - radio * 0.85f)
                l = l * (1f - radio) + (sig + noise * radio) * radio
                r = r * (1f - radio) + (sig + noise * radio) * radio
            }
            if (steps > 0f) {
                if (holdN++ % holdEvery == 0) { holdL = l; holdR = r }
                l = (holdL * steps).toInt() / steps; r = (holdR * steps).toInt() / steps
            }
            gain += (target - gain) * 0.0005f
            l *= gain; r *= gain
            // soft clip so boosts never crackle
            l = if (l > 1f || l < -1f) l / (1f + kotlin.math.abs(l) - 1f) else l
            r = if (r > 1f || r < -1f) r / (1f + kotlin.math.abs(r) - 1f) else r

            if (float) { out.putFloat(l); if (ch > 1) out.putFloat(r) }
            else { out.putShort((l.coerceIn(-1f, 1f) * 32767).toInt().toShort()); if (ch > 1) out.putShort((r.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
            extras?.forEach { if (float) out.putFloat(it) else out.putShort((it * 32767).toInt().toShort()) }
            t++
        }
        // any trailing partial frame
        while (inb.hasRemaining()) out.put(inb.get())
        out.flip()
    }

    override fun onFlush() {
        for (b in 0 until 6) { z1[b].fill(0.0); z2[b].fill(0.0) }
        combs.forEach { a -> a.forEach { it.fill(0f) } }
        aps.forEach { a -> a.forEach { it.fill(0f) } }
    }
}
