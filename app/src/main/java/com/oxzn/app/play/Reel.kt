package com.oxzn.app.play

import android.content.Context
import com.oxzn.app.fx.Fx
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * REELS: your library as a highlight reel.
 * MOMENTS are seconds you marked yourself (tap ✚ MOMENT while a song plays).
 * BEST PARTS plays the hottest stretch of every song, found when oxzn read it.
 * Each clip plays for a few seconds, then the next one cuts in.
 */
object Reel {
    data class Moment(val uri: String, val ms: Long, val at: Long)
    data class Clip(val track: Track, val startMs: Long, val lenMs: Long)

    val moments = MutableStateFlow<List<Moment>>(emptyList())
    /** "" when no reel is running, otherwise e.g. "BEST PARTS 3/40" */
    val running = MutableStateFlow("")
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("reel", 0)
        runCatching {
            val a = JSONArray(p.getString("moments", "[]"))
            moments.value = List(a.length()) { i -> a.getJSONObject(i).let { Moment(it.getString("u"), it.getLong("ms"), it.getLong("at")) } }
        }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        moments.value.forEach { a.put(JSONObject().put("u", it.uri).put("ms", it.ms).put("at", it.at)) }
        ctx.getSharedPreferences("reel", 0).edit().putString("moments", a.toString()).apply()
    }

    /** mark the last few seconds of what's playing as a moment */
    fun mark(ctx: Context, uri: String, posMs: Long) {
        val start = (posMs - 6000).coerceAtLeast(0)
        // marking the same spot twice doesn't make two moments
        if (moments.value.any { it.uri == uri && kotlin.math.abs(it.ms - start) < 5000 }) return
        moments.value = moments.value + Moment(uri, start, System.currentTimeMillis())
        save(ctx)
    }

    fun forget(ctx: Context, m: Moment) { moments.value = moments.value - m; save(ctx) }

    fun bestParts(tracks: List<Track>): List<Clip> = tracks.mapNotNull { t ->
        Sonic.of(t.uri)?.let { Clip(t, it.hookMs, 14_000) }
    }.shuffled()

    fun myMoments(tracks: List<Track>): List<Clip> {
        val byUri = tracks.associateBy { it.uri }
        return moments.value.mapNotNull { m -> byUri[m.uri]?.let { Clip(it, m.ms, 15_000) } }
    }

    fun play(ctx: Context, name: String, clips: List<Clip>) {
        stop()
        if (clips.isEmpty()) return
        job = scope.launch {
            try {
                clips.forEachIndexed { i, c ->
                    running.value = "$name ${i + 1}/${clips.size}"
                    // a quick dip, the cut, then back up
                    Fx.master = 0f
                    delay(140)
                    Hub.play(ctx, listOf(c.track), 0, c.startMs)
                    delay(120)
                    Fx.master = 1f
                    var waited = 0L
                    while (waited < c.lenMs) {
                        delay(250); waited += 250
                        // someone played something else: the reel steps aside
                        if (Hub.now.value?.uri != c.track.uri && waited > 1500) { running.value = ""; return@launch }
                    }
                }
            } finally {
                Fx.master = 1f
                running.value = ""
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        Fx.master = 1f
        running.value = ""
    }
}
