package com.oxzn.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.oxzn.app.Sfx
import com.oxzn.app.fx.Fx
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Lyrics
import com.oxzn.app.play.Pulse
import com.oxzn.app.play.Stats
import com.oxzn.app.play.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** A UI-side listener on the music, redrawn every frame. Read [tick] only in draw code or graphicsLayer, never in composition. */
class LivePulse {
    val f = Pulse.Frame()
    var tick by mutableIntStateOf(0)
    internal var lastFrame = 0L
}

/**
 * One listener for the whole screen: every part of the UI that follows the music shares it, so the
 * spectrum is analysed once per frame on the main thread instead of once per widget.
 */
private val sharedLive = LivePulse()

@Composable
fun rememberLivePulse(active: Boolean = true): LivePulse {
    val lp = sharedLive
    LaunchedEffect(active) {
        while (active) {
            withFrameNanos { t ->
                if (t != lp.lastFrame) {
                    lp.lastFrame = t
                    Pulse.analyze(lp.f, Hub.playing.value, false)
                    lp.tick++
                }
            }
        }
    }
    return lp
}

private val BAND_NAMES = listOf("SUB", "BASS", "LOW", "MID", "HIGH", "AIR")
private val BAND_HZ = listOf("40", "125", "360", "1K", "3.4K", "10K")

// ---------------------------------------------------------------- DESK

@Composable
fun DeskScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val lp = rememberLivePulse()
    var rev by remember { mutableIntStateOf(0) }
    fun changed() { rev++; Fx.save(ctx) }
    val speed by Fx.speed.collectAsState()
    val pitch by Fx.pitch.collectAsState()
    val la by Fx.loopA.collectAsState()
    val lb by Fx.loopB.collectAsState()
    val sleepAt by Fx.sleepAt.collectAsState()
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { nowMs = System.currentTimeMillis(); delay(500) } }

    Box(
        Modifier.fillMaxSize().background(Ox.Ink)
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitText("THE DESK", display(80.sp, Ox.Acid), Modifier.weight(1f), fill = 1f)
                BasicText("×", style = display(40.sp, Ox.Bone), modifier = Modifier.clickable { vm.deskOpen = false; Sfx.play("whoosh", 0.5f) }.padding(8.dp))
            }
            BasicText("everything here bends the sound live, on the phone, no internet.", style = serif(18.sp, Ox.Dim))
            Spacer(Modifier.height(14.dp))

            // tempo + hit lamps: everything that moves with the music is read while drawing, so the desk itself
            // only rebuilds when you touch something
            val f = lp.f
            val bpmNow by remember { androidx.compose.runtime.derivedStateOf { lp.tick; f.bpm.toInt() } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).drawBehind {
                    lp.tick
                    val k = f.kick
                    drawCircle(Ox.Flare.copy(alpha = 0.25f + k * 0.75f), size.minDimension / 2 * (0.55f + k * 0.45f))
                    drawArc(Ox.Bone, -90f, f.phase * 360f, false, style = Stroke(4f))
                })
                Spacer(Modifier.width(12.dp))
                Column {
                    BasicText(if (bpmNow > 0) "$bpmNow" else "—", style = display(46.sp, Ox.Bone))
                    BasicText("BPM · HEARD LIVE", style = mono(9.sp, Ox.Dim, w = 700))
                }
                Spacer(Modifier.weight(1f))
                Lamp("KICK", lp, { f.kick }, Ox.Flare); Lamp("SNARE", lp, { f.snare }, Ox.Ice); Lamp("HAT", lp, { f.hat }, Ox.Acid)
            }
            Spacer(Modifier.height(18.dp))

            // EQ
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText("SIX BANDS", style = display(22.sp, Ox.Bone), modifier = Modifier.weight(1f))
                Chip(if (Fx.eqOn) "EQ ON" else "EQ OFF", if (Fx.eqOn) Ox.Acid else Ox.Dim, filled = Fx.eqOn) { Fx.eqOn = !Fx.eqOn; Fx.eqVersion++; changed() }
            }
            BasicText("the same six bands the visuals listen to. drag up and down. double-tap resets.", style = mono(9.sp, Ox.Dim))
            Spacer(Modifier.height(8.dp))
            rev
            Row(Modifier.fillMaxWidth().height(230.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in 0 until 6) {
                    Fader(i, Fx.eq[i], lp, { f.six[i] }, Modifier.weight(1f).fillMaxSize()) { db -> Fx.setBand(i, db); changed() }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Fx.presets.forEach { (n, g) ->
                    val on = (0 until 6).all { Fx.eq[it] == g[it] }
                    Chip(n, if (on) Ox.Acid else Ox.Bone, filled = on) { Fx.setAll(g); changed(); Sfx.play("chip") }
                    Spacer(Modifier.width(6.dp))
                }
            }

            Spacer(Modifier.height(20.dp))
            BasicText("SPACE & DAMAGE", style = display(22.sp, Ox.Bone))
            Bar("WIDE", Fx.wide, 0f, 1f, { "${(it * 100).toInt()}%" }) { Fx.wide = it; changed() }
            Bar("8D ORBIT", Fx.orbit, 0f, 1f, { "${(it * 100).toInt()}%" }) { Fx.orbit = it; changed() }
            Bar("ROOM", Fx.space, 0f, 1f, { "${(it * 100).toInt()}%" }) { Fx.space = it; changed() }
            Bar("CRUSH", Fx.crush, 0f, 1f, { "${(it * 100).toInt()}%" }) { Fx.crush = it; changed() }

            Spacer(Modifier.height(20.dp))
            BasicText("TIME", style = display(22.sp, Ox.Bone))
            Bar("SPEED", speed, 0.5f, 2f, { "%.2fx".format(it) }) { Fx.speed.value = it; changed() }
            Bar("PITCH", pitch, 0.5f, 2f, { "%.2fx".format(it) }) { Fx.pitch.value = it; changed() }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Chip("NIGHTCORE", Ox.Flare) { Fx.speed.value = 1.25f; Fx.pitch.value = 1.25f; changed() }
                Spacer(Modifier.width(6.dp))
                Chip("SLOWED + REVERB", Ox.Ice) { Fx.speed.value = 0.82f; Fx.pitch.value = 0.82f; Fx.space = 0.55f; changed() }
                Spacer(Modifier.width(6.dp))
                Chip("DAYCORE", Ox.Bone) { Fx.speed.value = 0.88f; Fx.pitch.value = 0.88f; changed() }
                Spacer(Modifier.width(6.dp))
                Chip("CHIPMUNK", Ox.Acid) { Fx.speed.value = 1f; Fx.pitch.value = 1.7f; changed() }
                Spacer(Modifier.width(6.dp))
                Chip("RESET ALL", Ox.Dim) { Fx.reset(); changed() }
            }
            Spacer(Modifier.height(10.dp))
            // tape stop
            BasicText(
                "PULL THE PLUG",
                style = display(28.sp, Color.Black),
                modifier = Modifier.fillMaxWidth().background(Ox.Flare).clickable { Fx.brake.value++; Sfx.play("cancel") }.padding(14.dp),
            )
            BasicText("winds the song down like a turntable losing power, then pauses.", style = mono(9.sp, Ox.Dim))

            Spacer(Modifier.height(20.dp))
            BasicText("HOW HARD THE VISUALS HIT", style = display(22.sp, Ox.Bone))
            BasicText("how much the wall moves with the kick, the bass and the hats.", style = mono(9.sp, Ox.Dim))
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                com.oxzn.app.viz.React.names.forEachIndexed { i, n ->
                    Chip(n, Ox.Acid, filled = vm.react == i) { vm.useReact(i); Sfx.play("chip") }
                    Spacer(Modifier.width(6.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Chip(if (vm.vizPerSong) "NEW VISUAL EACH SONG ■" else "NEW VISUAL EACH SONG □", Ox.Ice, filled = vm.vizPerSong) { vm.useVizPerSong(!vm.vizPerSong); Sfx.play(if (vm.vizPerSong) "on" else "off") }
            Spacer(Modifier.height(6.dp))
            Chip(if (vm.matchMusic) "MATCH THE MUSIC ■" else "MATCH THE MUSIC □", Ox.Acid, filled = vm.matchMusic) { vm.useMatchMusic(!vm.matchMusic); Sfx.play(if (vm.matchMusic) "on" else "off") }
            BasicText("match the music: calm songs and quiet parts get calm visuals, loud and fast ones get intense ones. a pinned visual always wins, and one you pick by hand stays for the rest of the song.", style = mono(9.sp, Ox.Dim))

            Spacer(Modifier.height(20.dp))
            BasicText("FEEL IT", style = display(22.sp, Ox.Bone))
            BasicText("these follow the kick drum, even with the screen off.", style = mono(9.sp, Ox.Dim))
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Chip(if (Fx.feel) "BUZZ ON KICKS ■" else "BUZZ ON KICKS □", Ox.Acid, filled = Fx.feel) { Fx.feel = !Fx.feel; changed(); Sfx.play(if (Fx.feel) "on" else "off") }
                Spacer(Modifier.width(6.dp))
                Chip(if (Fx.torch) "PARTY TORCH ■" else "PARTY TORCH □", Ox.Flare, filled = Fx.torch) {
                    if (vm.calm) { vm.say("party torch is off while REDUCE FLASHING is on"); Sfx.play("nope") }
                    else { Fx.torch = !Fx.torch; changed(); Sfx.play(if (Fx.torch) "on" else "off") }
                }
            }
            BasicText("party torch flashes your camera light on every kick. it stays off while REDUCE FLASHING is on.", style = mono(9.sp, Ox.Dim))
            if (com.oxzn.app.play.Glyphs.isNothing()) {
                val gs by com.oxzn.app.play.Glyphs.state.collectAsState()
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Chip(if (vm.glyph) "GLYPH SYNC ■" else "GLYPH SYNC □", Ox.Acid, filled = vm.glyph) { vm.useGlyph(!vm.glyph); Sfx.play(if (vm.glyph) "on" else "off") }
                    Spacer(Modifier.width(8.dp))
                    BasicText(if (vm.glyph) gs.uppercase() else "OFF", style = mono(9.sp, if (gs == "on") Ox.Acid else Ox.Dim, w = 800))
                }
                if (com.oxzn.app.play.Glyphs.matrixPhone()) {
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        com.oxzn.app.play.Glyphs.lookNames.forEachIndexed { i, n ->
                            Chip(n, Ox.Ice, filled = com.oxzn.app.play.Glyphs.look == i) { com.oxzn.app.play.Glyphs.look = i; changed(); Sfx.play("chip") }
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                }
                BasicText(
                    (if (com.oxzn.app.play.Glyphs.matrixPhone())
                        "the Glyph Matrix on the back becomes a tiny visualiser: bars, ripples on every kick, an orbit on the beat, or the waveform. a new look each song, and it keeps going with oxzn in the background. oxzn is also a Glyph Toy: pick it in Settings > Glyph Interface (Always-on Glyph Toy) to see the song's shape on the back with the screen off."
                    else "the lights on the back of your Nothing phone: kick, snare and hats each light their own zone, the strip shows how loud it is. works while oxzn is open.") +
                        if (gs.startsWith("Nothing blocked")) " your phone wants a key from Nothing: on Nothing OS 4 (Android 16) none is needed, so update the phone, or turn on Glyph debug mode from a computer (lasts 48 hours)." else "",
                    style = mono(9.sp, Ox.Dim),
                )
            }
            Spacer(Modifier.height(14.dp))
            BasicText("FADE BETWEEN SONGS", style = mono(10.sp, Ox.Bone, w = 800))
            Spacer(Modifier.height(4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(0, 3, 6, 10).forEach { sec ->
                    Chip(if (sec == 0) "OFF" else "${sec}s", Ox.Ice, filled = Fx.fade == sec) { Fx.fade = sec; changed(); Sfx.play("chip") }
                    Spacer(Modifier.width(6.dp))
                }
            }

            Spacer(Modifier.height(20.dp))
            BasicText("LOOP A → B", style = display(22.sp, Ox.Bone))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(if (la >= 0) "A ${fmtDur(la / 1000)}" else "SET A", Ox.Acid, filled = la >= 0) { Fx.loopA.value = Hub.position(); if (lb in 0..Fx.loopA.value) Fx.loopB.value = -1; Sfx.play("on") }
                Spacer(Modifier.width(6.dp))
                Chip(if (lb >= 0) "B ${fmtDur(lb / 1000)}" else "SET B", Ox.Acid, filled = lb >= 0) {
                    val p = Hub.position(); if (p > Fx.loopA.value && Fx.loopA.value >= 0) { Fx.loopB.value = p; Sfx.play("on") } else Sfx.play("nope")
                }
                Spacer(Modifier.width(6.dp))
                Chip("CLEAR", Ox.Dim) { Fx.loopA.value = -1; Fx.loopB.value = -1; Sfx.play("off") }
            }

            Spacer(Modifier.height(20.dp))
            BasicText("SLEEP", style = display(22.sp, Ox.Bone))
            BasicText(
                if (sleepAt > 0) "fading out in ${fmtDur(((sleepAt - nowMs) / 1000).coerceAtLeast(0))}. the visuals go dark with it." else "the music fades over the last 30 seconds, then stops.",
                style = mono(9.sp, Ox.Dim),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(10, 20, 30, 45, 60, 90).forEach { m ->
                    Chip("$m MIN", Ox.Ice) { Fx.sleepTotal.value = m * 60_000L; Fx.sleepAt.value = System.currentTimeMillis() + m * 60_000L; Sfx.play("on") }
                    Spacer(Modifier.width(6.dp))
                }
                Chip("OFF", Ox.Dim) { Fx.sleepAt.value = 0; Fx.sleepTotal.value = 0; Fx.master = 1f; Sfx.play("off") }
            }
            Spacer(Modifier.height(60.dp))
        }
    }
}

@Composable
private fun Lamp(name: String, lp: LivePulse, v: () -> Float, c: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(start = 8.dp)) {
        Box(Modifier.size(22.dp).drawBehind { lp.tick; drawRect(c.copy(alpha = 0.15f + v().coerceIn(0f, 1f) * 0.85f)) }.border(1.dp, c))
        BasicText(name, style = mono(7.sp, Ox.Dim, w = 800))
    }
}

@Composable
private fun Fader(i: Int, db: Float, lp: LivePulse, live: () -> Float, modifier: Modifier, onChange: (Float) -> Unit) {
    var h by remember { mutableStateOf(1f) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText((if (db > 0) "+" else "") + "%.0f".format(db), style = mono(9.sp, if (db != 0f) Ox.Acid else Ox.Dim, w = 800))
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(i) {
                    detectTapGestures(onDoubleTap = { onChange(0f); Sfx.play("off") })
                }
                .pointerInput(i) {
                    detectDragGestures { ch, _ ->
                        h = size.height.toFloat()
                        val y = ch.position.y.coerceIn(0f, h)
                        onChange((1f - y / h) * 24f - 12f)
                        ch.consume()
                    }
                }
                .drawBehind {
                    val w = size.width; val hh = size.height
                    drawRect(Ox.Ink2)
                    // the band's live level glows behind the fader
                    lp.tick
                    val lv = live().coerceIn(0f, 1f)
                    drawRect(Brush.verticalGradient(listOf(Ox.Flare.copy(alpha = 0.0f), Ox.Flare.copy(alpha = 0.75f))), Offset(0f, hh * (1 - lv)), Size(w, hh * lv))
                    // zero line and ticks
                    for (k in 0..8) drawLine(Ox.Faint, Offset(w * 0.2f, hh * k / 8f), Offset(w * 0.8f, hh * k / 8f), 1f)
                    drawLine(Ox.Dim, Offset(0f, hh / 2), Offset(w, hh / 2), 2f)
                    val y = hh * (1f - (db + 12f) / 24f)
                    drawLine(Ox.Acid, Offset(w / 2, hh / 2), Offset(w / 2, y), 6f)
                    drawRect(Ox.Acid, Offset(0f, y - 10f), Size(w, 20f))
                    drawRect(Color.Black, Offset(w * 0.15f, y - 2f), Size(w * 0.7f, 4f))
                }
        )
        BasicText(BAND_NAMES[i], style = mono(8.sp, Ox.Bone, w = 800))
        BasicText(BAND_HZ[i], style = mono(7.sp, Ox.Dim))
    }
}

@Composable
private fun Bar(label: String, v: Float, lo: Float, hi: Float, fmt: (Float) -> String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row {
            BasicText(label, style = mono(10.sp, Ox.Bone, w = 800), modifier = Modifier.weight(1f))
            BasicText(fmt(v), style = mono(10.sp, Ox.Acid, w = 800))
        }
        Box(
            Modifier.fillMaxWidth().height(30.dp)
                .pointerInput(label) {
                    detectTapGestures(
                        onDoubleTap = { onChange(if (lo < 1f && hi > 1f) 1f else lo) },
                        onTap = { o -> onChange(lo + (o.x / size.width).coerceIn(0f, 1f) * (hi - lo)) },
                    )
                }
                .pointerInput(label) {
                    detectDragGestures { ch, _ ->
                        onChange(lo + (ch.position.x / size.width).coerceIn(0f, 1f) * (hi - lo)); ch.consume()
                    }
                }
                .drawBehind {
                    val k = ((v - lo) / (hi - lo)).coerceIn(0f, 1f)
                    drawRect(Ox.Ink2)
                    // hatched fill
                    val x = size.width * k
                    var s = -size.height
                    while (s < x) { drawLine(Ox.Acid, Offset(s.coerceAtLeast(0f), size.height), Offset((s + size.height).coerceAtMost(x), 0f), 3f); s += 9f }
                    drawRect(Ox.Bone, Offset(x - 3f, 0f), Size(6f, size.height))
                }
        )
    }
}

// ---------------------------------------------------------------- LYRICS

@Composable
fun LyricLayer(track: Track?, pos: () -> Long, online: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var lines by remember(track?.uri) { mutableStateOf<List<Lyrics.Line>?>(null) }
    var state by remember(track?.uri) { mutableStateOf("") }
    LaunchedEffect(track?.uri, online) {
        if (track == null) return@LaunchedEffect
        lines = Lyrics.local(ctx, track)
        if (lines == null && online) {
            state = "LOOKING FOR LYRICS…"
            lines = runCatching { Lyrics.fetch(ctx, track) }.getOrNull()
            state = if (lines == null) "NO SYNCED LYRICS FOUND" else ""
            if (lines == null) { delay(2500); state = "" }
        }
    }
    val ls = lines
    Box(modifier) {
        if (ls == null) {
            if (state.isNotEmpty()) BasicText(state, style = mono(9.sp, Color.White, w = 800), modifier = Modifier.background(Color.Black.copy(alpha = 0.6f)).padding(6.dp))
            return@Box
        }
        // only the line number is followed, so the lyrics rebuild when the line changes, not on every clock tick
        val i by remember(ls) { androidx.compose.runtime.derivedStateOf { val p = pos(); ls.indexOfLast { it.ms <= p + 150 } } }
        val cur = ls.getOrNull(i)?.text.orEmpty()
        val next = ls.getOrNull(i + 1)?.text.orEmpty()
        Column {
            AnimatedContent(
                targetState = i,
                transitionSpec = {
                    (slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(200)) + scaleIn(tween(260), initialScale = 1.4f)) togetherWith
                        (slideOutVertically(tween(220)) { -it } + fadeOut(tween(180)) + scaleOut(tween(220), targetScale = 0.7f))
                },
                label = "lyric",
            ) { idx ->
                val text = ls.getOrNull(idx)?.text.orEmpty().ifBlank { "♪" }
                BasicText(
                    text.uppercase(),
                    style = display(if (text.length < 18) 34.sp else 24.sp, Color.White, w = 900, track = (-0.03).em),
                    modifier = Modifier
                        .graphicsLayer { rotationZ = if (idx % 2 == 0) -2.5f else 2f }
                        .background(Color.Black)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (next.isNotBlank() && cur != next) {
                BasicText(next, style = serif(18.sp, Color.White.copy(alpha = 0.7f)), modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- STATS

@Composable
fun StatsScreen(vm: OxVm) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Stats.load(ctx) } }
    val songs by Stats.songs.collectAsState()
    val hours by Stats.hours.collectAsState()
    val days by Stats.days.collectAsState()
    val lp = rememberLivePulse()
    val top = songs.values.sortedByDescending { it.ms }.take(24)
    val totalMs = songs.values.sumOf { it.ms }
    val measurer = rememberTextMeasurer()

    Box(Modifier.fillMaxSize().background(Ox.Ink).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitText("YOUR NOISE", display(80.sp, Ox.Flare), Modifier.weight(1f))
                BasicText("×", style = display(40.sp, Ox.Bone), modifier = Modifier.clickable { vm.statsOpen = false; Sfx.play("whoosh", 0.5f) }.padding(8.dp))
            }
            BasicText("drawn from what you actually played. it never leaves this phone.", style = serif(18.sp, Ox.Dim))
            Spacer(Modifier.height(10.dp))

            NoiseRing()
            Row(Modifier.fillMaxWidth()) {
                Big("%.1f".format(totalMs / 3_600_000f), "HOURS", Modifier.weight(1f))
                Big("${songs.size}", "SONGS", Modifier.weight(1f))
                Big("${days.count { it.value > 30_000 }}", "DAYS", Modifier.weight(1f))
                val peak = hours.indices.maxByOrNull { hours[it] } ?: 0
                Big(if (totalMs > 0) "%02d".format(peak) else "—", "PEAK HOUR", Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
            BasicText("MOST PLAYED", style = display(22.sp, Ox.Bone))
            Spacer(Modifier.height(6.dp))
            top.take(10).forEachIndexed { i, s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText("%02d".format(i + 1), style = display(20.sp, if (i == 0) Ox.Acid else Ox.Dim), modifier = Modifier.width(40.dp))
                    Column(Modifier.weight(1f)) {
                        BasicText(s.title, style = mono(11.sp, Ox.Bone, w = 800), maxLines = 1)
                        Box(Modifier.fillMaxWidth((s.ms / max(1f, (top.firstOrNull()?.ms ?: 1L).toFloat())).coerceIn(0.03f, 1f)).height(6.dp).background(Color(s.pal.getOrElse(0) { 0 })))
                    }
                    BasicText("${s.plays}×", style = mono(10.sp, Ox.Dim, w = 800), modifier = Modifier.padding(start = 8.dp))
                }
            }
            Spacer(Modifier.height(60.dp))
        }
    }
}


/** the fingerprint: hours of the day as a ring, songs as petals, all breathing with the music */
@Composable
fun NoiseRing() {
    val songs by Stats.songs.collectAsState()
    val hours by Stats.hours.collectAsState()
    val lp = rememberLivePulse()
    val top = songs.values.sortedByDescending { it.ms }.take(24)
    val measurer = rememberTextMeasurer()
    // the fingerprint: hours of the day as a ring, songs as petals, all breathing with the music
            Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                lp.tick
                val c = Offset(size.width / 2, size.height / 2)
                val R = size.minDimension / 2
                val breathe = 1f + lp.f.kick * 0.05f
                val t = System.nanoTime() / 1e9f
                val hMax = max(1L, hours.maxOrNull() ?: 1L).toFloat()
                for (h in 0 until 24) {
                    val a = h / 24f * 2 * PI.toFloat() - PI.toFloat() / 2
                    val l = hours[h] / hMax
                    val r0 = R * 0.78f; val r1 = r0 + R * 0.2f * l
                    drawLine(if (l > 0.66f) Ox.Acid else Ox.Bone.copy(alpha = 0.25f + l * 0.6f), Offset(c.x + cos(a) * r0, c.y + sin(a) * r0), Offset(c.x + cos(a) * r1, c.y + sin(a) * r1), 10f, cap = StrokeCap.Butt)
                }
                val mx = (top.maxOfOrNull { it.ms } ?: 1L).coerceAtLeast(1L).toFloat()
                top.forEachIndexed { i, s ->
                    val a0 = i / max(1, top.size).toFloat() * 2 * PI.toFloat() + t * 0.05f
                    val len = R * (0.2f + 0.52f * (s.ms / mx)) * breathe
                    val wdt = PI.toFloat() / max(3, top.size) * 0.9f
                    val p = Path()
                    p.moveTo(c.x, c.y)
                    p.quadraticBezierTo(c.x + cos(a0 - wdt) * len * 0.9f, c.y + sin(a0 - wdt) * len * 0.9f, c.x + cos(a0) * len, c.y + sin(a0) * len)
                    p.quadraticBezierTo(c.x + cos(a0 + wdt) * len * 0.9f, c.y + sin(a0 + wdt) * len * 0.9f, c.x, c.y)
                    val col = Color(s.pal.getOrElse(0) { 0xFFCCFF00.toInt() })
                    drawPath(p, col.copy(alpha = 0.75f))
                    drawPath(p, Color.Black, style = Stroke(2f))
                }
                drawCircle(Ox.Ink, R * 0.16f, c)
                val st = measurer.measure("${Stats.streak()}", display(34.sp, Ox.Bone))
                drawText(st, topLeft = c - Offset(st.size.width / 2f, st.size.height / 2f + 8f))
                val sl = measurer.measure("DAY STREAK", mono(7.sp, Ox.Dim, w = 800))
                drawText(sl, topLeft = c + Offset(-sl.size.width / 2f, st.size.height / 2f - 10f))
                if (top.isEmpty()) {
                    val e = measurer.measure("PLAY SOMETHING", display(22.sp, Ox.Dim))
                    drawText(e, topLeft = c + Offset(-e.size.width / 2f, R * 0.3f))
                }
            }
}

@Composable
private fun Big(v: String, l: String, m: Modifier) {
    Column(m) {
        BasicText(v, style = display(30.sp, Ox.Bone))
        BasicText(l, style = mono(8.sp, Ox.Dim, w = 800))
    }
}

// ---------------------------------------------------------------- POSTER

/** Renders the now-playing poster at full size and opens the share sheet. */
suspend fun sharePoster(ctx: Context, track: Track) {
    val file = withContext(Dispatchers.Default) {
        val f = Pulse.Frame()
        Pulse.analyze(f, true, false)
        val bmp = com.oxzn.app.play.Art.poster(track, f, (System.nanoTime() % 10000).toInt())
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = File(dir, "oxzn-poster.png")
        out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        out
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "share the poster").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
