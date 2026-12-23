package com.oxzn.app.ui

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.horizontalScroll
import com.oxzn.app.Sfx
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.oxzn.app.Kind
import com.oxzn.app.Saved
import com.oxzn.app.Saver
import com.oxzn.app.Store

/* ------------------------------------------------------------------ ARCHIVE */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(vm: OxVm, items: List<Saved>) {
    val ctx = LocalContext.current
    var open by remember { mutableLongStateOf(-1L) }

    fun view(s: Saved) {
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(s.uri), s.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { vm.say("no app can open that") }
    }

    fun share(s: Saved) {
        runCatching {
            val i = Intent(Intent.ACTION_SEND).setType(s.mime)
                .putExtra(Intent.EXTRA_STREAM, Uri.parse(s.uri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, s.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ox.Bone)
            .clickable(remember { MutableInteractionSource() }, null) { }
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText("ARCHIVE", display(46.sp, Ox.Ink, w = 900, track = (-0.05).em), fill = 0.98f, maxSp = 64f)
                    BasicText(
                        "${items.size} THINGS · SAVED TO ${Saver.folderLabel(ctx, vm.folder).uppercase()}",
                        style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)),
                    )
                }
                BasicText(
                    "✕",
                    style = display(26.sp, Ox.Ink),
                    modifier = Modifier.clickable { vm.archiveOpen = false }.padding(6.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).background(Ox.Ink))
            if (items.isEmpty()) {
                Column(Modifier.padding(18.dp)) {
                    Spacer(Modifier.height(40.dp))
                    BasicText("nothing here yet.", style = serif(44.sp, Ox.Ink))
                    BasicText("everything you pull shows up here, newest on top.", style = mono(10.sp, Ox.Ink.copy(alpha = 0.6f)))
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 120.dp)) {
                    itemsIndexed(items, key = { _, s -> s.id }) { i, s ->
                        Column(Modifier.animateItem()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { if (open == s.id) open = -1 else view(s) },
                                        onLongClick = { open = if (open == s.id) -1 else s.id },
                                    )
                                    .drawBehind {
                                        drawRect(if (s.kind == Kind.AUDIO) Ox.Acid else Ox.Flare, size = size.copy(width = 6.dp.toPx()))
                                        drawLine(Ox.Ink.copy(alpha = 0.15f), Offset(0f, size.height), Offset(size.width, size.height), 1f)
                                    }
                                    .padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicText(
                                    "%02d".format(items.size - i),
                                    style = display(30.sp, Ox.Ink, w = 900).copy(drawStyle = Stroke(width = 2.5f)),
                                    modifier = Modifier.width(64.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    BasicText(s.title, style = mono(12.sp, Ox.Ink, w = 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(3.dp))
                                    BasicText(
                                        "${s.label} · ${fmtSize(s.size)} · ${ago(s.at)}",
                                        style = mono(9.sp, Ox.Ink.copy(alpha = 0.55f)),
                                    )
                                }
                                if (s.thumb != null) {
                                    Spacer(Modifier.width(8.dp))
                                    AsyncImage(
                                        model = s.thumb, contentDescription = null, contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(44.dp).clipToBounds(),
                                    )
                                }
                            }
                            AnimatedVisibility(open == s.id, enter = expandVertically(), exit = shrinkVertically()) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(Ox.Ink)
                                        .padding(10.dp)
                                ) {
                                    Chip("▶ OPEN", Ox.Bone) { view(s) }
                                    Spacer(Modifier.width(6.dp))
                                    Chip("↗ SHARE", Ox.Bone) { share(s) }
                                    Spacer(Modifier.width(6.dp))
                                    Chip("↻ AGAIN", Ox.Ice) { vm.archiveOpen = false; vm.take(s.url) }
                                    Spacer(Modifier.width(6.dp))
                                    Chip("DELETE FILE", Ox.Flare) {
                                        Saver.delete(ctx, s.uri)
                                        Store.forget(s.id)
                                        vm.say("deleted")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        BasicText(
            "TAP = PLAY  ·  HOLD = MORE",
            style = mono(9.sp, Ox.Bone, w = 700),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
                .background(Ox.Ink)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun ago(t: Long): String {
    val s = (System.currentTimeMillis() - t) / 1000
    return when {
        s < 60 -> "JUST NOW"
        s < 3600 -> "${s / 60}M AGO"
        s < 86400 -> "${s / 3600}H AGO"
        else -> "${s / 86400}D AGO"
    }
}

/* ------------------------------------------------------------------ SETTINGS */

@Composable
fun SettingsScreen(vm: OxVm, onPickFolder: () -> Unit) {
    val ctx = LocalContext.current
    val version by Store.engineVersion.collectAsState()
    val updating by Store.updating.collectAsState()
    val prefs = vm.prefs
    // local mirrors so toggles redraw instantly
    var embed by remember { mutableStateOf(prefs.embedArt) }
    var square by remember { mutableStateOf(prefs.squareArt) }
    var sponsor by remember { mutableStateOf(prefs.sponsorDefault) }
    var turbo by remember { mutableStateOf(prefs.turbo) }
    var instant by remember { mutableStateOf(prefs.instantShare) }
    var nightly by remember { mutableStateOf(prefs.nightly) }
    var auto by remember { mutableStateOf(prefs.autoUpdate) }
    var sound by remember { mutableStateOf(prefs.sound) }
    var strip by remember { mutableStateOf(prefs.liveStrip) }
    var liveArt by remember { mutableStateOf(prefs.liveArt) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ox.Acid)
            .clickable(remember { MutableInteractionSource() }, null) { }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 120.dp)
        ) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText("KNOBS", display(46.sp, Ox.Ink, w = 900, track = (-0.05).em), fill = 0.75f, maxSp = 64f)
                    BasicText("everything here sticks.", style = serif(22.sp, Ox.Ink))
                }
                BasicText("✕", style = display(26.sp, Ox.Ink), modifier = Modifier.clickable { vm.settingsOpen = false }.padding(6.dp))
            }
            Spacer(Modifier.height(12.dp))

            Toggle("MINIMAL", "a quiet player: the cover, the title, three controls. no live visuals, a plain notification, no glyph lights. easy on the battery", vm.minimal) { vm.useMinimal(it) }
            Toggle("SHARP VISUALS", "draw the visuals at the screen's full resolution. a little crisper, a lot more work for the phone", vm.sharp) { vm.useSharp(it) }
            Toggle("120 HZ", "let the screen run above 60 hz. smoother, but the phone works harder and gets warmer", vm.smooth) { vm.useSmooth(it) }

            Knob("SAVE TO + PLAY FROM", Saver.folderLabel(ctx, vm.folder).uppercase(), "tap to pick a folder (oxzn/ in main storage is the home)") { vm.askFolder = true }
            if (vm.folder != null) {
                Knob("", "RESET TO DOWNLOAD/OXZN", null) { prefs.folderUri = null; vm.folder = null }
            }
            Toggle("COVER ART + TAGS", "title, artist and thumbnail baked into the file", embed) { embed = it; prefs.embedArt = it }
            Toggle("SQUARE COVERS", "crops youtube thumbnails to square for mp3s", square) { square = it; prefs.squareArt = it }
            Toggle("SKIP SPONSORS", "cuts sponsor reads out of youtube videos (sponsorblock)", sponsor) { sponsor = it; prefs.sponsorDefault = it }
            Toggle("TURBO", "pulls 6 chunks at once", turbo) { turbo = it; prefs.turbo = it }
            UpdateRow()
            Spacer(Modifier.height(10.dp))
            BasicText("oxzn · made by theyeetguy", style = display(16.sp, Ox.Acid, w = 800, track = (-0.02).em))
            ThemeRack(vm)
            Toggle("INVERT", "flip the whole app light-for-dark. stacks with any theme", vm.invert) { vm.useInvert(it) }
            Toggle("SOUND", "synthesized clicks, thumps and chimes. quiet when your phone is on silent", sound) {
                sound = it; prefs.sound = it; com.oxzn.app.Sfx.enabled = it
            }
            Toggle("SHAKE = CHAOS", "shake the phone to jump to a random visual engine", vm.shake) { vm.useShake(it) }
            Toggle("REDUCE FLASHING", "softer beat hits, no strobing, slower visuals. on for photosensitive eyes", vm.calm) { vm.useCalm(it) }
            val notifOn = remember { androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
            if (!notifOn) {
                BasicText(
                    "NOTIFICATIONS ARE OFF FOR OXZN, SO THE LIVE STRIP CAN'T SHOW. TAP TO ALLOW THEM →",
                    style = mono(10.sp, Color.White, w = 800),
                    modifier = Modifier.fillMaxWidth().background(Ox.Flare).clickable {
                        runCatching {
                            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }.padding(14.dp),
                )
            }
            var cardText by remember { mutableStateOf(prefs.liveCardText) }
            Toggle("LIVE CARD TEXT", "the artist line on the phone's media card turns into a moving six-band meter", cardText) { cardText = it; prefs.liveCardText = it }
            Toggle("LIVE NOTIFICATION STRIP", "a moving visual strip with controls in your notification shade while music plays", strip) { strip = it; prefs.liveStrip = it }
            Toggle("FIND LYRICS ONLINE", "when a song has no .lrc file, ask LRCLIB once for synced lyrics and keep them for offline", vm.lyricsOnline) { vm.useLyricsOnline(it) }
            Row(
                Modifier.fillMaxWidth().clickable {
                    com.oxzn.app.Sfx.play("whoosh", 0.6f)
                    val i = android.content.Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                        .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, android.content.ComponentName(ctx, com.oxzn.app.viz.OxWall::class.java))
                    runCatching { ctx.startActivity(i) }.onFailure { runCatching { ctx.startActivity(android.content.Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) } }
                }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    BasicText("LIVE WALLPAPER", style = display(18.sp, Ox.Ink, w = 800, track = (-0.03).em))
                    BasicText("put the visuals behind your home screen. they follow your engine and dance to oxzn's music", style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)))
                }
                BasicText("SET ↗", style = display(16.sp, Ox.Acid, w = 900), modifier = Modifier.background(Ox.Ink).padding(horizontal = 8.dp, vertical = 5.dp))
            }
            BasicText("WIDGET: long-press your home screen → widgets → oxzn", style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            var deckOn by remember { mutableStateOf(prefs.deck) }
            Toggle("OXZN DECK", if (prefs.deckBroken) "this phone couldn't draw the deck once, so oxzn switched back to android's card. turn on to try again" else "oxzn's own now-playing notification, printed in a different design for each song. off = android's standard media card", deckOn && !prefs.deckBroken) { deckOn = it; prefs.deck = it; if (it) prefs.deckBroken = false }
            if (deckOn) {
                var ds by remember { mutableStateOf(prefs.deckStyle) }
                BasicText("DECK DESIGN · a new one for every song, or keep one", style = mono(9.sp, Ox.Dim, w = 800), modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                    (listOf(-1 to "SHUFFLE") + com.oxzn.app.play.DeckArt.editions.mapIndexed { i, e -> i to e.name } + listOf(com.oxzn.app.play.Deck.PLAIN to "PLAIN")).forEach { (v, n) ->
                        Chip(n, Ox.Acid, filled = ds == v) { ds = v; prefs.deckStyle = v; Sfx.play("chip") }
                        Spacer(Modifier.width(6.dp))
                    }
                }
            }
            var endless by remember { mutableStateOf(prefs.endless) }
            Toggle("KEEP IT GOING", "when the queue runs out, oxzn carries on with the songs in your crate that sound closest to the last one", endless) { endless = it; prefs.endless = it }
            Toggle("DESIGNED CARD ART", "android's media card shows an oxzn-made frame for each song instead of the plain cover", liveArt) { liveArt = it; prefs.liveArt = it }
            var frames by remember { mutableStateOf(prefs.liveFrames) }
            Toggle("CARD FRAMES", "redraw android's media card from the music about once a second. it can't go faster, so it looks like a slideshow", frames) { frames = it; prefs.liveFrames = it }
            Toggle("SHARE = INSTANT", "share a link to oxzn and it downloads with your last pick, no screens", instant) { instant = it; prefs.instantShare = it }

            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).background(Ox.Ink))
            Column(Modifier.padding(16.dp)) {
                BasicText("ENGINE", style = mono(10.sp, Ox.Ink, w = 800))
                FitText("yt-dlp ${version ?: "…"}", display(30.sp, Ox.Ink, w = 900), fill = 0.95f, maxSp = 40f)
                Spacer(Modifier.height(10.dp))
                Row {
                    Chip(if (updating) "UPDATING…" else "⇪ UPDATE NOW", Ox.Ink, filled = true) { if (!updating) vm.updateEngine() }
                    Spacer(Modifier.width(8.dp))
                    Chip(if (nightly) "■ NIGHTLY" else "□ NIGHTLY", Ox.Ink, filled = nightly) { nightly = !nightly; prefs.nightly = nightly }
                }
            }
            Toggle("AUTO-UPDATE", "refreshes yt-dlp every 3 days so youtube doesn't break it", auto) { auto = it; prefs.autoUpdate = it }
            Spacer(Modifier.height(24.dp))
            BasicText(
                "OXZN · BUILT ON YT-DLP + FFMPEG\nFOR STUFF YOU'RE ALLOWED TO KEEP.",
                style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun Knob(label: String, value: String, hint: String?, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .drawBehind { drawLine(Ox.Ink.copy(alpha = 0.25f), Offset(0f, size.height), Offset(size.width, size.height), 1f) }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (label.isNotEmpty()) BasicText(label, style = mono(10.sp, Ox.Ink, w = 800))
        BasicText(value, style = display(20.sp, Ox.Ink, w = 800, track = (-0.03).em))
        if (hint != null) BasicText(hint, style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)))
    }
}

@Composable
private fun Toggle(label: String, hint: String, on: Boolean, onFlip: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { com.oxzn.app.Sfx.play(if (on) "off" else "on"); onFlip(!on) }
            .drawBehind { drawLine(Ox.Ink.copy(alpha = 0.25f), Offset(0f, size.height), Offset(size.width, size.height), 1f) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(label, style = display(18.sp, Ox.Ink, w = 800, track = (-0.03).em))
            BasicText(hint, style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)))
        }
        Spacer(Modifier.width(10.dp))
        // A switch that is just a word in a box that flips colour.
        BasicText(
            if (on) " ON " else "OFF",
            style = display(16.sp, if (on) Ox.Acid else Ox.Ink, w = 900),
            modifier = Modifier
                .background(if (on) Ox.Ink else Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}


/** Theme swatches: each one is a little slab of that theme's colours. */
@Composable
private fun ThemeRack(vm: OxVm) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        BasicText("THEME", style = display(18.sp, Ox.Ink, w = 800, track = (-0.03).em), modifier = Modifier.padding(horizontal = 16.dp))
        BasicText("recolours every screen. COVER follows the art of whatever's playing", style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)), modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Themes.names.forEachIndexed { i, n ->
                val sk = if (n == "COVER") null else Themes.base(n)
                val picked = vm.theme == n
                Column(
                    Modifier
                        .padding(end = 10.dp)
                        .graphicsLayer { rotationZ = if (picked) (if (i % 2 == 0) -4f else 4f) else 0f; scaleX = if (picked) 1.08f else 1f; scaleY = scaleX }
                        .border(if (picked) 3.dp else 1.dp, Ox.Ink)
                        .clickable { com.oxzn.app.Sfx.play("chip"); vm.useTheme(n) }
                        .width(86.dp)
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(56.dp).drawBehind {
                            if (sk == null) {
                                // COVER: a rainbow smear standing in for "any cover"
                                drawRect(Brush.sweepGradient(listOf(Color(0xFFFF2E63), Color(0xFFFFB000), Color(0xFF05FFA1), Color(0xFF01CDFE), Color(0xFFB026FF), Color(0xFFFF2E63))))
                            } else {
                                drawRect(sk.ink)
                                drawRect(sk.acid, Offset(0f, size.height * 0.55f), Size(size.width * 0.6f, size.height * 0.2f))
                                drawRect(sk.flare, Offset(size.width * 0.35f, size.height * 0.78f), Size(size.width * 0.65f, size.height * 0.22f))
                                drawRect(sk.bone, Offset(size.width * 0.1f, size.height * 0.15f), Size(size.width * 0.3f, size.height * 0.12f))
                            }
                        }
                    )
                    BasicText(n, style = mono(9.sp, if (picked) Ox.Bone else Ox.Ink, w = 800), modifier = Modifier.fillMaxWidth().background(if (picked) Ox.Ink else Color.Transparent).padding(5.dp))
                }
            }
        }
    }
}


@Composable
private fun UpdateRow() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val up by com.oxzn.app.play.AppUpdate.state.collectAsState()
    val (line, btn) = when (val u = up) {
        is com.oxzn.app.play.AppUpdate.State.Checking -> "checking GitHub…" to ""
        is com.oxzn.app.play.AppUpdate.State.UpToDate -> "you're on the newest version" to "CHECK"
        is com.oxzn.app.play.AppUpdate.State.Available -> "${u.tag} is out" to "GET IT"
        is com.oxzn.app.play.AppUpdate.State.Downloading -> "downloading ${u.tag} · ${(u.frac * 100).toInt()}%" to ""
        is com.oxzn.app.play.AppUpdate.State.Ready -> "${u.tag} downloaded" to "INSTALL"
        is com.oxzn.app.play.AppUpdate.State.Failed -> u.why to "TRY AGAIN"
        else -> "oxzn checks GitHub for new versions when it opens" to "CHECK"
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText("UPDATES · v2.0.${com.oxzn.app.play.AppUpdate.current(ctx)}", style = display(18.sp, Ox.Ink, w = 800, track = (-0.03).em), maxLines = 1, modifier = Modifier.padding(end = 8.dp))
            BasicText(line, style = mono(9.sp, Ox.Ink.copy(alpha = 0.6f)))
        }
        if (btn.isNotEmpty()) BasicText(
            btn, style = display(16.sp, Ox.Acid, w = 900),
            modifier = Modifier.background(Ox.Ink).clickable {
                when (val u = up) {
                    is com.oxzn.app.play.AppUpdate.State.Available -> scope.launch { com.oxzn.app.play.AppUpdate.download(ctx, u) }
                    is com.oxzn.app.play.AppUpdate.State.Ready -> com.oxzn.app.play.AppUpdate.install(ctx, u.file)
                    else -> scope.launch { com.oxzn.app.play.AppUpdate.check(ctx) }
                }
            }.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}
