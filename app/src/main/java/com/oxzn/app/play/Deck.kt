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

    /** keep the background still for a whole song: one designed frame, not a slideshow */
    fun ensureArt(mediaId: String?, pal: List<Int>, cover: Bitmap?, title: String) {
        if (mediaId == artFor && art != null) return
        val b = Bitmap.createBitmap(360, 210, Bitmap.Config.RGB_565)
        CardArt.still(b, pal, cover, title, (mediaId ?: title).hashCode())
        art = b; artFor = mediaId
    }

    fun build(ctx: Context, player: Player): Notification {
        channel(ctx)
        val md = player.currentMediaItem?.mediaMetadata ?: player.mediaMetadata
        val ex = player.currentMediaItem?.mediaMetadata?.extras
        val pal = ex?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL
        val title = (ex?.getString("title") ?: md.title?.toString() ?: "oxzn")
        val (t, a) = Track.split(title, md.artist?.toString() ?: "")
        val playing = player.isPlaying
        ensureArt(player.currentMediaItem?.mediaId, pal, Art.cover(ex?.getString("cover")), t)
        val pos = player.currentPosition.coerceAtLeast(0)
        val dur = player.duration.takeIf { it > 0 } ?: 0L
        val vivid = pal[0]
        val light = pal[2]

        fun fill(rv: RemoteViews, big: Boolean) {
            art?.let { rv.setImageViewBitmap(R.id.deck_art, it) }
            rv.setTextViewText(R.id.deck_title, t.uppercase())
            rv.setImageViewResource(R.id.deck_play, if (playing) R.drawable.ic_n_pause else R.drawable.ic_n_play)
            rv.setOnClickPendingIntent(R.id.deck_play, pi(ctx, PlayerService.A_TOGGLE, 1))
            rv.setOnClickPendingIntent(R.id.deck_next, pi(ctx, PlayerService.A_NEXT, 2))
            // paused: the waves stop by disappearing; playing: the tempo-matched set shows
            val waves = listOf(R.id.deck_w_slow, R.id.deck_w_mid, R.id.deck_w_fast)
            if (!big) {
                rv.setViewVisibility(R.id.deck_w_mid, if (playing) android.view.View.VISIBLE else android.view.View.INVISIBLE)
                tint(rv, R.id.deck_w_mid, vivid)
                return
            }
            waves.forEachIndexed { i, id -> rv.setViewVisibility(id, if (playing && i == tempo) android.view.View.VISIBLE else android.view.View.GONE); tint(rv, id, vivid) }
            listOf(R.id.deck_w2_slow, R.id.deck_w2_mid, R.id.deck_w2_fast).forEachIndexed { i, id ->
                rv.setViewVisibility(id, if (playing && i == tempo) android.view.View.VISIBLE else android.view.View.GONE); tint(rv, id, light)
            }
            listOf(R.id.deck_rings_slow, R.id.deck_rings_mid, R.id.deck_rings_fast).forEachIndexed { i, id ->
                rv.setViewVisibility(id, if (playing && i == tempo) android.view.View.VISIBLE else android.view.View.GONE); tint(rv, id, vivid)
            }
            rv.setViewVisibility(R.id.deck_eq_calm, if (playing && !hype) android.view.View.VISIBLE else android.view.View.GONE)
            rv.setViewVisibility(R.id.deck_eq_hype, if (playing && hype) android.view.View.VISIBLE else android.view.View.GONE)
            tint(rv, R.id.deck_eq_calm, light); tint(rv, R.id.deck_eq_hype, vivid)
            rv.setViewVisibility(R.id.deck_scan, if (playing) android.view.View.VISIBLE else android.view.View.GONE)
            rv.setTextViewText(R.id.deck_bpm, if (bpm > 0) "$bpm" else "")
            rv.setTextViewText(R.id.deck_artist, a.ifBlank { "oxzn" })
            rv.setInt(R.id.deck_tag, "setBackgroundColor", vivid)
            rv.setTextViewText(R.id.deck_tag, if (playing) "● OXZN DECK${if (bpm > 0) " · $bpm BPM" else ""}" else "❚❚ PAUSED")
            rv.setProgressBar(R.id.deck_seek, 1000, if (dur > 0) (pos * 1000 / dur).toInt() else 0, false)
            if (Build.VERSION.SDK_INT >= 31) runCatching { rv.setColorStateList(R.id.deck_seek, "setProgressTintList", ColorStateList.valueOf(vivid)) }
            rv.setChronometer(R.id.deck_time, SystemClock.elapsedRealtime() - pos, null, playing)
            rv.setTextViewText(R.id.deck_dur, if (dur > 0) " / " + fmt(dur) else "")
            rv.setOnClickPendingIntent(R.id.deck_prev, pi(ctx, PlayerService.A_PREV, 3))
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
            .setColor(vivid)
            .setColorized(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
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
