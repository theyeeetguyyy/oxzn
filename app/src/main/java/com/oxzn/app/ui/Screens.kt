package com.oxzn.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.oxzn.app.Links
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private class Spark(val at: Offset, val born: Long, val kind: Int)

/* ------------------------------------------------------------------ IDLE */

@Composable
fun IdleScreen(vm: OxVm, hasJobs: Boolean) {
    val clip by vm.clipHasLink.collectAsState()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val sparks = remember { mutableStateListOf<Spark>() }
    var now by remember { mutableLongStateOf(0L) }
    val shake = remember { Animatable(0f) }
    val fill by animateFloatAsState(if (clip) 1f else 0.0f, spring(dampingRatio = 0.5f, stiffness = 60f), label = "fill")

    LaunchedEffect(sparks.size > 0) {
        while (sparks.isNotEmpty()) {
            withFrameNanos { now = it / 1_000_000 }
            sparks.removeAll { now - it.born > if (it.kind == 0) 900 else 520 }
        }
    }

    fun nopeShake() = scope.launch {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        for (x in listOf(-26f, 22f, -14f, 9f, -4f, 0f)) shake.animateTo(x, tween(45))
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInputTap { pos ->
                sparks.add(Spark(pos, System.nanoTime() / 1_000_000, 0))
                now = System.nanoTime() / 1_000_000
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                com.oxzn.app.Sfx.play("tap")
                if (!vm.pasteFromClipboard()) nopeShake()
            }
            .pointerInputTrail { pos ->
                if (sparks.size < 140) sparks.add(Spark(pos, System.nanoTime() / 1_000_000, 1))
            }
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 92.dp)
        ) {
            val w = maxWidth
            val measurer = rememberTextMeasurer()
            val wPx = with(LocalDensity.current) { (w - 30.dp).toPx() }
            val t = rememberInfiniteTransition(label = "liquid")
            val wave by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "w")
            val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "b")

            Column(Modifier.fillMaxWidth().graphicsLayer { translationX = shake.value }) {
                // The word fills with acid when Android tells us a link is waiting.
                val laid = remember(wPx) {
                    val base = display(100.sp, Ox.Bone, w = 900, track = (-0.05).em)
                    val probe = measurer.measure("PASTE", base, softWrap = false, maxLines = 1)
                    val fit = 100f * wPx / probe.size.width.coerceAtLeast(1)
                    measurer.measure("PASTE", base.copy(fontSize = fit.sp), softWrap = false, maxLines = 1)
                }
                Canvas(
                    Modifier
                        .padding(start = 14.dp)
                        .fillMaxWidth()
                        .height(with(LocalDensity.current) { laid.size.height.toDp() })
                ) {
                    drawText(laid, color = Ox.Bone.copy(alpha = 0.12f))
                    val level = 0.06f + 0.94f * fill + (if (!clip) 0.05f * breathe else 0f)
                    val top = size.height * (1f - level)
                    val path = Path().apply {
                        moveTo(0f, size.height)
                        lineTo(0f, top)
                        var x = 0f
                        while (x <= size.width) {
                            lineTo(x, top + sin(wave + x / 38f) * 7f)
                            x += 8f
                        }
                        lineTo(size.width, size.height)
                        close()
                    }
                    clipPath(path) { drawText(laid, color = if (clip) Ox.Acid else Ox.Bone.copy(alpha = 0.32f)) }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.Bottom) {
                    BasicText(
                        if (clip) "there's a link\non your clipboard." else "anything from\nyoutube or soundcloud.",
                        style = serif(30.sp, if (clip) Ox.Acid else Ox.Bone),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.padding(horizontal = 18.dp)) {
                    Chip("⌨ TYPE IT", Ox.Bone) { vm.typing = true }
                    Spacer(Modifier.width(8.dp))
                    BasicText(
                        "OR HIT SHARE → OXZN\nIN ANY APP",
                        style = mono(9.sp, Ox.Dim),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            // Crossing tapes.
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (hasJobs) 210.dp else 120.dp),
                contentAlignment = Alignment.Center,
            ) {
                Tape(
                    text = "  ✳  MP3  ✳  MP4  ✳  4K  ✳  320K  ✳  PLAYLISTS  ✳  SOUNDCLOUD  ✳  COVER ART  ✳  NO ADS",
                    bg = Ox.Bone, fg = Ox.Ink, angle = 7f, reverse = true, secondsPerLoop = 16,
                    style = mono(14.sp, Ox.Ink, w = 800), height = 40.dp, jitter = -shake.value,
                )
                Tape(
                    text = if (clip) "  LINK ON CLIPBOARD  ✳  TAP TO GRAB IT  ✳" else "  TAP ANYWHERE  ✳  PASTE  ✳  DROP IT IN A SLOT  ✳  DONE  ✳",
                    bg = if (clip) Ox.Acid else Ox.Ink3, fg = if (clip) Ox.Ink else Ox.Acid, angle = -8f,
                    secondsPerLoop = if (clip) 5 else 11,
                    style = display(22.sp, Ox.Ink, w = 900, track = 0.sp), height = 58.dp, jitter = shake.value * 1.4f,
                )
            }
        }

        // Shockwaves + finger trail.
        Canvas(Modifier.fillMaxSize()) {
            sparks.forEach { s ->
                val age = (now - s.born).coerceAtLeast(0)
                if (s.kind == 0) {
                    val p = (age / 900f).coerceIn(0f, 1f)
                    val ease = 1f - (1f - p) * (1f - p) * (1f - p)
                    drawCircle(Ox.Acid.copy(alpha = 1f - p), radius = 40f + ease * size.maxDimension * 0.9f, center = s.at, style = Stroke(width = 10f * (1f - p) + 1f))
                    drawCircle(Ox.Bone.copy(alpha = (1f - p) * 0.6f), radius = 20f + ease * 220f, center = s.at, style = Stroke(width = 2f))
                    val arm = 34f + 30f * ease
                    for (i in 0 until 4) {
                        val a = i * (PI / 2).toFloat() + ease * 0.8f
                        drawLine(
                            Ox.Bone.copy(alpha = 1f - p),
                            s.at + Offset(cos(a) * arm, sin(a) * arm),
                            s.at + Offset(cos(a) * (arm + 18f), sin(a) * (arm + 18f)),
                            strokeWidth = 3f,
                        )
                    }
                } else {
                    val p = (age / 520f).coerceIn(0f, 1f)
                    val r = 9f * (1f - p)
                    val c = Ox.Bone.copy(alpha = (1f - p) * 0.8f)
                    drawLine(c, s.at - Offset(r, 0f), s.at + Offset(r, 0f), 2f)
                    drawLine(c, s.at - Offset(0f, r), s.at + Offset(0f, r), 2f)
                }
            }
        }
    }
}

private fun Modifier.pointerInputTap(onTap: (Offset) -> Unit) =
    this.pointerInput("tap") { detectTapGestures(onTap = { onTap(it) }) }

private fun Modifier.pointerInputTrail(onMove: (Offset) -> Unit) =
    this.pointerInput("trail") { detectDragGestures { change, _ -> onMove(change.position) } }

@Composable
fun Chip(text: String, color: Color, filled: Boolean = false, onClick: () -> Unit) {
    BasicText(
        text,
        // filled chips pick the text colour that reads on their fill (a black chip gets light text)
        style = mono(10.sp, if (filled) (if (color.luminance() < 0.35f) Ox.Bone else Ox.Ink) else color, w = 700),
        modifier = Modifier
            .background(if (filled) color else Color.Transparent)
            .border(1.dp, color)
            .clickable { com.oxzn.app.Sfx.play("chip"); onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
    )
}

/* ------------------------------------------------------------------ PROBE */

@Composable
fun ProbeScreen(vm: OxVm, url: String, engineReady: Boolean, onAbort: () -> Unit) {
    val log by vm.probeLog.collectAsState()
    val tick10 = rememberTicker(100)
    val secs = ((System.currentTimeMillis() - vm.probeStarted) / 100L).coerceAtLeast(0) / 10f
    @Suppress("UNUSED_VARIABLE") val keep = tick10
    val t = rememberInfiniteTransition(label = "probe")
    val sweep by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "s")
    val scan by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2100, easing = LinearEasing)), label = "scan")
    val tick = rememberTicker(380)
    val blips = remember { List(9) { Random.nextFloat() * 360f to (0.25f + Random.nextFloat() * 0.7f) } }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val y = scan * size.height
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Ox.Ice.copy(alpha = 0.10f)), startY = y - 260f, endY = y),
                topLeft = Offset(0f, y - 260f), size = androidx.compose.ui.geometry.Size(size.width, 260f),
            )
            drawLine(Ox.Ice.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1.5f)
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(start = 18.dp, end = 18.dp, top = 110.dp)
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                BasicText("listening" + ".".repeat(tick % 4), style = serif(52.sp, Ox.Bone), modifier = Modifier.weight(1f))
                BasicText("%.1fs".format(secs), style = display(26.sp, Ox.Acid, w = 900))
            }
            Spacer(Modifier.height(6.dp))
            Scramble(url, mono(10.sp, Ox.Dim), forever = true, maxLines = 2)
            Spacer(Modifier.height(16.dp))
            // Stages, so it never looks frozen.
            val stages = listOf(
                Triple("ENGINE", engineReady, if (engineReady) "READY" else "UNPACKING PYTHON + FFMPEG (FIRST LAUNCH ONLY)"),
                Triple("CARD", false, "ASKING THE SITE FOR TITLE + ART"),
                Triple("FORMATS", false, "YT-DLP READING EVERY QUALITY"),
            )
            stages.forEachIndexed { i, (name, done, what) ->
                val active = !done && (i == 0 || stages[i - 1].second || (i > 0 && engineReady))
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        if (done) "■" else if (active) listOf("◐", "◓", "◑", "◒")[tick % 4] else "□",
                        style = mono(12.sp, if (done) Ox.Acid else if (active) Ox.Ice else Ox.Faint, w = 800),
                    )
                    Spacer(Modifier.width(8.dp))
                    BasicText(name, style = mono(10.sp, if (done || active) Ox.Bone else Ox.Faint, w = 800), modifier = Modifier.width(70.dp))
                    BasicText(what, style = mono(9.sp, if (active) Ox.Ice else Ox.Dim), maxLines = 1)
                }
            }
            Spacer(Modifier.height(12.dp))
            // Live yt-dlp output.
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .border(1.dp, Ox.Faint)
                    .padding(8.dp)
            ) {
                if (log.isEmpty()) BasicText("> waiting for yt-dlp…", style = mono(9.sp, Ox.Faint))
                log.forEachIndexed { i, l ->
                    val last = i == log.lastIndex
                    if (last) Scramble("> $l", mono(9.sp, Ox.Acid), maxLines = 1, msPerChar = 4)
                    else BasicText("> $l", style = mono(9.sp, Ox.Dim), maxLines = 1)
                }
            }
            Spacer(Modifier.height(18.dp))
            Canvas(Modifier.size(150.dp).align(Alignment.CenterHorizontally)) {
                val r = size.minDimension / 2f
                for (i in 1..4) drawCircle(Ox.Faint, r * i / 4f, style = Stroke(1.2f))
                drawLine(Ox.Faint, Offset(center.x - r, center.y), Offset(center.x + r, center.y), 1f)
                drawLine(Ox.Faint, Offset(center.x, center.y - r), Offset(center.x, center.y + r), 1f)
                rotate(sweep) {
                    drawArc(
                        Brush.sweepGradient(listOf(Color.Transparent, Ox.Acid.copy(alpha = 0.55f)), center),
                        startAngle = -60f, sweepAngle = 60f, useCenter = true,
                    )
                    drawLine(Ox.Acid, center, Offset(center.x + r, center.y), 3f)
                }
                blips.forEach { (a, d) ->
                    val diff = ((sweep - a) % 360f + 360f) % 360f
                    val alpha = (1f - diff / 300f).coerceIn(0f, 1f)
                    val rad = Math.toRadians(a.toDouble())
                    drawCircle(
                        Ox.Acid.copy(alpha = alpha),
                        radius = 6f,
                        center = Offset(center.x + (cos(rad) * r * d).toFloat(), center.y + (sin(rad) * r * d).toFloat()),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Chip("✕ ABORT", Ox.Dim, onClick = onAbort)
        }
    }
}

/* ------------------------------------------------------------------ OOPS */

@Composable
fun OopsScreen(vm: OxVm, s: Stage.Oops) {
    val updating by com.oxzn.app.Store.updating.collectAsState()
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 100.dp)
    ) {
        FitText("NOPE.", display(92.sp, Ox.Flare), fill = 0.92f)
        BasicText("that link didn't give anything up.", style = serif(28.sp, Ox.Bone))
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().border(1.dp, Ox.Faint).padding(12.dp)) {
            Scramble(s.msg, mono(10.sp, Ox.Dim))
        }
        Spacer(Modifier.height(10.dp))
        BasicText(s.url, style = mono(9.sp, Ox.Faint), maxLines = 2)
        Spacer(Modifier.height(26.dp))
        Row {
            Chip("↻ AGAIN", Ox.Bone) { vm.take(s.url) }
            Spacer(Modifier.width(8.dp))
            Chip(if (updating) "UPDATING…" else "⇪ UPDATE YT-DLP + RETRY", Ox.Acid, filled = true) {
                if (!updating) vm.updateEngine { vm.take(s.url) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Chip("← BACK", Ox.Dim) { vm.reset() }
        Spacer(Modifier.height(18.dp))
        BasicText(
            "YOUTUBE CHANGES ITS SITE OFTEN. A FRESH YT-DLP\nFIXES MOST \"UNABLE TO EXTRACT\" ERRORS.",
            style = mono(9.sp, Ox.Dim),
        )
    }
}

/* ------------------------------------------------------------------ TYPE */

@Composable
fun TypeScreen(vm: OxVm) {
    var text by remember { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { fr.requestFocus() } }
    fun go() {
        val u = Links.extract(text.trim()) ?: Links.extract("https://" + text.trim())
        if (u == null) { vm.say("that's not a link"); return }
        vm.typing = false
        vm.take(u)
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Ox.Ink.copy(alpha = 0.97f))
            .clickable(remember { MutableInteractionSource() }, null) { }
            .imePadding()
    ) {
        Column(
            Modifier
                .statusBarsPadding()
                .padding(start = 18.dp, end = 18.dp, top = 110.dp)
        ) {
            BasicText("type it.", style = serif(56.sp, Ox.Bone))
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().border(1.dp, Ox.Acid).padding(14.dp)) {
                if (text.isEmpty()) BasicText("https://", style = mono(17.sp, Ox.Faint))
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = mono(17.sp, Ox.Acid),
                    cursorBrush = SolidColor(Ox.Acid),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { go() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(fr),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row {
                Chip("GO →", Ox.Acid, filled = true) { go() }
                Spacer(Modifier.width(8.dp))
                Chip("✕ CLOSE", Ox.Dim) { vm.typing = false }
            }
        }
    }
}

@Composable
fun Dot(color: Color, modifier: Modifier = Modifier) =
    Box(modifier.size(7.dp).background(color))

@Suppress("unused")
private fun Modifier.nudge(x: Int) = this.offset(x = x.dp)
