package com.oxzn.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import kotlin.math.roundToInt
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.oxzn.app.Sfx
import com.oxzn.app.play.Crate
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Pulse
import com.oxzn.app.play.Track
import com.oxzn.app.viz.Base
import com.oxzn.app.viz.Gpu
import com.oxzn.app.viz.Palettes
import com.oxzn.app.viz.Preset
import com.oxzn.app.viz.Presets
import com.oxzn.app.viz.VizView
import com.oxzn.app.viz.inkOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val presetsHere: List<Preset> by lazy { Presets.available(Gpu.ok) }

fun presetAt(i: Int): Preset = presetsHere[((i % presetsHere.size) + presetsHere.size) % presetsHere.size]

/* ================================================================== THE WALL (now playing) */

private var wallBuilds = 0L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Wall(vm: OxVm, bottomInset: Int, covered: Boolean = false) {
    if (vm.minimal) { MinimalWall(vm, bottomInset); return }
    // a full-screen panel has been up for a moment: the visuals underneath stop drawing until it goes
    val rest by androidx.compose.runtime.produceState(false, covered) { if (covered) { delay(700); value = true } else value = false }
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val now by Hub.now.collectAsState()
    val playing by Hub.playing.collectAsState()
    val shuffle by Hub.shuffle.collectAsState()
    val repeat by Hub.repeat.collectAsState()
    val tracks by Crate.tracks.collectAsState()
    val changes by Hub.changes.collectAsState()
    val preset = presetAt(vm.vizIndex)
    val ink = remember(preset.id, now?.uri) { inkOf(preset, now) }
    // how often the whole wall rebuilds; logged so the emulator test can check it stays low
    SideEffect { wallBuilds++ }
    LaunchedEffect(Unit) { var last = wallBuilds; while (true) { delay(5000); android.util.Log.i("oxzn", "perf wall rebuilds/5s=${wallBuilds - last}"); last = wallBuilds } }

    // the clock: read through posNow() by the parts that need it, so the whole wall doesn't rebuild five times a second
    val posState = remember { mutableLongStateOf(0L) }
    val posNow = remember { { posState.longValue } }
    var dur by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { posState.longValue = Hub.position(); dur = Hub.duration(); delay(200) } }

    // the song read ahead of time (see Sonic): where it drops, where its sections change
    val sMaps by com.oxzn.app.play.Sonic.maps.collectAsState()
    val smap = sMaps[now?.uri]

    // AUTO: hop to a new engine. With the song's map, on its section changes; without one, every 20-35s
    LaunchedEffect(vm.autoViz, playing, smap) {
        if (!vm.autoViz || !playing) return@LaunchedEffect
        while (true) {
            delay(if (smap != null) 75_000L else 20_000L + Random.nextLong(15_000L))
            vm.autoPickViz()
        }
    }

    // LOOK-AHEAD: the wall knows a drop is coming. It tightens and darkens over the last seconds,
    // then cuts to a new visual exactly on the hit. Quiet stretches make the visuals sparse.
    var brace by remember { mutableFloatStateOf(0f) }
    var dropHit by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(smap, playing) {
        com.oxzn.app.viz.React.section = 1f
        if (smap == null || !playing) { brace = 0f; return@LaunchedEffect }
        var prev = Hub.position()
        while (true) {
            delay(50)
            val p = Hub.position()
            val jumped = p < prev || p - prev > 1500
            if (!jumped) {
                // a drop crossed since the last look
                smap.drops.firstOrNull { it in (prev + 1)..p }?.let {
                    dropHit = 1f
                    if (vm.autoViz || vm.vizPerSong) vm.autoPickViz()
                    if (!vm.calm) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
                // a section change crossed: AUTO cuts on it
                if (vm.autoViz && smap.sections.any { it in (prev + 1)..p } && smap.drops.none { kotlin.math.abs(it - p) < 4000 })
                    vm.autoPickViz()
            }
            prev = p
            val nd = smap.nextDrop(p)
            val dt = if (nd != null) nd - p else Long.MAX_VALUE
            val target = if (dt in 0..6000) (1f - dt / 6000f).let { it * it } else 0f
            val nb = brace + (target - brace) * 0.25f
            if (kotlin.math.abs(nb - brace) > 0.002f || (target == 0f && brace != 0f && nb < 0.002f)) brace = if (target == 0f && nb < 0.002f) 0f else nb
            if (dropHit > 0f) dropHit = (dropHit - 0.05f).coerceAtLeast(0f)
            // sparse in the quiet parts, fuller for a while after each drop
            val here = smap.at(p)
            val after = smap.drops.any { p - it in 0..8000 }
            com.oxzn.app.viz.React.section = when { after -> 1.15f; here < 0.25f -> 0.6f; else -> 1f }
        }
    }

    // DROP: when the music slams back in after a quieter stretch, the wall cuts to a new engine on that hit
    val dropPulse = rememberLivePulse(active = !rest)
    var lastDrop by remember { mutableLongStateOf(0L) }
    var dropFlash by remember { mutableFloatStateOf(0f) }
    // (this used to restart an effect on every frame, which rebuilt the whole player 60 times a second)
    val smapNow by androidx.compose.runtime.rememberUpdatedState(smap)
    LaunchedEffect(rest) {
        if (rest) return@LaunchedEffect
        val f = dropPulse.f
        var avg = 0.3f
        while (true) {
            withFrameNanos { }
            if (dropFlash > 0f) dropFlash = (dropFlash - 0.04f).coerceAtLeast(0f)
            if (f.silent) continue
            avg = avg * 0.995f + f.level * 0.005f
            val now = System.currentTimeMillis()
            if (smapNow == null && vm.autoViz && f.kick > 0.85f && f.level > avg * 1.9f && f.level > 0.35f && now - lastDrop > 12_000) {
                lastDrop = now
                vm.autoPickViz()
                if (!vm.calm) dropFlash = 1f
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    // shake the phone: CHAOS
    val shakeCtx = LocalContext.current
    androidx.compose.runtime.DisposableEffect(vm.shake) {
        if (!vm.shake) return@DisposableEffect onDispose { }
        val sm = shakeCtx.getSystemService(android.hardware.SensorManager::class.java)
        val acc = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        var last = 0L
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val g = kotlin.math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / 9.81f
                val now = System.currentTimeMillis()
                if (g > 2.7f && now - last > 1200) {
                    last = now
                    vm.chooseViz(vm.randomViz()); Sfx.play("drop", 0.8f)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (acc != null) sm.registerListener(l, acc, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm?.unregisterListener(l) }
    }

    val hearts by com.oxzn.app.play.Faves.hearts.collectAsState()
    val pins by com.oxzn.app.play.Faves.pins.collectAsState()
    LaunchedEffect(Unit) { com.oxzn.app.play.Faves.load(ctx) }
    // a song with a pinned visual always opens on it; otherwise every new song gets a fresh visual
    var lastSong by remember { mutableStateOf<String?>(null) }
    // warm up the next song: its cover is read into memory before it starts, so the change is instant
    LaunchedEffect(now?.uri) {
        val q = Hub.queue.value; val i = Hub.index.value
        val nx = q.getOrNull(i + 1) ?: return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.oxzn.app.play.Art.cover(nx.cover) }
    }
    LaunchedEffect(now?.uri) {
        val u = now?.uri ?: return@LaunchedEffect
        val pin = pins[u]
        if (pin != null) vm.pickViz(pin)
        else if (vm.vizPerSong && lastSong != null && lastSong != u) {
            vm.pickViz(vm.musicViz())
        }
        lastSong = u
    }
    val heartA = remember { Animatable(1f) }
    fun heartBurst() { scope.launch { heartA.snapTo(0f); heartA.animateTo(1f, tween(900)) } }

    // little stamps that pop where you tap
    var stamp by remember { mutableStateOf<Pair<Offset, String>?>(null) }
    val stampA = remember { Animatable(0f) }
    fun pop(at: Offset, s: String) { stamp = at to s; scope.launch { stampA.snapTo(0f); stampA.animateTo(1f, tween(650)) } }

    // long-press scrub ring
    var ring by remember { mutableStateOf<Offset?>(null) }
    var ringFrac by remember { mutableFloatStateOf(0f) }

    // title card after an engine change
    val card = remember { Animatable(0f) }
    LaunchedEffect(vm.vizIndex) { card.snapTo(1f); card.animateTo(0f, tween(1600, easing = LinearEasing)) }
    val swap = remember { Animatable(0f) }
    LaunchedEffect(changes) { if (changes > 0) { swap.snapTo(1f); swap.animateTo(0f, tween(700)) } }

    var lastTap by remember { mutableLongStateOf(0L) }
    var tapAt by remember { mutableStateOf(Offset.Unspecified) }
    // where things sit on screen, so gestures know what's under the finger
    var wallTop by remember { mutableFloatStateOf(0f) }
    var wallLeft by remember { mutableFloatStateOf(0f) }
    var controlsTop by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var titleRect by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var pendingTap by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var volHud by remember { mutableFloatStateOf(0f) }
    var volShow by remember { mutableLongStateOf(0L) }
    fun shuffleVisual() {
        vm.chooseViz(vm.randomViz()); Sfx.play("drop", 0.7f)
    }
    fun shuffleSongs() {
        val q = Hub.queue.value; val qi = Hub.index.value
        if (q.size - qi - 1 >= 2) { Hub.shuffleUpcoming(ctx); Hub.next(ctx) }
        else if (tracks.size > 1) Hub.play(ctx, tracks.shuffled(), 0)
        Sfx.play("drop", 0.8f)
    }

    // engine-to-engine transitions: the new engine is cut into the old one with a mask
    var shown by remember { mutableStateOf(preset) }
    var prev by remember { mutableStateOf<Preset?>(null) }
    val tr = remember { Animatable(1f) }
    var trType by remember { mutableIntStateOf(0) }
    LaunchedEffect(vm.vizIndex) {
        val np = presetAt(vm.vizIndex)
        if (np.id != shown.id) {
            prev = shown; shown = np
            trType = if (vm.calm) 0 else listOf(0, 1, 2, 6).random()
            tr.snapTo(0f)
            tr.animateTo(1f, tween(if (vm.calm) 1800 else 1400, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            prev = null
        }
    }

    // once a panel fully covers the wall, the wall isn't drawn at all (Android skips a layer at zero alpha),
    // so nothing underneath costs the GPU while you're in the crate, desk or settings
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (rest) 0f else 1f }.background(Color.Black)) {
        prev?.let { old ->
            VizView(
                old, now, playing, vm.calm, paused = rest,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val k = tr.value
                    // the outgoing engine gets shoved and dimmed as it's cut away
                    scaleX = 1f + k * 0.05f; scaleY = scaleX
                    alpha = 1f - k * 0.7f
                },
            )
        }
        VizView(
            shown, now, playing, vm.calm, paused = rest,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (prev != null) Modifier.drawWithContent {
                        val path = Masks.path(trType, tr.value, size, if (tapAt.isSpecified) tapAt else center)
                        val k = tr.value
                        // inside the shape the new engine comes in; everywhere else it dissolves in too, a bit later
                        clipPath(path) { this@drawWithContent.drawContent() }
                        drawIntoCanvas { cv ->
                            val pnt = androidx.compose.ui.graphics.Paint().apply { alpha = ((k - 0.35f) / 0.65f).coerceIn(0f, 1f) }
                            cv.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), pnt)
                            this@drawWithContent.drawContent()
                            cv.restore()
                        }
                        drawPath(path, ink.vivid.copy(alpha = 0.35f * (1f - k)), style = Stroke(width = 10f))
                    } else Modifier
                )
                .graphicsLayer {
                    // track change: a smear + squash; before a drop: drawn in tight, then let go on the hit
                    val k = swap.value
                    val br = if (vm.calm) brace * 0.4f else brace
                    scaleX = (1f + k * 0.08f) * (1f - br * 0.07f + dropHit * 0.05f); scaleY = (1f - k * 0.04f) * (1f - br * 0.07f + dropHit * 0.05f)
                    translationX = k * 60f * (if (changes % 2 == 0) 1 else -1)
                    alpha = 1f - k * 0.5f
                },
        )
        // readability veil at the bottom
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
        // the last seconds before a drop go dark at the edges, like holding your breath
        Canvas(Modifier.fillMaxSize()) {
            val b = brace
            if (b > 0.02f) drawRect(Brush.radialGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = b * 0.75f), center = center, radius = size.maxDimension / 2f))
            val h = dropHit
            if (h > 0.02f && !vm.calm) drawRect(ink.vivid.copy(alpha = h * 0.22f))
        }
        // the screen's edge glows with the bass and flares on the kick
        if (!vm.calm) Canvas(Modifier.fillMaxSize()) {
            dropPulse.tick
            val f = dropPulse.f
            val a = (f.bass * 0.25f + f.kick * 0.35f).coerceIn(0f, 0.6f)
            if (a > 0.02f) {
                val w = 5.dp.toPx() + f.kick * 6.dp.toPx()
                drawRect(ink.vivid.copy(alpha = a), topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(width = w))
            }
        }

        // gestures, all on the open wall, all doable with one thumb (the controls at the bottom own their own touches):
        // tap play/pause · double tap new visual (on the title: fave; on the left/right edge: -/+10s)
        // swipe ←→ track · swipe ↑↓ in the top half: visual · in the bottom half: ↑ queue, ↓ zen
        // slide up/down along either edge: volume · hold = scrub ring · draw a circle = shuffle the songs
        // (the old two-finger moves and pinches still work as extras)
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { val p = it.positionInWindow(); wallTop = p.y; wallLeft = p.x }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val win = Offset(down.position.x + wallLeft, down.position.y + wallTop)
                        if (down.isConsumed || (!vm.zen && win.y > controlsTop - 4.dp.toPx())) return@awaitEachGesture
                        tapAt = down.position
                        val slop = viewConfiguration.touchSlop * 1.5f
                        var end = down.position
                        val path = ArrayList<Offset>(64).apply { add(down.position) }
                        // 0 tap, 1 moving, 2 quick flick, 3 a second finger landed, null = held still
                        val result = withTimeoutOrNull(380L) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.count { it.pressed } >= 2) return@withTimeoutOrNull 3
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                                path.add(ch.position)
                                if (!ch.pressed) { end = ch.position; return@withTimeoutOrNull if ((ch.position - down.position).getDistance() > slop) 2 else 0 }
                                if ((ch.position - down.position).getDistance() > slop) { end = ch.position; return@withTimeoutOrNull 1 }
                            }
                            @Suppress("UNREACHABLE_CODE") 0
                        }
                        var multi = result == 3
                        when {
                            result == 0 -> {
                                val t = System.currentTimeMillis()
                                if (t - lastTap < 300) {
                                    pendingTap?.cancel(); pendingTap = null
                                    val edge = 0.22f * size.width
                                    if (titleRect.contains(win)) {
                                        now?.let { tr ->
                                            val on = com.oxzn.app.play.Faves.toggle(ctx, tr.uri)
                                            if (on) heartBurst()
                                            pop(down.position, if (on) "★ FAVE" else "☆")
                                            Sfx.play(if (on) "done" else "off")
                                        }
                                    } else if (down.position.x < edge || down.position.x > size.width - edge) {
                                        // the outer strips skip, like a video player: left back 10 s, right ahead 10 s
                                        val fwd = down.position.x > size.width / 2
                                        Hub.seek(ctx, Hub.position() + if (fwd) 10_000L else -10_000L)
                                        pop(down.position, if (fwd) "+10s" else "−10s")
                                        Sfx.play("chip")
                                    } else {
                                        shuffleVisual(); pop(down.position, "NEW VISUAL ✦")
                                    }
                                    lastTap = 0L
                                } else {
                                    lastTap = t
                                    // wait a moment in case it's a double tap, so a double tap never pauses the song
                                    pendingTap = scope.launch {
                                        delay(260)
                                        if (Hub.now.value == null && tracks.isNotEmpty()) Hub.play(ctx, tracks, 0) else Hub.toggle(ctx)
                                        pop(down.position, if (Hub.playing.value) "▶" else "❚❚")
                                        Sfx.play("tap", 0.6f)
                                        pendingTap = null
                                    }
                                }
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            result == 1 && run {
                                // a thumb sliding up or down along either edge is the volume
                                val e = 56.dp.toPx()
                                val d0 = end - down.position
                                (down.position.x < e || down.position.x > size.width - e) && kotlin.math.abs(d0.y) > kotlin.math.abs(d0.x)
                            } -> {
                                pendingTap?.cancel(); pendingTap = null
                                val am = ctx.getSystemService(android.media.AudioManager::class.java)
                                val vMax = am?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 15
                                val v0 = am?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0
                                val span = 300.dp.toPx()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                                    if (!ch.pressed) break
                                    val dy = ch.position.y - down.position.y
                                    val nv = (v0 + (-dy / span) * vMax).roundToInt().coerceIn(0, vMax)
                                    if (am != null && nv != am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) {
                                        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, nv, 0)
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    volHud = nv / vMax.toFloat(); volShow = System.currentTimeMillis()
                                    ch.consume()
                                }
                            }
                            result == 1 || result == 2 -> {
                                if (result == 1) while (true) {
                                    val ev = awaitPointerEvent()
                                    if (ev.changes.count { it.pressed } >= 2 && path.size < 12) { multi = true; break }
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                                    if (!ch.pressed) break
                                    end = ch.position; path.add(ch.position); ch.consume()
                                }
                                if (!multi) {
                                    val d = end - down.position
                                    val ax = kotlin.math.abs(d.x); val ay = kotlin.math.abs(d.y)
                                    if (isCircle(path, 70.dp.toPx())) {
                                        shuffleSongs(); pop(end, "SHUFFLED ⟳")
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } else if (ax < 90.dp.toPx() && ay < 60.dp.toPx()) {
                                        // too short to mean anything: ignore
                                    } else if (ax > ay * 1.8f && ax > 90.dp.toPx()) {
                                        if (d.x < 0) { Hub.next(ctx); pop(end, "NEXT →") } else { Hub.prev(ctx); pop(end, "← BACK") }
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else if (ay > ax * 1.3f && down.position.y > size.height * 0.5f) {
                                        // the bottom half, where the thumb lives: up opens the queue, down is zen
                                        if (d.y < 0) { vm.queueOpen = true; pop(end, "QUEUE"); Sfx.play("whoosh", 0.6f) }
                                        else { vm.zen = !vm.zen; pop(end, if (vm.zen) "ZEN" else "BACK"); Sfx.play(if (vm.zen) "on" else "off") }
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else if (ay > ax * 1.3f) {
                                        vm.chooseViz(vm.vizIndex + if (d.y < 0) 1 else -1)
                                        Sfx.play("chip")
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                            result == null -> {
                                // held: radial scrubber around the finger
                                ring = down.position
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                Sfx.play("grab", 0.7f)
                                val d0 = Hub.duration().coerceAtLeast(1)
                                ringFrac = Hub.position() / d0.toFloat()
                                while (true) {
                                    val ch = awaitPointerEvent().changes.first()
                                    if (!ch.pressed) break
                                    val v = ch.position - down.position
                                    if (v.getDistance() > 30f) {
                                        var a = atan2(v.x, -v.y) / (2 * PI).toFloat()
                                        if (a < 0) a += 1f
                                        ringFrac = a
                                    }
                                    ch.consume()
                                }
                                Hub.seek(ctx, (ringFrac * d0).toLong())
                                Sfx.play("drop", 0.6f)
                                ring = null
                            }
                        }
                        if (multi) {
                            pendingTap?.cancel(); pendingTap = null
                            val am = ctx.getSystemService(android.media.AudioManager::class.java)
                            val vMax = am?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: 15
                            val v0 = am?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0
                            val span = 260.dp.toPx()
                            val r = twoFingers(30.dp.toPx(), 60.dp.toPx()) { dy ->
                                val nv = (v0 + (-dy / span) * vMax).roundToInt().coerceIn(0, vMax)
                                if (am != null && nv != am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) {
                                    am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, nv, 0)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                volHud = nv / vMax.toFloat(); volShow = System.currentTimeMillis()
                            }
                            when (r.kind) {
                                Two.TAP -> now?.let { tr ->
                                    val on = com.oxzn.app.play.Faves.toggle(ctx, tr.uri)
                                    if (on) heartBurst()
                                    pop(r.at, if (on) "★ FAVE" else "☆")
                                    Sfx.play(if (on) "done" else "off")
                                }
                                Two.PINCH_IN -> { vm.queueOpen = true; pop(r.at, "QUEUE") }
                                Two.PINCH_OUT -> { vm.zen = !vm.zen; pop(r.at, if (vm.zen) "ZEN" else "BACK") }
                                Two.SEEK -> {
                                    val steps = (r.dx / 60.dp.toPx()).roundToInt().let { if (it == 0) (if (r.dx > 0) 1 else -1) else it }
                                    Hub.seek(ctx, Hub.position() + steps * 10_000L)
                                    pop(r.at, if (steps > 0) "+${steps * 10}s" else "${steps * 10}s")
                                    Sfx.play("chip")
                                }
                                else -> {}
                            }
                            if (r.kind != Two.NONE && r.kind != Two.VOLUME) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                }
        )

        // spray-on intro: the name gets tagged across the wall, then fades
        val intro = remember { Animatable(0f) }
        LaunchedEffect(Unit) { intro.animateTo(1f, tween(1700)) }
        if (intro.value < 1f) {
            val k = intro.value
            val reveal = (k / 0.55f).coerceIn(0f, 1f)
            val fade = ((k - 0.7f) / 0.3f).coerceIn(0f, 1f)
            Box(
                Modifier.align(Alignment.Center).graphicsLayer { alpha = 1f - fade; rotationZ = -9f; scaleX = 1f + fade * 0.4f; scaleY = scaleX }
                    .drawWithContent { clipRect(right = size.width * reveal) { this@drawWithContent.drawContent() } }
            ) {
                BasicText("oxzn", style = display(140.sp, Color.Black, w = 900), modifier = Modifier.offset(8.dp, 8.dp))
                BasicText("oxzn", style = display(140.sp, ink.vivid, w = 900))
                BasicText("oxzn", style = display(140.sp, Color.White, w = 900).copy(drawStyle = Stroke(width = 5f)))
            }
        }

        if (heartA.value < 1f) {
            val k = heartA.value
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width * 0.3f, size.height * 0.62f)
                for (i in 0 until 14) {
                    val a = i / 14f * 2 * PI.toFloat()
                    val r = 40f + k * 420f
                    drawCircle(if (i % 2 == 0) ink.vivid else Color.White, (1f - k) * 22f + 3f, Offset(c.x + cos(a) * r, c.y + sin(a) * r * 0.8f))
                }
            }
            BasicText(
                "★ FAVED",
                style = display(64.sp, Color.White, w = 900),
                modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = 1f - k; scaleX = 0.6f + k * 0.8f; scaleY = scaleX; rotationZ = -10f + k * 6f },
            )
        }

        if (dropFlash > 0.01f) {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = dropFlash * 0.55f)))
            BasicText(
                "DROP",
                style = display(120.sp, Color.Black, w = 900),
                modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = dropFlash; scaleX = 2f - dropFlash; scaleY = scaleX; rotationZ = -8f },
            )
        }

        // sleep timer: the visuals sink into black along with the sound
        val sleepAt by com.oxzn.app.fx.Fx.sleepAt.collectAsState()
        if (sleepAt > 0) {
            var dim by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(sleepAt) {
                while (true) {
                    val left = sleepAt - System.currentTimeMillis()
                    val total = com.oxzn.app.fx.Fx.sleepTotal.value.coerceAtLeast(1L)
                    // darken gently across the whole timer, hard in the final 30s
                    dim = (0.35f * (1f - left / total.toFloat()) + if (left < 30_000) (1f - left / 30_000f) * 0.65f else 0f).coerceIn(0f, 1f)
                    delay(500)
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
        }

        if (vm.zen) {
            BasicText(
                "ZEN ×",
                style = mono(9.sp, Color.White.copy(alpha = 0.5f), w = 800),
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(14.dp).clickable { vm.zen = false; Sfx.play("off") }.padding(6.dp),
            )
            return@Box
        }

        // engine sticker, top right under the corner furniture
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 66.dp, end = 14.dp)
                .graphicsLayer { rotationZ = 4f }
                .combinedClickable(
                    onClick = { vm.pickerOpen = true; Sfx.play("whoosh", 0.6f) },
                    onLongClick = {
                        val u = now?.uri
                        if (u != null) {
                            val pinned = pins[u] == vm.vizIndex
                            com.oxzn.app.play.Faves.pin(ctx, u, if (pinned) null else vm.vizIndex)
                            vm.say(if (pinned) "unpinned" else "pinned ${preset.number} to this song")
                            Sfx.play(if (pinned) "off" else "done")
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                )
                .background(ink.vivid)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.End,
        ) {
            val pinnedHere = now?.uri?.let { pins[it] == vm.vizIndex } == true
            BasicText((if (pinnedHere) "📌 " else "") + preset.number, style = display(15.sp, Color.Black, w = 900))
            BasicText(preset.name, style = mono(8.sp, Color.Black, w = 800))
            BasicText("hold to pin", style = mono(6.sp, Color.Black.copy(alpha = 0.6f)))
        }

        // NEXT ticker under the header, left side
        val qNext by Hub.queue.collectAsState()
        val qIdx by Hub.index.collectAsState()
        qNext.getOrNull(qIdx + 1)?.let { nx ->
            val (nt, _) = com.oxzn.app.play.Track.split(nx.title, nx.artist)
            Row(
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 70.dp, start = 14.dp).width(190.dp)
                    .graphicsLayer { rotationZ = -2f }.background(Color.Black.copy(alpha = 0.7f)).clickable { vm.queueOpen = true }.padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText("NEXT ▸ ", style = mono(8.sp, Ox.Acid, w = 800))
                BasicText(nt.uppercase(), style = mono(8.sp, Color.White, w = 800), maxLines = 1, modifier = Modifier.basicMarquee())
            }
        }

        // live tempo and where you are in the song, under the engine sticker. Its own small piece of
        // screen, so the beat only redraws these labels and never the wall around them
        LiveTags(dropPulse, smap, playing, posNow, sleepAt, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 116.dp, end = 14.dp))

        // the title, sprayed on
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, bottom = (186 + bottomInset).dp)
        ) {
            if (now != null && vm.lyrics) {
                LyricLayer(now, posNow, vm.lyricsOnline, Modifier.padding(bottom = 12.dp))
            }
            if (now != null) {
                val (tTitle, tArtist) = com.oxzn.app.play.Track.split(now!!.title, now!!.artist)
                val faved = now!!.uri in hearts
                Box(
                    Modifier
                        .onGloballyPositioned { c -> titleRect = androidx.compose.ui.geometry.Rect(c.positionInWindow(), Size(c.size.width.toFloat(), c.size.height.toFloat())) }
                        .graphicsLayer {
                            // the title breathes with the kick
                            dropPulse.tick
                            val k = if (vm.calm) 0f else dropPulse.f.kick
                            scaleX = 1f + k * 0.035f; scaleY = scaleX
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
                        }
                ) {
                    // the title's weight breathes with the loudness: thin in the quiet parts, black when it hits
                    val breath by remember { androidx.compose.runtime.derivedStateOf {
                        dropPulse.tick
                        if (vm.calm) 900 else { val l = dropPulse.f.level; when { l < 0.22f -> 400; l < 0.42f -> 600; l < 0.65f -> 800; else -> 900 } }
                    } }
                    Tag(tTitle, ink, breath)
                    if (faved) BasicText("★", style = display(30.sp, Ox.Flare), modifier = Modifier.align(Alignment.TopEnd).graphicsLayer { rotationZ = 12f })
                }
                Spacer(Modifier.height(6.dp))
                BasicText(
                    tArtist.ifBlank { "unknown artist" },
                    style = serif(26.sp, Color.White),
                    modifier = Modifier.graphicsLayer { rotationZ = -3f },
                )
            } else if (tracks.isEmpty()) {
                FitText("NO SOUND YET.", display(70.sp, Color.White), fill = 0.95f)
                BasicText("grab something and it lands here.", style = serif(26.sp, Color.White))
                Spacer(Modifier.height(10.dp))
                Row {
                    Chip("+ GRAB A LINK", Ox.Acid, filled = true) { vm.grabOpen = true }
                    Spacer(Modifier.width(8.dp))
                    if (vm.folder == null) Chip("POINT AT /OXZN", Ox.Bone) { vm.askFolder = true }
                }
            } else {
                FitText("TAP TO PLAY.", display(70.sp, Color.White), fill = 0.95f)
                BasicText("${tracks.size} ${if (tracks.size == 1) "song" else "songs"} in your crate.", style = serif(26.sp, Color.White))
            }
        }

        // transport + drip progress
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = (10 + bottomInset).dp)
                .fillMaxWidth()
                .onGloballyPositioned { controlsTop = it.positionInWindow().y }
        ) {
            val sonicMaps by com.oxzn.app.play.Sonic.maps.collectAsState()
            DripBar(posNow, dur, ink, sonicMaps[now?.uri], active = !rest, onSeek = { f -> Hub.seek(ctx, (f * dur).toLong()) })
            Spacer(Modifier.height(8.dp))
            // tools row
            Row(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                val up by com.oxzn.app.play.AppUpdate.state.collectAsState()
                when (val u = up) {
                    is com.oxzn.app.play.AppUpdate.State.Available -> Sticker("UPDATE ↓ ${u.tag}", Ox.Acid, Color.Black, -4f) { scope.launch { com.oxzn.app.play.AppUpdate.download(ctx, u) } }
                    is com.oxzn.app.play.AppUpdate.State.Downloading -> Sticker("UPDATING ${(u.frac * 100).toInt()}%", Ox.Acid, Color.Black, -4f) { }
                    is com.oxzn.app.play.AppUpdate.State.Ready -> Sticker("INSTALL ${u.tag} ↗", Ox.Flare, Color.Black, -4f) { com.oxzn.app.play.AppUpdate.install(ctx, u.file) }
                    else -> {}
                }
                val qn by Hub.queue.collectAsState()
                val qi by Hub.index.collectAsState()
                Sticker("QUEUE ${(qn.size - qi - 1).coerceAtLeast(0)}", Color.White, Color.Black, -3f) { vm.queueOpen = true; Sfx.play("whoosh", 0.6f) }
                if (now != null) {
                    val fv = now!!.uri in hearts
                    Sticker(if (fv) "★" else "☆", if (fv) Ox.Flare else Color.Black, if (fv) Color.Black else Color.White, 4f) {
                        // the song can end between drawing this and the tap, so read it again here
                        val u = now?.uri ?: return@Sticker
                        val on = com.oxzn.app.play.Faves.toggle(ctx, u); if (on) heartBurst(); Sfx.play(if (on) "done" else "off")
                    }
                }
                if (smap != null) {
                    // which jump sticker to show only changes a few times a song
                    val jump by remember(smap) { androidx.compose.runtime.derivedStateOf {
                        val p = posNow(); val nd = smap.nextDrop(p)
                        when { nd != null -> nd; p < smap.hookMs - 5000 -> -1L; else -> -2L }
                    } }
                    val nd = jump.takeIf { it >= 0 }
                    if (nd != null) Sticker("→ DROP", Ox.Acid, Color.Black, -3f) { Hub.seek(ctx, (nd - 4000).coerceAtLeast(0)); Sfx.play("chip") }
                    else if (jump == -1L) Sticker("→ BEST PART", Ox.Acid, Color.Black, -3f) { Hub.seek(ctx, smap.hookMs); Sfx.play("chip") }
                }
                Sticker("TUNER ◉", Color(0xFFFFB84D), Color.Black, 2f) { vm.tunerOpen = true }
                if (now != null) Sticker("✚ MOMENT", Color.White, Color.Black, -2f) {
                    val u = now?.uri ?: return@Sticker
                    com.oxzn.app.play.Reel.mark(ctx, u, Hub.position()); pop(Offset(200f, 900f), "MOMENT SAVED"); Sfx.play("done")
                }
                Sticker("DESK", Ox.Flare, Color.Black, 3f) { vm.deskOpen = true; Sfx.play("whoosh", 0.6f) }
                Sticker("STATS", Ox.Ice, Color.Black, 4f) { vm.statsOpen = true; Sfx.play("whoosh", 0.6f) }
                Sticker(if (vm.lyrics) "LYRICS ■" else "LYRICS □", if (vm.lyrics) Color.White else Color.Black, if (vm.lyrics) Color.Black else Color.White, -3f) { vm.useLyrics(!vm.lyrics); Sfx.play(if (vm.lyrics) "on" else "off") }
                Sticker("GESTURES ?", Color.White, Color.Black, 2f) { vm.gesturesOpen = true; Sfx.play("chip") }
                Sticker("ZEN", Color.Black, Color.White, -2f) { vm.zen = true; Sfx.play("whoosh", 0.4f) }
                Sticker("MINIMAL", Color.White, Color.Black, 3f) { vm.useMinimal(true); Sfx.play("off") }
                Sticker("BRAKE", Color.Black, Ox.Flare, 2f) { com.oxzn.app.fx.Fx.brake.value++; Sfx.play("cancel") }
                Sticker(if (vm.autoViz) "AUTO ■" else "AUTO □", if (vm.autoViz) Ox.Ice else Color.Black, if (vm.autoViz) Color.Black else Color.White, 2f) { vm.useAuto(!vm.autoViz); Sfx.play(if (vm.autoViz) "on" else "off") }
                if (now != null) Sticker("POSTER ↗", Color.White, Color.Black, -3f) { val t = now ?: return@Sticker; scope.launch { runCatching { sharePoster(ctx, t) } }; Sfx.play("ping") }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Sticker(if (playing) "❚❚" else "▶", ink.vivid, Color.Black, -3f) {
                    if (Hub.now.value == null && tracks.isNotEmpty()) Hub.play(ctx, tracks, 0) else Hub.toggle(ctx)
                    Sfx.play("tap", 0.6f)
                }
                Sticker("◀◀", Color.White, Color.Black, 2f) { Hub.prev(ctx) }
                Sticker("▶▶", Color.White, Color.Black, -2f) { Hub.next(ctx) }
                Sticker("+ GRAB", Ox.Acid, Color.Black, 3f) { vm.grabOpen = true; Sfx.play("whoosh", 0.6f) }
                Sticker("CRATE ↑ ${tracks.size}", Ox.Bone, Color.Black, -4f) { vm.crateOpen = true; Sfx.play("whoosh", 0.6f) }
                Sticker(if (shuffle) "SHUFFLE ■" else "SHUFFLE □", if (shuffle) ink.vivid else Color.Black, if (shuffle) Color.Black else Color.White, 3f) { Hub.setShuffle(ctx, !shuffle); Sfx.play(if (shuffle) "off" else "on") }
                Sticker(when (repeat) { 1 -> "REPEAT 1"; 2 -> "REPEAT ALL"; else -> "REPEAT —" }, Color.Black, Color.White, -2f) { Hub.cycleRepeat(ctx); Sfx.play("chip") }
            }
        }

        // a reel is playing: say so, and let it be stopped
        val reelNow by com.oxzn.app.play.Reel.running.collectAsState()
        if (reelNow.isNotEmpty()) {
            BasicText(
                "◉ REEL · $reelNow · STOP ✕",
                style = mono(10.sp, Color.Black, w = 800),
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 190.dp)
                    .background(Ox.Flare).clickable { com.oxzn.app.play.Reel.stop() }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        // first-run hint: small, up top, out of the way of the swipes
        if (now != null && !vm.wallHintSeen) {
            BasicText(
                "NEW GESTURES · TAP TO SEE THEM ALL",
                style = mono(9.sp, Color.Black, w = 800),
                // under the NEXT strip on the left, clear of the tempo and song-part tags on the right
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(top = 104.dp, start = 14.dp)
                    .graphicsLayer { rotationZ = -2f }
                    .background(Color.White)
                    .clickable { vm.wallHintSeen = true; vm.gesturesOpen = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        // volume, while two fingers slide up or down
        if (volShow > 0) {
            LaunchedEffect(volShow) { delay(1100); volShow = 0L }
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.width(14.dp).height(180.dp).background(Color.White.copy(alpha = 0.18f))) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(volHud.coerceIn(0f, 1f)).background(ink.vivid))
                }
                Spacer(Modifier.height(6.dp))
                BasicText("${(volHud * 100).roundToInt()}", style = display(22.sp, Color.White, w = 900))
                BasicText("VOL", style = mono(8.sp, Color.White, w = 800))
            }
        }

        if (vm.gesturesOpen) GestureSheet(vm)

        // tap stamp
        stamp?.let { (at, s) ->
            val k = stampA.value
            if (k < 1f) {
                BasicText(
                    s,
                    style = display(54.sp, Color.White, w = 900),
                    modifier = Modifier
                        .offset { IntOffset((at.x - 80).toInt(), (at.y - 60).toInt()) }
                        .graphicsLayer { scaleX = 0.6f + k * 0.9f; scaleY = scaleX; alpha = 1f - k; rotationZ = -8f + k * 10f },
                )
            }
        }

        // scrub ring
        ring?.let { c ->
            val measurer = rememberTextMeasurer()
            Canvas(Modifier.fillMaxSize()) {
                val r = 120.dp.toPx()
                drawCircle(Color.Black.copy(alpha = 0.55f), r + 40f, c)
                drawCircle(Color.White.copy(alpha = 0.25f), r, c, style = Stroke(width = 18f))
                for (i in 0 until 60) {
                    val a = i / 60f * 2 * PI.toFloat() - PI.toFloat() / 2
                    val l = if (i % 5 == 0) 22f else 10f
                    drawLine(Color.White.copy(alpha = 0.6f), Offset(c.x + cos(a) * (r + 16), c.y + sin(a) * (r + 16)), Offset(c.x + cos(a) * (r + 16 + l), c.y + sin(a) * (r + 16 + l)), 2f)
                }
                drawArc(ink.vivid, -90f, ringFrac * 360f, false, topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2), style = Stroke(width = 18f, cap = StrokeCap.Round))
                val a = ringFrac * 2 * PI.toFloat() - PI.toFloat() / 2
                drawCircle(Color.White, 16f, Offset(c.x + cos(a) * r, c.y + sin(a) * r))
                val lay = measurer.measure(fmtDur(((ringFrac * dur) / 1000).toLong()), display(30.sp, Color.White))
                drawText(lay, topLeft = c - Offset(lay.size.width / 2f, lay.size.height / 2f))
            }
        }

        // engine title card
        if (card.value > 0.01f) {
            Column(
                Modifier.align(Alignment.Center).graphicsLayer { alpha = (card.value * 1.6f).coerceAtMost(1f); rotationZ = -6f },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(preset.number, style = display(84.sp, Color.White, w = 900).copy(drawStyle = Stroke(width = 4f)))
                Scramble(preset.name, display(24.sp, Color.White, w = 900), msPerChar = 10)
                BasicText(
                    "${if (preset.base.gpu) "GPU SHADER" else "CANVAS"}${if (preset.base.usesCover) " · EATS THE COVER" else ""} · ${Palettes.names[preset.pal]}",
                    style = mono(8.sp, Color.White, w = 700),
                )
            }
        }
    }
}

/** Title rendered as a tag: offset shadow, black outline, coloured fill, drips. */
/** BPM, song-part label, loop and sleep tags. Reads the beat only while drawing and the clock through derived state. */
@Composable
private fun LiveTags(lp: LivePulse, smap: com.oxzn.app.play.Sonic.SongMap?, playing: Boolean, posNow: () -> Long, sleepAt: Long, modifier: Modifier) {
    val bpm by remember { androidx.compose.runtime.derivedStateOf { lp.tick; lp.f.bpm.toInt() } }
    val part by remember(smap) { androidx.compose.runtime.derivedStateOf {
        val m = smap ?: return@derivedStateOf null
        val p = posNow()
        val nd = m.nextDrop(p)
        when {
            nd != null && nd - p in 0..10_000 -> "DROP IN 0:%02d".format(((nd - p) / 1000) + 1) to true
            m.drops.any { p - it in 0..8000 } -> "THE DROP" to true
            p < m.durMs * 0.08f -> "INTRO" to false
            p > m.durMs * 0.92f -> "OUTRO" to false
            m.at(p) < 0.3f -> "BREAKDOWN" to false
            nd != null && nd - p < 30_000 -> "BUILDING" to false
            else -> "RIDING IT" to false
        }
    } }
    Column(modifier, horizontalAlignment = Alignment.End) {
        if (playing && bpm > 0) {
            BasicText(
                "$bpm BPM",
                style = mono(9.sp, Color.Black, w = 800),
                modifier = Modifier.graphicsLayer { lp.tick; rotationZ = -3f; scaleX = 1f + lp.f.kick * 0.25f; scaleY = scaleX }.background(Color.White).padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        val pt = part
        if (pt != null && playing) {
            val (label, hot) = pt
            BasicText(
                label,
                style = mono(9.sp, if (hot) Color.Black else Color.White, w = 800),
                modifier = Modifier.padding(top = 4.dp).graphicsLayer { rotationZ = 2f }
                    .background(if (hot) Ox.Acid else Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        val la by com.oxzn.app.fx.Fx.loopA.collectAsState()
        val lb by com.oxzn.app.fx.Fx.loopB.collectAsState()
        if (la >= 0 && lb > la) BasicText("LOOP ${fmtDur(la / 1000)}→${fmtDur(lb / 1000)}", style = mono(8.sp, Color.Black, w = 800), modifier = Modifier.padding(top = 4.dp).background(Ox.Acid).padding(4.dp))
        if (sleepAt > 0) BasicText("SLEEP ON", style = mono(8.sp, Color.White, w = 800), modifier = Modifier.padding(top = 4.dp).background(Color.Black).padding(4.dp))
    }
}

@Composable
private fun Tag(title: String, ink: com.oxzn.app.viz.Ink, weight: Int = 900) {
    androidx.compose.foundation.layout.BoxWithConstraints {
    val measurer = rememberTextMeasurer()
    val maxW = constraints.maxWidth * 0.94f
    val sizeSp = remember(title, maxW) {
        val base = display(44.sp, Color.White, w = 900, track = (-0.05).em)
        val longest = title.uppercase().split(' ').maxByOrNull { it.length } ?: ""
        val w = measurer.measure(longest, base, softWrap = false, maxLines = 1).size.width
        if (w <= 0 || w <= maxW) 44f else (44f * maxW / w).coerceAtLeast(20f)
    }
    val style = display(sizeSp.sp, ink.vivid, w = weight, track = (-0.05).em)
    Box(Modifier.graphicsLayer { rotationZ = -5f }) {
        BasicText(title.uppercase(), style = style.copy(color = Color.Black), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(5.dp, 5.dp))
        BasicText(title.uppercase(), style = style, maxLines = 3, overflow = TextOverflow.Ellipsis)
        BasicText(title.uppercase(), style = style.copy(color = Color.Black, drawStyle = Stroke(width = 5f)), maxLines = 3, overflow = TextOverflow.Ellipsis)
        BasicText(title.uppercase(), style = style.copy(color = Color.White, drawStyle = Stroke(width = 1.5f)), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    }
}

@Composable
internal fun Sticker(text: String, bg: Color, fg: Color, tilt: Float, onClick: () -> Unit) {
    BasicText(
        text,
        style = mono(11.sp, fg, w = 800),
        modifier = Modifier
            .padding(end = 6.dp)
            .graphicsLayer { rotationZ = tilt }
            .background(bg)
            .border(1.5.dp, Color.Black)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    )
}

/**
 * The seek line is a live wave. The played part is a thick curve whose height follows the bass
 * and whose ripples run at the song's tempo; a thin counter-wave rides the mids; the unplayed
 * part is a dotted rail that shivers with the air band. The head is a blob that swells on kicks.
 * Drag or tap anywhere to seek; while you drag, the wave flattens so you can aim.
 */
@Composable
private fun DripBar(pos: () -> Long, dur: Long, ink: com.oxzn.app.viz.Ink, map: com.oxzn.app.play.Sonic.SongMap?, active: Boolean = true, onSeek: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val lp = rememberLivePulse(active)
    val haptic = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    // a little tick under your thumb every 5% while scrubbing
    var lastTick by remember { mutableIntStateOf(-1) }
    LaunchedEffect(drag) {
        val d = drag ?: run { lastTick = -1; return@LaunchedEffect }
        val k = (d * 20).toInt()
        if (k != lastTick) { if (lastTick >= 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); lastTick = k }
    }
    val playing by Hub.playing.collectAsState()
    // smooth the 200ms position ticks into a continuously moving head
    // plain holders: written by the clock, read while drawing, so the bar never rebuilds for them
    val anchor = remember { longArrayOf(pos(), System.nanoTime()) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { pos() }.collect { anchor[0] = it; anchor[1] = System.nanoTime() }
    }
    var flat by remember { mutableFloatStateOf(0f) }
    val ampHolder = remember { floatArrayOf(7f) }
    LaunchedEffect(drag != null) {
        val target = if (drag != null) 1f else 0f
        val from = flat
        val t0 = System.nanoTime()
        while (true) {
            val k = ((System.nanoTime() - t0) / 2.5e8f).coerceIn(0f, 1f)
            flat = from + (target - from) * k
            if (k >= 1f) break
            kotlinx.coroutines.delay(16)
        }
    }
    Column(Modifier.padding(horizontal = 14.dp)) {
        // the time left only changes once a second; derived, so it doesn't rebuild the bar every frame
        val left by remember(dur) { androidx.compose.runtime.derivedStateOf {
            lp.tick
            val livePos = if (playing && drag == null) anchor[0] + (System.nanoTime() - anchor[1]) / 1_000_000 else anchor[0]
            val shown = drag?.let { (it * dur).toLong() } ?: livePos.coerceAtMost(dur)
            ((dur - shown) / 1000).coerceAtLeast(0)
        } }
        Row {
            Spacer(Modifier.weight(1f))
            BasicText("-" + fmtDur(left) + " / " + fmtDur(dur / 1000), style = mono(10.sp, Color.White.copy(alpha = 0.75f), w = 700))
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(72.dp)
                .pointerInput(dur) {
                    // any direction counts, so a slightly diagonal grab still seeks
                    detectDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f); Sfx.play("grab", 0.5f) },
                        onDrag = { ch, _ -> drag = (ch.position.x / size.width).coerceIn(0f, 1f); ch.consume() },
                        onDragEnd = { drag?.let(onSeek); drag = null; Sfx.play("drop", 0.5f) },
                        onDragCancel = { drag = null },
                    )
                }
                .pointerInput(dur) {
                    detectTapGestures { o -> onSeek((o.x / size.width).coerceIn(0f, 1f)) }
                }
        ) {
            lp.tick
            val f = lp.f
            val livePos = if (playing && drag == null) anchor[0] + (System.nanoTime() - anchor[1]) / 1_000_000 else anchor[0]
            val frac = drag ?: if (dur > 0) (livePos / dur.toFloat()).coerceIn(0f, 1f) else 0f
            val t = System.nanoTime() / 1e9f
            val w = size.width
            val cy = size.height * 0.58f
            val x = w * frac
            val still = 1f - flat
            val bpm = if (f.bpm > 0) f.bpm else 100f
            val speed = bpm / 60f * PI.toFloat()
            // eased height: follows the bass, never snaps
            ampHolder[0] += ((7f + f.six[1] * 16f + f.kick * 6f) * still - ampHolder[0]) * 0.1f
            val A = ampHolder[0]

            // backdrop so the bar reads over any visual
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f), Color.Black.copy(alpha = 0.45f), Color.Transparent)),
                Offset(0f, cy - 34f), Size(w, 68f),
            )

            // the song's shape, read ahead of time: loud parts stand tall, the drops get a lime notch
            if (map != null) {
                val n = com.oxzn.app.play.Sonic.POINTS
                val bw = w / n
                for (i in 0 until n) {
                    val bx = i * bw
                    if (bx + bw < x) continue
                    val h = 4f + map.env[i] * 26f
                    drawRect(Color.White.copy(alpha = 0.10f + map.low[i] * 0.12f), Offset(bx, cy - h), Size((bw - 1f).coerceAtLeast(1f), h * 2))
                }
                for (d in map.drops) {
                    val dx = w * d / map.durMs.coerceAtLeast(1)
                    val past = dx < x
                    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(dx - 9f, cy - 36f); lineTo(dx + 9f, cy - 36f); lineTo(dx, cy - 22f); close() },
                        if (past) Color.White.copy(alpha = 0.35f) else com.oxzn.app.ui.Ox.Acid)
                }
            }
            // the rest of the song: a ruler, a tick every 10 seconds, a tall one each minute
            drawLine(Color.White.copy(alpha = 0.22f), Offset(x, cy), Offset(w, cy), 2f)
            if (dur > 0) {
                val stepS = 10_000L
                var ms = 0L
                while (ms <= dur) {
                    val tx = w * ms / dur
                    if (tx > x + 6f) {
                        val minute = ms % 60_000L == 0L
                        val h = if (minute) 12f else 5f
                        drawLine(Color.White.copy(alpha = if (minute) 0.6f else 0.3f), Offset(tx, cy - h), Offset(tx, cy + h), if (minute) 2f else 1.2f)
                    }
                    ms += stepS
                }
            }

            if (x > 2f) {
                // the played part: a ribbon between two waves, filled with a live equaliser
                val top = androidx.compose.ui.graphics.Path()
                val bot = androidx.compose.ui.graphics.Path()
                var px = 0f
                val pts = ArrayList<Offset>()
                while (px <= x) {
                    val env = (0.25f + 0.75f * (px / x)).let { it * it }
                    val y1 = cy - (A * (0.65f + 0.35f * sin(px * 0.035f - t * speed))) * env - 1.5f
                    val y2 = cy + (A * 0.5f * (0.6f + 0.4f * sin(px * 0.05f + t * speed * 0.7f))) * env + 1.5f
                    if (px == 0f) top.moveTo(px, y1) else top.lineTo(px, y1)
                    pts += Offset(px, y2)
                    px += 3f
                }
                val ribbon = androidx.compose.ui.graphics.Path().apply {
                    addPath(top)
                    for (i in pts.indices.reversed()) lineTo(pts[i].x, pts[i].y)
                    close()
                }
                for (i in pts.indices) { if (i == 0) bot.moveTo(pts[i].x, pts[i].y) else bot.lineTo(pts[i].x, pts[i].y) }
                drawPath(ribbon, Brush.horizontalGradient(listOf(ink.deep.copy(alpha = 0.55f), ink.vivid.copy(alpha = 0.85f)), startX = 0f, endX = x.coerceAtLeast(1f)))
                // equaliser hairs inside the ribbon, one band per slice of the played length
                val hairs = (x / 7f).toInt()
                for (i in 0 until hairs) {
                    val hx = i * 7f + 3f
                    val bi = (i * Pulse.BANDS / hairs.coerceAtLeast(1)).coerceIn(0, Pulse.BANDS - 1)
                    val env = (0.25f + 0.75f * (hx / x)).let { it * it }
                    val hh = f.bands[bi] * A * 0.9f * env
                    drawLine(Color.White.copy(alpha = 0.28f), Offset(hx, cy - hh), Offset(hx, cy + hh * 0.5f), 1.5f)
                }
                drawPath(top, Color.White, style = Stroke(width = 2.5f, cap = StrokeCap.Round))
                drawPath(bot, ink.light.copy(alpha = 0.7f), style = Stroke(width = 1.5f, cap = StrokeCap.Round))
            }

            // the needle and its time pill
            val pulse = 1f + f.kick * 0.12f * still
            drawLine(ink.vivid.copy(alpha = 0.35f), Offset(x, cy - 30f), Offset(x, cy + 24f), 10f)
            drawLine(Color.White, Offset(x, cy - 30f), Offset(x, cy + 24f), 2.5f)
            drawCircle(Color.White, 7f * pulse + flat * 3f, Offset(x, cy))
            drawCircle(ink.vivid, 3.5f * pulse, Offset(x, cy))
            val label = fmtDur((((drag ?: frac) * dur) / 1000).toLong())
            val lay = measurer.measure(label, display(if (drag != null) 18.sp else 11.sp, Color.Black, w = 900))
            val bw = lay.size.width + 16f; val bh = lay.size.height + 6f
            val bx = (x - bw / 2).coerceIn(0f, w - bw)
            val by = (cy - 34f - bh).coerceAtLeast(0f)
            drawRoundRect(if (drag != null) Color.White else ink.vivid, Offset(bx, by), Size(bw, bh), androidx.compose.ui.geometry.CornerRadius(bh / 2, bh / 2))
            drawText(lay, topLeft = Offset(bx + 8f, by + 3f))
        }
    }
}

/* ================================================================== CRATE (library) */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CrateScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val tracks by Crate.tracks.collectAsState()
    val scanning by Crate.scanning.collectAsState()
    val now by Hub.now.collectAsState()
    var q by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(0) } // 0 recent, 1 a-z, 2 most played, 3 colour, 4 faves
    val hearts by com.oxzn.app.play.Faves.hearts.collectAsState()
    val statSongs by com.oxzn.app.play.Stats.songs.collectAsState()
    LaunchedEffect(Unit) { com.oxzn.app.play.Faves.load(ctx); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.oxzn.app.play.Stats.load(ctx) } }
    val shown = remember(tracks, q, sort, hearts, statSongs) {
        val base = if (q.isBlank()) tracks else tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.name.contains(q, true) }
        fun playsOf(t: com.oxzn.app.play.Track): Long {
            val (ti, ar) = com.oxzn.app.play.Track.split(t.title, t.artist)
            return statSongs[(ti + "|" + ar.ifBlank { "oxzn" }).lowercase()]?.ms ?: 0L
        }
        fun hueOf(t: com.oxzn.app.play.Track): Float {
            val hsv = FloatArray(3); android.graphics.Color.colorToHSV(t.pal[0], hsv)
            return if (hsv[1] < 0.15f) 400f + hsv[2] else hsv[0]
        }
        when (sort) {
            1 -> base.sortedBy { com.oxzn.app.play.Track.split(it.title, it.artist).first.lowercase() }
            2 -> base.sortedByDescending { playsOf(it) }
            5 -> com.oxzn.app.Dupes.inCrate().flatten().filter { it in base }
            3 -> base.sortedBy { hueOf(it) }
            4 -> base.filter { it.uri in hearts }
            else -> base
        }
    }
    val scope = rememberCoroutineScope()

    Box(
        Modifier
            .fillMaxSize()
            .background(Ox.Ink)
            .clickable(remember { MutableInteractionSource() }, null) { }
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText("CRATE", display(46.sp, Ox.Acid, w = 900, track = (-0.05).em), fill = 0.8f, maxSp = 72f)
                    BasicText(
                        "${tracks.size} SONGS · ${com.oxzn.app.Saver.folderLabel(ctx, vm.folder).uppercase()}${if (scanning) " · SCANNING…" else ""}",
                        style = mono(9.sp, Ox.Dim),
                    )
                }
                BasicText("✕", style = display(26.sp, Ox.Bone), modifier = Modifier.clickable { vm.crateOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState())) {
                Chip("▶ SHUFFLE ALL", Ox.Acid, filled = true) {
                    if (tracks.isNotEmpty()) { val l = tracks.shuffled(); Hub.play(ctx, l, 0); vm.crateOpen = false }
                }
                Spacer(Modifier.width(6.dp))
                Chip("⧉ DIG", Ox.Flare, filled = true) { vm.crateOpen = false; vm.digOpen = true }
                Spacer(Modifier.width(6.dp))
                Chip("✶ SKY MAP", Ox.Ice) { vm.crateOpen = false; vm.skyOpen = true }
                Spacer(Modifier.width(6.dp))
                Chip("◉ TUNER", Ox.Flare) { vm.crateOpen = false; vm.tunerOpen = true }
                Spacer(Modifier.width(6.dp))
                Chip("▶ BEST PARTS REEL", Ox.Ice) {
                    val clips = com.oxzn.app.play.Reel.bestParts(tracks)
                    if (clips.isEmpty()) vm.say("oxzn is still listening to your songs, try the reel in a minute")
                    else { com.oxzn.app.play.Reel.play(ctx, "BEST PARTS", clips); vm.crateOpen = false }
                }
                Spacer(Modifier.width(6.dp))
                val mom by com.oxzn.app.play.Reel.moments.collectAsState()
                Chip("▶ MY MOMENTS ${mom.size}", Ox.Ice) {
                    val clips = com.oxzn.app.play.Reel.myMoments(tracks)
                    if (clips.isEmpty()) vm.say("no moments yet: tap ✚ MOMENT while a song plays")
                    else { com.oxzn.app.play.Reel.play(ctx, "MOMENTS", clips); vm.crateOpen = false }
                }
                Spacer(Modifier.width(6.dp))
                Chip("⟳ RESCAN", Ox.Bone) { scope.launch { Crate.scan(ctx) } }
                Spacer(Modifier.width(6.dp))
                Chip("📁 FOLDER", Ox.Bone) { vm.askFolder = true }
            }
            val lists by com.oxzn.app.play.Playlists.all.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) { com.oxzn.app.play.Playlists.load(ctx) }
            if (lists.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                BasicText("PLAYLISTS · tap to play · hold to delete", style = mono(8.sp, Ox.Dim, w = 800), modifier = Modifier.padding(horizontal = 16.dp))
                Spacer(Modifier.height(4.dp))
                Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState())) {
                    lists.forEachIndexed { k, pl ->
                        val songs = com.oxzn.app.play.Playlists.resolve(pl)
                        BasicText(
                            "${pl.name.uppercase()} · ${songs.size}",
                            style = mono(11.sp, Color.Black, w = 800),
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .graphicsLayer { rotationZ = if (k % 2 == 0) -2f else 2f }
                                .background(if (k % 2 == 0) Ox.Flare else Ox.Ice)
                                .combinedClickable(
                                    onClick = { if (songs.isNotEmpty()) { Hub.play(ctx, songs, 0); vm.crateOpen = false; Sfx.play("drop", 0.6f) } },
                                    onLongClick = { com.oxzn.app.play.Playlists.delete(ctx, pl.name); vm.say("deleted ${pl.name}"); Sfx.play("cancel") },
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().border(1.dp, Ox.Faint).padding(10.dp)) {
                if (q.isEmpty()) BasicText("search the crate…", style = mono(12.sp, Ox.Faint))
                BasicTextField(q, { q = it }, textStyle = mono(12.sp, Ox.Acid), cursorBrush = SolidColor(Ox.Acid), singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            if (tracks.isEmpty()) {
                Column(Modifier.padding(18.dp)) {
                    BasicText(if (scanning) "digging…" else "empty crate.", style = serif(44.sp, Ox.Bone))
                    BasicText(
                        "songs you grab land here. oxzn also reads every audio file in your oxzn folder.",
                        style = mono(10.sp, Ox.Dim),
                    )
                }
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                BasicText("SORT", style = mono(8.sp, Ox.Dim, w = 800), modifier = Modifier.padding(end = 6.dp))
                val dupeCount = remember(tracks) { com.oxzn.app.Dupes.inCrate().sumOf { it.size } }
                listOf("RECENT", "A–Z", "MOST PLAYED", "BY COLOUR", "★ FAVES ${hearts.size}", "DUPES $dupeCount").forEachIndexed { k, label ->
                    Chip(label, if (k == 3) Ox.Flare else Ox.Bone, filled = sort == k) { sort = k; Sfx.play("chip") }
                    Spacer(Modifier.width(6.dp))
                }
            }
            if (sort == 3 && shown.isNotEmpty()) {
                // the crate as a colour strip
                Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(10.dp)) {
                    shown.forEach { t -> Box(Modifier.weight(1f).fillMaxSize().background(Color(t.pal[0]))) }
                }
            }
            if (sort == 5) BasicText(
                if (shown.isEmpty()) "no duplicates. every song in the crate is a different song." else "songs that look like the same song, side by side. play them to compare, then delete the copy you don't want from your files app.",
                style = mono(9.sp, Ox.Flare), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            BasicText("swipe a song → to play it next, ← to add it to the queue", style = mono(8.sp, Ox.Dim), modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            LazyColumn(contentPadding = PaddingValues(bottom = 140.dp, top = 6.dp)) {
                itemsIndexed(shown, key = { _, t -> t.uri }) { i, t ->
                    var swipe by remember { mutableFloatStateOf(0f) }
                    val playingThis = now?.uri == t.uri
                    val tilt = if (i % 2 == 0) -1.1f else 0.9f
                    // each card wears its own song's colours: the playing one in its loud colour, the rest in a dark tint of it
                    val bg = if (playingThis) Color(t.pal[0]) else androidx.compose.ui.graphics.lerp(Ox.Ink2, Color(t.pal[1]), 0.55f)
                    val fg = if (playingThis) (if (Color(t.pal[0]).luminance() > 0.5f) Color.Black else Color.White) else Ox.Bone
                    Column(Modifier.animateItem()) {
                      Box {
                        // what the swipe will do, revealed under the row
                        if (swipe != 0f) {
                            Row(
                                Modifier.matchParentSize().padding(horizontal = 12.dp, vertical = 4.dp).background(if (swipe > 0) Ox.Acid else Ox.Ice).padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = if (swipe > 0) androidx.compose.foundation.layout.Arrangement.Start else androidx.compose.foundation.layout.Arrangement.End,
                            ) {
                                BasicText(if (swipe > 0) "▶ PLAY NEXT" else "+ QUEUE", style = display(18.sp, Color.Black))
                            }
                        }
                        Row(
                            Modifier
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .fillMaxWidth()
                                .graphicsLayer { rotationZ = tilt + swipe / 80f; translationX = swipe }
                                .pointerInput(t.uri) {
                                    detectHorizontalDragGestures(
                                        onHorizontalDrag = { ch, d -> swipe += d; ch.consume() },
                                        onDragEnd = {
                                            val w = size.width * 0.3f
                                            if (swipe > w) { Hub.playNext(ctx, t); vm.say("up next: ${t.title}"); Sfx.play("whoosh", 0.7f) }
                                            else if (swipe < -w) { Hub.addToQueue(ctx, t); vm.say("queued: ${t.title}"); Sfx.play("whoosh", 0.7f) }
                                            swipe = 0f
                                        },
                                        onDragCancel = { swipe = 0f },
                                    )
                                }
                                .background(bg)
                                .border(1.5.dp, Color.Black)
                                .combinedClickable(
                                    onClick = {
                                        val idx = shown.indexOf(t)
                                        Hub.play(ctx, shown, idx); vm.crateOpen = false
                                        Sfx.play("drop", 0.6f)
                                    },
                                    onLongClick = { open = if (open == t.uri) null else t.uri },
                                )
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(54.dp).clipToBounds().background(Color(t.pal[1]))) {
                                if (t.cover != null) AsyncImage(model = File(t.cover), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                else BasicText(t.title.take(1).uppercase(), style = display(30.sp, Color(t.pal[0])), modifier = Modifier.align(Alignment.Center))
                                if (playingThis) Eq(Modifier.align(Alignment.BottomStart).padding(3.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(t.title, style = mono(12.sp, fg, w = 800), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                BasicText(t.artist.ifBlank { "unknown" }, style = serif(16.sp, fg.copy(alpha = 0.75f)), maxLines = 1)
                            }
                            if (t.uri in hearts) BasicText("★ ", style = mono(12.sp, if (playingThis) Color.Black else Ox.Flare, w = 800))
                            BasicText(fmtDur(t.durationMs / 1000), style = mono(9.sp, fg.copy(alpha = 0.7f)))
                        }
                      }
                        AnimatedVisibility(open == t.uri, enter = expandVertically(), exit = shrinkVertically()) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                Chip("PLAY NEXT", Ox.Acid) { Hub.playNext(ctx, t); vm.say("up next"); open = null }
                                Spacer(Modifier.width(6.dp))
                                Chip("+ QUEUE", Ox.Bone) { Hub.addToQueue(ctx, t); vm.say("queued"); open = null }
                                Spacer(Modifier.width(6.dp))
                                Chip(if (t.uri in hearts) "★ UNFAVE" else "☆ FAVE", Ox.Flare) { val on = com.oxzn.app.play.Faves.toggle(ctx, t.uri); vm.say(if (on) "faved" else "unfaved"); Sfx.play(if (on) "done" else "off"); open = null }
                                Spacer(Modifier.width(6.dp))
                                Chip("↗ SHARE", Ox.Bone) {
                                    runCatching {
                                        val i2 = Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(t.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        ctx.startActivity(Intent.createChooser(i2, t.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Eq(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "eq")
    val a by t.animateFloat(0.2f, 1f, infiniteRepeatable(tween(330), RepeatMode.Reverse), label = "a")
    val b by t.animateFloat(1f, 0.3f, infiniteRepeatable(tween(410), RepeatMode.Reverse), label = "b")
    val c by t.animateFloat(0.4f, 0.9f, infiniteRepeatable(tween(270), RepeatMode.Reverse), label = "c")
    Canvas(modifier.size(18.dp)) {
        val w = size.width / 4
        listOf(a, b, c).forEachIndexed { i, v -> drawRect(Color.White, Offset(i * w * 1.4f, size.height * (1 - v)), Size(w, size.height * v)) }
    }
}

/* ================================================================== ENGINE PICKER (100 visualisers) */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PickerScreen(vm: OxVm) {
    val now by Hub.now.collectAsState()
    var filter by remember { mutableStateOf(0) } // 0 all, 1 gpu, 2 canvas, 3 cover, 4 time, 5 loved
    var q by remember { mutableStateOf("") }
    val timeBases = setOf(com.oxzn.app.viz.Base.SPECTRO, com.oxzn.app.viz.Base.SLIT, com.oxzn.app.viz.Base.VSCOPE, com.oxzn.app.viz.Base.BEATGRID, com.oxzn.app.viz.Base.ORRERY, com.oxzn.app.viz.Base.LETTERS, com.oxzn.app.viz.Base.RIDGE)
    val list = remember(filter, q, vm.lovedViz) {
        presetsHere.withIndex().filter { (_, p) ->
            (q.isBlank() || p.name.contains(q, true) || p.number.contains(q)) &&
            when (filter) { 1 -> p.base.gpu; 2 -> !p.base.gpu; 3 -> p.base.usesCover; 4 -> p.base in timeBases; 5 -> p.id in vm.lovedViz; else -> true }
        }
    }
    val pctx = LocalContext.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(remember { MutableInteractionSource() }, null) { }
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText("${presetsHere.size} ENGINES", display(40.sp, Color.White, w = 900, track = (-0.05).em), fill = 0.9f, maxSp = 60f)
                    BasicText("pick one. or let AUTO shuffle them on the beat.", style = serif(20.sp, Ox.Dim))
                }
                BasicText("✕", style = display(26.sp, Color.White), modifier = Modifier.clickable { vm.pickerOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState())) {
                Chip("✦ SURPRISE", Ox.Flare, filled = true) { vm.chooseViz(vm.randomViz()); vm.pickerOpen = false; Sfx.play("drop", 0.6f) }
                Spacer(Modifier.width(6.dp))
                listOf("ALL", "GPU", "CANVAS", "EATS COVER", "TIME", "♥ LOVED ${vm.lovedViz.size}").forEachIndexed { i, s ->
                    Chip(s, Ox.Acid, filled = filter == i) { filter = i }
                    Spacer(Modifier.width(6.dp))
                }
                Chip(if (vm.calm) "■ CALM" else "□ CALM", Ox.Ice, filled = vm.calm) { vm.useCalm(!vm.calm) }
                Spacer(Modifier.width(6.dp))
                Chip(if (vm.autoViz) "■ AUTO" else "□ AUTO", Ox.Ice, filled = vm.autoViz) { vm.useAuto(!vm.autoViz) }
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Chip(if (vm.lovedOnly) "■ SHUFFLE LOVED ONLY" else "□ SHUFFLE LOVED ONLY", Ox.Flare, filled = vm.lovedOnly) { vm.useLovedOnly(!vm.lovedOnly) }
                Spacer(Modifier.width(6.dp))
                now?.let { tr ->
                    val pinned = com.oxzn.app.play.Faves.pins.collectAsState().value[tr.uri]
                    Chip(if (pinned == vm.vizIndex) "■ PINNED TO THIS SONG" else "□ PIN TO THIS SONG", Ox.Bone, filled = pinned == vm.vizIndex) {
                        com.oxzn.app.play.Faves.pin(pctx, tr.uri, if (pinned == vm.vizIndex) null else vm.vizIndex); Sfx.play("chip")
                    }
                    Spacer(Modifier.width(6.dp))
                }
                com.oxzn.app.viz.React.names.forEachIndexed { i, n ->
                    Chip(n, Ox.Ice, filled = vm.react == i) { vm.useReact(i) }
                    Spacer(Modifier.width(6.dp))
                }
            }
            Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().border(1.dp, Ox.Faint).padding(10.dp)) {
                if (q.isEmpty()) BasicText("find an engine by name or number…", style = mono(12.sp, Ox.Faint))
                BasicTextField(q, { q = it }, textStyle = mono(12.sp, Ox.Acid), cursorBrush = SolidColor(Ox.Acid), singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            BasicText("tap to play it · hold to love it ♥", style = mono(8.sp, Ox.Dim, w = 800), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            if (!Gpu.ok) {
                BasicText(
                    "THIS PHONE IS OLDER THAN ANDROID 13, SO THE GPU SHADER ENGINES ARE HIDDEN.",
                    style = mono(9.sp, Ox.Flare, w = 700), modifier = Modifier.padding(16.dp, 6.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 120.dp),
            ) {
                items(list, key = { it.value.id }) { (idx, p) ->
                    val sel = idx == vm.vizIndex
                    Box(
                        Modifier
                            .padding(5.dp)
                            .aspectRatio(0.78f)
                            .border(if (sel) 3.dp else 1.dp, if (sel) Ox.Acid else Ox.Faint)
                            .clipToBounds()
                            .combinedClickable(
                                onClick = { vm.chooseViz(idx); vm.pickerOpen = false; Sfx.play("drop", 0.6f) },
                                onLongClick = { vm.toggleLoved(p.id); Sfx.play(if (p.id in vm.lovedViz) "done" else "off") },
                            )
                    ) {
                        VizView(p, now, playing = sel, calm = true, modifier = Modifier.fillMaxSize(), still = !sel, stillT = 5f + p.id * 0.37f)
                        Column(
                            Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.72f)).padding(6.dp)
                        ) {
                            BasicText(p.number + if (p.id in vm.lovedViz) "  ♥" else "", style = display(16.sp, if (sel) Ox.Acid else Color.White, w = 900))
                            BasicText(p.name, style = mono(8.sp, Color.White, w = 800), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/* ================================================================== MINI (inside the grabber) */

@Composable
fun NowStrip(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val now by Hub.now.collectAsState()
    val playing by Hub.playing.collectAsState()
    val ctx = LocalContext.current
    val t = now ?: return
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .background(Color(t.pal[0]))
            .border(1.5.dp, Color.Black)
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playing) Eq(Modifier) else BasicText("■", style = mono(10.sp, Color.Black))
        Spacer(Modifier.width(8.dp))
        BasicText(t.title, style = mono(10.sp, Color.Black, w = 800), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        BasicText(if (playing) "❚❚" else "▶", style = display(14.sp, Color.Black), modifier = Modifier.clickable { Hub.toggle(ctx) }.padding(horizontal = 8.dp))
        BasicText("PLAYER ↗", style = mono(9.sp, Color.Black, w = 800))
    }
}

@Suppress("unused") private val keepBase = Base.PLASMA

/** a one-finger path that loops round: the turning adds up to most of a full circle, and it isn't tiny */
internal fun isCircle(path: List<Offset>, minSize: Float): Boolean {
    if (path.size < 8) return false
    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
    for (p in path) { minX = minOf(minX, p.x); maxX = maxOf(maxX, p.x); minY = minOf(minY, p.y); maxY = maxOf(maxY, p.y) }
    if (maxX - minX < minSize || maxY - minY < minSize) return false
    // thin the path out so jitter doesn't count as turning
    val pts = ArrayList<Offset>()
    for (p in path) if (pts.isEmpty() || (p - pts.last()).getDistance() > 14f) pts.add(p)
    if (pts.size < 6) return false
    var turn = 0f
    var lastA = Float.NaN
    for (i in 1 until pts.size) {
        val d = pts[i] - pts[i - 1]
        val a = atan2(d.y, d.x)
        if (!lastA.isNaN()) {
            var da = a - lastA
            while (da > PI) da -= (2 * PI).toFloat()
            while (da < -PI) da += (2 * PI).toFloat()
            turn += da
        }
        lastA = a
    }
    return kotlin.math.abs(turn) > 5.0f
}

internal enum class Two { NONE, TAP, PINCH_IN, PINCH_OUT, VOLUME, SEEK }
internal data class TwoResult(val kind: Two, val dx: Float, val at: Offset)

/**
 * Two fingers on the wall. Decides once what the gesture is: a pinch, a vertical slide (volume,
 * reported live through [onVolume] as the total vertical travel) or a sideways slide (seek),
 * or a quick tap that barely moved.
 */
internal suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.twoFingers(
    slide: Float, seek: Float, onVolume: (Float) -> Unit,
): TwoResult {
    var c0 = Offset.Unspecified
    var d0 = 0f
    var mode = Two.NONE
    var dx = 0f; var dy = 0f; var ratio = 1f
    var c = Offset.Zero
    var moved = 0f
    val t0 = System.currentTimeMillis()
    while (true) {
        val ev = awaitPointerEvent()
        val down = ev.changes.filter { it.pressed }
        if (down.size >= 2) {
            val a = down[0].position; val b = down[1].position
            c = (a + b) / 2f
            val d = (a - b).getDistance()
            if (!c0.isSpecified) { c0 = c; d0 = d.coerceAtLeast(1f) }
            dx = c.x - c0.x; dy = c.y - c0.y; ratio = d / d0
            moved = maxOf(moved, kotlin.math.abs(dx), kotlin.math.abs(dy), kotlin.math.abs(d - d0))
            if (mode == Two.NONE) {
                mode = when {
                    kotlin.math.abs(ratio - 1f) > 0.28f -> if (ratio < 1f) Two.PINCH_IN else Two.PINCH_OUT
                    kotlin.math.abs(dy) > slide && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f -> Two.VOLUME
                    kotlin.math.abs(dx) > seek && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.2f -> Two.SEEK
                    else -> Two.NONE
                }
            }
            if (mode == Two.PINCH_IN || mode == Two.PINCH_OUT) mode = if (ratio < 1f) Two.PINCH_IN else Two.PINCH_OUT
            if (mode == Two.VOLUME) onVolume(dy)
        }
        ev.changes.forEach { it.consume() }
        if (ev.changes.none { it.pressed }) break
    }
    if (mode == Two.NONE && moved < 24f && System.currentTimeMillis() - t0 < 350) mode = Two.TAP
    return TwoResult(mode, dx, if (c0.isSpecified) c else Offset.Zero)
}


@Composable
private fun GestureSheet(vm: OxVm) {
    val rows = buildList {
        add("TAP" to "play / pause")
        add("DOUBLE TAP THE MIDDLE" to "a new visual")
        add("DOUBLE TAP THE TITLE" to "fave the song")
        add("SWIPE ← →" to "next / previous song")
        add("SWIPE ↑ ↓ UP TOP" to "next / previous visual")
        add("SWIPE ↑ DOWN LOW" to "open the queue")
        add("SWIPE ↓ DOWN LOW" to "zen: only the visuals (again to come back)")
        add("SLIDE ALONG AN EDGE ↑ ↓" to "volume, left or right edge")
        add("DOUBLE TAP AN EDGE" to "left: back 10 s · right: ahead 10 s")
        add("DRAW A CIRCLE" to "shuffle the songs")
        add("HOLD" to "scrub ring: turn your finger round to seek")
        if (vm.shake) add("SHAKE" to "a new visual")
        add("DRAG THE TIME BAR" to "seek, with a tick every 5%")
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { vm.gesturesOpen = false }
    ) {
        // starts below oxzn's corner labels, sized to one line, and scrolls when the list is taller than the screen
        Column(Modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 64.dp, bottom = 18.dp)) {
            FitText("GESTURES", display(44.sp, Ox.Acid, w = 900), fill = 1f, maxSp = 48f)
            BasicText("all of these work with one thumb, anywhere on the visual above the buttons. two fingers and pinches still work too. tap anywhere to close.", style = mono(9.sp, Ox.Dim))
            Spacer(Modifier.height(14.dp))
            rows.forEachIndexed { i, (g, what) ->
                // dealt onto the table one by one, each landing a little crooked
                val deal = remember { Animatable(0f) }
                LaunchedEffect(Unit) { delay(i * 45L); deal.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 320f)) }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).graphicsLayer {
                    translationX = (1f - deal.value) * (if (i % 2 == 0) -900f else 900f)
                    rotationZ = (1f - deal.value) * (if (i % 2 == 0) -25f else 25f)
                }, verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        g,
                        style = mono(10.sp, Color.Black, w = 800),
                        modifier = Modifier.graphicsLayer { rotationZ = if (i % 2 == 0) -1.5f else 1.5f }.background(if (i % 3 == 0) Ox.Acid else if (i % 3 == 1) Color.White else Ox.Ice).padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    BasicText(what, style = serif(17.sp, Color.White))
                }
            }
        }
    }
}
