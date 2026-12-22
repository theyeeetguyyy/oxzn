package com.oxzn.app.play

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Saved queues. Stored as song addresses, so they keep working offline. */
object Playlists {
    data class List1(val name: String, val uris: List<String>, val at: Long)

    val all = MutableStateFlow<List<List1>>(emptyList())
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val a = JSONArray(File(ctx.filesDir, "playlists.json").readText())
            all.value = (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val u = o.getJSONArray("u")
                List1(o.getString("n"), (0 until u.length()).map { u.getString(it) }, o.optLong("at"))
            }
        }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        all.value.forEach { p -> a.put(JSONObject().put("n", p.name).put("u", JSONArray(p.uris)).put("at", p.at)) }
        runCatching { File(ctx.filesDir, "playlists.json").writeText(a.toString()) }
    }

    fun put(ctx: Context, name: String, tracks: List<Track>) {
        load(ctx)
        val clean = name.trim().ifBlank { "MIX ${all.value.size + 1}" }
        all.value = listOf(List1(clean, tracks.map { it.uri }, System.currentTimeMillis())) + all.value.filter { it.name != clean }
        save(ctx)
    }

    fun delete(ctx: Context, name: String) { all.value = all.value.filter { it.name != name }; save(ctx) }

    /** turn saved addresses back into songs from the crate; songs that are gone are skipped */
    fun resolve(p: List1): List<Track> {
        val by = Crate.tracks.value.associateBy { it.uri }
        return p.uris.mapNotNull { by[it] }
    }
}
