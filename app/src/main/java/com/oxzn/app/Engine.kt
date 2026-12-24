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

    private var appCtx: Context? = null

    suspend fun boot(ctx: Context) = withContext(Dispatchers.IO) {
        appCtx = ctx.applicationContext
        try {
            yt.init(ctx)
            FFmpeg.getInstance().init(ctx)
            Store.engineReady.value = true
            Store.engineVersion.value = cliVersion().takeIf { it != "?" } ?: runCatching { yt.version(ctx) }.getOrNull()
            // YouTube changes every few weeks; an old yt-dlp (like the one that ships inside the app)
            // gets bot-walled, so refresh it at once instead of waiting for the 3-day timer.
            val p = Prefs(ctx)
            if (p.autoUpdate && ageDays(Store.engineVersion.value) > 10 &&
                System.currentTimeMillis() - p.lastUpdateCheck > 6L * 3600 * 1000) {
                update(ctx, p.nightly)
            }
        } catch (t: Throwable) {
            Store.engineError.value = t.message ?: t.javaClass.simpleName
        }
    }

    /** days since the yt-dlp build in [v] ("2025.11.12" or "2026.12.06.164452"); huge if unknown */
    fun ageDays(v: String?): Long {
        val m = Regex("""(\d{4})\.(\d{1,2})\.(\d{1,2})""").find(v ?: return 9999) ?: return 9999
        return runCatching {
            val (y, mo, d) = m.destructured
            val then = java.time.LocalDate.of(y.toInt(), mo.toInt(), d.toInt())
            java.time.temporal.ChronoUnit.DAYS.between(then, java.time.LocalDate.now())
        }.getOrDefault(9999)
    }

    /** YouTube's "sign in to confirm you're not a bot" wall and its cousins */
    fun botWall(msg: String?): Boolean {
        val m = msg ?: return false
        return m.contains("not a bot", true) || m.contains("confirm you", true) && m.contains("sign in", true) ||
            m.contains("HTTP Error 403", true) || m.contains("PO Token", true) ||
            m.contains("Requested format is not available", true) || m.contains("Only images are available", true) ||
            // YouTube also just hangs up on addresses it distrusts; another client asks a different endpoint
            m.contains("Unable to download API page", true) || m.contains("Remote end closed connection", true) ||
            m.contains("HTTP Error 429", true) || m.contains("Failed to extract any player response", true) ||
            // YouTube's rate-limit wording ("This content isn't available, try again later")
            m.contains("content isn", true) && m.contains("available", true)
    }

    /**
     * Ways to ask YouTube again after a bot wall, mildest first. Step 1 is the same ask on a
     * freshly updated yt-dlp; then IPv4 (mobile networks hand out IPv6 ranges YouTube distrusts),
     * then player clients that need no proof-of-origin token.
     */
    val RUNGS = 5
    fun rung(r: YoutubeDLRequest, step: Int) {
        if (step >= 2) r.addOption("--force-ipv4")
        when (step) {
            3 -> r.addOption("--extractor-args", "youtube:player_client=android_vr,tv_simply")
            4 -> r.addOption("--extractor-args", "youtube:player_client=tv,web_safari,mweb")
        }
    }

    /** Updates yt-dlp unless that happened in the last 6 hours. */
    suspend fun freshen(ctx: Context) {
        val p = Prefs(ctx)
        if (System.currentTimeMillis() - p.lastUpdateCheck < 6L * 3600 * 1000) return
        update(ctx, p.nightly)
    }

    /** Plain words for the errors people actually hit. */
    fun friendly(raw: String?): String {
        val m = raw ?: return "something broke"
        return when {
            m.contains("not a bot", true) || m.contains("confirm you", true) && m.contains("sign in", true) ->
                "YouTube asked for a bot check. Tried 5 ways on a fresh yt-dlp. Switch Wi-Fi/data and retry"
            m.contains("confirm your age", true) || m.contains("age-restricted", true) -> "Age-restricted: YouTube only plays it to signed-in accounts"
            m.contains("Private video", true) -> "Private video, only its owner can play it"
            m.contains("members-only", true) || m.contains("join this channel", true) -> "Members-only video"
            m.contains("Video unavailable", true) || m.contains("not available", true) -> "Not available here, or taken down"
            m.contains("content isn", true) && m.contains("available", true) ->
                "YouTube is limiting this network for now. Tried 5 ways. Switch Wi-Fi/data, or wait an hour and retry"
            m.contains("Remote end closed connection", true) || m.contains("Unable to download API page", true) ->
                "YouTube hung up. Tried 5 ways on a fresh yt-dlp. Switch Wi-Fi/data and retry"
            m.contains("Unable to download webpage", true) || m.contains("timed out", true) ||
                m.contains("Failed to resolve", true) || m.contains("Network is unreachable", true) -> "Couldn't reach the site. Check the connection"
            else -> m
        }
    }

    private fun directUpdate(ctx: Context, nightly: Boolean) {
        val src = if (nightly) "https://github.com/yt-dlp/yt-dlp-nightly-builds/releases/latest/download/yt-dlp"
            else "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
        val tmp = File(ctx.cacheDir, "yt-dlp.new")
        var url = java.net.URL(src)
        var conn: java.net.HttpURLConnection
        var hops = 0
        while (true) {
            conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "oxzn")
            }
            val code = conn.responseCode
            if (code in 300..399 && hops++ < 6) { url = java.net.URL(url, conn.getHeaderField("Location")); conn.disconnect(); continue }
            if (code != 200) error("yt-dlp download: HTTP $code")
            break
        }
        conn.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        val head = tmp.inputStream().use { val b = ByteArray(2); it.read(b); String(b) }
        if (tmp.length() < 1_000_000 || head != "#!") { tmp.delete(); error("yt-dlp download looked wrong") }
        val dir = File(File(ctx.noBackupFilesDir, "youtubedl-android"), "yt-dlp")
        dir.deleteRecursively(); dir.mkdirs()
        tmp.copyTo(File(dir, "yt-dlp"), overwrite = true); tmp.delete()
        yt.init_ytdlp(ctx, dir)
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
            val st = try {
                yt.updateYoutubeDL(ctx, ch)
            } catch (t: Throwable) {
                // the library asks GitHub's API first, which rate-limits busy networks;
                // the release file itself is always downloadable, so fetch it straight
                android.util.Log.w("oxzn", "library update failed, fetching yt-dlp directly", t)
                directUpdate(ctx, nightly)
                YoutubeDL.UpdateStatus.DONE
            }
            Store.engineVersion.value = cliVersion().takeIf { it != "?" } ?: runCatching { yt.version(ctx) }.getOrNull()
            android.util.Log.i("oxzn", "engine update $st -> yt-dlp ${Store.engineVersion.value}")
            Prefs(ctx).lastUpdateCheck = System.currentTimeMillis()
            when (st) {
                YoutubeDL.UpdateStatus.DONE -> "updated to ${Store.engineVersion.value}"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "already fresh"
                else -> "done"
            }
        } } catch (t: Throwable) {
            android.util.Log.w("oxzn", "engine update failed", t)
            "update failed: ${t.message?.take(80)}"
        } finally {
            Store.updating.value = false
        }
    }

    suspend fun probe(url: String, onLine: (String) -> Unit = {}): Probe = withContext(Dispatchers.IO) {
        val playlistUrl = Links.looksLikePlaylist(url)
        val pureList = url.contains("playlist?list=", true) || url.contains("/sets/", true)
        var req = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--flat-playlist")
            addOption("--no-warnings")
            if (!pureList) addOption("--no-playlist")
        }
        // stderr is merged so yt-dlp's "[youtube] Downloading…" chatter streams in live.
        val yt1 = Links.site(url) == "YOUTUBE"
        var step = 0
        while (true) {
            if (step > 0) {
                if (step == 1) { onLine("[oxzn] YouTube asked for a bot check, updating yt-dlp"); appCtx?.let { freshen(it) } }
                else onLine("[oxzn] bot check again, trying another way ($step/${RUNGS - 1})")
                rung(req, step)
            }
            // stderr is merged into the output here, so a failure's own message comes back empty;
            // keep the last lines so the error (and the bot-wall check) can see what yt-dlp said
            val tail = ArrayDeque<String>()
            try {
                val res = using { yt.execute(req, "probe-${System.nanoTime()}", true) { _, _, line ->
                    synchronized(tail) { tail.addLast(line); if (tail.size > 12) tail.removeFirst() }
                    onLine(line)
                } }
                return@withContext parse(url, JSONObject(res.out.trim().lines().last { it.startsWith("{") }), playlistUrl)
            } catch (t0: Throwable) {
                val said = synchronized(tail) { tail.joinToString("\n") }
                val t = if (t0 !is YoutubeDL.CanceledException && t0.message.isNullOrBlank() && said.isNotBlank())
                    com.yausername.youtubedl_android.YoutubeDLException(said) else t0
                if (t is YoutubeDL.CanceledException || !yt1 || !botWall(t.message) || step >= RUNGS - 1) throw t
                step++
                android.util.Log.i("oxzn", "yt ladder probe: step $step after ${t.message?.lines()?.lastOrNull { it.contains("ERROR") }?.take(140)}")
                // each try builds its options fresh, so the ladder never stacks two client lists
                req = YoutubeDLRequest(url).apply {
                    addOption("--dump-single-json"); addOption("--flat-playlist"); addOption("--no-warnings")
                    if (!pureList) addOption("--no-playlist")
                }
            }
        }
        error("unreachable")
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
