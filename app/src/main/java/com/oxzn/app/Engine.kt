package com.oxzn.app

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Thin layer over yt-dlp (via youtubedl-android). */
object Engine {
    private val yt get() = YoutubeDL.getInstance()

    // Probes and downloads are "readers"; a yt-dlp update is the single "writer".
    // An update waits for running work to finish, and new work waits for the update,
    // so yt-dlp is never swapped out from under a running process.
    private val gate = kotlinx.coroutines.sync.Mutex()
    private val readers = java.util.concurrent.atomic.AtomicInteger(0)
    private val idle = kotlinx.coroutines.flow.MutableStateFlow(true)

    suspend fun <T> using(block: suspend () -> T): T {
        gate.lock()
        readers.incrementAndGet(); idle.value = false
        gate.unlock()
        try {
            return block()
        } finally {
            if (readers.decrementAndGet() == 0) idle.value = true
        }
    }

    private suspend fun <T> exclusive(block: suspend () -> T): T {
        gate.lock()
        try {
            idle.first { it }
            return block()
        } finally {
            gate.unlock()
        }
    }

    suspend fun boot(ctx: Context) = withContext(Dispatchers.IO) {
        try {
            yt.init(ctx)
            FFmpeg.getInstance().init(ctx)
            Store.engineReady.value = true
            Store.engineVersion.value = runCatching { yt.version(ctx) }.getOrNull() ?: cliVersion()
        } catch (t: Throwable) {
            Store.engineError.value = t.message ?: t.javaClass.simpleName
        }
    }

    private fun cliVersion(): String = runCatching {
        val r = YoutubeDLRequest(emptyList<String>()).apply { addOption("--version") }
        yt.execute(r, "ver-${System.nanoTime()}").out.trim().lines().last().trim()
    }.getOrNull()?.ifBlank { null } ?: "?"

    /** Returns a status line for the user. */
    suspend fun update(ctx: Context, nightly: Boolean): String = withContext(Dispatchers.IO) {
        Store.updating.value = true
        try { exclusive {
            val ch = if (nightly) YoutubeDL.UpdateChannel.NIGHTLY else YoutubeDL.UpdateChannel.STABLE
            val st = yt.updateYoutubeDL(ctx, ch)
            Store.engineVersion.value = runCatching { yt.version(ctx) }.getOrNull() ?: cliVersion()
            Prefs(ctx).lastUpdateCheck = System.currentTimeMillis()
            when (st) {
                YoutubeDL.UpdateStatus.DONE -> "updated to ${Store.engineVersion.value}"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "already fresh"
                else -> "done"
            }
        } } catch (t: Throwable) {
            "update failed: ${t.message?.take(80)}"
        } finally {
            Store.updating.value = false
        }
    }

    suspend fun probe(url: String, onLine: (String) -> Unit = {}): Probe = withContext(Dispatchers.IO) {
        val playlistUrl = Links.looksLikePlaylist(url)
        val pureList = url.contains("playlist?list=", true) || url.contains("/sets/", true)
        val req = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--flat-playlist")
            addOption("--no-warnings")
            if (!pureList) addOption("--no-playlist")
        }
        // stderr is merged so yt-dlp's "[youtube] Downloading…" chatter streams in live.
        val res = using { yt.execute(req, "probe-${System.nanoTime()}", true) { _, _, line -> onLine(line) } }
        parse(url, JSONObject(res.out.trim().lines().last { it.startsWith("{") }), playlistUrl)
    }

    private fun parse(url: String, o: JSONObject, playlistUrl: Boolean): Probe {
        val type = o.optString("_type", "video")
        val isList = type == "playlist"
        val entries = o.optJSONArray("entries")
        val count = if (isList) (o.optInt("playlist_count", 0).takeIf { it > 0 } ?: entries?.length() ?: 0) else 0
        val duration = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0L else it.toLong() }
        val site = o.optString("extractor_key").ifBlank { Links.site(url) }.uppercase()
        val thumb = o.optString("thumbnail").ifBlank { null }
            ?: lastThumb(o.optJSONArray("thumbnails"))
            ?: entries?.optJSONObject(0)?.let { e -> e.optString("thumbnail").ifBlank { null } ?: lastThumb(e.optJSONArray("thumbnails")) }
        val uploader = listOf("uploader", "channel", "artist", "creator", "uploader_id")
            .map { o.optString(it) }.firstOrNull { it.isNotBlank() && it != "null" } ?: ""

        val formats = o.optJSONArray("formats")
        val isAudioSite = site.contains("SOUNDCLOUD") || site.contains("BANDCAMP")
        val bestAudioBytes = bestAudioSize(formats, duration)

        val audio = mutableListOf<Slot>()
        listOf(320, 256, 192, 128).forEach { k ->
            val sz = if (duration > 0 && !isList) k * 1000L / 8 * duration else null
            audio += Slot(Kind.AUDIO, "$k", "$k", "KBPS", sz)
        }
        audio += Slot(Kind.AUDIO, "orig", "RAW", "ORIGINAL", if (isList) null else bestAudioBytes)

        val video = mutableListOf<Slot>()
        if (!isAudioSite) {
            if (isList || formats == null) {
                video += Slot(Kind.VIDEO, "best", "MAX", "BEST", null)
                listOf(1080, 720, 480, 360).forEach { video += Slot(Kind.VIDEO, "$it", "$it", "P", null) }
            } else {
                val byHeight = java.util.TreeMap<Int, Long>(Comparator.reverseOrder())
                for (i in 0 until formats.length()) {
                    val f = formats.optJSONObject(i) ?: continue
                    val vc = f.optString("vcodec", "none")
                    val h = f.optInt("height", 0)
                    if (vc == "none" || h < 140) continue
                    val bucket = bucket(h)
                    val sz = sizeOf(f, duration)
                    val prev = byHeight[bucket] ?: 0L
                    if (sz > prev) byHeight[bucket] = sz else if (!byHeight.containsKey(bucket)) byHeight[bucket] = 0L
                }
                byHeight.entries.take(6).forEach { (h, sz) ->
                    val total = if (sz > 0) sz + (bestAudioBytes ?: 0L) else null
                    video += Slot(Kind.VIDEO, "$h", label(h), unit(h), total)
                }
                if (video.isEmpty()) video += Slot(Kind.VIDEO, "best", "MAX", "BEST", null)
            }
        }

        return Probe(
            url = url,
            title = o.optString("title").ifBlank { url },
            uploader = uploader,
            durationSec = duration,
            thumb = thumb,
            site = site,
            isPlaylist = isList,
            playlistCount = count,
            canPlaylist = isList || playlistUrl,
            audioSlots = audio,
            videoSlots = video,
        )
    }

    private fun bucket(h: Int): Int {
        val steps = intArrayOf(4320, 2160, 1440, 1080, 720, 480, 360, 240, 144)
        return steps.firstOrNull { h >= it - (it / 12) } ?: h
    }

    private fun label(h: Int) = when (h) { 4320 -> "8K"; 2160 -> "4K"; 1440 -> "2K"; else -> "$h" }
    private fun unit(h: Int) = when (h) { 4320, 2160, 1440 -> "${h}P"; else -> "P" }

    private fun sizeOf(f: JSONObject, duration: Long): Long {
        val fs = f.optLong("filesize", 0L).takeIf { it > 0 } ?: f.optLong("filesize_approx", 0L)
        if (fs > 0) return fs
        val tbr = f.optDouble("tbr", 0.0)
        return if (!tbr.isNaN() && tbr > 0 && duration > 0) (tbr * 125 * duration).toLong() else 0L
    }

    private fun bestAudioSize(formats: JSONArray?, duration: Long): Long? {
        formats ?: return null
        var best = 0L
        var bestAbr = 0.0
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            if (f.optString("vcodec", "") != "none" || f.optString("acodec", "none") == "none") continue
            val abr = f.optDouble("abr", 0.0).let { if (it.isNaN()) 0.0 else it }
            if (abr >= bestAbr) { bestAbr = abr; best = sizeOf(f, duration) }
        }
        return best.takeIf { it > 0 }
    }

    private fun lastThumb(a: JSONArray?): String? {
        a ?: return null
        for (i in a.length() - 1 downTo 0) {
            val u = a.optJSONObject(i)?.optString("url")
            if (!u.isNullOrBlank()) return u
        }
        return null
    }

    fun buildRequest(job: Job, outDir: File, prefs: Prefs): YoutubeDLRequest {
        val r = YoutubeDLRequest(job.url)
        val ex = job.extras
        val tpl = if (ex.playlist) "%(playlist_index)03d %(title).110B.%(ext)s" else "%(title).150B.%(ext)s"
        r.addOption("-o", File(outDir, tpl).absolutePath)
        r.addOption("--no-mtime")
        r.addOption("--no-warnings")
        r.addOption(if (ex.playlist) "--yes-playlist" else "--no-playlist")
        if (prefs.turbo) r.addOption("-N", 6)

        when (job.kind) {
            Kind.AUDIO -> {
                if (job.key == "orig") {
                    r.addOption("-f", "ba[ext=m4a]/ba/b")
                    r.addOption("-x")
                } else {
                    r.addOption("-f", "ba/b")
                    r.addOption("-x")
                    r.addOption("--audio-format", "mp3")
                    r.addOption("--audio-quality", "${job.key}K")
                }
            }
            Kind.VIDEO -> {
                r.addOption("-f", "bv*+ba/b")
                val res = if (job.key == "best") "res" else "res:${job.key}"
                r.addOption("-S", "$res,fps,vcodec:h264,acodec:m4a")
                r.addOption("--merge-output-format", "mp4")
            }
        }

        if (prefs.embedArt) {
            r.addOption("--embed-metadata")
            r.addOption("--embed-thumbnail")
            r.addOption("--convert-thumbnails", "jpg")
            if (job.kind == Kind.AUDIO && prefs.squareArt) {
                r.addOption(
                    "--ppa",
                    "ThumbnailsConvertor+FFmpeg_o:-c:v mjpeg -qmin 1 -qscale:v 1 -vf crop=\"'if(gt(ih,iw),iw,ih)':'if(gt(iw,ih),ih,iw)'\""
                )
            }
        }
        if (ex.sponsorSkip && Links.site(job.url) == "YOUTUBE") {
            r.addOption("--sponsorblock-remove", "sponsor,selfpromo,interaction")
        }
        val s = ex.trimStart
        val e = ex.trimEnd
        if (s != null && e != null && e > s) {
            r.addOption("--download-sections", "*${s}-${e}")
            r.addOption("--force-keyframes-at-cuts")
        }
        return r
    }

    fun phaseOf(line: String, current: String): String = when {
        line.startsWith("[download]") && line.contains("Destination") -> "pulling"
        line.startsWith("[download]") -> "pulling"
        line.startsWith("[ExtractAudio]") -> "cooking audio"
        line.startsWith("[Merger]") -> "stitching"
        line.startsWith("[SponsorBlock]") || line.startsWith("[ModifyChapters]") -> "cutting sponsors"
        line.startsWith("[ThumbnailsConvertor]") || line.startsWith("[EmbedThumbnail]") -> "framing art"
        line.startsWith("[Metadata]") -> "tagging"
        line.startsWith("[youtube]") || line.startsWith("[soundcloud]") || line.startsWith("[info]") -> "reading"
        else -> current
    }
}
