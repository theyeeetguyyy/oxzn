package com.oxzn.app.play

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Hearts and pinned visuals, kept on the phone. */
object Faves {
    val hearts = MutableStateFlow<Set<String>>(emptySet())
    /** song address -> visual engine index it always opens with */
    val pins = MutableStateFlow<Map<String, Int>>(emptyMap())
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("faves", 0)
        runCatching { val a = JSONArray(p.getString("hearts", "[]")); hearts.value = (0 until a.length()).map { a.getString(it) }.toSet() }
        runCatching { val o = JSONObject(p.getString("pins", "{}")); pins.value = o.keys().asSequence().associateWith { o.getInt(it) } }
    }

    private fun save(ctx: Context) {
        val o = JSONObject(); pins.value.forEach { (k, v) -> o.put(k, v) }
        ctx.getSharedPreferences("faves", 0).edit()
            .putString("hearts", JSONArray(hearts.value.toList()).toString())
            .putString("pins", o.toString()).apply()
    }

    /** returns true if the song is now a favourite */
    fun toggle(ctx: Context, uri: String): Boolean {
        load(ctx)
        val on = uri !in hearts.value
        hearts.value = if (on) hearts.value + uri else hearts.value - uri
        save(ctx)
        return on
    }

    fun pin(ctx: Context, uri: String, viz: Int?) {
        load(ctx)
        pins.value = if (viz == null) pins.value - uri else pins.value + (uri to viz)
        save(ctx)
    }
}
