package com.oxzn.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oxzn.app.Sfx
import com.oxzn.app.play.Crate
import com.oxzn.app.play.Hub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * MINIMAL: the song as a record sleeve. One still cover with a hard shadow, the title set big,
 * a row of tick marks for where you are, three controls. Nothing on this screen animates on its own:
 * it changes once a second for the clock and when you touch it, so the phone stays cool.
 */
@Composable
fun MinimalWall(vm: OxVm, bottomInset: Int) {
    val ctx = LocalContext.current
    val now by Hub.now.collectAsState()
    val playing by Hub.playing.collectAsState()
    val tracks by Crate.tracks.collectAsState()
    val q by Hub.queue.collectAsState()
    val qi by Hub.index.collectAsState()
    val hearts by com.oxzn.app.play.Faves.hearts.collectAsState()

    val pos = remember { mutableLongStateOf(0L) }
    val dur = remember { mutableLongStateOf(0L) }
    // once a second is all this screen needs
    LaunchedEffect(playing) { while (true) { pos.longValue = Hub.position(); dur.longValue = Hub.duration(); delay(if (playing) 1000 else 3000) } }

    val t = now
    val pal = t?.pal ?: com.oxzn.app.play.Track.DEFAULT_PAL
    val vivid = Color(pal[0])
    val cover: ImageBitmap? by produceState<ImageBitmap?>(null, t?.cover) {
        value = withContext(Dispatchers.IO) { com.oxzn.app.play.Art.cover(t?.cover)?.asImageBitmap() }
    }

    Box(
        Modifier.fillMaxSize().background(Ox.Ink)
            .pointerInput(Unit) {
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragEnd = { if (dx < -120) Hub.next(ctx) else if (dx > 120) Hub.prev(ctx) },
                ) { ch, d -> dx += d; ch.consume() }
            }
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(start = 22.dp, end = 22.dp, top = 18.dp, bottom = (14 + bottomInset).dp)
        ) {
            // oxzn's own corner labels sit up here, so the sleeve starts below them
            Spacer(Modifier.height(64.dp))
            // the sleeve: a flat block of the song's colour, the cover pressed on top with a hard shadow
            // the sleeve shrinks on short screens instead of pushing the controls off the bottom
            Box(Modifier.fillMaxWidth(0.86f).weight(4f, fill = false).aspectRatio(1f, matchHeightConstraintsFirst = true).align(Alignment.CenterHorizontally)) {
                Box(Modifier.fillMaxSize().offset(10.dp, 10.dp).background(vivid))
                Box(
                    Modifier.fillMaxSize().graphicsLayer { rotationZ = -1.5f }.background(Color(pal[1]))
                        .border(2.dp, Color.Black)
                        .pointerInput(t?.uri) { detectTapGestures(onTap = { Hub.toggle(ctx) }, onDoubleTap = { t?.let { com.oxzn.app.play.Faves.toggle(ctx, it.uri) } }) }
                ) {
                    val c = cover
                    if (c != null) Image(c, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else BasicText("♪", style = display(90.sp, Color(pal[2]), w = 900), modifier = Modifier.align(Alignment.Center))
                    if (!playing && t != null) BasicText(
                        "PAUSED", style = mono(10.sp, Color.Black, w = 800),
                        modifier = Modifier.align(Alignment.BottomStart).background(Ox.Acid).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(28.dp))

            if (t != null) {
                val (title, artist) = com.oxzn.app.play.Track.split(t.title, t.artist)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText("NO. %02d / %02d".format(qi + 1, q.size.coerceAtLeast(1)), style = mono(9.sp, Ox.Dim, w = 800))
                    if (t.uri in hearts) BasicText("  ★", style = mono(10.sp, Ox.Flare, w = 800))
                }
                Spacer(Modifier.height(4.dp))
                // a short title is sized to fit on one line (never broken mid-word); a long one wraps at spaces
                if (title.length <= 16) FitText(title.uppercase(), display(40.sp, Ox.Bone, w = 900), fill = 1f, maxSp = 40f)
                else BasicText(title.uppercase(), style = display(26.sp, Ox.Bone, w = 900), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                BasicText(artist.ifBlank { "unknown artist" }, style = serif(22.sp, Ox.Dim), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            } else {
                BasicText("NOTHING ON.", style = display(40.sp, Ox.Bone, w = 900))
                BasicText("${tracks.size} ${if (tracks.size == 1) "song" else "songs"} in your crate.", style = serif(22.sp, Ox.Dim))
            }
            // the room left over goes between the words and the controls, not under the cover
            Spacer(Modifier.weight(1f))

            // where you are: a row of tick marks, filled up to now. Tap one to jump there.
            val d = dur.longValue
            Canvas(
                Modifier.fillMaxWidth().height(26.dp).pointerInput(d) {
                    detectTapGestures { o -> if (d > 0) Hub.seek(ctx, (o.x / size.width * d).toLong()) }
                }
            ) {
                val n = 48
                val frac = if (d > 0) (pos.longValue.toFloat() / d).coerceIn(0f, 1f) else 0f
                val step = size.width / n
                for (i in 0 until n) {
                    val on = (i + 0.5f) / n <= frac
                    val h = if (i % 6 == 0) size.height else size.height * 0.6f
                    drawRect(if (on) Ox.Acid else Ox.Faint, Offset(i * step, size.height - h), Size(step * 0.42f, h))
                }
            }
            Row {
                BasicText(fmtDur(pos.longValue / 1000), style = mono(10.sp, Ox.Bone, w = 700))
                Spacer(Modifier.weight(1f))
                BasicText(fmtDur(d / 1000), style = mono(10.sp, Ox.Dim, w = 700))
            }
            Spacer(Modifier.height(14.dp))

            // three controls, as type
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                BasicText("◀◀", style = display(26.sp, Ox.Bone, w = 900), maxLines = 1, softWrap = false, modifier = Modifier.clickable { Hub.prev(ctx) }.padding(10.dp))
                BasicText(
                    if (playing) "PAUSE" else "PLAY",
                    style = display(26.sp, Color.Black, w = 900), maxLines = 1, softWrap = false,
                    modifier = Modifier.background(Ox.Acid).border(2.dp, Color.Black).clickable { Hub.toggle(ctx) }.padding(horizontal = 18.dp, vertical = 10.dp),
                )
                BasicText("▶▶", style = display(26.sp, Ox.Bone, w = 900), maxLines = 1, softWrap = false, modifier = Modifier.clickable { Hub.next(ctx) }.padding(10.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                // the way back to the full player comes first, so it's never scrolled out of reach
                Chip("FULL OXZN", Ox.Flare) { vm.useMinimal(false); Sfx.play("on") }
                Spacer(Modifier.width(6.dp))
                Chip("CRATE ${tracks.size}", Ox.Bone) { vm.crateOpen = true }
                Spacer(Modifier.width(6.dp))
                Chip("QUEUE ${(q.size - qi - 1).coerceAtLeast(0)}", Ox.Bone) { vm.queueOpen = true }
                Spacer(Modifier.width(6.dp))
                Chip("+ GRAB", Ox.Acid) { vm.grabOpen = true }
                Spacer(Modifier.width(6.dp))
                Chip("SETTINGS", Ox.Dim) { vm.settingsOpen = true }

            }
        }
    }
}
