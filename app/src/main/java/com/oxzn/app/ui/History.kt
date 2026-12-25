package com.oxzn.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oxzn.app.Sfx
import com.oxzn.app.play.Crate
import com.oxzn.app.play.Diary
import com.oxzn.app.play.Faves
import com.oxzn.app.play.Hub
import com.oxzn.app.play.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import kotlin.math.max

// ---------------------------------------------------------------- the numbers

/** which stretch of time the stats cover; DAY means one day picked on the calendar */
enum class Span(val label: String) { TODAY("TODAY"), WEEK("7 DAYS"), MONTH("30 DAYS"), YEAR("YEAR"), ALL("ALL"), DAY("DAY") }
enum class Order(val label: String) { PLAYS("PLAYS"), TIME("TIME"), LOVE("LOVE"), SKIPS("SKIPS"), RECENT("RECENT") }

data class SongRow(
    val key: String, val title: String, val artist: String, val uri: String,
    val plays: Int, val skips: Int, val done: Int, val ms: Long, val days: Int,
    val first: Long, val last: Long, val love: Float, val fave: Boolean,
    /** plays on each of the last 14 days, oldest first (whatever span is picked) */
    val spark: IntArray, val today: Int,
)

data class Insight(val tag: String, val head: String, val sub: String, val color: Int, val keys: List<String>)

data class Taste(
    val plays: Int, val skips: Int, val ms: Long, val songs: List<SongRow>,
    val artists: List<Triple<String, Int, Long>>, val listens: List<Diary.Listen>,
    val dayMs: Map<Int, Long>, val insights: List<Insight>, val streak: Int, val best: Int,
    val hours: LongArray,
)

object Tastes {
    fun dayStart(day: Int): Long = Calendar.getInstance().apply {
        clear(); set(Calendar.YEAR, day / 1000); set(Calendar.DAY_OF_YEAR, day % 1000)
    }.timeInMillis

    fun dayShift(day: Int, by: Int): Int {
        val c = Calendar.getInstance().apply { timeInMillis = dayStart(day); add(Calendar.DAY_OF_YEAR, by) }
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    fun compute(all: List<Diary.Listen>, legacy: Map<String, Diary.Old>, span: Span, pickedDay: Int, hearts: Set<String>): Taste {
        val now = System.currentTimeMillis()
        val today = Diary.dayOf(now)
        val from = when (span) {
            Span.TODAY -> today
            Span.WEEK -> dayShift(today, -6)
            Span.MONTH -> dayShift(today, -29)
            Span.YEAR -> dayShift(today, -364)
            Span.ALL -> 0
            Span.DAY -> pickedDay
        }
        val to = if (span == Span.DAY) pickedDay else Int.MAX_VALUE
        val inSpan = all.filter { it.day in from..to }

        // per-song, inside the span
        class Acc(val l: Diary.Listen) { var plays = 0; var skips = 0; var done = 0; var ms = 0L; val days = HashSet<Int>(); var first = l.t; var last = l.t; var uri = l.uri; var title = l.title; var artist = l.artist }
        val acc = LinkedHashMap<String, Acc>()
        for (l in inSpan) {
            val a = acc.getOrPut(l.key) { Acc(l) }
            if (l.counted) { a.plays++; a.days += l.day } else if (l.skipped) a.skips++
            if (l.end == Diary.DONE) a.done++
            a.ms += l.ms
            if (l.t < a.first) a.first = l.t
            if (l.t >= a.last) { a.last = l.t; a.uri = l.uri; a.title = l.title; a.artist = l.artist }
        }
        // the last 14 days and today, per song, from the whole diary
        val spark = HashMap<String, IntArray>()
        val d0 = dayShift(today, -13)
        for (l in all) if (l.counted && l.day >= d0) {
            val i = dayIndex(d0, l.day).coerceIn(0, 13)
            spark.getOrPut(l.key) { IntArray(14) }[i]++
        }
        val heartsByKey = HashSet<String>()
        for (l in all) if (l.uri in hearts) heartsByKey += l.key

        val rows = ArrayList<SongRow>()
        for ((k, a) in acc) {
            val sp = spark[k] ?: IntArray(14)
            rows += SongRow(k, a.title, a.artist, a.uri, a.plays, a.skips, a.done, a.ms, a.days.size, a.first, a.last, 0f, k in heartsByKey, sp, sp[13])
        }
        if (span == Span.ALL) {
            // fold in what the old counter knew, from before the diary began
            for ((k, o) in legacy) {
                val i = rows.indexOfFirst { it.key == k }
                if (i >= 0) rows[i] = rows[i].copy(plays = rows[i].plays + o.plays, ms = rows[i].ms + o.ms)
                else if (o.plays > 0) rows += SongRow(k, o.title, o.artist, "", o.plays, 0, 0, o.ms, 0, 0, 0, 0f, false, spark[k] ?: IntArray(14), 0)
            }
        }
        // love: what you come back to and let play, minus what you skip
        val scored = rows.map { r ->
            val love = r.plays * 1f + r.done * 0.5f + r.days * 1.2f - r.skips * 0.8f + (if (r.fave) 3f else 0f)
            r.copy(love = max(0f, love))
        }

        val artists = scored.groupBy { it.artist.ifBlank { "unknown" } }
            .map { (a, l) -> Triple(a, l.sumOf { it.plays }, l.sumOf { it.ms }) }
            .sortedByDescending { it.second }.take(12)

        val dayMs = HashMap<Int, Long>()
        for (l in all) dayMs[l.day] = (dayMs[l.day] ?: 0L) + l.ms
        val hours = LongArray(24)
        for (l in inSpan) hours[l.hour] += l.ms

        // streaks: days in a row with at least one play
        val playDays = all.filter { it.counted }.map { it.day }.toSortedSet()
        var streak = 0
        var d = today
        if (d !in playDays) d = dayShift(today, -1)
        while (d in playDays) { streak++; d = dayShift(d, -1) }
        var best = 0; var run = 0; var prev = -1
        for (x in playDays) { run = if (prev >= 0 && dayShift(prev, 1) == x) run + 1 else 1; best = max(best, run); prev = x }

        return Taste(
            plays = scored.sumOf { it.plays }, skips = inSpan.count { it.skipped },
            ms = scored.sumOf { it.ms }, songs = scored,
            artists = artists, listens = inSpan.asReversed(), dayMs = dayMs,
            insights = insights(all, today, hearts), streak = streak, best = best, hours = hours,
        )
    }

    private fun dayIndex(d0: Int, d: Int): Int {
        val ms = dayStart(d) - dayStart(d0)
        return Math.round(ms / 86_400_000.0).toInt()
    }

    /** the little truths: what's on repeat, what you binged, what you forgot, what you keep skipping */
    private fun insights(all: List<Diary.Listen>, today: Int, hearts: Set<String>): List<Insight> {
        val out = ArrayList<Insight>()
        if (all.isEmpty()) return out
        val week = dayShift(today, -6)
        val titles = HashMap<String, String>()
        for (l in all) titles[l.key] = l.title
        fun t(k: String) = titles[k] ?: k

        val wk = all.filter { it.counted && it.day >= week }.groupingBy { it.key }.eachCount()
        wk.maxByOrNull { it.value }?.takeIf { it.value >= 3 }?.let { (k, n) ->
            out += Insight("ON REPEAT", t(k), "$n plays this week", 0xFFCCFF00.toInt(), listOf(k))
        }
        // one song, one day, many times
        val perDay = all.filter { it.counted }.groupingBy { it.key to it.day }.eachCount()
        perDay.maxByOrNull { it.value }?.takeIf { it.value >= 3 }?.let { (kd, n) ->
            out += Insight("OBSESSED", t(kd.first), "$n times on ${dayLabel(kd.second)}", 0xFFFF4F1F.toInt(), listOf(kd.first))
        }
        // new this week and already loved
        val firstSeen = HashMap<String, Int>()
        for (l in all) if (l.key !in firstSeen) firstSeen[l.key] = l.day
        val fresh = wk.filter { (firstSeen[it.key] ?: 0) >= week && it.value >= 2 }.entries.sortedByDescending { it.value }
        if (fresh.isNotEmpty()) out += Insight("NEW LOVE", t(fresh.first().key), "${fresh.size} new songs you went back to this week", 0xFF7FD6FF.toInt(), fresh.map { it.key })
        // loved once, quiet for two weeks
        val last = HashMap<String, Int>()
        val count = HashMap<String, Int>()
        for (l in all) if (l.counted) { last[l.key] = l.day; count[l.key] = (count[l.key] ?: 0) + 1 }
        val cut = dayShift(today, -14)
        val forgot = count.filter { it.value >= 4 && (last[it.key] ?: 0) < cut }.entries.sortedByDescending { it.value }.map { it.key }
        if (forgot.isNotEmpty()) out += Insight("MISS THESE?", t(forgot.first()), "${forgot.size} songs you loved, quiet for 2+ weeks · tap to queue", 0xFFFFB020.toInt(), forgot.take(20))
        // skipped far more than finished
        val skips = all.groupBy { it.key }.mapValues { (_, l) -> l.count { it.skipped } to l.size }
        val jail = skips.filter { it.value.first >= 3 && it.value.first >= it.value.second * 0.6f }.entries.sortedByDescending { it.value.first }.map { it.key }
        if (jail.isNotEmpty()) out += Insight("SKIP JAIL", t(jail.first()), "${jail.size} songs you skip more than you hear", 0xFF8A8A8A.toInt(), jail)
        // after midnight
        val night = all.filter { it.counted && it.hour < 5 }.groupingBy { it.key }.eachCount().maxByOrNull { it.value }
        if (night != null && night.value >= 2) out += Insight("3 AM SONG", t(night.key), "${night.value} plays after midnight", 0xFFB48CFF.toInt(), listOf(night.key))
        val morning = all.filter { it.counted && it.hour in 5..10 }.groupingBy { it.key }.eachCount().maxByOrNull { it.value }
        if (morning != null && morning.value >= 2) out += Insight("WAKE-UP SONG", t(morning.key), "${morning.value} plays before 11", 0xFFFFE14D.toInt(), listOf(morning.key))
        return out
    }

    fun dayLabel(day: Int): String {
        val today = Diary.dayOf(System.currentTimeMillis())
        return when (day) {
            today -> "today"
            dayShift(today, -1) -> "yesterday"
            else -> java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(java.util.Date(dayStart(day))).lowercase()
        }
    }
}

private fun mins(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}

private fun clock(ms: Long): String = "%d:%02d".format(ms / 60_000, (ms / 1000) % 60)

private fun trackFor(r: SongRow): Track? {
    val all = Crate.tracks.value
    return all.firstOrNull { it.uri == r.uri && r.uri.isNotBlank() }
        ?: all.firstOrNull { t -> val (ti, ar) = Track.split(t.title, t.artist); Diary.keyOf(ti, ar) == r.key }
}

// ---------------------------------------------------------------- the screen

@Composable
fun HistoryScreen(vm: OxVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Diary.load(ctx); Faves.load(ctx) } }
    val saved by Diary.all.collectAsState()
    val live by Diary.live.collectAsState()
    // the song playing now counts as it goes (a listen under 30 s shows as a skip until it passes)
    val all = remember(saved, live) { live?.let { saved + it } ?: saved }
    val legacy by Diary.legacy.collectAsState()
    val since by Diary.since.collectAsState()
    val hearts by Faves.hearts.collectAsState()
    var span by remember { mutableStateOf(Span.WEEK) }
    var picked by remember { mutableIntStateOf(0) }
    var order by remember { mutableStateOf(Order.PLAYS) }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    var moreHistory by remember { mutableIntStateOf(60) }

    val taste by produceState<Taste?>(null, all, legacy, span, picked, hearts) {
        value = withContext(Dispatchers.Default) { Tastes.compute(all, legacy, span, picked, hearts) }
    }
    val tz = taste

    Box(Modifier.fillMaxSize().background(Ox.Ink).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 14.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FitText("YOUR NOISE", display(80.sp, Ox.Flare), Modifier.weight(1f))
                    BasicText("×", style = display(40.sp, Ox.Bone), modifier = Modifier.clickable { vm.statsOpen = false; Sfx.play("whoosh", 0.5f) }.padding(8.dp))
                }
                BasicText(
                    "every play, skip and minute since ${if (since > 0) Tastes.dayLabel(Diary.dayOf(since)) else "today"}. it never leaves this phone.",
                    style = serif(17.sp, Ox.Dim),
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Span.values().filter { it != Span.DAY }.forEach { s ->
                        Chip(s.label, Ox.Acid, filled = span == s) { span = s }
                    }
                    if (span == Span.DAY) Chip(Tastes.dayLabel(picked).uppercase() + " ✕", Ox.Flare, filled = true) { span = Span.WEEK }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (tz == null) {
                item { BasicText("counting…", style = mono(10.sp, Ox.Dim)) }
                return@LazyColumn
            }
            item {
                Row(Modifier.fillMaxWidth()) {
                    Num("${tz.plays}", "PLAYS", Modifier.weight(1f))
                    Num(mins(tz.ms), "LISTENED", Modifier.weight(1.2f))
                    Num("${tz.songs.count { it.plays > 0 }}", "SONGS", Modifier.weight(1f))
                    val heard = tz.plays + tz.skips
                    Num(if (heard > 0) "${tz.skips * 100 / heard}%" else "—", "SKIPPED", Modifier.weight(1f))
                }
                Spacer(Modifier.height(4.dp))
                BasicText(
                    "streak ${tz.streak} day${if (tz.streak == 1) "" else "s"} · best ${tz.best}",
                    style = mono(9.sp, Ox.Dim, w = 700),
                )
                Spacer(Modifier.height(14.dp))
                Heatmap(tz.dayMs, if (span == Span.DAY) picked else 0) { d -> picked = d; span = Span.DAY; Sfx.play("tap", 0.5f) }
                Spacer(Modifier.height(6.dp))
                HourBars(tz.hours)
                Spacer(Modifier.height(16.dp))
            }
            if (tz.insights.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tz.insights.forEach { ins ->
                        InsightCard(ins) {
                            val rows = ins.keys.mapNotNull { k -> tz.songs.firstOrNull { it.key == k } ?: SongRow(k, "", "", "", 0, 0, 0, 0, 0, 0, 0, 0f, false, IntArray(14), 0) }
                            val tracks = rows.mapNotNull(::trackFor)
                            if (ins.keys.size == 1) open = ins.keys.first()
                            else if (tracks.isNotEmpty()) { Hub.addAll(ctx, tracks); vm.say("queued ${tracks.size} song${if (tracks.size == 1) "" else "s"}") }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText("CHART", style = display(26.sp, Ox.Bone), modifier = Modifier.weight(1f))
                    BasicText("▶ PLAY IT", style = mono(10.sp, Ox.Acid, w = 800), modifier = Modifier.clickable {
                        val list = sorted(tz.songs, order, query).mapNotNull(::trackFor)
                        if (list.isNotEmpty()) { Hub.play(ctx, list, 0); Sfx.play("on") }
                    }.padding(6.dp))
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Order.values().forEach { o -> Chip(o.label, Ox.Ice, filled = order == o) { order = o } }
                }
                Box(Modifier.fillMaxWidth().border(1.dp, Ox.Faint).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    if (query.isEmpty()) BasicText("filter by song or artist", style = mono(10.sp, Ox.Faint))
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = mono(11.sp, Ox.Bone), cursorBrush = SolidColor(Ox.Acid), modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(6.dp))
            }
            val chart = sorted(tz.songs, order, query)
            if (chart.isEmpty()) item {
                BasicText(if (all.isEmpty()) "nothing yet. play something and it shows up here." else "nothing in this stretch.", style = serif(18.sp, Ox.Dim), modifier = Modifier.padding(vertical = 10.dp))
            }
            items(chart.take(60), key = { "s" + it.key }) { r ->
                SongLine(chart.indexOf(r), r, order, chart.firstOrNull()) { open = r.key }
            }
            if (tz.artists.isNotEmpty()) item {
                Spacer(Modifier.height(18.dp))
                BasicText("ARTISTS", style = display(26.sp, Ox.Bone))
                Spacer(Modifier.height(6.dp))
                val top = max(1, tz.artists.first().second)
                tz.artists.forEachIndexed { i, (a, p, ms) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicText("%02d".format(i + 1), style = mono(10.sp, if (i == 0) Ox.Acid else Ox.Dim, w = 800), modifier = Modifier.width(30.dp))
                        Column(Modifier.weight(1f)) {
                            BasicText(a, style = mono(11.sp, Ox.Bone, w = 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Box(Modifier.fillMaxWidth((p / top.toFloat()).coerceIn(0.03f, 1f)).height(4.dp).background(if (i == 0) Ox.Acid else Ox.Bone.copy(alpha = 0.4f)))
                        }
                        BasicText("$p · ${mins(ms)}", style = mono(9.sp, Ox.Dim, w = 700), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            item {
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicText("HISTORY", style = display(26.sp, Ox.Bone), modifier = Modifier.weight(1f))
                    BasicText("EXPORT CSV ↗", style = mono(9.sp, Ox.Ice, w = 800), modifier = Modifier.clickable {
                        scope.launch { exportCsv(ctx) }
                    }.padding(6.dp))
                }
                Spacer(Modifier.height(4.dp))
            }
            val q = query.trim().lowercase()
            val hist = tz.listens.filter { q.isEmpty() || it.key.contains(q) }
            val shown = hist.take(moreHistory)
            items(shown.size) { i ->
                val l = shown[i]
                Column {
                if (i == 0 || shown[i - 1].day != l.day) {
                    // a day header: how much of that day you spent listening
                    val dayPlays = hist.count { it.day == l.day && it.counted }
                    val dayMs = hist.filter { it.day == l.day }.sumOf { it.ms }
                    BasicText(
                        "${Tastes.dayLabel(l.day).uppercase()} · $dayPlays PLAYS · ${mins(dayMs)}",
                        style = mono(9.sp, Ox.Acid, w = 800), modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                HistoryLine(l) { open = l.key }
                }
            }
            if (hist.size > moreHistory) item {
                BasicText("SHOW MORE (${hist.size - moreHistory})", style = mono(10.sp, Ox.Bone, w = 800), modifier = Modifier.padding(vertical = 10.dp).border(1.dp, Ox.Bone).clickable { moreHistory += 100 }.padding(10.dp))
            }
            item {
                Spacer(Modifier.height(22.dp))
                BasicText("FINGERPRINT", style = display(26.sp, Ox.Bone))
                BasicText("hours of the day around the edge, your songs as petals.", style = serif(16.sp, Ox.Dim))
                NoiseRing()
                Spacer(Modifier.height(80.dp))
            }
        }

        val sel = open
        if (sel != null && tz != null) SongSheet(sel, all, legacy[sel], hearts, onClose = { open = null }, onPlay = { r ->
            val t = trackFor(r)
            if (t != null) { Hub.play(ctx, listOf(t), 0); Sfx.play("on") } else vm.say("that song isn't in your crate any more")
        }, onNext = { r ->
            val t = trackFor(r)
            if (t != null) { Hub.playNext(ctx, t); vm.say("plays next") } else vm.say("that song isn't in your crate any more")
        }, onFave = { r ->
            val t = trackFor(r)
            if (t != null) Faves.toggle(ctx, t.uri)
        })
    }
}

private fun sorted(rows: List<SongRow>, order: Order, query: String): List<SongRow> {
    val q = query.trim().lowercase()
    val f = rows.filter { (it.plays > 0 || it.skips > 0 || it.ms > 0) && (q.isEmpty() || it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)) }
    return when (order) {
        Order.PLAYS -> f.sortedWith(compareByDescending<SongRow> { it.plays }.thenByDescending { it.ms })
        Order.TIME -> f.sortedByDescending { it.ms }
        Order.LOVE -> f.sortedByDescending { it.love }
        Order.SKIPS -> f.filter { it.skips > 0 }.sortedWith(compareByDescending<SongRow> { it.skips }.thenBy { it.plays })
        Order.RECENT -> f.sortedByDescending { it.last }
    }
}

private suspend fun exportCsv(ctx: Context) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        File(dir, "oxzn-history.csv").apply { writeText(Diary.csv()) }
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "your listening history").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun Num(v: String, l: String, m: Modifier) {
    Column(m) {
        FitText(v, display(30.sp, Ox.Bone), maxSp = 30f)
        BasicText(l, style = mono(8.sp, Ox.Dim, w = 800))
    }
}

/** twenty weeks of days, darker to brighter by minutes; tap a day to see just that day */
@Composable
private fun Heatmap(dayMs: Map<Int, Long>, picked: Int, onPick: (Int) -> Unit) {
    val today = Diary.dayOf(System.currentTimeMillis())
    val weeks = 20
    // the grid ends on today's column; rows run Monday..Sunday
    val dow = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7
    val start = Tastes.dayShift(today, -(weeks - 1) * 7 - dow)
    val top = max(1L, dayMs.values.maxOrNull() ?: 1L).toFloat()
    val acid = Ox.Acid; val faint = Ox.Bone.copy(alpha = 0.07f); val flare = Ox.Flare
    Column {
        Canvas(
            Modifier.fillMaxWidth().height(118.dp).pointerInput(start) {
                detectTapGestures { p ->
                    val cw = size.width / weeks.toFloat(); val ch = size.height / 7f
                    val c = (p.x / cw).toInt().coerceIn(0, weeks - 1); val r = (p.y / ch).toInt().coerceIn(0, 6)
                    val d = Tastes.dayShift(start, c * 7 + r)
                    if (d <= today) onPick(d)
                }
            }
        ) {
            val cw = size.width / weeks; val ch = size.height / 7f
            for (c in 0 until weeks) for (r in 0 until 7) {
                val d = Tastes.dayShift(start, c * 7 + r)
                if (d > today) continue
                val v = (dayMs[d] ?: 0L) / top
                val col = if (v <= 0f) faint else acid.copy(alpha = 0.18f + 0.82f * v)
                drawRect(col, Offset(c * cw + 1.5f, r * ch + 1.5f), Size(cw - 3f, ch - 3f))
                if (d == picked || (picked == 0 && d == today)) drawRect(if (d == picked) flare else Ox.Bone, Offset(c * cw + 0.5f, r * ch + 0.5f), Size(cw - 1f, ch - 1f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.5f))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            BasicText("20 WEEKS AGO", style = mono(7.sp, Ox.Faint, w = 700), modifier = Modifier.weight(1f))
            BasicText("TAP A DAY", style = mono(7.sp, Ox.Faint, w = 700), modifier = Modifier.weight(1f))
            BasicText("TODAY", style = mono(7.sp, Ox.Faint, w = 700))
        }
    }
}

/** when you listen, 0 to 23 */
@Composable
private fun HourBars(hours: LongArray) {
    val top = max(1L, hours.maxOrNull() ?: 1L).toFloat()
    val bone = Ox.Bone; val acid = Ox.Acid
    Column {
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val w = size.width / 24f
            for (h in 0 until 24) {
                val v = hours[h] / top
                val bh = (size.height * v).coerceAtLeast(2f)
                drawRect(if (v > 0.66f) acid else bone.copy(alpha = 0.3f + v * 0.5f), Offset(h * w + 1f, size.height - bh), Size(w - 2f, bh))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("00", "06", "12", "18", "23").forEachIndexed { i, s ->
                BasicText(s, style = mono(7.sp, Ox.Faint, w = 700), modifier = if (i < 4) Modifier.weight(1f) else Modifier)
            }
        }
    }
}

@Composable
private fun InsightCard(ins: Insight, onTap: () -> Unit) {
    val c = Color(ins.color)
    Column(
        Modifier.width(196.dp).background(Ox.Ink2).border(2.dp, c).clickable(onClick = onTap).padding(12.dp)
    ) {
        BasicText(ins.tag, style = mono(9.sp, Color.Black, w = 800), modifier = Modifier.background(c).padding(horizontal = 6.dp, vertical = 3.dp))
        Spacer(Modifier.height(8.dp))
        BasicText(ins.head, style = display(18.sp, Ox.Bone), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        BasicText(ins.sub, style = mono(9.sp, Ox.Dim), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SongLine(rank: Int, r: SongRow, order: Order, leader: SongRow?, onTap: () -> Unit) {
    val lead = leader ?: r
    val frac = when (order) {
        Order.TIME -> r.ms / max(1L, lead.ms).toFloat()
        Order.LOVE -> r.love / max(1f, lead.love)
        Order.SKIPS -> r.skips / max(1, lead.skips).toFloat()
        else -> r.plays / max(1, lead.plays).toFloat()
    }.coerceIn(0.03f, 1f)
    val big = when (order) {
        Order.TIME -> mins(r.ms)
        Order.SKIPS -> "${r.skips} skip${if (r.skips == 1) "" else "s"}"
        Order.LOVE -> "%.0f".format(r.love)
        Order.RECENT -> Tastes.dayLabel(Diary.dayOf(r.last))
        else -> "${r.plays}×"
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onTap).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText("%02d".format(rank + 1), style = display(18.sp, if (rank == 0) Ox.Acid else Ox.Dim), modifier = Modifier.width(38.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (r.fave) BasicText("★ ", style = mono(10.sp, Ox.Acid, w = 800))
                BasicText(r.title, style = mono(11.sp, Ox.Bone, w = 800), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            BasicText(
                r.artist.ifBlank { "—" } + (if (r.today > 0) "  ·  ${r.today}× today" else ""),
                style = mono(8.sp, Ox.Dim), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Box(Modifier.fillMaxWidth(frac).height(4.dp).background(if (rank == 0) Ox.Acid else Ox.Bone.copy(alpha = 0.35f)))
        }
        Spark(r.spark, Modifier.width(44.dp).height(22.dp).padding(start = 8.dp))
        BasicText(big, style = mono(10.sp, Ox.Bone, w = 800), maxLines = 1, modifier = Modifier.widthIn(min = 48.dp).padding(start = 8.dp))
    }
}

/** plays on each of the last 14 days, today on the right */
@Composable
private fun Spark(v: IntArray, m: Modifier) {
    val top = max(1, v.maxOrNull() ?: 1).toFloat()
    val acid = Ox.Acid; val dim = Ox.Bone.copy(alpha = 0.25f)
    Canvas(m) {
        val w = size.width / v.size
        for (i in v.indices) {
            val h = if (v[i] == 0) 1.5f else size.height * (0.2f + 0.8f * v[i] / top)
            drawRect(if (i == v.size - 1 && v[i] > 0) acid else dim, Offset(i * w + 0.5f, size.height - h), Size(w - 1f, h))
        }
    }
}

@Composable
private fun HistoryLine(l: Diary.Listen, onTap: () -> Unit) {
    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(l.t))
    val mark = when (l.end) { Diary.DONE -> "✓"; Diary.PART -> "◐"; Diary.LIVE -> "NOW"; else -> "SKIP" }
    val markCol = when (l.end) { Diary.DONE -> Ox.Acid; Diary.PART -> Ox.Bone; Diary.LIVE -> Ox.Ice; else -> Ox.Flare }
    Row(Modifier.fillMaxWidth().clickable(onClick = onTap).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(time, style = mono(9.sp, Ox.Dim, w = 700), modifier = Modifier.width(44.dp))
        Column(Modifier.weight(1f)) {
            BasicText(l.title, style = mono(10.sp, if (l.counted) Ox.Bone else Ox.Dim, w = 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (l.artist.isNotBlank()) BasicText(l.artist, style = mono(8.sp, Ox.Faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicText(clock(l.ms) + (if (l.dur > 0) " / " + clock(l.dur) else ""), style = mono(8.sp, Ox.Dim), modifier = Modifier.padding(horizontal = 8.dp))
        BasicText(mark, style = mono(9.sp, markCol, w = 800), modifier = Modifier.widthIn(min = 30.dp))
    }
}

/** one song, all of it: how often, how much, when, and whether you let it finish */
@Composable
private fun SongSheet(
    key: String, all: List<Diary.Listen>, old: Diary.Old?, hearts: Set<String>,
    onClose: () -> Unit, onPlay: (SongRow) -> Unit, onNext: (SongRow) -> Unit, onFave: (SongRow) -> Unit,
) {
    val mine = remember(key, all) { all.filter { it.key == key } }
    val counted = mine.count { it.counted }
    val skips = mine.count { it.skipped }
    val done = mine.count { it.end == Diary.DONE }
    val ms = mine.sumOf { it.ms }
    val today = Diary.dayOf(System.currentTimeMillis())
    val todayN = mine.count { it.counted && it.day == today }
    val last = mine.lastOrNull()
    val title = last?.title ?: old?.title ?: key
    val artist = last?.artist ?: old?.artist ?: ""
    val uri = last?.uri ?: ""
    val fave = uri in hearts
    val perDay = remember(mine) {
        val d0 = Tastes.dayShift(today, -29)
        IntArray(30).also { a -> mine.filter { it.counted && it.day >= d0 }.forEach { l -> a[((Tastes.dayStart(l.day) - Tastes.dayStart(d0)) / 86_400_000L).toInt().coerceIn(0, 29)]++ } }
    }
    val hours = remember(mine) { IntArray(24).also { a -> mine.filter { it.counted }.forEach { a[it.hour]++ } } }
    val days = mine.filter { it.counted }.map { it.day }.toSet().size
    val row = SongRow(key, title, artist, uri, counted, skips, done, ms, days, mine.firstOrNull()?.t ?: 0, last?.t ?: 0, 0f, fave, IntArray(14), todayN)

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClose)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Ox.Ink).border(2.dp, Ox.Acid)
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                .navigationBarsPadding().padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    FitText(title, display(34.sp, Ox.Bone), maxSp = 34f)
                    if (artist.isNotBlank()) BasicText(artist, style = serif(18.sp, Ox.Dim))
                }
                BasicText("×", style = display(32.sp, Ox.Bone), modifier = Modifier.clickable(onClick = onClose).padding(start = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Num("${counted + (old?.plays ?: 0)}", "PLAYS EVER", Modifier.weight(1f))
                Num("$todayN", "TODAY", Modifier.weight(0.8f))
                Num(mins(ms + (old?.ms ?: 0L)), "LISTENED", Modifier.weight(1.1f))
                Num(if (mine.isNotEmpty()) "${done * 100 / mine.size}%" else "—", "FINISHED", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            BasicText("LAST 30 DAYS", style = mono(8.sp, Ox.Dim, w = 800))
            Spacer(Modifier.height(4.dp))
            val acid = Ox.Acid; val dim = Ox.Bone.copy(alpha = 0.18f)
            Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                val top = max(1, perDay.maxOrNull() ?: 1).toFloat()
                val w = size.width / 30f
                for (i in 0 until 30) {
                    val h = if (perDay[i] == 0) 2f else size.height * (0.15f + 0.85f * perDay[i] / top)
                    drawRect(if (perDay[i] > 0) acid else dim, Offset(i * w + 1f, size.height - h), Size(w - 2f, h))
                }
            }
            Spacer(Modifier.height(8.dp))
            val peak = hours.indices.maxByOrNull { hours[it] } ?: 0
            val fmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
            val lines = buildList {
                if (mine.isNotEmpty()) add("first heard " + fmt.format(java.util.Date(mine.first().t)).lowercase() + " · last " + Tastes.dayLabel(mine.last().day))
                add("$days day${if (days == 1) "" else "s"} with it · $skips skip${if (skips == 1) "" else "s"}" + (if (counted > 0) " · usually around %02d:00".format(peak) else ""))
                if (mine.isNotEmpty()) add("you hear on average ${clock(ms / mine.size)} of it each time")
                if (old != null && old.plays > 0) add("${old.plays} plays from before the diary are in the total")
            }
            lines.forEach { BasicText(it, style = mono(9.sp, Ox.Dim), modifier = Modifier.padding(vertical = 1.dp)) }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("▶ PLAY", Ox.Acid, filled = true) { onPlay(row) }
                Chip("PLAY NEXT", Ox.Bone) { onNext(row) }
                Chip(if (fave) "★ LOVED" else "☆ LOVE", Ox.Acid, filled = fave) { onFave(row) }
            }
        }
    }
}
