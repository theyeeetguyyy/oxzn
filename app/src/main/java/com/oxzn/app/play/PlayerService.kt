package com.oxzn.app.play

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.oxzn.app.MainActivity
import com.oxzn.app.Prefs
import com.oxzn.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
class PlayerService : MediaSessionService() {

    companion object {
        const val A_TOGGLE = "oxzn.play.toggle"
        const val A_NEXT = "oxzn.play.next"
        const val A_PREV = "oxzn.play.prev"
        const val A_STOP = "oxzn.play.stop"
        private const val CH_STRIP = "oxzn_strip"
        private const val STRIP_ID = 4242
    }

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs
    private var liveArtBroken = false

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        val tee = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
            private var ch = 2
            private var fl = false
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                Pulse.reset(sampleRateHz); ch = channelCount; fl = encoding == C.ENCODING_PCM_FLOAT
            }
            override fun handleBuffer(buffer: ByteBuffer) = Pulse.feed(buffer, ch, fl)
        })
        val rf = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(tee)).build()
        }
        player = ExoPlayer.Builder(this, rf)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setAction("com.oxzn.app.PLAYER").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH_STRIP, "Live visual strip", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false); setSound(null, null); enableVibration(false)
            }
        )
        scope.launch { stripLoop() }
        scope.launch { artLoop() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            A_TOGGLE -> if (player.isPlaying) player.pause() else player.play()
            A_NEXT -> player.seekToNextMediaItem()
            A_PREV -> if (player.currentPosition > 3000) player.seekTo(0) else player.seekToPreviousMediaItem()
            A_STOP -> { player.pause(); cancelStrip() }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            cancelStrip()
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        cancelStrip()
        session?.release()
        player.release()
        session = null
        super.onDestroy()
    }

    private fun cancelStrip() = getSystemService(NotificationManager::class.java).cancel(STRIP_ID)

    private fun palOf(): List<Int> =
        player.currentMediaItem?.mediaMetadata?.extras?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL

    private fun coverOf(): String? = player.currentMediaItem?.mediaMetadata?.extras?.getString("cover")

    /** The live strip: a CPU-drawn generative frame pushed ~2.5x a second. */
    private suspend fun stripLoop() {
        val frame = Pulse.Frame()
        val bmp = Bitmap.createBitmap(560, 168, Bitmap.Config.RGB_565)
        val t0 = System.nanoTime()
        var shown = false
        var lastLog = 0L
        var fails = 0
        while (scope.isActive) {
            try {
                val has = player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE
                if (!prefs.liveStrip || !has) {
                    if (shown) { cancelStrip(); shown = false }
                    delay(800); continue
                }
                val playing = player.isPlaying
                val t = (System.nanoTime() - t0) / 1e9f
                val calm = prefs.calm
                val pal = palOf()
                val cover = coverOf()
                val title = player.mediaMetadata.title?.toString() ?: "oxzn"
                val artist = player.mediaMetadata.artist?.toString() ?: ""
                withContext(Dispatchers.Default) {
                    Pulse.analyze(frame, playing, calm)
                    Art.strip(bmp, frame, pal, t, Art.cover(cover), calm)
                }
                postStrip(bmp, title, artist, playing)
                if (!shown) android.util.Log.i("oxzn", "live strip posted")
                shown = true
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastLog > 5000) {
                    lastLog = nowMs
                    android.util.Log.i("oxzn", "pulse written=${Pulse.written} silent=${frame.silent} playing=$playing kick=${frame.kicks} snare=${frame.snares} hat=${frame.hats} bpm=${frame.bpm.toInt()}")
                }
                fails = 0
                delay(if (playing) 400 else 1500)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Throwable) {
                android.util.Log.e("oxzn", "live strip failed", e)
                if (++fails > 5) { delay(10_000); fails = 0 } else delay(1000)
            }
        }
    }

    private fun pi(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, PlayerService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun postStrip(bmp: Bitmap, title: String, artist: String, playing: Boolean) {
        fun views(layout: Int) = RemoteViews(packageName, layout).apply {
            setImageViewBitmap(R.id.strip_art, bmp)
            setTextViewText(R.id.strip_title, title.uppercase())
            setTextViewText(R.id.strip_artist, artist)
            setImageViewResource(R.id.strip_play, if (playing) R.drawable.ic_n_pause else R.drawable.ic_n_play)
            setOnClickPendingIntent(R.id.strip_play, pi(A_TOGGLE, 1))
            setOnClickPendingIntent(R.id.strip_next, pi(A_NEXT, 2))
            setOnClickPendingIntent(R.id.strip_prev, pi(A_PREV, 3))
        }
        val open = PendingIntent.getActivity(
            this, 5, Intent(this, MainActivity::class.java).setAction("com.oxzn.app.PLAYER").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, CH_STRIP)
            .setSmallIcon(R.drawable.ic_stat)
            .setCustomContentView(views(R.layout.strip_small))
            .setCustomBigContentView(views(R.layout.strip_big))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setContentIntent(open)
            .setDeleteIntent(pi(A_STOP, 4))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(playing)
            .setColor(palOf()[0])
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        getSystemService(NotificationManager::class.java).notify(STRIP_ID, n)
    }

    /**
     * Android draws the media card itself, so the closest we can get to live
     * visuals there is to swap its artwork for a freshly generated poster.
     */
    private suspend fun artLoop() {
        val frame = Pulse.Frame()
        var seed = 0
        while (scope.isActive) {
            delay(9000)
            if (!prefs.liveArt || liveArtBroken || !player.isPlaying) continue
            val idx = player.currentMediaItemIndex
            val item = player.currentMediaItem ?: continue
            val ex = item.mediaMetadata.extras ?: continue
            val track = Track(
                uri = item.mediaId, name = "", title = ex.getString("title") ?: "", artist = "",
                durationMs = 0, size = 0, modified = 0, cover = ex.getString("cover"),
                pal = ex.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL,
            )
            val bytes = withContext(Dispatchers.Default) {
                Pulse.analyze(frame, true, prefs.calm)
                Art.jpeg(Art.poster(track, frame, seed++))
            }
            if (player.currentMediaItemIndex != idx || player.currentMediaItem?.mediaId != item.mediaId) continue
            val before = player.currentPosition
            val md = item.mediaMetadata.buildUpon().setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            runCatching { player.replaceMediaItem(idx, item.buildUpon().setMediaMetadata(md).build()) }
            delay(400)
            // If swapping the item made playback stutter on this phone, stop doing it.
            if (player.playbackState == Player.STATE_BUFFERING || player.currentPosition + 200 < before) {
                liveArtBroken = true
                android.util.Log.w("oxzn", "live artwork disabled: replacing the item interrupted playback")
            } else {
                android.util.Log.i("oxzn", "live artwork swapped at ${player.currentPosition}ms")
            }
        }
    }
}
