package com.oxzn.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class DownloadService : Service() {

    companion object {
        private const val ACT_RUN = "run"
        private const val ACT_CANCEL = "cancel"
        private const val EXTRA_ID = "id"
        private const val CH_LIVE = "oxzn_live"
        private const val CH_DONE = "oxzn_done"
        private const val NOTE_ID = 7

        fun enqueue(ctx: Context, id: Long) {
            val i = Intent(ctx, DownloadService::class.java).setAction(ACT_RUN).putExtra(EXTRA_ID, id)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun cancel(ctx: Context, id: Long) {
            val j = Store.job(id) ?: return
            if (j.state == JobState.QUEUED) {
                Store.edit(id) { it.copy(state = JobState.CANCELED, phase = "dropped") }
                CoroutineScope(Dispatchers.Main).launch { delay(500); Store.remove(id) }
            } else if (j.state == JobState.RUNNING) {
                Store.edit(id) { it.copy(state = JobState.CANCELED, phase = "dropped") }
                runCatching { YoutubeDL.getInstance().destroyProcessById(id.toString()) }
            } else {
                Store.remove(id)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val speedRe = Regex("""at\s+~?\s*([\d.]+\s*[KMG]i?B/s)""")
    private val itemRe = Regex("""Downloading item (\d+) of (\d+)""")
    private val queue = Channel<Long>(Channel.UNLIMITED)
    private lateinit var prefs: Prefs
    private var lastNote = 0L
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Downloads in progress", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        repeat(2) { scope.launch { worker() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) {
            ServiceCompat.startForeground(
                this, NOTE_ID, live("warming up", 0f, true),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
            started = true
        }
        when (intent?.action) {
            ACT_RUN -> intent.getLongExtra(EXTRA_ID, -1L).takeIf { it > 0 }?.let { queue.trySend(it) }
            ACT_CANCEL -> intent.getLongExtra(EXTRA_ID, -1L).takeIf { it > 0 }?.let { cancel(this, it) }
        }
        return START_NOT_STICKY
    }

    private suspend fun worker() {
        for (id in queue) {
            runJob(id)
            maybeStop()
        }
    }

    private fun maybeStop() {
        val busy = Store.jobs.value.any { it.state == JobState.QUEUED || it.state == JobState.RUNNING }
        if (!busy) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            started = false
            stopSelf()
        }
    }

    private suspend fun runJob(id: Long) {
        val job = Store.job(id) ?: return
        if (job.state != JobState.QUEUED) return
        if (!Store.engineReady.value) {
            Store.edit(id) { it.copy(phase = "warming engine") }
            if (Store.engineError.value == null) Store.engineReady.first { it }
        }
        Store.edit(id) { it.copy(state = JobState.RUNNING, phase = "reading", progress = 0f, error = null) }
        val work = File(cacheDir, "work/$id").apply { deleteRecursively(); mkdirs() }
        try {
            var cur = Store.job(id) ?: return
            if (cur.title.isBlank() || cur.title == cur.url) {
                runCatching { Engine.probe(cur.url) }.onSuccess { p ->
                    Store.edit(id) { it.copy(title = p.title, thumb = p.thumb ?: it.thumb) }
                }
                cur = Store.job(id) ?: return
            }
            val onYoutube = Links.site(cur.url) == "YOUTUBE"
            var step = 0
            while (true) {
            val req = Engine.buildRequest(cur, work, prefs)
            if (step > 0) Engine.rung(req, step)
            if (Store.updating.value) Store.edit(id) { it.copy(phase = "engine updating") }
            try {
            Engine.using { YoutubeDL.getInstance().execute(req, id.toString(), false) { p, eta, line ->
                val sp = speedRe.find(line)?.groupValues?.get(1)?.replace("iB", "B")
                val it2 = itemRe.find(line)?.let { "${it.groupValues[1]}/${it.groupValues[2]}" }
                Store.edit(id) { j ->
                    j.copy(
                        progress = if (p >= 0f) (p / 100f).coerceIn(0f, 1f) else j.progress,
                        eta = eta,
                        phase = Engine.phaseOf(line, j.phase),
                        speed = sp ?: j.speed,
                        item = it2 ?: j.item,
                    )
                }
                Store.job(id)?.let { j -> noteProgress(j) }
            } }
            break
            } catch (t: Throwable) {
                // YouTube's bot wall: update yt-dlp, then climb the ladder of other ways to ask
                if (t is YoutubeDL.CanceledException || !onYoutube || !Engine.botWall(t.message) ||
                    step >= Engine.RUNGS - 1 || Store.job(id)?.state == JobState.CANCELED) throw t
                step++
                android.util.Log.i("oxzn", "yt ladder job $id: step $step after ${t.message?.lines()?.lastOrNull { it.contains("ERROR") }?.take(140)}")
                if (step == 1) {
                    Store.edit(id) { it.copy(phase = "bot check · updating yt-dlp", progress = 0f) }
                    Engine.freshen(this)
                }
                Store.edit(id) { it.copy(phase = "bot check · try ${step + 1} of ${Engine.RUNGS}", progress = 0f, speed = null) }
                work.deleteRecursively(); work.mkdirs()
            }
            }
            if (Store.job(id)?.state == JobState.CANCELED) throw YoutubeDL.CanceledException()
            val junk = setOf("jpg", "jpeg", "png", "webp", "part", "ytdl", "json", "temp", "vtt", "srt")
            val files = work.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() !in junk && !it.name.contains(".temp.") }
                .sortedBy { it.name }
                .toList()
            if (files.isEmpty()) error("nothing came out of that link")
            Store.edit(id) { it.copy(phase = "saving", progress = 1f) }
            val now = System.currentTimeMillis()
            val saved = files.map { f ->
                // songs: fetch synced lyrics now, while we're online, and save them beside the file as .lrc
                if (cur.kind == Kind.AUDIO && prefs.lyricsOnline) runCatching { grabLyrics(f) }
                val uri = Saver.save(this, f, prefs.folderUri)
                Saved(Store.nextId(), f.nameWithoutExtension, cur.label, cur.kind, uri.toString(), Saver.mimeOf(f.name), f.length(), now, cur.thumb, cur.url)
            }
            Store.archive(saved)
            Store.edit(id) { it.copy(state = JobState.DONE, phase = if (saved.size > 1) "${saved.size} files saved" else "saved") }
            noteDone(cur, saved.size)
            delay(2200)
            Store.remove(id)
        } catch (c: YoutubeDL.CanceledException) {
            Store.edit(id) { it.copy(state = JobState.CANCELED, phase = "dropped") }
            delay(700)
            Store.remove(id)
        } catch (t: Throwable) {
            android.util.Log.w("oxzn", "job $id failed", t)
            if (Store.job(id)?.state == JobState.CANCELED) {
                delay(700); Store.remove(id)
            } else {
                Store.edit(id) { it.copy(state = JobState.FAILED, phase = "failed", error = Engine.friendly(clean(t.message))) }
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun clean(msg: String?): String {
        if (msg.isNullOrBlank()) return "something broke"
        val err = msg.lines().lastOrNull { it.contains("ERROR", true) } ?: msg.lines().lastOrNull { it.isNotBlank() } ?: msg
        return err.substringAfter("ERROR:").trim()
            .replace(Regex("""^\[\w+]\s*[\w-]{6,}:\s*"""), "") // drop "[youtube] tzN0ldaw3uU: "
            .substringBefore(". Use --cookies").substringBefore(" Use --cookies")
            .take(200)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun live(text: String, progress: Float, indeterminate: Boolean, cancelId: Long? = null) =
        NotificationCompat.Builder(this, CH_LIVE)
            .apply {
                if (cancelId != null) {
                    val pi = PendingIntent.getService(
                        this@DownloadService, (cancelId % 100000).toInt(),
                        Intent(this@DownloadService, DownloadService::class.java).setAction(ACT_CANCEL).putExtra(EXTRA_ID, cancelId),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    addAction(0, "Cancel", pi)
                }
            }
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setColor(0xFFCCFF00.toInt())
            .setProgress(100, (progress * 100).toInt(), indeterminate)
            .setContentIntent(openApp())
            .build()

    private fun noteProgress(j: Job) {
        val now = System.currentTimeMillis()
        if (now - lastNote < 700) return
        lastNote = now
        val pct = (j.progress * 100).toInt()
        val active = Store.jobs.value.count { it.state == JobState.RUNNING || it.state == JobState.QUEUED }
        val more = if (active > 1) "  +${active - 1}" else ""
        val nm = getSystemService(NotificationManager::class.java)
        val sp = j.speed?.let { " · $it" } ?: ""
        runCatching { nm.notify(NOTE_ID, live("$pct%$sp · ${j.title}$more", j.progress, false, j.id)) }
    }

    private fun noteDone(j: Job, count: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (count > 1) "$count files saved" else "saved · ${j.label}")
            .setContentText(j.title)
            .setColor(0xFFCCFF00.toInt())
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        runCatching { nm.notify((j.id % 100000).toInt() + 100, n) }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Look the song up on LRCLIB by its tags; if synced lyrics exist, save them next to the song and in oxzn's own cache. */
    private suspend fun grabLyrics(f: java.io.File) {
        val mmr = android.media.MediaMetadataRetriever()
        var title = f.nameWithoutExtension
        var artist = ""
        var dur = 0L
        try {
            mmr.setDataSource(f.absolutePath)
            mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
            artist = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            dur = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
        } finally { runCatching { mmr.release() } }
        val t = com.oxzn.app.play.Track(f.toURI().toString(), f.name, title, artist, dur, f.length(), 0L, null, com.oxzn.app.play.Track.DEFAULT_PAL)
        val lines = com.oxzn.app.play.Lyrics.fetch(this, t) ?: run { android.util.Log.i("oxzn", "no synced lyrics for ${f.name}"); return }
        val lrc = java.io.File(f.parentFile, f.nameWithoutExtension + ".lrc")
        lrc.writeText(lines.joinToString("\n") { l -> String.format(java.util.Locale.US, "[%02d:%05.2f]%s", l.ms / 60000, (l.ms % 60000) / 1000.0, l.text) })
        runCatching { Saver.save(this, lrc, prefs.folderUri) }
        android.util.Log.i("oxzn", "lyrics saved for ${f.name}: ${lines.size} lines")
    }
}
