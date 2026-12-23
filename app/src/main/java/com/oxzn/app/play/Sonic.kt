package com.oxzn.app.play

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * oxzn listens to each whole song once, ahead of time, and keeps a map of it:
 * how loud it is everywhere, where the bass lives, its tempo, its hottest
 * stretch (the hook) and where it drops. The player uses the map to see the
 * future: the time bar shows the song's shape, the visuals brace before a drop,
 * the tuner lands on each song's best part.
 */
object Sonic {
    const val POINTS = 240

    class SongMap(
        val durMs: Long,
        /** loudness across the song, 0..1, [POINTS] long */
        val env: FloatArray,
        /** how much of that is bass, 0..1 */
        val low: FloatArray,
        val bpm: Float,
        /** where the hottest 20 seconds start */
        val hookMs: Long,
        /** where the song slams back in after a quieter stretch */
        val drops: List<Long>,
        /** where its sections change */
        val sections: List<Long>,
        /** overall loudness and brightness, 0..1, for sorting the crate by sound */
        val energy: Float,
        val bright: Float,
    ) {
        fun at(ms: Long): Float {
            if (durMs <= 0) return 0f
            val i = ((ms.toFloat() / durMs) * (POINTS - 1)).toInt().coerceIn(0, POINTS - 1)
            return env[i]
        }
        fun nextDrop(ms: Long): Long? = drops.firstOrNull { it > ms + 300 }

        fun toJson(): JSONObject = JSONObject()
            .put("d", durMs).put("bpm", bpm.toDouble()).put("hook", hookMs).put("e", energy.toDouble()).put("b", bright.toDouble())
            .put("env", JSONArray(env.map { (it * 1000).toInt() })).put("low", JSONArray(low.map { (it * 1000).toInt() }))
            .put("drops", JSONArray(drops)).put("sec", JSONArray(sections))

        companion object {
            fun of(o: JSONObject): SongMap {
                fun fa(k: String) = o.getJSONArray(k).let { a -> FloatArray(a.length()) { a.getInt(it) / 1000f } }
                fun la(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { a.getLong(it) } } ?: emptyList()
                return SongMap(o.getLong("d"), fa("env"), fa("low"), o.getDouble("bpm").toFloat(), o.getLong("hook"), la("drops"), la("sec"),
                    o.optDouble("e", 0.5).toFloat(), o.optDouble("b", 0.5).toFloat())
            }
        }
    }

    /** uri -> map, for every song read so far */
    val maps = MutableStateFlow<Map<String, SongMap>>(emptyMap())
    /** songs read / songs to read */
    val progress = MutableStateFlow(0 to 0)
    private val lock = Mutex()
    private var dir: File? = null

    private fun key(t: Track) = MessageDigest.getInstance("MD5").digest("${t.uri}|${t.size}".toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun of(uri: String?): SongMap? = uri?.let { maps.value[it] }

    /** read every song in the crate that hasn't been read yet, the one playing first */
    /** one low-priority thread: reading songs never competes with the screen or the music */
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_LESS_FAVORABLE); r.run() }, "oxzn-sonic")
        }.asCoroutineDispatcher()
    }

    suspend fun readAll(ctx: Context, tracks: List<Track>, first: String?) = lock.withLock {
        withContext(worker) {
            val d = dir ?: File(ctx.filesDir, "sonic").also { it.mkdirs(); dir = it }
            val have = HashMap(maps.value)
            // whatever's cached comes back instantly
            for (t in tracks) if (t.uri !in have) {
                val f = File(d, key(t) + ".json")
                if (f.exists()) runCatching { have[t.uri] = SongMap.of(JSONObject(f.readText())) }
            }
            maps.value = have
            val todo = tracks.filter { it.uri !in have }.sortedBy { if (it.uri == first) 0 else 1 }
            progress.value = 0 to todo.size
            todo.forEachIndexed { i, t ->
                val m = runCatching { read(ctx, Uri.parse(t.uri)) }
                    .onFailure { android.util.Log.w("oxzn", "sonic read failed: ${t.title}", it) }.getOrNull()
                if (m != null) {
                    runCatching { File(d, key(t) + ".json").writeText(m.toJson().toString()) }
                    maps.value = maps.value + (t.uri to m)
                }
                progress.value = (i + 1) to todo.size
                // a breather between songs so a big crate doesn't keep the phone busy (and warm) in one long run
                kotlinx.coroutines.delay(1500)
            }
        }
    }

    /** decode the whole song and measure it, 20 ms at a time */
    fun read(ctx: Context, uri: Uri): SongMap {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        var fmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
        }
        if (track < 0 || fmt == null) { ex.release(); error("no audio track") }
        ex.selectTrack(track)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()

        val hop = 0.02 // seconds per frame
        val rms = ArrayList<Float>(16000)
        val lowR = ArrayList<Float>(16000)
        val zcr = ArrayList<Float>(16000)
        var acc = 0.0; var accLow = 0.0; var n = 0; var zc = 0; var lastS = 0f
        var lp = 0f
        var frameLen = (rate * hop).toInt()
        var isFloat = false
        val info = MediaCodec.BufferInfo()
        var inDone = false; var outDone = false
        val t0 = System.currentTimeMillis()
        while (!outDone) {
            if (System.currentTimeMillis() - t0 > 60_000) break // a song that takes over a minute to read is cut short
            if (!inDone) {
                val ii = codec.dequeueInputBuffer(5000)
                if (ii >= 0) {
                    val buf = codec.getInputBuffer(ii)!!
                    val sz = ex.readSampleData(buf, 0)
                    if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                    else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                }
            }
            val oi = codec.dequeueOutputBuffer(info, 5000)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = codec.outputFormat
                rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                // some phones decode to float samples instead of 16-bit ones
                isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                frameLen = (rate * hop).toInt()
            } else if (oi >= 0) {
                val out = codec.getOutputBuffer(oi)!!
                out.order(ByteOrder.LITTLE_ENDIAN)
                val sb = out.asShortBuffer()
                val fb = out.asFloatBuffer()
                val total = info.size / (if (isFloat) 4 else 2)
                var k = 0
                val a = 1f - kotlin.math.exp(-2.0 * Math.PI * 150.0 / rate).toFloat()
                while (k + ch - 1 < total) {
                    var s = 0f
                    if (isFloat) { for (c in 0 until ch) s += fb.get(k + c); s /= ch }
                    else { for (c in 0 until ch) s += sb.get(k + c); s /= (ch * 32768f) }
                    lp += a * (s - lp)
                    acc += s * s; accLow += lp * lp
                    if ((s >= 0f) != (lastS >= 0f)) zc++
                    lastS = s
                    n++
                    if (n >= frameLen) {
                        rms.add(sqrt(acc / n).toFloat()); lowR.add(sqrt(accLow / n).toFloat()); zcr.add(zc.toFloat() / n)
                        acc = 0.0; accLow = 0.0; n = 0; zc = 0
                    }
                    k += ch
                }
                codec.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
            }
        }
        runCatching { codec.stop() }; codec.release(); ex.release()
        if (rms.size < 50) error("too short")
        return measure(rms.toFloatArray(), lowR.toFloatArray(), zcr.toFloatArray(), hop)
    }

    private fun measure(rms: FloatArray, low: FloatArray, zcr: FloatArray, hop: Double): SongMap {
        val n = rms.size
        val durMs = (n * hop * 1000).toLong()
        fun pct(a: FloatArray, p: Float): Float { val s = a.sortedArray(); return s[((s.size - 1) * p).toInt()].coerceAtLeast(1e-6f) }
        val top = pct(rms, 0.97f); val topLow = pct(low, 0.97f)
        // loudness and bass across the song, squeezed into POINTS
        val env = FloatArray(POINTS); val lw = FloatArray(POINTS)
        for (i in 0 until POINTS) {
            val a = i * n / POINTS; val b = ((i + 1) * n / POINTS).coerceAtLeast(a + 1)
            var s = 0f; var sl = 0f
            for (j in a until b) { s += rms[j]; sl += low[j] }
            env[i] = (s / (b - a) / top).coerceIn(0f, 1f)
            lw[i] = (sl / (b - a) / topLow).coerceIn(0f, 1f)
        }
        // smoothed loudness at 1 s, for the hook, drops and sections
        val sec = (1.0 / hop).toInt()
        val e1 = FloatArray(n / sec) { i -> var s = 0f; for (j in i * sec until (i + 1) * sec) s += rms[j]; s / sec / top }
        val m = e1.size
        // hook: the loudest 20 s after the first 10% of the song
        var hook = 0; var best = -1f
        val win = 20.coerceAtMost(m)
        for (i in (m / 10) until (m - win).coerceAtLeast(m / 10 + 1)) {
            var s = 0f; for (j in i until (i + win).coerceAtMost(m)) s += e1[j]
            if (s > best) { best = s; hook = i }
        }
        // drops: the next 4 s are much louder than the 8 s before, and loud in their own right
        val drops = ArrayList<Long>()
        val peak = e1.maxOrNull() ?: 1f
        var i = 8
        while (i < m - 4) {
            var before = 0f; for (j in i - 8 until i) before += e1[j]; before /= 8
            var after = 0f; for (j in i until i + 4) after += e1[j]; after /= 4
            if (after > before * 1.7f && after > peak * 0.6f) {
                // land it on the first hard frame inside that second
                var at = i * sec
                var mx = 0f
                for (j in (i - 1) * sec until (i + 1) * sec) if (j in rms.indices && rms[j] > mx) { mx = rms[j]; at = j }
                drops.add((at * hop * 1000).toLong())
                i += 20
            } else i++
        }
        // sections: where the 8 s average shifts a lot
        val sections = ArrayList<Long>()
        i = 8
        while (i < m - 8) {
            var a = 0f; var b = 0f
            for (j in i - 8 until i) a += e1[j]; for (j in i until i + 8) b += e1[j]
            if (abs(b - a) / 8 > 0.22f) { sections.add(i * 1000L); i += 12 } else i++
        }
        // tempo: autocorrelation of bass onsets between 70 and 180 BPM
        val on = FloatArray(n) { j -> if (j == 0) 0f else (low[j] - low[j - 1]).coerceAtLeast(0f) }
        var bestLag = 0; var bestC = 0f
        val minLag = (60.0 / 180 / hop).toInt(); val maxLag = (60.0 / 70 / hop).toInt()
        val span = n.coerceAtMost(6000)
        for (lag in minLag..maxLag) {
            var c = 0f
            for (j in lag until span) c += on[j] * on[j - lag]
            if (c > bestC) { bestC = c; bestLag = lag }
        }
        val bpm = if (bestLag > 0) (60.0 / (bestLag * hop)).toFloat() else 0f
        val energy = (rms.average().toFloat() / top).coerceIn(0f, 1f)
        val bright = (zcr.average().toFloat() * 8f).coerceIn(0f, 1f)
        return SongMap(durMs, env, lw, bpm, hook * 1000L, drops, sections, energy, bright)
    }
}
