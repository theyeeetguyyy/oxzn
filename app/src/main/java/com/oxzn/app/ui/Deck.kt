package com.oxzn.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.oxzn.app.Kind
import com.oxzn.app.Probe
import com.oxzn.app.Sfx
import com.oxzn.app.Slot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DeckScreen(vm: OxVm, p: Probe) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val bands = remember { mutableStateMapOf<Slot, Rect>() }
    var hovered by remember { mutableStateOf<Slot?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var committing by remember { mutableStateOf<Slot?>(null) }
    val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scale = remember { Animatable(1f) }
    var tilt by remember { mutableFloatStateOf(0f) }
    var cardRect by remember { mutableStateOf(Rect.Zero) }
    var boxRoot by remember { mutableStateOf(Offset.Zero) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var showTrim by remember { mutableStateOf(vm.extras.trimStart != null) }

    val idle = rememberInfiniteTransition(label = "bob")
    val bob by idle.animateFloat(-1f, 1f, infiniteRepeatable(tween(1900), RepeatMode.Reverse), label = "bob")

    fun commit(slot: Slot) {
        if (committing != null) return
        committing = slot
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        Sfx.play("drop")
        scope.launch {
            val target = bands[slot]?.center
            if (target != null) {
                launch { drag.animateTo(target - cardRect.center, tween(240)) }
            }
            scale.animateTo(0.05f, tween(260))
            delay(140)
            vm.commit(slot)
        }
    }

    fun hitTest(at: Offset): Slot? = bands.entries.firstOrNull { it.value.contains(at) }?.key

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { boxRoot = it.positionInRoot() }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val root = boxRoot + pos
                        if (committing == null && cardRect.contains(root)) {
                            dragging = true
                            finger = root
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            Sfx.play("grab")
                            scope.launch { scale.animateTo(0.42f, spring(dampingRatio = 0.6f, stiffness = 500f)) }
                        }
                    },
                    onDrag = { change, delta ->
                        if (dragging) {
                            change.consume()
                            finger += delta
                            scope.launch { drag.snapTo(drag.value + delta) }
                            tilt = (tilt * 0.75f + (delta.x * 1.1f).coerceIn(-18f, 18f) * 0.25f)
                            val h = hitTest(finger)
                            if (h != hovered) {
                                hovered = h
                                if (h != null) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val col = if (h.kind == Kind.AUDIO) p.audioSlots else p.videoSlots
                                    Sfx.tick(col.size - 1 - col.indexOf(h), h.kind == Kind.VIDEO)
                                }
                            }
                        }
                    },
                    onDragEnd = {
                        if (dragging) {
                            dragging = false
                            val h = hovered
                            if (h != null) commit(h) else {
                                tilt = 0f
                                scope.launch { drag.animateTo(Offset.Zero, spring(dampingRatio = 0.55f, stiffness = 320f)) }
                                scope.launch { scale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 300f)) }
                            }
                        }
                    },
                    onDragCancel = {
                        dragging = false
                        hovered = null
                        tilt = 0f
                        scope.launch { drag.animateTo(Offset.Zero, spring(dampingRatio = 0.55f)) }
                        scope.launch { scale.animateTo(1f) }
                    },
                )
            }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 64.dp)
        ) {
            // Card dock
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(0.40f),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    p,
                    Modifier
                        .fillMaxWidth(0.78f)
                        .onGloballyPositioned { cardRect = it.boundsInRoot() }
                        .graphicsLayer {
                            translationX = drag.value.x
                            translationY = drag.value.y + if (dragging) 0f else bob * 6f
                            scaleX = scale.value
                            scaleY = scale.value
                            rotationZ = -2.5f + tilt + if (dragging) 0f else bob * 0.8f
                            shadowElevation = if (dragging) 30f else 0f
                        }
                )
            }

            // Hint + extras
            Column(Modifier.padding(horizontal = 14.dp)) {
                if (p.partial) {
                    val log by vm.probeLog.collectAsState()
                    val tk = rememberTicker(100)
                    val secs = ((System.currentTimeMillis() - vm.probeStarted) / 100L) / 10f + tk * 0f
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                        BasicText(listOf("◐", "◓", "◑", "◒")[(tk / 2) % 4], style = mono(11.sp, Ox.Ice, w = 800))
                        Spacer(Modifier.width(6.dp))
                        BasicText("READING EXACT QUALITIES · %.1fs  ".format(secs), style = mono(9.sp, Ox.Ice, w = 800))
                        BasicText(log.lastOrNull() ?: "", style = mono(8.sp, Ox.Dim), maxLines = 1)
                    }
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    BasicText(if (dragging) "now let go over a slot." else "drag it into a slot.", style = serif(25.sp, Ox.Bone))
                    Spacer(Modifier.weight(1f))
                    BasicText("OR TAP ONE ↓", style = mono(9.sp, Ox.Dim), modifier = Modifier.padding(bottom = 5.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (p.isYoutube && !p.isPlaylist) {
                        Chip((if (vm.extras.sponsorSkip) "■" else "□") + " SKIP SPONSORS", Ox.Acid, vm.extras.sponsorSkip) {
                            vm.extras = vm.extras.copy(sponsorSkip = !vm.extras.sponsorSkip)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    if (p.canPlaylist) {
                        val n = if (p.playlistCount > 0) " (${p.playlistCount})" else ""
                        Chip((if (vm.extras.playlist) "■" else "□") + " WHOLE PLAYLIST$n", Ox.Ice, vm.extras.playlist) {
                            vm.extras = vm.extras.copy(playlist = !vm.extras.playlist)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    if (p.durationSec > 5 && !p.isPlaylist) {
                        Chip((if (showTrim) "■" else "□") + " TRIM", Ox.Bone, showTrim) {
                            showTrim = !showTrim
                            vm.extras = if (showTrim) vm.extras.copy(trimStart = 0, trimEnd = p.durationSec)
                            else vm.extras.copy(trimStart = null, trimEnd = null)
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Chip("✕", Ox.Dim) { vm.reset() }
                }
                if (showTrim && p.durationSec > 5) {
                    Spacer(Modifier.height(10.dp))
                    TrimBar(
                        duration = p.durationSec,
                        start = vm.extras.trimStart ?: 0,
                        end = vm.extras.trimEnd ?: p.durationSec,
                    ) { s, e -> vm.extras = vm.extras.copy(trimStart = s, trimEnd = e) }
                }
                Spacer(Modifier.height(10.dp))
            }

            // The two columns of slots.
            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(0.60f)
                    .padding(bottom = 4.dp)
                    .drawBehind { drawLine(Ox.Faint, Offset(0f, 0f), Offset(size.width, 0f), 2f) }
            ) {
                Spine("AUDIO · MP3", Ox.Acid)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    p.audioSlots.forEach { s ->
                        Band(s, hovered == s, committing == s, dragging, { commit(s) }) { bands[s] = it }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(Ox.Faint))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (p.videoSlots.isEmpty()) NoVideo()
                    p.videoSlots.forEach { s ->
                        Band(s, hovered == s, committing == s, dragging, { commit(s) }) { bands[s] = it }
                    }
                }
                Spine("VIDEO · MP4", Ox.Flare)
            }
        }
    }
}

@Composable
private fun Card(p: Probe, modifier: Modifier) {
    Box(modifier) {
        Box(
            Modifier
                .matchParentSize()
                .offset(7.dp, 7.dp)
                .background(if (p.isSoundcloud) Ox.Acid else Ox.Flare)
        )
        Column(
            Modifier
                .background(Ox.Ink2)
                .border(1.5.dp, Ox.Bone)
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clipToBounds()
                    .background(Ox.Ink3)
            ) {
                AsyncImage(
                    model = p.thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // scanlines
                Canvas(Modifier.fillMaxSize()) {
                    var y = 0f
                    while (y < size.height) {
                        drawLine(Color.Black.copy(alpha = 0.16f), Offset(0f, y), Offset(size.width, y), 1f)
                        y += 4f
                    }
                }
                BasicText(
                    p.site,
                    style = mono(9.sp, Ox.Ink, w = 800),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .background(if (p.isSoundcloud) Ox.Acid else Ox.Bone)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
                if (p.isPlaylist) {
                    BasicText(
                        "▤ ${p.playlistCount}",
                        style = mono(10.sp, Ox.Ink, w = 800),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .background(Ox.Ice)
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                if (p.durationSec > 0) {
                    BasicText(
                        fmtDur(p.durationSec),
                        style = mono(10.sp, Ox.Bone, w = 700),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .background(Ox.Ink)
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Scramble(p.title, display(16.sp, Ox.Bone, w = 800, track = (-0.02).em), maxLines = 2)
                Spacer(Modifier.height(6.dp))
                BasicText(
                    listOfNotNull(p.uploader.uppercase().ifBlank { null }, if (p.isPlaylist) "PLAYLIST" else null).joinToString("  ·  "),
                    style = mono(9.sp, Ox.Dim),
                    maxLines = 1,
                )
                val dupe = remember(p.url, p.title) { if (p.isPlaylist) null else com.oxzn.app.Dupes.find(p.url, p.title, p.uploader) }
                if (dupe != null) {
                    androidx.compose.runtime.LaunchedEffect(dupe) { Sfx.play("nope", 0.6f) }
                    Spacer(Modifier.height(8.dp))
                    BasicText(
                        "YOU MIGHT HAVE THIS ALREADY: ${dupe.why}, \"${dupe.name}\". drop it on a slot to grab another copy anyway.",
                        style = mono(9.sp, Ox.Ink, w = 800),
                        modifier = Modifier.background(Ox.Flare).padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Spine(text: String, color: Color) {
    Box(
        Modifier
            .width(30.dp)
            .fillMaxHeight()
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text,
            style = display(13.sp, Ox.Ink, w = 900, track = 0.08.em),
            maxLines = 1,
            modifier = Modifier
                .sideways()
                .graphicsLayer { rotationZ = -90f },
        )
    }
}

@Composable
private fun ColumnScope.Band(
    s: Slot,
    hot: Boolean,
    firing: Boolean,
    anyDrag: Boolean,
    onTap: () -> Unit,
    onPlaced: (Rect) -> Unit,
) {
    val accent = Ox.of(s.kind)
    val bg by animateColorAsState(
        when {
            firing -> Ox.Bone
            hot -> accent
            else -> Color.Transparent
        },
        tween(if (firing) 60 else 120), label = "bg",
    )
    val fg = if (hot || firing) Ox.Ink else if (anyDrag) Ox.Bone.copy(alpha = 0.45f) else Ox.Bone
    val sub = if (hot || firing) Ox.Ink.copy(alpha = 0.7f) else Ox.Dim
    val shift by animateFloatAsState(if (hot) 1f else 0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 700f), label = "shift")
    Box(
        Modifier
            .fillMaxWidth()
            .weight(1f)
            .onGloballyPositioned { onPlaced(it.boundsInRoot()) }
            .background(bg)
            .drawBehind { drawLine(Ox.Faint, Offset(0f, size.height), Offset(size.width, size.height), 1f) }
            .clickable(onClick = onTap)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.graphicsLayer { translationX = shift * 16.dp.toPx() * (if (s.kind == Kind.AUDIO) 1f else -1f) },
        ) {
            BasicText(s.big, style = display(27.sp, fg, w = 800, track = (-0.04).em), maxLines = 1)
            Spacer(Modifier.width(5.dp))
            Column {
                BasicText(s.unit, style = mono(7.sp, sub, w = 700), maxLines = 1)
                val sz = fmtSize(s.sizeBytes)
                if (sz.isNotEmpty()) BasicText("~$sz", style = mono(8.sp, sub), maxLines = 1)
            }
        }
        if (hot) {
            BasicText(
                if (s.kind == Kind.AUDIO) "◀" else "▶",
                style = display(14.sp, Ox.Ink),
                modifier = Modifier.align(if (s.kind == Kind.AUDIO) Alignment.CenterEnd else Alignment.CenterStart),
            )
        }
    }
}

@Composable
private fun ColumnScope.NoVideo() {
    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            var x = -size.height
            while (x < size.width) {
                drawLine(Ox.Faint.copy(alpha = 0.6f), Offset(x, size.height), Offset(x + size.height, 0f), 2f)
                x += 22f
            }
        }
        BasicText(
            "NO VIDEO\nHERE. JUST\nSOUND.",
            style = mono(11.sp, Ox.Dim, w = 800),
            modifier = Modifier.background(Ox.Ink).padding(8.dp),
        )
    }
}

@Composable
private fun TrimBar(duration: Long, start: Long, end: Long, onChange: (Long, Long) -> Unit) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var grab by remember { mutableStateOf(0) } // 1 = start, 2 = end
    var s by remember(duration) { mutableFloatStateOf(start / duration.toFloat()) }
    var e by remember(duration) { mutableFloatStateOf(end / duration.toFloat()) }
    val haptic = LocalHapticFeedback.current
    Column {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .onGloballyPositioned { size = it.size }
                .pointerInput(duration) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            val f = pos.x / size.width
                            grab = if (kotlin.math.abs(f - s) < kotlin.math.abs(f - e)) 1 else 2
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                        onDrag = { ch, _ ->
                            ch.consume()
                            val f = (ch.position.x / size.width).coerceIn(0f, 1f)
                            val minGap = (3f / duration).coerceAtMost(0.5f)
                            if (grab == 1) s = f.coerceAtMost(e - minGap) else e = f.coerceAtLeast(s + minGap)
                            onChange((s * duration).toLong(), (e * duration).toLong())
                        },
                    )
                }
        ) {
            val n = 60
            for (i in 0..n) {
                val x = size.width * i / n.toFloat()
                val tall = i % 10 == 0
                drawLine(Ox.Faint, Offset(x, if (tall) 6f else 16f), Offset(x, this.size.height - if (tall) 6f else 16f), if (tall) 2f else 1f)
            }
            val x1 = this.size.width * s
            val x2 = this.size.width * e
            drawRect(Ox.Acid.copy(alpha = 0.22f), topLeft = Offset(x1, 0f), size = androidx.compose.ui.geometry.Size(x2 - x1, this.size.height))
            drawRect(Ox.Acid, topLeft = Offset(x1, 0f), size = androidx.compose.ui.geometry.Size(x2 - x1, this.size.height), style = Stroke(2f))
            drawRect(Ox.Acid, topLeft = Offset(x1 - 5f, 0f), size = androidx.compose.ui.geometry.Size(10f, this.size.height))
            drawRect(Ox.Acid, topLeft = Offset(x2 - 5f, 0f), size = androidx.compose.ui.geometry.Size(10f, this.size.height))
        }
        Spacer(Modifier.height(4.dp))
        val a = (s * duration).toLong()
        val b = (e * duration).toLong()
        BasicText("IN ${fmtDur(a)}   OUT ${fmtDur(b)}   = ${fmtDur(b - a)}", style = mono(9.sp, Ox.Acid, w = 700))
    }
}
