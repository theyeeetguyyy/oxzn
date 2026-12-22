package com.oxzn.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.oxzn.app.Sfx
import com.oxzn.app.play.Crate
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Sonic
import com.oxzn.app.play.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/**
 * DIG: flip through the crate like the bins at a record shop.
 * The record in front plays its best part as you stop on it. Flick sideways to the next one,
 * flick up to put it in the queue, tap to keep listening.
 */
@Composable
fun DigScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val tracks by Crate.tracks.collectAsState()
    val maps by Sonic.maps.collectAsState()
    val bin = remember { tracks.shuffled() }
    var i by remember { mutableIntStateOf(0) }
    val dx = remember { Animatable(0f) }
    val dy = remember { Animatable(0f) }
    // records flicked up wait behind whatever's playing; every preview keeps them queued
    val picked = remember { androidx.compose.runtime.mutableStateListOf<Track>() }

    // stop on a record for a moment and it starts playing from its best part
    LaunchedEffect(i) {
        val t = bin.getOrNull(i) ?: return@LaunchedEffect
        delay(350)
        Hub.play(ctx, listOf(t) + picked.filter { it.uri != t.uri }, 0, maps[t.uri]?.hookMs ?: 30_000L)
    }

    Box(
        Modifier.fillMaxSize().background(Color(0xFF15110E)).clickable(remember { MutableInteractionSource() }, null) { }
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(18.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    BasicText("DIG", style = display(52.sp, Ox.Bone, w = 900))
                    BasicText("flip the bin. each record plays its best part. ← → next, ↑ queue it, tap to keep it on.", style = mono(9.sp, Ox.Dim))
                }
                BasicText("✕", style = display(26.sp, Ox.Bone), modifier = Modifier.clickable { vm.digOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(14.dp))
            if (bin.isEmpty()) {
                BasicText("the bin is empty. grab some songs first.", style = serif(26.sp, Ox.Bone))
                return@Column
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                // the records behind, leaning back
                for (back in 3 downTo 1) {
                    val t = bin.getOrNull(i + back) ?: continue
                    Record(t, Modifier.fillMaxWidth(0.82f).graphicsLayer {
                        translationY = -back * 22f
                        scaleX = 1f - back * 0.05f; scaleY = scaleX
                        rotationX = 14f + back * 4f
                        alpha = 1f - back * 0.22f
                    })
                }
                val t = bin[i]
                Record(t, Modifier.fillMaxWidth(0.88f)
                    .graphicsLayer {
                        translationX = dx.value; translationY = dy.value
                        rotationZ = dx.value / 30f
                        rotationY = (dx.value / 25f).coerceIn(-30f, 30f)
                        cameraDistance = 12f * density
                    }
                    .pointerInput(i) {
                        detectDragGestures(
                            onDrag = { ch, d -> ch.consume(); scope.launch { dx.snapTo(dx.value + d.x); dy.snapTo((dy.value + d.y).coerceAtMost(40f)) } },
                            onDragEnd = {
                                scope.launch {
                                    when {
                                        dy.value < -size.height * 0.25f -> {
                                            if (t !in picked) picked.add(t); vm.say("in the queue: ${Track.split(t.title, t.artist).first}")
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress); Sfx.play("done")
                                            dy.animateTo(-size.height * 2f); if (i < bin.size - 1) i++; dx.snapTo(0f); dy.snapTo(0f)
                                        }
                                        abs(dx.value) > size.width * 0.22f -> {
                                            val dir = if (dx.value < 0) -1 else 1
                                            dx.animateTo(dir * size.width * 1.6f)
                                            if (dir < 0) { if (i < bin.size - 1) i++ } else { if (i > 0) i-- }
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            dx.snapTo(-dir * size.width * 0.4f); dy.snapTo(0f)
                                            dx.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 380f))
                                        }
                                        else -> { launch { dx.animateTo(0f, spring(dampingRatio = 0.5f)) }; dy.animateTo(0f, spring(dampingRatio = 0.5f)) }
                                    }
                                }
                            },
                        )
                    }
                    .clickable { vm.digOpen = false; Sfx.play("drop", 0.6f) })
            }
            Spacer(Modifier.height(10.dp))
            BasicText("${i + 1} / ${bin.size}   ·   ${picked.size} picked", style = mono(10.sp, Ox.Dim, w = 800))
        }
    }
}


@Composable
private fun Record(t: Track, modifier: Modifier) {
    val (title, artist) = Track.split(t.title, t.artist)
    Box(modifier.aspectRatio(1f).clipToBounds().background(Color(t.pal[1])).border(2.dp, Color.Black)) {
        val cover = t.cover?.let { File(it) }?.takeIf { it.exists() }
        if (cover != null) AsyncImage(model = cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(t.pal[1]), Color(t.pal[0])))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))).padding(14.dp)) {
            FitText(title.uppercase(), display(30.sp, Color.White, w = 900), fill = 0.95f, maxSp = 34f)
            BasicText(artist.ifBlank { "unknown" }, style = serif(20.sp, Color.White.copy(alpha = 0.8f)), maxLines = 1)
        }
        // the shop's price sticker, in the song's colour
        BasicText(
            "${(t.durationMs / 60000)}:%02d".format((t.durationMs / 1000) % 60),
            style = mono(11.sp, Color.Black, w = 800),
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).graphicsLayer { rotationZ = 8f }.background(Color(t.pal[0])).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
