package com.oxzn.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.oxzn.app.Store
import kotlinx.coroutines.delay

@Composable
fun OxRoot(vm: OxVm) {
    val ctx = LocalContext.current
    val stage by vm.stage.collectAsState()

    // read every song once, in the background, so the player can see ahead (drops, sections, the best part)
    val allTracks by com.oxzn.app.play.Crate.tracks.collectAsState()
    LaunchedEffect(allTracks) {
        if (allTracks.isNotEmpty()) com.oxzn.app.play.Sonic.readAll(ctx.applicationContext, allTracks, com.oxzn.app.play.Hub.now.value?.uri)
    }

    LaunchedEffect(Unit) { com.oxzn.app.play.Reel.load(ctx.applicationContext) }
    // look for a newer oxzn quietly at launch
    val uctx = LocalContext.current
    LaunchedEffect(Unit) {
        // check now and every few hours while oxzn is open; on Wi-Fi a new version downloads by itself,
        // so all that's left is one tap on INSTALL
        while (true) {
            com.oxzn.app.play.AppUpdate.check(uctx, quiet = true)
            val st = com.oxzn.app.play.AppUpdate.state.value
            val cm = uctx.getSystemService(android.net.ConnectivityManager::class.java)
            val unmetered = cm?.let { !it.isActiveNetworkMetered } ?: false
            if (st is com.oxzn.app.play.AppUpdate.State.Available && unmetered) com.oxzn.app.play.AppUpdate.download(uctx, st)
            kotlinx.coroutines.delay(4 * 60 * 60 * 1000L)
        }
    }

    // Nothing Glyph lights follow the music while oxzn is on screen
    // the screen runs at 60 Hz unless you ask for more: on a 120 Hz phone that halves the drawing, and the heat
    val act = LocalContext.current as? android.app.Activity
    LaunchedEffect(vm.smooth) { act?.let { capRefresh(it, vm.smooth) } }

    if (vm.glyph && !vm.minimal && com.oxzn.app.play.Glyphs.isNothing()) {
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        var resumed by remember { mutableStateOf(true) }
        DisposableEffect(owner) {
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed = true
                if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) resumed = false
            }
            owner.lifecycle.addObserver(obs)
            onDispose { owner.lifecycle.removeObserver(obs) }
        }
        val gctx = LocalContext.current
        LaunchedEffect(resumed) {
            com.oxzn.app.play.Glyphs.uiActive = resumed
            // when oxzn leaves the screen, the player service carries on (matrix phones) or the lights go off
            if (!resumed) { com.oxzn.app.play.Glyphs.stop(); return@LaunchedEffect }
            com.oxzn.app.play.Glyphs.start(gctx)
            val f = com.oxzn.app.play.Pulse.Frame()
            // the lights are drawn and sent off the main thread, so they never cost the screen a frame
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                while (true) {
                    val on = com.oxzn.app.play.Hub.playing.value
                    com.oxzn.app.play.Pulse.analyze(f, on, vm.calm)
                    com.oxzn.app.play.Glyphs.show(f, on)
                    delay(66)
                }
            }
        }
        DisposableEffect(Unit) { onDispose { com.oxzn.app.play.Glyphs.uiActive = false; com.oxzn.app.play.Glyphs.stop() } }
    }

    // theme engine: every change of theme, invert or (in COVER) track melts the whole app into new colours
    val nowT by com.oxzn.app.play.Hub.now.collectAsState()
    LaunchedEffect(vm.theme, vm.invert, if (vm.theme == "COVER") nowT?.pal else null) {
        val from = Themes.skin
        val to = Themes.target(vm.theme, vm.invert, nowT?.pal)
        val a = androidx.compose.animation.core.Animatable(0f)
        a.animateTo(1f, tween(if (vm.calm) 1400 else 750)) { Themes.skin = from.lerp(to, value) }
    }
    val jobs by Store.jobs.collectAsState()
    val saved by Store.saved.collectAsState()
    val ready by Store.engineReady.collectAsState()
    val version by Store.engineVersion.collectAsState()

    // Clipboard sniffing whenever we regain focus (no read, just "is it a URL?").
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused) vm.sniffClipboard() }

    // Ask for notification permission the first time something gets queued.
    var askedNotif by rememberSaveable { mutableStateOf(false) }
    val notifAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(jobs.isNotEmpty()) {
        if (jobs.isNotEmpty() && !askedNotif && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotif = true
            notifAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Chime once for every download that lands while the app is open.
    val chimed = remember { HashSet<Long>() }
    LaunchedEffect(jobs) {
        jobs.filter { it.state == com.oxzn.app.JobState.DONE && chimed.add(it.id) }.forEach { _ -> com.oxzn.app.Sfx.play("done") }
    }
    LaunchedEffect(vm.archiveOpen, vm.settingsOpen) {
        if (vm.archiveOpen || vm.settingsOpen) com.oxzn.app.Sfx.play("whoosh", 0.7f)
    }
    // Launcher shortcut "paste & go": read the clipboard once we have focus.
    LaunchedEffect(focused, vm.pendingPaste) {
        if (focused && vm.pendingPaste) { vm.pendingPaste = false; vm.pasteFromClipboard() }
    }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            vm.prefs.folderUri = uri.toString()
            vm.folder = uri.toString()
            vm.say("saving to ${com.oxzn.app.Saver.folderLabel(ctx, uri.toString())}")
            scope.launch { com.oxzn.app.play.Crate.scan(ctx) }
        }
        vm.prefs.folderAsked = true
    }
    // Player: connect to the service, load + scan the crate, rescan when a download lands.
    LaunchedEffect(Unit) {
        com.oxzn.app.play.Hub.connect(ctx)
        com.oxzn.app.play.Crate.loadCache(ctx)
        com.oxzn.app.play.Crate.scan(ctx)
    }
    LaunchedEffect(saved.size) { if (saved.isNotEmpty()) com.oxzn.app.play.Crate.scan(ctx) }
    // One-time ask for the oxzn folder in main storage (the picker opens right on it).
    LaunchedEffect(vm.askFolder) {
        if (vm.askFolder) {
            vm.askFolder = false
            val initial = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:oxzn")
            runCatching { pickFolder.launch(initial) }
        }
    }
    val grabVisible = vm.grabOpen || stage !is Stage.Idle
    var folderCard by remember { mutableStateOf(!vm.prefs.folderAsked && vm.folder == null) }
    LaunchedEffect(vm.folder) { if (vm.folder != null) folderCard = false }

    BackHandler(enabled = vm.skyOpen || vm.digOpen || vm.tunerOpen || vm.gesturesOpen || vm.settingsOpen || vm.archiveOpen || vm.typing || vm.crateOpen || vm.pickerOpen || vm.deskOpen || vm.statsOpen || vm.queueOpen || vm.zen || vm.grabOpen || stage !is Stage.Idle) {
        when {
            vm.skyOpen -> vm.skyOpen = false
            vm.digOpen -> vm.digOpen = false
            vm.tunerOpen -> { com.oxzn.app.fx.Fx.radio = 0f; vm.tunerOpen = false }
            vm.gesturesOpen -> vm.gesturesOpen = false
            vm.typing -> vm.typing = false
            vm.settingsOpen -> vm.settingsOpen = false
            vm.archiveOpen -> vm.archiveOpen = false
            vm.pickerOpen -> vm.pickerOpen = false
            vm.deskOpen -> vm.deskOpen = false
            vm.queueOpen -> vm.queueOpen = false
            vm.statsOpen -> vm.statsOpen = false
            vm.crateOpen -> vm.crateOpen = false
            vm.zen -> vm.zen = false
            stage !is Stage.Idle -> vm.reset()
            else -> vm.grabOpen = false
        }
    }

    // Toasts as falling ticker lines in the top-right.
    val toasts = remember { mutableStateListOf<Pair<Long, String>>() }
    LaunchedEffect(Unit) {
        vm.toast.collect { msg ->
            val k = System.nanoTime()
            toasts.add(k to msg)
            if (toasts.size > 3) toasts.removeAt(0)
        }
    }
    LaunchedEffect(toasts.size) {
        if (toasts.isNotEmpty()) { delay(2600); if (toasts.isNotEmpty()) toasts.removeAt(0) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ox.Ink)
    ) {
        Wall(vm, bottomInset = jobs.size.coerceAtMost(4) * 60, covered = vm.wallCovered || grabVisible)

        AnimatedVisibility(
            visible = grabVisible,
            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 380f)) { it / 3 } + fadeIn(),
            exit = slideOutVertically(tween(220)) { it / 3 } + fadeOut(),
        ) {
        Box(Modifier.fillMaxSize().background(Ox.Ink)) {
        AnimatedContent(
            targetState = stage,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(tween(260)) + scaleIn(tween(320), initialScale = 1.06f)) togetherWith fadeOut(tween(160))
            },
            label = "stage",
            modifier = Modifier.fillMaxSize(),
        ) { s ->
            when (s) {
                Stage.Idle -> IdleScreen(vm, hasJobs = jobs.isNotEmpty())
                is Stage.Probing -> ProbeScreen(vm, s.url, engineReady = ready, onAbort = vm::reset)
                is Stage.Ready -> DeckScreen(vm, s.probe)
                is Stage.Oops -> OopsScreen(vm, s)
            }
        }
        NowStrip(
            onOpen = { vm.reset(); vm.grabOpen = false },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = (12 + jobs.size.coerceAtMost(4) * 60).dp),
        )
        }
        }

        // Corner furniture: wordmark (settings) top-left, archive counter top-right.
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                Modifier.clickable(remember { MutableInteractionSource() }, null) { vm.settingsOpen = !vm.settingsOpen }
            ) {
                BasicText("oxzn", style = display(26.sp, Ox.Bone, w = 900, track = (-0.02).sp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val b = Blink()
                    Box(
                        Modifier
                            .size(6.dp)
                            .graphicsLayer { alpha = if (ready) 1f else b.value }
                            .background(if (ready) Ox.Acid else Ox.Ice)
                    )
                    Spacer(Modifier.width(6.dp))
                    // the dot still shows the download engine waking up; the words are the maker's
                    BasicText("made by theyeetguy", style = mono(8.sp, Ox.Dim))
                }
            }
            Spacer(Modifier.weight(1f))
            val crateN by com.oxzn.app.play.Crate.tracks.collectAsState()
            if (grabVisible) {
                Column(
                    Modifier.clickable(remember { MutableInteractionSource() }, null) { vm.archiveOpen = true },
                    horizontalAlignment = Alignment.End,
                ) {
                    Odometer("%02d".format(saved.size.coerceAtMost(99)), display(26.sp, Ox.Bone))
                    BasicText("ARCHIVE ↗", style = mono(8.sp, Ox.Dim))
                }
                Spacer(Modifier.width(14.dp))
                Column(
                    Modifier.clickable(remember { MutableInteractionSource() }, null) { vm.reset(); vm.grabOpen = false },
                    horizontalAlignment = Alignment.End,
                ) {
                    BasicText("▶", style = display(26.sp, Ox.Acid))
                    BasicText("PLAYER", style = mono(8.sp, Ox.Dim))
                }
            } else {
                Column(
                    Modifier.clickable(remember { MutableInteractionSource() }, null) { vm.crateOpen = true },
                    horizontalAlignment = Alignment.End,
                ) {
                    Odometer("%02d".format(crateN.size.coerceAtMost(99)), display(26.sp, Color.White))
                    BasicText("CRATE ↗", style = mono(8.sp, Color.White))
                }
            }
        }

        // The queue lives at the bottom of every screen.
        Tapes(
            jobs = jobs,
            onCancel = vm::cancel,
            onRetry = vm::retry,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 6.dp),
        )

        // Toast ticker
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 62.dp, end = 18.dp),
            horizontalAlignment = Alignment.End,
        ) {
            toasts.forEach { (k, msg) ->
                androidx.compose.runtime.key(k) {
                    val vis = remember { androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true } }
                    AnimatedVisibility(
                        visibleState = vis,
                        enter = slideInHorizontally(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) { it } + fadeIn(),
                    ) {
                        BasicText(
                            "▌$msg",
                            style = mono(10.sp, Ox.Ink, w = 700),
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .background(Ox.Ice)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = vm.crateOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.DROP) { CrateScreen(vm) } }

        AnimatedVisibility(
            visible = vm.skyOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.LENS) { SkyMapScreen(vm) } }

        AnimatedVisibility(
            visible = vm.digOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.DROP) { DigScreen(vm) } }

        AnimatedVisibility(
            visible = vm.tunerOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 380)),
        ) { Entrance(Way.CRT) { TunerScreen(vm) } }

        AnimatedVisibility(
            visible = vm.pickerOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.LENS) { PickerScreen(vm) } }

        AnimatedVisibility(
            visible = vm.queueOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.UNROLL) { QueueScreen(vm) } }

        AnimatedVisibility(
            visible = vm.deskOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.HINGE) { DeskScreen(vm) } }

        AnimatedVisibility(
            visible = vm.statsOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.FLIP) { HistoryScreen(vm) } }

        // first launch: give oxzn its folder
        if (folderCard && vm.folder == null && !grabVisible && !vm.deskOpen && !vm.statsOpen && !vm.queueOpen && !vm.crateOpen && !vm.pickerOpen) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(22.dp)
                    .graphicsLayer { rotationZ = -2f }
                    .background(Ox.Acid)
                    .border(2.dp, Color.Black)
                    .padding(16.dp)
            ) {
                BasicText("GIVE OXZN ITS FOLDER", style = display(22.sp, Color.Black, w = 900))
                Spacer(Modifier.height(6.dp))
                BasicText(
                    "Android opens its folder picker on the oxzn folder in your main storage. Tap \"Use this folder\", then \"Allow\". Songs you grab get saved there, and the player reads everything in it.",
                    style = mono(10.sp, Color.Black),
                )
                Spacer(Modifier.height(10.dp))
                Row {
                    Chip("PICK /OXZN →", Color.Black, filled = true) { vm.askFolder = true }
                    Spacer(Modifier.width(8.dp))
                    Chip("LATER", Color.Black) { vm.prefs.folderAsked = true; folderCard = false }
                }
            }
        }

        AnimatedVisibility(
            visible = vm.archiveOpen,
            enter = slideInVertically(spring(dampingRatio = 0.82f, stiffness = 420f)) { it },
            exit = slideOutVertically(tween(240)) { it },
        ) { ArchiveScreen(vm, saved) }

        AnimatedVisibility(
            visible = vm.settingsOpen,
            enter = fadeIn(tween(1)), exit = fadeOut(tween(1, delayMillis = 240)),
        ) { Entrance(Way.SHUTTER) { SettingsScreen(vm, onPickFolder = { pickFolder.launch(null) }) } }

        AnimatedVisibility(visible = vm.typing, enter = fadeIn(), exit = fadeOut()) {
            TypeScreen(vm)
        }

        if (!vm.minimal) Box(Modifier.fillMaxSize().graphicsLayer { }) { Grain() }
    }
}

/** pick the display mode closest to 60 Hz at the same resolution, or let the phone run free */
internal fun capRefresh(act: android.app.Activity, free: Boolean) {
    if (android.os.Build.VERSION.SDK_INT < 30) return
    runCatching {
        val d = act.display ?: return
        val cur = d.mode
        val lp = act.window.attributes
        lp.preferredDisplayModeId = if (free) 0 else d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight && it.refreshRate >= 59f }
            .minByOrNull { kotlin.math.abs(it.refreshRate - 60f) }?.modeId ?: 0
        lp.preferredRefreshRate = if (free) 0f else 60f
        act.window.attributes = lp
        android.util.Log.i("oxzn", "perf refresh cap: ${if (free) "free" else "60"} (mode ${lp.preferredDisplayModeId}, now ${cur.refreshRate})")
    }
}
