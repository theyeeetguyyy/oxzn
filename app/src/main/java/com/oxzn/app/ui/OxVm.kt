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

    fun take(url: String) {
        probeJob?.cancel()
        stage.value = Stage.Probing(url)
        Sfx.play("ping")
        probeJob = viewModelScope.launch {
            try {
                if (!Store.engineReady.value) {
                    if (Store.engineError.value != null) error("engine failed to start: ${Store.engineError.value}")
                    Store.engineReady.first { it }
                }
                val p = Engine.probe(url)
                extras = Extras(
                    playlist = p.isPlaylist,
                    sponsorSkip = prefs.sponsorDefault && p.isYoutube && !p.isPlaylist,
                )
                stage.value = Stage.Ready(p)
                Sfx.play("whoosh", 0.6f)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                android.util.Log.w("oxzn", "probe failed: $url", t)
                val raw = t.message ?: "couldn't read that link"
                val line = raw.lines().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim()
                    ?: raw.lines().lastOrNull { it.isNotBlank() }?.trim() ?: raw
                val friendly = when {
                    line.contains("confirm you", true) && line.contains("bot", true) ->
                        "YouTube wants proof you're human on this network. Flip between Wi-Fi and mobile data, then try again."
                    line.contains("Unsupported URL", true) -> "oxzn can't read that site. YouTube and SoundCloud links work best."
                    line.contains("Private video", true) -> "That video is private."
                    line.contains("unavailable", true) -> "That one is unavailable (removed, private or blocked where you are)."
                    else -> line
                }
                stage.value = Stage.Oops(url, friendly.take(200))
                Sfx.play("nope")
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
        prefs.lastKind = slot.kind
        prefs.lastKey = slot.key
        Store.add(job)
        DownloadService.enqueue(ctx, job.id)
        stage.value = Stage.Idle
    }

    /** Share-sheet fast path: no questions, uses the last slot you picked. */
    fun instant(url: String) {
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
