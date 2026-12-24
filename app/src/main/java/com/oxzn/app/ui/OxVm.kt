package com.oxzn.app.ui

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oxzn.app.DownloadService
import com.oxzn.app.Engine
import com.oxzn.app.Extras
import com.oxzn.app.Job
import com.oxzn.app.JobState
import com.oxzn.app.Kind
import com.oxzn.app.Links
import com.oxzn.app.Prefs
import com.oxzn.app.Sfx
import com.oxzn.app.Probe
import com.oxzn.app.Slot
import com.oxzn.app.Store
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

sealed interface Stage {
    data object Idle : Stage
    data class Probing(val url: String) : Stage
    data class Ready(val probe: Probe) : Stage
    data class Oops(val url: String, val msg: String) : Stage
}

class OxVm(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val stage = MutableStateFlow<Stage>(Stage.Idle)
    /** true when Android says the clipboard probably holds a link (Android 12+). */
    val clipHasLink = MutableStateFlow(false)
    val toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    var extras by mutableStateOf(Extras())
    var settingsOpen by mutableStateOf(false)
    var archiveOpen by mutableStateOf(false)
    var typing by mutableStateOf(false)
    var folder by mutableStateOf(prefs.folderUri)
    var pendingPaste by mutableStateOf(false)

    // ---- player side
    var grabOpen by mutableStateOf(false)
    var crateOpen by mutableStateOf(false)
    var pickerOpen by mutableStateOf(false)
    var askFolder by mutableStateOf(false)
    var wallHintSeen by mutableStateOf(prefs.viz != 0)
    var vizIndex by mutableStateOf(prefs.viz)
        private set
    var autoViz by mutableStateOf(prefs.autoViz)
        private set
    var calm by mutableStateOf(prefs.calm)
        private set

    /** the song a visual was picked for by hand; nothing automatic replaces it until the next song */
    var heldFor: String? = null

    /** a visual you chose yourself: it stays for the rest of this song */
    fun chooseViz(i: Int) { heldFor = com.oxzn.app.play.Hub.now.value?.uri; pickViz(i) }

    /** AUTO, drops, section cuts: only when you haven't picked one by hand for this song */
    fun autoPickViz() {
        val u = com.oxzn.app.play.Hub.now.value?.uri
        if (heldFor != null && heldFor == u) return
        pickViz(musicViz())
    }

    var matchMusic by mutableStateOf(prefs.matchMusic); private set
    fun useMatchMusic(on: Boolean) { matchMusic = on; prefs.matchMusic = on }

    /** where this moment of the song sits from calm (0) to intense (1), from oxzn's read of it; null if not read yet */
    fun moodAt(uri: String?, posMs: Long): Float? {
        val m = com.oxzn.app.play.Sonic.of(uri) ?: return null
        val all = com.oxzn.app.play.Sonic.maps.value.values
        // loudness against the rest of your crate, so a quiet crate still spreads out
        val loud = if (all.size >= 6) all.count { it.energy < m.energy }.toFloat() / (all.size - 1) else m.energy
        val tempo = if (m.bpm > 0) ((m.bpm - 70f) / 110f).coerceIn(0f, 1f) else 0.5f
        var t = loud * 0.6f + tempo * 0.3f + m.bright * 0.1f
        if (posMs > 5000) t += (m.at(posMs) - 0.5f) * 0.35f     // this part of the song: breakdown or full (not the intro)
        if (m.drops.any { posMs - it in 0..8000 }) t += 0.2f      // just after a drop
        return t.coerceIn(0f, 1f)
    }

    /** a visual that fits what's playing right now; random when the song hasn't been read or the switch is off */
    fun musicViz(): Int {
        if (!matchMusic) return randomViz()
        val target = moodAt(com.oxzn.app.play.Hub.now.value?.uri, com.oxzn.app.play.Hub.position()) ?: return randomViz()
        val all = com.oxzn.app.viz.Presets.available(com.oxzn.app.viz.Gpu.ok)
        val pool = (if (lovedOnly) all.indices.filter { all[it].id in lovedViz } else all.indices.toList()).ifEmpty { all.indices.toList() }
        var near = emptyList<Int>()
        var band = 0.12f
        while (near.size < 4 && band < 1f) { near = pool.filter { kotlin.math.abs(com.oxzn.app.viz.Presets.heat(all[it]) - target) <= band }; band += 0.08f }
        if (near.isEmpty()) return randomViz()
        val i = fresh(near).random()
        markShown(i, pool.size)
        return i
    }

    fun pickViz(i: Int) {
        val n = com.oxzn.app.viz.Presets.available(com.oxzn.app.viz.Gpu.ok).size
        vizIndex = ((i % n) + n) % n
        prefs.viz = vizIndex
        wallHintSeen = true
    }
    fun useAuto(on: Boolean) { autoViz = on; prefs.autoViz = on }
    fun useCalm(on: Boolean) { calm = on; prefs.calm = on }
    var theme by mutableStateOf(prefs.theme); private set
    var deskOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    var glyph by mutableStateOf(prefs.glyph); private set
    fun useGlyph(on: Boolean) { glyph = on; prefs.glyph = on }
    var shake by mutableStateOf(prefs.shake); private set
    fun useShake(on: Boolean) { shake = on; prefs.shake = on }
    var statsOpen by mutableStateOf(false)
    var minimal by mutableStateOf(prefs.minimal); private set
    fun useMinimal(on: Boolean) { minimal = on; prefs.minimal = on }
    var sharp by mutableStateOf(prefs.sharp.also { com.oxzn.app.viz.Viz.scale = if (it) 1f else 0.5f }); private set
    fun useSharp(on: Boolean) { sharp = on; prefs.sharp = on; com.oxzn.app.viz.Viz.scale = if (on) 1f else 0.5f }
    var smooth by mutableStateOf(prefs.smooth); private set
    fun useSmooth(on: Boolean) { smooth = on; prefs.smooth = on }
    /** a full-screen panel is up over the player, so the wall underneath can rest */
    val wallCovered: Boolean get() = settingsOpen || archiveOpen || crateOpen || pickerOpen || deskOpen || statsOpen ||
        tunerOpen || digOpen || skyOpen || grabOpen
    var vizPerSong by mutableStateOf(prefs.vizPerSong); private set
    fun useVizPerSong(on: Boolean) { vizPerSong = on; prefs.vizPerSong = on }
    var react by mutableStateOf(prefs.react.also { com.oxzn.app.viz.React.set(it) }); private set
    fun useReact(i: Int) { react = i; prefs.react = i; com.oxzn.app.viz.React.set(i) }
    var gesturesOpen by mutableStateOf(false)
    var tunerOpen by mutableStateOf(false)
    var digOpen by mutableStateOf(false)
    var skyOpen by mutableStateOf(false)
    var lovedViz by mutableStateOf(prefs.lovedViz); private set
    fun toggleLoved(id: Int) { lovedViz = if (id in lovedViz) lovedViz - id else lovedViz + id; prefs.lovedViz = lovedViz }
    var lovedOnly by mutableStateOf(prefs.lovedOnly); private set
    fun useLovedOnly(on: Boolean) { lovedOnly = on; prefs.lovedOnly = on }
    /** a different visual at random: from the loved ones when LOVED ONLY is on */
    /** visuals shown lately; a shuffle bag, so one doesn't come back until most of the others have had a turn */
    private val recentViz = ArrayDeque<Int>()
    private fun markShown(i: Int, pool: Int) {
        recentViz.remove(i); recentViz.addLast(i)
        while (recentViz.size > (pool * 3 / 4).coerceAtLeast(1)) recentViz.removeFirst()
    }
    private fun fresh(cands: List<Int>): List<Int> =
        cands.filter { it != vizIndex && it !in recentViz }.ifEmpty { cands.filter { it != vizIndex } }.ifEmpty { cands }

    fun randomViz(): Int {
        val all = com.oxzn.app.viz.Presets.available(com.oxzn.app.viz.Gpu.ok)
        val pool = if (lovedOnly) all.indices.filter { all[it].id in lovedViz } else all.indices.toList()
        val use = pool.ifEmpty { all.indices.toList() }
        if (use.size == 1) return use[0]
        val i = fresh(use).random()
        markShown(i, use.size)
        return i
    }
    var zen by mutableStateOf(false)
    var lyrics by mutableStateOf(prefs.lyrics); private set
    fun useLyrics(on: Boolean) { lyrics = on; prefs.lyrics = on }
    var lyricsOnline by mutableStateOf(prefs.lyricsOnline); private set
    fun useLyricsOnline(on: Boolean) { lyricsOnline = on; prefs.lyricsOnline = on }
    var invert by mutableStateOf(prefs.invert); private set
    fun useTheme(n: String) { theme = n; prefs.theme = n }
    fun useInvert(on: Boolean) { invert = on; prefs.invert = on }
    private var probeJob: kotlinx.coroutines.Job? = null

    private val ctx: Context get() = getApplication()

    fun say(s: String) { toast.tryEmit(s) }

    fun sniffClipboard() {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
        val d: ClipDescription? = cm.primaryClipDescription
        clipHasLink.value = if (d == null || !d.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) false
        else if (Build.VERSION.SDK_INT >= 31 && d.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE)
            d.getConfidenceScore(TextClassifier.TYPE_URL) > 0.4f
        else false
    }

    /** Reads the clipboard only when the user taps. */
    fun pasteFromClipboard(): Boolean {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return false
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
        val url = Links.extract(text)
        if (url == null) { say("no link on the clipboard"); Sfx.play("nope", 0.6f); return false }
        take(url)
        return true
    }

    /** Live yt-dlp output while a link is being read (newest last). */
    val probeLog = MutableStateFlow<List<String>>(emptyList())
    var probeStarted by mutableStateOf(0L)
    var probeFailed by mutableStateOf<String?>(null)

    private fun logLine(line: String) {
        val l = line.trim()
        if (l.isEmpty() || l.startsWith("{")) return
        probeLog.value = (probeLog.value + l.take(140)).takeLast(6)
    }

    fun take(url: String) {
        probeJob?.cancel()
        probeLog.value = emptyList()
        probeFailed = null
        probeStarted = System.currentTimeMillis()
        stage.value = Stage.Probing(url)
        Sfx.play("ping")
        probeJob = viewModelScope.launch {
            // 1) instant peek (oEmbed) so the card appears in well under a second
            val peek = async(kotlinx.coroutines.Dispatchers.IO) { com.oxzn.app.Peek.oembed(url) }
            // 2) the real read of every format, streaming yt-dlp's chatter into probeLog
            val full = async { runCatching {
                if (!Store.engineReady.value) {
                    logLine("[oxzn] warming the engine (first launch unpacks python + ffmpeg)")
                    if (Store.engineError.value != null) error("engine failed to start: ${Store.engineError.value}")
                    Store.engineReady.first { it }
                    logLine("[oxzn] engine ready")
                }
                Engine.probe(url) { line -> viewModelScope.launch { logLine(line) } }
            } }
            val quick = peek.await()
            if (quick != null && (stage.value as? Stage.Probing)?.url == url) {
                extras = Extras(playlist = quick.isPlaylist, sponsorSkip = prefs.sponsorDefault && quick.isYoutube && !quick.isPlaylist)
                stage.value = Stage.Ready(quick)
                Sfx.play("whoosh", 0.6f)
            }
            try {
                val p = full.await().getOrThrow()
                val cur = stage.value
                if (cur is Stage.Probing && cur.url == url) {
                    extras = Extras(playlist = p.isPlaylist, sponsorSkip = prefs.sponsorDefault && p.isYoutube && !p.isPlaylist)
                    stage.value = Stage.Ready(p)
                    Sfx.play("whoosh", 0.6f)
                } else if (cur is Stage.Ready && cur.probe.url == url && cur.probe.partial) {
                    if (!p.isPlaylist) extras = extras.copy(playlist = extras.playlist && p.canPlaylist)
                    stage.value = Stage.Ready(p)
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                android.util.Log.w("oxzn", "probe failed: $url", t)
                val raw = t.message?.ifBlank { null } ?: "couldn't read that link"
                val line = (raw.lines().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim()
                    ?: raw.lines().lastOrNull { it.isNotBlank() }?.trim() ?: raw)
                    .replace(Regex("""^\[\w+]\s*[\w-]{6,}:\s*"""), "") // drop "[youtube] abc123: "
                val friendly = when {
                    line.contains("content isn", true) && line.contains("available", true) ->
                        "YouTube is limiting this network for now. oxzn tried 5 ways on a fresh yt-dlp. Switch between Wi-Fi and mobile data, or wait an hour."
                    line.contains("confirm you", true) && line.contains("bot", true) ->
                        "YouTube wants a bot check on this network. oxzn updated yt-dlp and tried 5 ways. Switch between Wi-Fi and mobile data, then try again."
                    line.contains("Remote end closed connection", true) || line.contains("Unable to download API page", true) ->
                        "YouTube hung up on this network. oxzn updated yt-dlp and tried 5 ways. Switch between Wi-Fi and mobile data, then try again."
                    line.contains("Unsupported URL", true) -> "oxzn can't read that site. YouTube and SoundCloud links work best."
                    line.contains("Private video", true) -> "That video is private."
                    line.contains("unavailable", true) -> "That one is unavailable (removed, private or blocked where you are)."
                    else -> line
                }
                val cur = stage.value
                if ((cur is Stage.Probing && cur.url == url) || (cur is Stage.Ready && cur.probe.url == url)) {
                    stage.value = Stage.Oops(url, friendly.take(200))
                    Sfx.play("nope")
                }
            }
        }
    }

    fun reset() {
        probeJob?.cancel()
        stage.value = Stage.Idle
    }

    fun commit(slot: Slot) {
        val st = stage.value as? Stage.Ready ?: return
        val p = st.probe
        val job = Job(
            id = Store.nextId(),
            url = p.url,
            title = p.title,
            thumb = p.thumb,
            kind = slot.kind,
            key = slot.key,
            extras = extras,
        )
        if (!p.isPlaylist) com.oxzn.app.Dupes.find(p.url, p.title, p.uploader)?.let { say("grabbing a second copy of ${it.name}") }
        prefs.lastKind = slot.kind
        prefs.lastKey = slot.key
        Store.add(job)
        DownloadService.enqueue(ctx, job.id)
        stage.value = Stage.Idle
    }

    /** Share-sheet fast path: no questions, uses the last slot you picked. */
    fun instant(url: String) {
        com.oxzn.app.Dupes.find(url, null)?.let { say("heads up: ${it.why} (${it.name}). grabbing another copy.") }
        val kind = prefs.lastKind
        val key = if (Links.site(url) == "SOUNDCLOUD" && kind == Kind.VIDEO) "320" else prefs.lastKey
        val realKind = if (Links.site(url) == "SOUNDCLOUD") Kind.AUDIO else kind
        val job = Job(
            id = Store.nextId(), url = url, title = url, thumb = null,
            kind = realKind, key = key,
            extras = Extras(sponsorSkip = prefs.sponsorDefault && Links.site(url) == "YOUTUBE"),
        )
        Store.add(job)
        DownloadService.enqueue(ctx, job.id)
    }

    fun retry(id: Long) {
        Store.edit(id) { it.copy(state = JobState.QUEUED, progress = 0f, error = null, phase = "queued") }
        DownloadService.enqueue(ctx, id)
    }

    fun cancel(id: Long) {
        Sfx.play("cancel")
        DownloadService.cancel(ctx, id)
    }

    fun updateEngine(then: (() -> Unit)? = null) {
        viewModelScope.launch {
            say("updating yt-dlp…")
            say(Engine.update(ctx, prefs.nightly))
            then?.invoke()
        }
    }
}
