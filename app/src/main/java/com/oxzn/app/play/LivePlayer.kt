package com.oxzn.app.play

import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Wraps the real player for the media session only, so the system media card gets
 * fresh artwork (and a live subtitle) without touching the playing song at all.
 * The music never stops or rebuffers when the picture changes.
 */
@UnstableApi
class LivePlayer(private val real: Player) : ForwardingPlayer(real) {
    @Volatile private var art: ByteArray? = null
    @Volatile private var subtitle: String? = null
    private val ls = CopyOnWriteArraySet<Player.Listener>()
    private val stills = LinkedHashMap<String, ByteArray>()
    /** give every song a designed still instead of its plain cover */
    @Volatile var autoStill = true

    override fun addListener(listener: Player.Listener) { super.addListener(listener); ls += listener }
    override fun removeListener(listener: Player.Listener) { super.removeListener(listener); ls -= listener }

    override fun getMediaMetadata(): MediaMetadata {
        val base = super.getMediaMetadata()
        val a = art
        val s = subtitle
        if (a == null && s == null) {
            val item = real.currentMediaItem ?: return base
            val ex = item.mediaMetadata.extras
            if (autoStill) {
                // one designed frame per song, made before Android ever sees the plain cover
                val bytes = synchronized(stills) {
                    stills[item.mediaId] ?: runCatching {
                        val b = android.graphics.Bitmap.createBitmap(CardArt.W, CardArt.H, android.graphics.Bitmap.Config.ARGB_8888)
                        val pal = ex?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL
                        val title = Track.split(ex?.getString("title") ?: item.mediaMetadata.title?.toString() ?: "oxzn", "").first
                        CardArt.still(b, pal, Art.cover(ex?.getString("cover")), title, item.mediaId.hashCode())
                        Art.jpeg(b, 88).also { b.recycle() }
                    }.getOrNull()?.also { stills[item.mediaId] = it; if (stills.size > 12) stills.remove(stills.keys.first()) }
                }
                if (bytes != null) return base.buildUpon().setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).setArtworkUri(null).build()
            }
            val cover = ex?.getString("cover") ?: return base
            return base.buildUpon().setArtworkUri(android.net.Uri.fromFile(java.io.File(cover))).build()
        }
        return base.buildUpon().apply {
            if (a != null) { setArtworkData(a, MediaMetadata.PICTURE_TYPE_FRONT_COVER); setArtworkUri(null) }
            if (s != null) { setArtist(s); setSubtitle(s) }
        }.build()
    }

    /** must be called on the player's thread */
    fun push(artwork: ByteArray?, sub: String?) {
        art = artwork; subtitle = sub
        val md = mediaMetadata
        val ev = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
        for (l in ls) {
            runCatching { l.onMediaMetadataChanged(md) }
            runCatching { l.onEvents(this, ev) }
        }
    }

    fun clear() { art = null; subtitle = null }
}
