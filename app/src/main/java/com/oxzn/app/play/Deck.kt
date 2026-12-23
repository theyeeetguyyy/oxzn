package com.oxzn.app.play

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.oxzn.app.MainActivity
import com.oxzn.app.Prefs
import com.oxzn.app.R

/**
 * oxzn's own now-playing notification. Android won't let apps animate its media card,
 * but it does run animated vector drawables inside a notification on its own render thread,
 * smoothly, at screen rate. So the motion here (waves, beat rings, EQ, scan light) is drawn
 * by the phone itself; oxzn only picks which tempo and energy version is showing,
 * from the live audio, and moves the wavy seek line.
 */
object Deck {
    const val ID = DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID
    private const val CH = "oxzn_deck2"

    @Volatile var art: Bitmap? = null
    @Volatile var artFor: String? = null
    /** 0 slow, 1 mid, 2 fast; picked from the detected BPM */
    @Volatile var tempo = 1
    @Volatile var hype = false
    @Volatile var bpm = 0

    fun enabled(ctx: Context): Boolean {
        val p = Prefs(ctx)
        return p.deck && !p.deckBroken && androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    @Volatile private var proven = false
    /** the first time the deck goes up, remember we're trying; clear it once it has survived a few seconds */
    fun guard(ctx: Context) {
        if (proven) return
        val p = Prefs(ctx)
        if (!p.deckPending) {
            p.deckPending = true
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ p.deckPending = false; proven = true }, 5000)
        }
    }

    fun channel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Now playing (oxzn deck)", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setShowBadge(false); enableVibration(false); setSound(null, null)
            }
        )
    }

    private fun pi(ctx: Context, action: String, code: Int) = PendingIntent.getService(
        ctx, 300 + code, Intent(ctx, PlayerService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** the cover, square, cached for the whole song */
    fun ensureArt(mediaId: String?, pal: List<Int>, cover: Bitmap?) {
        if (mediaId == artFor && art != null) return
        val n = 160
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        if (cover != null) {
            val side = minOf(cover.width, cover.height)
            val src = android.graphics.Rect((cover.width - side) / 2, (cover.height - side) / 2, (cover.width + side) / 2, (cover.height + side) / 2)
            c.drawBitmap(cover, src, android.graphics.Rect(0, 0, n, n), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        } else {
            // no cover: a plain block in the song's own colours
            val p = android.graphics.Paint()
            p.shader = android.graphics.LinearGradient(0f, 0f, n.toFloat(), n.toFloat(), pal[1], pal[0], android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p)
        }
        art = b; artFor = mediaId
    }

    /** a near-black card with just a hint of the song's colour */
    private fun shade(c: Int): Int {
        val k = 0.16f
        val r = (0x0E * (1 - k) + android.graphics.Color.red(c) * k).toInt()
        val g = (0x0E * (1 - k) + android.graphics.Color.green(c) * k).toInt()
        val b = (0x10 * (1 - k) + android.graphics.Color.blue(c) * k).toInt()
        return android.graphics.Color.rgb(r, g, b)
    }

    /** which edition each song got; dealt once per song so it stays put while the song plays */
    private val dealt = HashMap<String, Int>()
    private var lastEd = -1
    fun editionFor(ctx: Context, mediaId: String?): Int {
        val pick = Prefs(ctx).deckStyle
        if (pick >= 0) return pick
        val k = mediaId ?: "?"
        return dealt.getOrPut(k) {
            // MAGAZINE lets the cover's own text show through and reads as clutter, so it's only dealt when picked
            val deck = DeckArt.editions.indices.filter { DeckArt.editions[it].name != "MAGAZINE" && it != lastEd }
            val e = deck.random()
            lastEd = e; e
        }
    }
    private var bigBmp: Bitmap? = null
    private var smallBmp: Bitmap? = null
    private var coverFull: Bitmap? = null
    private var coverFor: String? = null

    /** what the deck shows, read from the player on its own thread so the drawing can happen anywhere */
    class Snap(val mediaId: String?, val title: String, val artist: String, val pal: List<Int>, val cover: String?,
               val playing: Boolean, val pos: Long, val dur: Long)

    fun snap(player: Player): Snap {
        val md = player.currentMediaItem?.mediaMetadata ?: player.mediaMetadata
        val ex = player.currentMediaItem?.mediaMetadata?.extras
        return Snap(
            player.currentMediaItem?.mediaId,
            ex?.getString("title") ?: md.title?.toString() ?: "oxzn",
            md.artist?.toString() ?: "",
            ex?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL,
            ex?.getString("cover"),
            player.isPlaying,
            player.currentPosition.coerceAtLeast(0),
            player.duration.takeIf { it > 0 } ?: 0L,
        )
    }

    fun build(ctx: Context, player: Player): Notification = buildFrom(ctx, snap(player))

    /** draws the deck; safe off the main thread, one at a time since the bitmaps are reused */
    @Synchronized
    fun buildFrom(ctx: Context, sn: Snap): Notification {
        channel(ctx)
        val pr = Prefs(ctx)
        val style = if (pr.minimal) PLAIN else pr.deckStyle
        if (style != PLAIN) runCatching { return buildEdition(ctx, sn) }
            .onFailure { android.util.Log.w("oxzn", "deck edition failed, using the plain deck", it) }
        return buildPlain(ctx, sn)
    }

    const val PLAIN = 99

    private fun buildEdition(ctx: Context, sn: Snap): Notification {
        val pal = sn.pal
        val (t, a) = Track.split(sn.title, sn.artist)
        val playing = sn.playing
        val id = sn.mediaId
        if (coverFor != id) { coverFull = Art.cover(sn.cover); coverFor = id }
        val ed = editionFor(ctx, id)
        val song = DeckArt.Song(t, a, coverFull, pal, sn.pos, sn.dur, playing, (id ?: t).hashCode())
        val big = bigBmp ?: Bitmap.createBitmap(DeckArt.W, DeckArt.H, Bitmap.Config.ARGB_8888).also { bigBmp = it }
        val small = smallBmp ?: Bitmap.createBitmap(DeckArt.SW, DeckArt.SH, Bitmap.Config.ARGB_8888).also { smallBmp = it }
        DeckArt.render(ctx, big, ed, song)
        DeckArt.renderSmall(ctx, small, ed, song)
        // the card around the picture takes the picture's own edge colour, so it reads as one piece, edge to edge
        val edge = edgeColor(big)
        val layout = if (DeckArt.editions[ed % DeckArt.editions.size].zone == DeckArt.Zone.RIGHT) R.layout.deck_ed_right else R.layout.deck_ed_bottom
        val bigRv = RemoteViews(ctx.packageName, layout).apply {
            setImageViewBitmap(R.id.deck_img, big)
            setOnClickPendingIntent(R.id.z_prev, pi(ctx, PlayerService.A_PREV, 3))
            setOnClickPendingIntent(R.id.z_play, pi(ctx, PlayerService.A_TOGGLE, 1))
            setOnClickPendingIntent(R.id.z_next, pi(ctx, PlayerService.A_NEXT, 2))
        }
        val smallRv = RemoteViews(ctx.packageName, R.layout.deck_ed_small).apply {
            setImageViewBitmap(R.id.deck_img, small)
            setOnClickPendingIntent(R.id.z_play, pi(ctx, PlayerService.A_TOGGLE, 1))
            setOnClickPendingIntent(R.id.z_next, pi(ctx, PlayerService.A_NEXT, 2))
        }
        val open = PendingIntent.getActivity(
            ctx, 305, Intent(ctx, MainActivity::class.java).setAction("com.oxzn.app.PLAYER").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setCustomContentView(smallRv)
            .setCustomBigContentView(bigRv)
            .setCustomHeadsUpContentView(smallRv)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setContentTitle(t)
            .setContentText(a)
            .setSubText(DeckArt.editions[ed % DeckArt.editions.size].name.lowercase())
            .setContentIntent(open)
            .setDeleteIntent(pi(ctx, PlayerService.A_STOP, 4))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(playing)
            .setColor(edge)
            .setColorized(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    private fun buildPlain(ctx: Context, sn: Snap): Notification {
        val pal = sn.pal
        val (t, a) = Track.split(sn.title, sn.artist)
        val playing = sn.playing
        if (sn.mediaId != artFor || art == null) ensureArt(sn.mediaId, pal, Art.cover(sn.cover))
        val pos = sn.pos
        val dur = sn.dur
        val vivid = pal[0]

        fun fill(rv: RemoteViews, big: Boolean) {
            art?.let { rv.setImageViewBitmap(R.id.deck_cover, it) }
            rv.setTextViewText(R.id.deck_title, t)
            rv.setTextViewText(R.id.deck_artist, a.ifBlank { "oxzn" })
            rv.setImageViewResource(R.id.deck_play, if (playing) R.drawable.ic_n_pause else R.drawable.ic_n_play)
            rv.setOnClickPendingIntent(R.id.deck_play, pi(ctx, PlayerService.A_TOGGLE, 1))
            rv.setOnClickPendingIntent(R.id.deck_next, pi(ctx, PlayerService.A_NEXT, 2))
            if (!big) return
            rv.setOnClickPendingIntent(R.id.deck_prev, pi(ctx, PlayerService.A_PREV, 3))
            // the one thing that moves: a small EQ in the song's colour, only while it plays
            rv.setViewVisibility(R.id.deck_eq, if (playing) android.view.View.VISIBLE else android.view.View.INVISIBLE)
            tint(rv, R.id.deck_eq, vivid)
            rv.setProgressBar(R.id.deck_seek, 1000, if (dur > 0) (pos * 1000 / dur).toInt() else 0, false)
            if (Build.VERSION.SDK_INT >= 31) runCatching { rv.setColorStateList(R.id.deck_seek, "setProgressTintList", ColorStateList.valueOf(vivid)) }
            rv.setChronometer(R.id.deck_time, SystemClock.elapsedRealtime() - pos, null, playing)
            rv.setTextViewText(R.id.deck_dur, if (dur > 0) fmt(dur) else "")
        }

        val small = RemoteViews(ctx.packageName, R.layout.deck_small).also { fill(it, false) }
        val big = RemoteViews(ctx.packageName, R.layout.deck_big).also { fill(it, true) }
        val open = PendingIntent.getActivity(
            ctx, 305, Intent(ctx, MainActivity::class.java).setAction("com.oxzn.app.PLAYER").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setCustomContentView(small)
            .setCustomBigContentView(big)
            .setCustomHeadsUpContentView(small)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setContentTitle(t)
            .setContentText(a)
            .setContentIntent(open)
            .setDeleteIntent(pi(ctx, PlayerService.A_STOP, 4))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(playing)
            .setColor(shade(vivid))
            .setColorized(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    /** average colour along the picture's border */
    private fun edgeColor(b: Bitmap): Int {
        var r = 0L; var g = 0L; var bl = 0L; var n = 0
        fun add(c: Int) { r += android.graphics.Color.red(c); g += android.graphics.Color.green(c); bl += android.graphics.Color.blue(c); n++ }
        val w = b.width; val h = b.height
        for (x in 0 until w step 8) { add(b.getPixel(x, 1)); add(b.getPixel(x, h - 2)) }
        for (y in 0 until h step 8) { add(b.getPixel(1, y)); add(b.getPixel(w - 2, y)) }
        if (n == 0) return android.graphics.Color.BLACK
        return android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
    }

    private fun tint(rv: RemoteViews, id: Int, color: Int) {
        if (Build.VERSION.SDK_INT >= 31) runCatching { rv.setColorStateList(id, "setIndeterminateTintList", ColorStateList.valueOf(color)) }
    }

    private fun fmt(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    /** pick the tempo/energy versions from what the music is doing right now */
    fun listen(f: Pulse.Frame) {
        if (f.bpm > 0) bpm = f.bpm.toInt()
        tempo = when { bpm == 0 -> 1; bpm < 95 -> 0; bpm < 128 -> 1; else -> 2 }
        hype = f.energy > 0.32f || f.level > 0.45f
    }

    /** media3 asks this whenever the player changes; deck when allowed, Android's card otherwise */
    class Provider(private val ctx: Context) : MediaNotification.Provider {
        private val fallback = DefaultMediaNotificationProvider.Builder(ctx).build()

        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback,
        ): MediaNotification =
            if (enabled(ctx)) { guard(ctx); MediaNotification(ID, build(ctx, mediaSession.player)) }
            else fallback.createNotification(mediaSession, customLayout, actionFactory, onNotificationChangedCallback)

        override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
            fallback.handleCustomCommand(session, action, extras)
    }
}
