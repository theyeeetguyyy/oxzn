package com.oxzn.app.play

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/** What you actually listen to, kept only on this phone. Feeds the stats artwork. */
object Stats {
    data class Song(val key: String, val title: String, val artist: String, var plays: Int, var ms: Long, var last: Long, val pal: List<Int>)

    val songs = MutableStateFlow<Map<String, Song>>(emptyMap())
    /** listening minutes by hour of day, 0..23 */
    val hours = MutableStateFlow(LongArray(24))
    /** day (yyyyDDD) -> ms */
    val days = MutableStateFlow<Map<Int, Long>>(emptyMap())
    private var loaded = false
    private var dirty = 0L

    @Synchronized fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = File(ctx.filesDir, "stats.json")
        if (!f.exists()) return
        runCatching {
            val o = JSONObject(f.readText())
            val m = HashMap<String, Song>()
            o.optJSONArray("songs")?.let { a ->
                for (i in 0 until a.length()) {
                    val s = a.getJSONObject(i)
                    val pal = s.optJSONArray("pal")?.let { p -> (0 until p.length()).map { p.getInt(it) } } ?: Track.DEFAULT_PAL
                    m[s.getString("k")] = Song(s.getString("k"), s.optString("t"), s.optString("a"), s.optInt("p"), s.optLong("ms"), s.optLong("l"), pal)
                }
            }
            songs.value = m
            o.optJSONArray("hours")?.let { a -> hours.value = LongArray(24) { a.optLong(it) } }
            o.optJSONObject("days")?.let { d -> days.value = d.keys().asSequence().associate { it.toInt() to d.getLong(it) } }
        }
    }

    private fun keyOf(title: String, artist: String) = (title + "|" + artist).lowercase()

    @Synchronized fun started(ctx: Context, title: String, artist: String, pal: List<Int>) {
        load(ctx)
        if (title.isBlank()) return
        val k = keyOf(title, artist)
        val m = songs.value.toMutableMap()
        val s = m[k] ?: Song(k, title, artist, 0, 0, 0, pal)
        s.plays++; s.last = System.currentTimeMillis()
        m[k] = s; songs.value = m
        save(ctx)
    }

    @Synchronized fun tick(ctx: Context, title: String, artist: String, ms: Long) {
        load(ctx)
        val k = keyOf(title, artist)
        songs.value[k]?.let { it.ms += ms }
        val cal = Calendar.getInstance()
        val h = hours.value.copyOf(); h[cal.get(Calendar.HOUR_OF_DAY)] += ms; hours.value = h
        val day = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        days.value = days.value.toMutableMap().also { it[day] = (it[day] ?: 0L) + ms }
        dirty += ms
        if (dirty > 30_000) { dirty = 0; save(ctx) }
    }

    @Synchronized fun save(ctx: Context) {
        val a = JSONArray()
        songs.value.values.forEach { s ->
            a.put(JSONObject().put("k", s.key).put("t", s.title).put("a", s.artist).put("p", s.plays).put("ms", s.ms).put("l", s.last).put("pal", JSONArray(s.pal)))
        }
        val d = JSONObject(); days.value.forEach { (k, v) -> d.put(k.toString(), v) }
        val o = JSONObject().put("songs", a).put("hours", JSONArray(hours.value.toList())).put("days", d)
        runCatching { File(ctx.filesDir, "stats.json").writeText(o.toString()) }
    }

    /** consecutive days, ending today, with any listening */
    fun streak(): Int {
        val cal = Calendar.getInstance()
        var n = 0
        while (true) {
            val day = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
            if ((days.value[day] ?: 0L) < 30_000L) break
            n++; cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return n
    }
}
