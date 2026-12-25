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
    private lateinit var live: LivePlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs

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
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(com.oxzn.app.fx.Desk(), tee)).build()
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
        if (!prefs.deckFix31) {
            // older builds could switch the deck off by mistake (oxzn closed or updated while it went up): give it a fresh try
            prefs.deckFix31 = true; prefs.deckBroken = false; prefs.deckPending = false
        }
        if (prefs.deckPending) {
            // the deck was going up when oxzn last died. Only give up on it if Android actually rejected it.
            val rejected = if (android.os.Build.VERSION.SDK_INT >= 30) runCatching {
                val am = getSystemService(android.app.ActivityManager::class.java)
                val last = am.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()
                last != null && last.reason == android.app.ApplicationExitInfo.REASON_CRASH &&
                    (last.description ?: "").contains("notification", ignoreCase = true)
            }.getOrDefault(false) else true
            prefs.deckPending = false
            if (rejected) {
                prefs.deckBroken = true
                android.util.Log.w("oxzn", "deck notification disabled: Android rejected it")
            }
        }
        live = LivePlayer(player)
        live.autoStill = prefs.liveArt
        setMediaNotificationProvider(Deck.Provider(this))
        session = MediaSession.Builder(this, live).setSessionActivity(open).build()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH_STRIP, "Live visual strip", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false); setSound(null, null); enableVibration(false)
            }
        )
        com.oxzn.app.fx.Fx.load(this)
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                android.util.Log.i("oxzn", "playWhenReady=$playWhenReady reason=$reason")
            }
            override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                android.util.Log.i("oxzn", "suppression=$reason")
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { Now.playing = isPlaying }
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                mediaItem?.mediaId?.let { recentUris.addLast(it); while (recentUris.size > 25) recentUris.removeFirst() }
                // KEEP IT GOING: on the last song of the queue, oxzn lines up the songs that sound closest to it
                if (prefs.endless && player.currentMediaItemIndex == player.mediaItemCount - 1) runCatching { keepGoing(mediaItem?.mediaId) }
                mediaItem?.mediaMetadata?.let { md ->
                    val ex = md.extras
                    Now.track = Track(
                        uri = mediaItem.mediaId, name = "", title = md.title?.toString() ?: ex?.getString("title") ?: "", artist = md.artist?.toString() ?: "",
                        durationMs = 0, size = 0, modified = 0, cover = ex?.getString("cover"),
                        pal = ex?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL,
                    )
                }
                Glyphs.newSong(kotlin.random.Random.nextInt(4))
                val md = mediaItem?.mediaMetadata ?: return
                Stats.started(this@PlayerService, md.title?.toString() ?: "", md.artist?.toString() ?: "", md.extras?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL)
                // the diary: the song before this one ended by itself (auto/repeat) or you moved on
                val fin = reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                runCatching { Diary.begin(this@PlayerService, md.title?.toString() ?: "", md.artist?.toString() ?: "", mediaItem.mediaId, player.duration.takeIf { it > 0 } ?: 0L, fin) }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == androidx.media3.common.Player.STATE_ENDED) runCatching { Diary.close(this@PlayerService, true) }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.e("oxzn", "player error", error)
            }
        })
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { Diary.load(this@PlayerService) }
        scope.launch { stripLoop() }
        scope.launch { deskLoop() }
        scope.launch { beatLoop() }
        scope.launch { artLoop() }
        scope.launch { glyphLoop() }
        // where the song is, for the Glyph Toy and anything else outside the app
        scope.launch { while (true) { Now.posMs = player.currentPosition.coerceAtLeast(0); Now.durMs = player.duration.coerceAtLeast(0); delay(1000) } }
    }

    private val power by lazy { getSystemService(android.os.PowerManager::class.java) }
    private val recentUris = ArrayDeque<String>()
    private fun keepGoing(uri: String?) {
        val here = Sonic.of(uri) ?: return
        val inQueue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
        val recent = recentUris.toSet()
        fun dist(m: Sonic.SongMap): Float {
            val tempo = if (here.bpm > 0 && m.bpm > 0) kotlin.math.abs(here.bpm - m.bpm) / 60f else 0.3f
            return kotlin.math.abs(here.energy - m.energy) * 2f + kotlin.math.abs(here.bright - m.bright) + tempo
        }
        val next = Crate.tracks.value
            .filter { it.uri !in inQueue && it.uri !in recent }
            .mapNotNull { t -> Sonic.of(t.uri)?.let { t to dist(it) } }
            .sortedBy { it.second }
            .take(3)
            .map { Hub.item(it.first) }
        if (next.isNotEmpty()) {
            player.addMediaItems(next)
            android.util.Log.i("oxzn", "keep it going: +${next.size}")
        }
    }

    /** Glyph Matrix phones keep the lights dancing with oxzn in the background; the player screen takes over when it's open */
    private suspend fun glyphLoop() {
        if (!Glyphs.matrixPhone()) return
        val f = Pulse.Frame()
        var mine = false
        while (scope.isActive) {
            val want = prefs.glyph && !prefs.minimal && player.isPlaying && !Glyphs.uiActive
            if (want) {
                if (!Glyphs.running()) { Glyphs.start(this@PlayerService); mine = true }
                if (mine) {
                    withContext(Dispatchers.Default) { Pulse.analyze(f, true, prefs.calm) }
                    Glyphs.show(f, true)
                }
                delay(66)
            } else {
                if (mine && !Glyphs.uiActive) { Glyphs.stop() }
                mine = false
                delay(500)
            }
        }
        if (mine) Glyphs.stop()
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
        runCatching { Diary.close(this, false) }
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
        val bmp = Bitmap.createBitmap(640, 200, Bitmap.Config.ARGB_8888)
        val t0 = System.nanoTime()
        var shown = false
        var lastLog = 0L
        var fails = 0
        var nowWidgets: IntArray? = null
        var deckKey = ""
        var deckAt = 0L
        var widgetCheck = 0L
        while (scope.isActive) {
            try {
                val has = player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE
                if (nowWidgets == null || System.currentTimeMillis() - widgetCheck > 10_000) { nowWidgets = OxWidget.ids(this@PlayerService); widgetCheck = System.currentTimeMillis() }
                if (has && Deck.enabled(this@PlayerService)) {
                    if (shown) { cancelStrip(); shown = false }
                    val playing = player.isPlaying
                    val key = "$playing|${player.currentMediaItem?.mediaId}"
                    val nowMs = System.currentTimeMillis()
                    // with the screen off nobody sees the deck: no listening, no redraws, until it comes back on
                    val seen = power.isInteractive
                    if (seen && playing) withContext(Dispatchers.Default) { Pulse.analyze(frame, true, prefs.calm); Deck.listen(frame) }
                    if (key != deckKey || (playing && seen && nowMs - deckAt > 3000)) {
                        deckKey = key; deckAt = nowMs
                        Deck.guard(this@PlayerService)
                        // read the player here, draw the card on a worker thread
                        val sn = Deck.snap(live)
                        val n = withContext(Dispatchers.Default) { Deck.buildFrom(this@PlayerService, sn) }
                        getSystemService(NotificationManager::class.java).notify(Deck.ID, n)
                    }
                    delay(if (seen) 350 else 1000); continue
                }
                val wantStrip = prefs.liveStrip
                if ((!wantStrip && nowWidgets!!.isEmpty()) || !has) {
                    if (shown) { cancelStrip(); shown = false }
                    delay(800); continue
                }
                if (!power.isInteractive) { delay(1500); continue } // screen off: the strip and widgets wait
                val playing = player.isPlaying
                val t = (System.nanoTime() - t0) / 1e9f
                val calm = prefs.calm
                val pal = palOf()
                val cover = coverOf()
                val title = player.mediaMetadata.title?.toString() ?: "oxzn"
                val artist = player.mediaMetadata.artist?.toString() ?: ""
                withContext(Dispatchers.Default) {
                    Pulse.analyze(frame, playing, calm)
                    CardArt.render(bmp, frame, pal, t, Art.cover(cover), title, (t / 6f).toInt() + 3, calm)
                }
                if (wantStrip) postStrip(bmp, title, artist, playing) else if (shown) cancelStrip()
                OxWidget.push(this@PlayerService, nowWidgets!!, bmp, title, artist, playing)
                if (!shown && wantStrip) android.util.Log.i("oxzn", "live strip posted")
                shown = wantStrip
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastLog > 5000) {
                    lastLog = nowMs
                    android.util.Log.i("oxzn", "pulse written=${Pulse.written} silent=${frame.silent} playing=$playing kick=${frame.kicks} snare=${frame.snares} hat=${frame.hats} bpm=${frame.bpm.toInt()}")
                }
                fails = 0
                delay(if (playing) 700 else 1500)  // Android sheds anything past ~5 notification updates a second
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Throwable) {
                android.util.Log.e("oxzn", "live strip failed", e)
                if (++fails > 5) { delay(10_000); fails = 0 } else delay(1000)
            }
        }
    }

    /** Speed and pitch, the tape-stop brake, A-B loop and the sleep timer, all run here so they work with the screen off. */
    private suspend fun deskLoop() {
        val Fx = com.oxzn.app.fx.Fx
        scope.launch {
            kotlinx.coroutines.flow.combine(Fx.speed, Fx.pitch) { a, b -> a to b }.collect { (sp, pt) ->
                runCatching { player.playbackParameters = androidx.media3.common.PlaybackParameters(sp, pt) }
            }
        }
        scope.launch {
            Fx.brake.collect { n ->
                if (n == 0) return@collect
                // wind down like a deck losing power, pause, then snap back to normal so the next play is clean
                val sp = Fx.speed.value; val pt = Fx.pitch.value
                for (i in 1..14) {
                    val k = 1f - i / 14f
                    val e = k * k
                    runCatching { player.playbackParameters = androidx.media3.common.PlaybackParameters((sp * e).coerceAtLeast(0.1f), (pt * e).coerceAtLeast(0.1f)) }
                    delay(45)
                }
                player.pause()
                player.playbackParameters = androidx.media3.common.PlaybackParameters(sp, pt)
            }
        }
        var lastTick = System.currentTimeMillis()
        while (scope.isActive) {
            try {
                val nowMs = System.currentTimeMillis()
                if (player.isPlaying) {
                    val md = player.mediaMetadata
                    Stats.tick(this@PlayerService, md.title?.toString() ?: "", md.artist?.toString() ?: "", (nowMs - lastTick).coerceAtMost(1000))
                    Diary.add(this@PlayerService, (nowMs - lastTick).coerceAtMost(1000), player.duration.takeIf { it > 0 } ?: 0L)
                }
                lastTick = nowMs
                val a = Fx.loopA.value; val b = Fx.loopB.value
                if (a >= 0 && b > a && player.isPlaying && player.currentPosition >= b) player.seekTo(a)
                val at = Fx.sleepAt.value
                if (at > 0) {
                    val left = at - System.currentTimeMillis()
                    // fade the last 30 seconds out
                    Fx.master = (left / 30_000f).coerceIn(0f, 1f) * Fx.fadeGain
                    if (left <= 0) {
                        player.pause(); Fx.sleepAt.value = 0; Fx.sleepTotal.value = 0
                        delay(400); Fx.master = 1f
                    }
                } else Fx.master = Fx.fadeGain
                // song-to-song fade: ease out the tail, ease the next song in
                val fadeMs = Fx.fade * 1000L
                if (fadeMs > 0 && player.isPlaying) {
                    val d = player.duration
                    val p = player.currentPosition
                    Fx.fadeGain = when {
                        d > fadeMs * 3 && player.hasNextMediaItem() && d - p < fadeMs -> ((d - p) / fadeMs.toFloat()).coerceIn(0.05f, 1f)
                        p < fadeMs / 2 && player.currentMediaItemIndex > 0 -> (0.05f + p / (fadeMs / 2f)).coerceIn(0.05f, 1f)
                        else -> 1f
                    }
                } else Fx.fadeGain = 1f
            } catch (e: Throwable) { android.util.Log.w("oxzn", "desk loop", e) }
            delay(if (Fx.loopB.value > 0) 40 else 250)
        }
    }

    /** Buzz and/or flash the camera light on every kick, while playing. Works with the screen off. */
    private suspend fun beatLoop() {
        val Fx = com.oxzn.app.fx.Fx
        val frame = Pulse.Frame()
        val vib = if (android.os.Build.VERSION.SDK_INT >= 31) getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(android.os.Vibrator::class.java)
        val cam = getSystemService(android.hardware.camera2.CameraManager::class.java)
        val torchId = runCatching {
            cam.cameraIdList.firstOrNull { cam.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull()
        var lastKicks = -1
        var torchOn = false
        while (scope.isActive) {
            val want = (Fx.feel || (Fx.torch && !prefs.calm)) && player.isPlaying
            if (!want) {
                if (torchOn && torchId != null) { runCatching { cam.setTorchMode(torchId, false) }; torchOn = false }
                lastKicks = -1
                delay(500); continue
            }
            withContext(Dispatchers.Default) { Pulse.analyze(frame, true, false) }
            if (lastKicks >= 0 && frame.kicks > lastKicks) {
                val strength = frame.kick.coerceIn(0.3f, 1f)
                if (Fx.feel && vib != null) runCatching {
                    vib.vibrate(android.os.VibrationEffect.createOneShot(28L, (strength * 255).toInt().coerceIn(40, 255)))
                }
                if (Fx.torch && !prefs.calm && torchId != null) {
                    runCatching { cam.setTorchMode(torchId, true) }; torchOn = true
                    scope.launch { delay(70); runCatching { cam.setTorchMode(torchId, false) }; torchOn = false }
                }
            }
            lastKicks = frame.kicks
            delay(16)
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
    /**
     * The system media card: Android draws it, we can only hand it a picture.
     * So we render a new frame from the live audio about once a second (faster on loud
     * passages) and swap it in through [LivePlayer], which never touches playback.
     */
    private suspend fun artLoop() {
        val frame = Pulse.Frame()
        val bmp = Bitmap.createBitmap(CardArt.W, CardArt.H, Bitmap.Config.ARGB_8888)
        val t0 = System.nanoTime()
        var look = 0
        var lookSince = System.nanoTime()
        var lastKicks = 0
        var wasOn = false
        var pushes = 0
        while (scope.isActive) {
            try {
                live.autoStill = prefs.liveArt
                val on = prefs.liveArt && prefs.liveFrames && !Deck.enabled(this@PlayerService) && player.isPlaying && player.mediaItemCount > 0
                if (!on) {
                    if (wasOn) { live.clear(); live.push(null, null); live.clear(); wasOn = false }
                    delay(700); continue
                }
                wasOn = true
                val t = (System.nanoTime() - t0) / 1e9f
                val ex = player.currentMediaItem?.mediaMetadata?.extras
                val pal = ex?.getIntArray("pal")?.toList() ?: Track.DEFAULT_PAL
                val cover = Art.cover(ex?.getString("cover"))
                val md = player.mediaMetadata
                val title = md.title?.toString() ?: "oxzn"
                val artist = md.artist?.toString() ?: ""
                val calm = prefs.calm
                val bytes = withContext(Dispatchers.Default) {
                    Pulse.analyze(frame, true, calm)
                    // change look every ~8s, or on every 16th kick when the beat is strong
                    val now = System.nanoTime()
                    if (now - lookSince > 8_000_000_000L || (frame.kicks - lastKicks >= 16 && now - lookSince > 4_000_000_000L)) {
                        look++; lookSince = now; lastKicks = frame.kicks
                    }
                    CardArt.render(bmp, frame, pal, t, cover, title, look, calm)
                    Art.jpeg(bmp, 82)
                }
                val sub = if (prefs.liveCardText) "${artist.ifBlank { "oxzn" }}  ${CardArt.textMeter(frame)}" else null
                live.push(bytes, sub)
                if (pushes++ % 30 == 0) android.util.Log.i("oxzn", "live card frame #$pushes look=${CardArt.lookName(look)} bytes=${bytes.size}")
                // louder music, faster frames; Android drops updates that come too fast
                delay(if (calm) 2200L else (1400L - (frame.energy * 600f).toLong()).coerceIn(800L, 1400L))
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Throwable) {
                android.util.Log.w("oxzn", "live card frame failed", e)
                delay(2000)
            }
        }
}
}
