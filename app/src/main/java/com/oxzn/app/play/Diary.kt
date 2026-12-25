package com.oxzn.app.play

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Every listen, one line each, kept only on this phone (files/listens.jsonl).
 *
 * A listen opens when a song starts and closes when it ends, is skipped or the player stops.
 * It counts as a PLAY once you heard 30 seconds or half the song (the usual rule), and as a
 * SKIP when you left it before that.
 */
object Diary {
    const val DONE = 0      // played to the end
    const val SKIP = 1      // left before it counted
    const val PART = 2      // counted, but you moved on before the end
    const val LIVE = 3      // still playing and not yet counted

    data class Listen(
        val t: Long,          // when it started
        val key: String,      // title|artist, lowercased
        val title: String,
        val artist: String,
        val uri: String,
        val ms: Long,         // how long you actually listened
        val dur: Long,        // song length, 0 if unknown
        val end: Int,
        val hour: Int,
        val day: Int,         // yyyyDDD in local time
    ) {
        val counted get() = end == DONE || end == PART
        val skipped get() = end == SKIP
    }

    /** a song's totals from before the diary existed, so all-time numbers don't start at zero */
    data class Old(val title: String, val artist: String, val plays: Int, val ms: Long)

    val all = MutableStateFlow<List<Listen>>(emptyList())
    /** the song playing right now, as it stands, so the stats count it before it ends */
    val live = MutableStateFlow<Listen?>(null)
    val legacy = MutableStateFlow<Map<String, Old>>(emptyMap())
    /** when the diary started keeping listens */
    val since = MutableStateFlow(0L)

    private class Open(val t: Long, val key: String, val title: String, val artist: String, val uri: String, var dur: Long, var ms: Long = 0)
    private var cur: Open? = null
    private var loaded = false
    private var lastPark = 0L
    private var lastLive = 0L

    fun keyOf(title: String, artist: String) = (title.trim() + "|" + artist.trim()).lowercase()

    fun dayOf(ms: Long): Int {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        return c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR)
    }

    private fun hourOf(ms: Long) = java.util.Calendar.getInstance().apply { timeInMillis = ms }.get(java.util.Calendar.HOUR_OF_DAY)

    @Synchronized fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("diary", 0)
        if (p.getLong("since", 0L) == 0L) {
            // first run: keep the old per-song totals as a starting point
            Stats.load(ctx)
            val o = JSONObject()
            Stats.songs.value.values.forEach { s ->
                o.put(s.key, JSONObject().put("t", s.title).put("a", s.artist).put("p", s.plays).put("ms", s.ms))
            }
            p.edit().putLong("since", System.currentTimeMillis()).putString("legacy", o.toString()).apply()
        }
        since.value = p.getLong("since", System.currentTimeMillis())
        runCatching {
            val o = JSONObject(p.getString("legacy", "{}") ?: "{}")
            legacy.value = o.keys().asSequence().associateWith { k ->
                val s = o.getJSONObject(k); Old(s.optString("t"), s.optString("a"), s.optInt("p"), s.optLong("ms"))
            }
        }
        val list = ArrayList<Listen>()
        val f = File(ctx.filesDir, "listens.jsonl")
        if (f.exists()) runCatching {
            f.forEachLine { line -> parse(line)?.let(list::add) }
        }
        // a listen that was still open when the app was closed
        p.getString("open", null)?.let { s ->
            parse(s)?.let { l -> list.add(l); append(ctx, l) }
            p.edit().remove("open").apply()
        }
        list.sortBy { it.t }
        all.value = list
    }

    private fun parse(line: String): Listen? = runCatching {
        if (line.isBlank()) return null
        val o = JSONObject(line)
        val t = o.getLong("t")
        Listen(t, o.getString("k"), o.optString("ti"), o.optString("ar"), o.optString("u"), o.optLong("ms"), o.optLong("d"), o.optInt("e"), hourOf(t), dayOf(t))
    }.getOrNull()

    private fun json(l: Listen) = JSONObject().put("t", l.t).put("k", l.key).put("ti", l.title).put("ar", l.artist)
        .put("u", l.uri).put("ms", l.ms).put("d", l.dur).put("e", l.end).toString()

    private fun append(ctx: Context, l: Listen) {
        runCatching { File(ctx.filesDir, "listens.jsonl").appendText(json(l) + "\n") }
    }

    /** a song started; closes whatever was playing before */
    @Synchronized fun begin(ctx: Context, title: String, artist: String, uri: String, dur: Long, prevFinished: Boolean) {
        load(ctx)
        close(ctx, prevFinished)
        if (title.isBlank()) return
        cur = Open(System.currentTimeMillis(), keyOf(title, artist), title, artist, uri, dur.coerceAtLeast(0))
        live.value = liveOf(cur!!)
    }

    /** called about once a second while music plays */
    @Synchronized fun add(ctx: Context, ms: Long, dur: Long) {
        val c = cur ?: return
        c.ms += ms
        if (dur > 0) c.dur = dur
        // park the open listen now and then, so a killed app doesn't lose it
        val now = System.currentTimeMillis()
        if (now - lastLive > 5_000) { lastLive = now; live.value = liveOf(c) }
        if (now - lastPark > 15_000) {
            lastPark = now
            ctx.getSharedPreferences("diary", 0).edit().putString("open", json(snapshot(c, false))).apply()
        }
    }

    private fun liveOf(c: Open): Listen = snapshot(c, false).let { if (it.end == SKIP) it.copy(end = LIVE) else it }

    private fun snapshot(c: Open, finished: Boolean): Listen {
        val counted = c.ms >= 30_000 || (c.dur > 0 && c.ms >= c.dur / 2)
        val end = when {
            finished || (c.dur > 0 && c.ms >= c.dur - 4_000) -> DONE
            counted -> PART
            else -> SKIP
        }
        return Listen(c.t, c.key, c.title, c.artist, c.uri, c.ms, c.dur, end, hourOf(c.t), dayOf(c.t))
    }

    /** closes the open listen; one under 2 seconds is a fumble, not a skip, and isn't kept */
    @Synchronized fun close(ctx: Context, finished: Boolean) {
        val c = cur ?: return
        cur = null
        live.value = null
        ctx.getSharedPreferences("diary", 0).edit().remove("open").apply()
        if (c.ms < 2_000 && !finished) return
        val l = snapshot(c, finished)
        all.value = all.value + l
        append(ctx, l)
    }

    /** the whole diary as CSV, for the share sheet */
    fun csv(): String {
        val sb = StringBuilder("started,title,artist,listened_s,length_s,result\n")
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        all.value.forEach { l ->
            sb.append(fmt.format(java.util.Date(l.t))).append(',').append(q(l.title)).append(',').append(q(l.artist)).append(',')
                .append(l.ms / 1000).append(',').append(l.dur / 1000).append(',')
                .append(when (l.end) { DONE -> "finished"; PART -> "played"; else -> "skipped" }).append('\n')
        }
        return sb.toString()
    }
}
