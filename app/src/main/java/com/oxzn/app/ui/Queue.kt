package com.oxzn.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.oxzn.app.Sfx
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Playlists
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The play queue: hold the grip and drag to reorder, fling a row left to throw it out,
 * tap to jump. Save the whole thing as a playlist.
 */
@Composable
fun QueueScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val queue by Hub.queue.collectAsState()
    val index by Hub.index.collectAsState()
    var dragging by remember { mutableIntStateOf(-1) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val rowPx = with(LocalDensity.current) { 64.dp.toPx() }
    val list = rememberLazyListState()
    val totalMs = queue.drop(index + 1).sumOf { it.durationMs }

    Box(Modifier.fillMaxSize().background(Ox.Bone).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText("UP NEXT", display(70.sp, Ox.Ink), fill = 0.95f, maxSp = 90f)
                    BasicText(
                        "${(queue.size - index - 1).coerceAtLeast(0)} songs to go · ${fmtDur(totalMs / 1000)} · hold ≡ to drag · fling left to drop",
                        style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)),
                    )
                }
                BasicText("✕", style = display(26.sp, Ox.Ink), modifier = Modifier.clickable { vm.queueOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState())) {
                Chip("⤨ SHUFFLE REST", Ox.Ink) { Hub.shuffleUpcoming(ctx); Sfx.play("whoosh", 0.6f) }
                Spacer(Modifier.width(6.dp))
                Chip("✕ CLEAR REST", Ox.Ink) { Hub.clearUpcoming(ctx); Sfx.play("cancel") }
                Spacer(Modifier.width(6.dp))
                Chip("◉ SAVE AS PLAYLIST", Ox.Flare, filled = true) { naming = !naming }
            }
            if (naming) {
                Row(Modifier.padding(16.dp).fillMaxWidth().background(Ox.Ink).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (name.isEmpty()) BasicText("name it…", style = display(20.sp, Ox.Dim))
                        BasicTextField(name, { name = it.take(40) }, textStyle = display(20.sp, Ox.Acid), cursorBrush = SolidColor(Ox.Acid), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    BasicText("SAVE", style = mono(11.sp, Color.Black, w = 800), modifier = Modifier.background(Ox.Acid).clickable {
                        Playlists.put(ctx, name, queue); naming = false; vm.say("saved \"${name.ifBlank { "mix" }}\" · ${queue.size} songs"); name = ""; Sfx.play("done")
                    }.padding(10.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            if (queue.isEmpty()) {
                BasicText("nothing queued.", style = serif(40.sp, Ox.Ink), modifier = Modifier.padding(18.dp))
                BasicText("long-press a song in the crate to queue it.", style = mono(10.sp, Ox.Ink.copy(alpha = 0.6f)), modifier = Modifier.padding(horizontal = 18.dp))
            }
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 120.dp)) {
                itemsIndexed(queue, key = { i, t -> "$i|${t.uri}" }) { i, t ->
                    val isNow = i == index
                    val past = i < index
                    var swipe by remember { mutableFloatStateOf(0f) }
                    // where this row should sit while another row is dragged over it
                    val shift = if (dragging >= 0 && i != dragging) {
                        val target = (dragging + (dragY / rowPx).roundToInt()).coerceIn(0, queue.size - 1)
                        when {
                            dragging < i && i <= target -> -rowPx
                            dragging > i && i >= target -> rowPx
                            else -> 0f
                        }
                    } else 0f
                    Row(
                        Modifier
                            .zIndex(if (i == dragging) 2f else 0f)
                            .graphicsLayer {
                                translationY = if (i == dragging) dragY else shift
                                translationX = swipe
                                rotationZ = if (i == dragging) 2.5f else swipe / 60f
                                scaleX = if (i == dragging) 1.04f else 1f; scaleY = scaleX
                                alpha = if (past) 0.45f else 1f - (abs(swipe) / 900f).coerceIn(0f, 0.7f)
                            }
                            .padding(horizontal = 12.dp, vertical = 3.dp)
                            .fillMaxWidth()
                            .height(58.dp)
                            .background(if (isNow) Color(t.pal[0]) else if (i == dragging) Ox.Acid else Ox.Ink)
                            .border(1.5.dp, Color.Black)
                            .pointerInput(i, queue.size) {
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { ch, d -> swipe = (swipe + d).coerceAtMost(0f); ch.consume() },
                                    onDragEnd = {
                                        if (swipe < -size.width * 0.35f && !isNow) { Hub.remove(ctx, i); Sfx.play("cancel") }
                                        swipe = 0f
                                    },
                                    onDragCancel = { swipe = 0f },
                                )
                            }
                            .clickable { Hub.jump(ctx, i); Sfx.play("drop", 0.6f) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            if (isNow) "▶" else "%02d".format(i + 1),
                            style = display(18.sp, if (isNow) Color.Black else Ox.Dim),
                            modifier = Modifier.width(48.dp).padding(start = 10.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            BasicText(t.title, style = mono(11.sp, if (isNow) Color.Black else Ox.Bone, w = 800), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText(t.artist.ifBlank { "unknown" }, style = serif(15.sp, (if (isNow) Color.Black else Ox.Bone).copy(alpha = 0.7f)), maxLines = 1)
                        }
                        // the grip
                        BasicText(
                            "≡",
                            style = display(28.sp, if (isNow) Color.Black else Ox.Bone),
                            modifier = Modifier
                                .size(56.dp)
                                .pointerInput(i, queue.size) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { dragging = i; dragY = 0f; Sfx.play("grab", 0.7f) },
                                        onDrag = { ch, d -> dragY += d.y; ch.consume() },
                                        onDragEnd = {
                                            val to = (dragging + (dragY / rowPx).roundToInt()).coerceIn(0, queue.size - 1)
                                            if (to != dragging) Hub.move(ctx, dragging, to)
                                            dragging = -1; dragY = 0f; Sfx.play("drop", 0.6f)
                                        },
                                        onDragCancel = { dragging = -1; dragY = 0f },
                                    )
                                }
                                .padding(top = 8.dp, start = 16.dp),
                        )
                    }
                }
            }
        }
    }
}
