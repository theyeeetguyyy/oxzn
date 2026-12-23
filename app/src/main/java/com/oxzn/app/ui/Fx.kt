package com.oxzn.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Film grain that re-rolls ~11 times a second. Sits on top of everything. */
@Composable
fun Grain(alpha: Float = 0.07f) {
    val tile: ImageBitmap = remember {
        val n = 160
        val px = IntArray(n * n) {
            val v = Random.nextInt(0, 256)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    val brush = remember { ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)) }
    // the grain only crawls while music plays; when it's quiet the screen can sit still and draw nothing
    val playing by com.oxzn.app.play.Hub.playing.collectAsState()
    val frame by produceState(0, playing) { while (playing) { delay(90); value++ } }
    Canvas(Modifier.fillMaxSize()) {
        val r = Random(frame)
        val dx = r.nextInt(0, 160).toFloat()
        val dy = r.nextInt(0, 160).toFloat()
        translate(-dx, -dy) {
            drawRect(brush, topLeft = Offset.Zero, size = Size(size.width + 160f, size.height + 160f), alpha = alpha)
        }
    }
}

/** A rotated strip of endlessly scrolling text, like hazard tape. */
@Composable
fun Tape(
    text: String,
    bg: Color,
    fg: Color,
    angle: Float,
    style: TextStyle,
    modifier: Modifier = Modifier,
    height: Dp = 54.dp,
    secondsPerLoop: Int = 9,
    reverse: Boolean = false,
    jitter: Float = 0f,
) {
    val measurer = rememberTextMeasurer()
    val laid = remember(text, style) { measurer.measure(text, style.copy(color = fg)) }
    val t = rememberInfiniteTransition(label = "tape")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(secondsPerLoop * 1000, easing = LinearEasing)), label = "p")
    val w = LocalConfiguration.current.screenWidthDp.dp
    Box(modifier.graphicsLayer { rotationZ = angle; translationX = jitter }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.requiredWidth(w * 1.7f).height(height)) {
            drawRect(bg)
            val seg = laid.size.width.toFloat()
            if (seg <= 0f) return@Canvas
            val shift = (if (reverse) phase else -phase) * seg
            var x = shift - seg
            val y = (size.height - laid.size.height) / 2f
            while (x < size.width + seg) {
                drawText(laid, topLeft = Offset(x, y))
                x += seg
            }
        }
    }
}

private const val GLYPHS = "▚▞▙▛▜▟#%&@/\\<>01xzXZ+*=?"

/** Text that decodes itself from noise whenever [target] changes. */
@Composable
fun Scramble(
    target: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    forever: Boolean = false,
    msPerChar: Long = 14,
) {
    var shown by remember { mutableStateOf(target) }
    LaunchedEffect(target, forever) {
        val r = Random(target.hashCode())
        if (forever) {
            while (true) {
                shown = buildString { target.forEach { c -> append(if (c == ' ' || r.nextFloat() > 0.18f) c else GLYPHS[r.nextInt(GLYPHS.length)]) } }
                delay(70)
            }
        } else {
            val n = target.length
            var revealed = 0
            while (revealed <= n) {
                shown = buildString {
                    target.forEachIndexed { i, c ->
                        append(if (i < revealed || c == ' ') c else GLYPHS[r.nextInt(GLYPHS.length)])
                    }
                }
                revealed += 1 + n / 60
                delay(msPerChar)
            }
            shown = target
        }
    }
    BasicText(shown, modifier, style = style, maxLines = maxLines)
}

/** Rolling digits, one column per character. */
@Composable
fun Odometer(value: String, style: TextStyle, modifier: Modifier = Modifier) {
    Row(modifier) {
        value.forEachIndexed { i, c ->
            AnimatedContent(
                targetState = c,
                transitionSpec = {
                    (slideInVertically(tween(220)) { it } togetherWith slideOutVertically(tween(220)) { -it })
                },
                label = "odo$i",
            ) { ch -> BasicText(ch.toString(), style = style) }
        }
    }
}

/** Lays a child out sideways. Pair with Modifier.graphicsLayer { rotationZ = ±90 }. */
fun Modifier.sideways(): Modifier = this.layout { m, c ->
    val p = m.measure(
        Constraints(
            minWidth = 0, minHeight = 0,
            maxWidth = if (c.hasBoundedHeight) c.maxHeight else Constraints.Infinity,
            maxHeight = if (c.hasBoundedWidth) c.maxWidth else Constraints.Infinity,
        )
    )
    layout(p.height, p.width) {
        p.place(x = -(p.width / 2 - p.height / 2), y = -(p.height / 2 - p.width / 2))
    }
}

@Composable
fun Blink(periodMs: Int = 900): androidx.compose.runtime.State<Float> {
    // a State, read inside graphicsLayer, so blinking redraws one dot and rebuilds nothing
    val t = rememberInfiniteTransition(label = "blink")
    return t.animateFloat(1f, 0.15f, infiniteRepeatable(tween(periodMs / 2), RepeatMode.Reverse), label = "a")
}

@Composable
fun rememberTicker(ms: Long): Int {
    var n by remember { mutableIntStateOf(0) }
    LaunchedEffect(ms) { while (true) { delay(ms); n++ } }
    return n
}

fun fmtDur(sec: Long): String {
    if (sec <= 0) return "--:--"
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun fmtSize(b: Long?): String {
    if (b == null || b <= 0) return ""
    val mb = b / 1_048_576.0
    return if (mb >= 1024) "%.1f GB".format(mb / 1024) else if (mb >= 10) "%.0f MB".format(mb) else "%.1f MB".format(mb)
}

/** One line of text scaled so it exactly spans [fill] of the available width. */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, fill: Float = 1f, maxSp: Float = 220f) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val maxW = constraints.maxWidth * fill
        val density = androidx.compose.ui.platform.LocalDensity.current
        val size = remember(text, maxW, style) {
            val w = measurer.measure(text, style.copy(fontSize = 100.sp), softWrap = false, maxLines = 1).size.width
            if (w <= 0) 40f else (100f * maxW / w).coerceAtMost(maxSp / density.fontScale)
        }
        BasicText(text, style = style.copy(fontSize = size.sp, lineHeight = (size * 0.98f).sp), maxLines = 1, softWrap = false)
    }
}
