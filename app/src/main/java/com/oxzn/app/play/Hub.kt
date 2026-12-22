package com.oxzn.app.play

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** UI-side handle on the player service (through a MediaController). */
object Hub {
    private var future: ListenableFuture<MediaController>? = null
    var controller: MediaController? = null
        private set
    private val pending = ArrayList<(MediaController) -> Unit>()
    private val byId = HashMap<String, Track>()

    val now = MutableStateFlow<Track?>(null)
    val playing = MutableStateFlow(false)
    val queue = MutableStateFlow<List<Track>>(emptyList())
    val index = MutableStateFlow(0)
    val shuffle = MutableStateFlow(false)
    val repeat = MutableStateFlow(Player.REPEAT_MODE_OFF)
    /** bumps on every track change, so the UI can run a transition */
    val changes = MutableStateFlow(0)

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync()
    }

    fun connect(ctx: Context) {
        if (future != null) return
        val token = SessionToken(ctx, ComponentName(ctx, PlayerService::class.java))
        val f = MediaController.Builder(ctx.applicationContext, token).buildAsync()
        future = f
        f.addListener({
            runCatching { f.get() }.getOrNull()?.let { c ->
                controller = c
                c.addListener(listener)
                pending.forEach { it(c) }
                pending.clear()
                sync()
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun with(ctx: Context, block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else { pending += block; connect(ctx) }
    }

    fun item(t: Track): MediaItem = MediaItem.Builder()
        .setMediaId(t.uri)
        .setUri(t.uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist.ifBlank { "oxzn" })
                .setArtworkUri(t.cover?.let { Uri.fromFile(File(it)) })
                .setExtras(Bundle().apply {
                    putString("cover", t.cover)
                    putIntArray("pal", t.pal.toIntArray())
                    putString("title", t.title)
                })
                .build()
        ).build()

    fun play(ctx: Context, list: List<Track>, start: Int) {
        list.forEach { byId[it.uri] = it }
        with(ctx) { c ->
            c.setMediaItems(list.map(::item), start.coerceIn(0, (list.size - 1).coerceAtLeast(0)), 0L)
            c.prepare()
            c.play()
        }
    }

    fun playNext(ctx: Context, t: Track) {
        byId[t.uri] = t
        with(ctx) { c -> c.addMediaItem((c.currentMediaItemIndex + 1).coerceAtMost(c.mediaItemCount), item(t)) }
    }

    fun toggle(ctx: Context) = with(ctx) { c -> if (c.isPlaying) c.pause() else { if (c.playbackState == Player.STATE_ENDED) c.seekTo(0, 0); c.play() } }
    fun next(ctx: Context) = with(ctx) { it.seekToNextMediaItem() }
    fun prev(ctx: Context) = with(ctx) { c -> if (c.currentPosition > 3000) c.seekTo(0) else c.seekToPreviousMediaItem() }
    fun seek(ctx: Context, ms: Long) = with(ctx) { it.seekTo(ms.coerceAtLeast(0)) }
    fun jump(ctx: Context, i: Int) = with(ctx) { it.seekTo(i, 0) }
    fun setShuffle(ctx: Context, on: Boolean) = with(ctx) { it.shuffleModeEnabled = on }
    fun cycleRepeat(ctx: Context) = with(ctx) { c ->
        c.repeatMode = when (c.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
    }

    fun position(): Long = controller?.currentPosition ?: 0L
    fun duration(): Long = controller?.duration?.takeIf { it > 0 } ?: (now.value?.durationMs ?: 0L)

    private fun trackOf(m: MediaItem): Track {
        byId[m.mediaId]?.let { return it }
        val md = m.mediaMetadata
        val ex = md.extras
        return Track(
            uri = m.mediaId, name = md.title?.toString() ?: "", title = md.title?.toString() ?: "?",
            artist = md.artist?.toString() ?: "", durationMs = 0, size = 0, modified = 0,
            cover = ex?.getString("cover"), pal = ex?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL,
        ).also { byId[m.mediaId] = it }
    }

    private fun sync() {
        val c = controller ?: return
        playing.value = c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)
        shuffle.value = c.shuffleModeEnabled
        repeat.value = c.repeatMode
        val items = (0 until c.mediaItemCount).map { trackOf(c.getMediaItemAt(it)) }
        if (items != queue.value) queue.value = items
        index.value = c.currentMediaItemIndex
        val cur = c.currentMediaItem?.let { trackOf(it) }
        if (cur?.uri != now.value?.uri) { now.value = cur; changes.value++ }
    }
}
