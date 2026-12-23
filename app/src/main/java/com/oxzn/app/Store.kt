package com.oxzn.app

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("oxzn", Context.MODE_PRIVATE)

    var folderUri: String?
        get() = p.getString("folder", null)
        set(v) = p.edit().putString("folder", v).apply()

    var embedArt: Boolean
        get() = p.getBoolean("embed", true)
        set(v) = p.edit().putBoolean("embed", v).apply()

    var squareArt: Boolean
        get() = p.getBoolean("square", true)
        set(v) = p.edit().putBoolean("square", v).apply()

    var sponsorDefault: Boolean
        get() = p.getBoolean("sponsor", true)
        set(v) = p.edit().putBoolean("sponsor", v).apply()

    var turbo: Boolean
        get() = p.getBoolean("turbo", true)
        set(v) = p.edit().putBoolean("turbo", v).apply()

    var instantShare: Boolean
        get() = p.getBoolean("instant", false)
        set(v) = p.edit().putBoolean("instant", v).apply()

    var nightly: Boolean
        get() = p.getBoolean("nightly", false)
        set(v) = p.edit().putBoolean("nightly", v).apply()

    var autoUpdate: Boolean
        get() = p.getBoolean("autoupdate", true)
        set(v) = p.edit().putBoolean("autoupdate", v).apply()

    var lastUpdateCheck: Long
        get() = p.getLong("lastcheck", 0L)
        set(v) = p.edit().putLong("lastcheck", v).apply()

    var lastKind: Kind
        get() = runCatching { Kind.valueOf(p.getString("lastkind", "AUDIO")!!) }.getOrDefault(Kind.AUDIO)
        set(v) = p.edit().putString("lastkind", v.name).apply()

    var lastKey: String
        get() = p.getString("lastkey", "320")!!
        set(v) = p.edit().putString("lastkey", v).apply()

    var sound: Boolean
        get() = p.getBoolean("sound", true)
        set(v) = p.edit().putBoolean("sound", v).apply()

    /** reduce flashing: softer beats, no strobes, slower changes */
    var calm: Boolean
        get() = p.getBoolean("calm", false)
        set(v) = p.edit().putBoolean("calm", v).apply()
    var lyrics: Boolean
        get() = p.getBoolean("lyrics", true)
        set(v) = p.edit().putBoolean("lyrics", v).apply()
    var lyricsOnline: Boolean
        get() = p.getBoolean("lyricsOnline", true)
        set(v) = p.edit().putBoolean("lyricsOnline", v).apply()
    var theme: String
        get() = p.getString("theme", "ACID") ?: "ACID"
        set(v) = p.edit().putString("theme", v).apply()
    var invert: Boolean
        get() = p.getBoolean("invert", false)
        set(v) = p.edit().putBoolean("invert", v).apply()

    var liveStrip: Boolean
        get() = p.getBoolean("strip", true)
        set(v) = p.edit().putBoolean("strip", v).apply()

    var liveCardText: Boolean
        get() = p.getBoolean("liveCardText", true)
        set(v) = p.edit().putBoolean("liveCardText", v).apply()
    var glyph: Boolean
        get() = p.getBoolean("glyph", true)
        set(v) = p.edit().putBoolean("glyph", v).apply()
    var shake: Boolean
        get() = p.getBoolean("shake", true)
        set(v) = p.edit().putBoolean("shake", v).apply()
    /** set while the deck is first being shown; if the app dies with it still set, the deck is turned off */
    var deckPending: Boolean
        get() = p.getBoolean("deckPending", false)
        set(v) = p.edit().putBoolean("deckPending", v).commit().let { }
    /** -1 deals a new deck design each song; 0.. picks one; 99 = the plain deck */
    var deckStyle: Int
        get() = p.getInt("deckStyle", -1)
        set(v) = p.edit().putInt("deckStyle", v).apply()
    /** preset ids marked as loved in the visuals page */
    var lovedViz: Set<Int>
        get() = (p.getStringSet("lovedViz", emptySet()) ?: emptySet()).mapNotNull { it.toIntOrNull() }.toSet()
        set(v) = p.edit().putStringSet("lovedViz", v.map { it.toString() }.toSet()).apply()
    var lovedOnly: Boolean
        get() = p.getBoolean("lovedOnly", false)
        set(v) = p.edit().putBoolean("lovedOnly", v).apply()
    /** when the queue runs out, carry on with the songs that sound closest */
    var endless: Boolean
        get() = p.getBoolean("endless", true)
        set(v) = p.edit().putBoolean("endless", v).apply()
    var deckFix31: Boolean
        get() = p.getBoolean("deckFix31", false)
        set(v) = p.edit().putBoolean("deckFix31", v).apply()
    /** MINIMAL: a quiet player, no live visuals, plain deck, no lights; cheap on battery */
    var minimal: Boolean
        get() = p.getBoolean("minimal", false)
        set(v) = p.edit().putBoolean("minimal", v).apply()
    /** let the screen run above 60 Hz (smoother, warmer) */
    var smooth: Boolean
        get() = p.getBoolean("smooth120", false)
        set(v) = p.edit().putBoolean("smooth120", v).apply()
    /** pick visuals that fit the song: calm songs and quiet parts get calm engines, loud and fast ones get intense ones */
    var matchMusic: Boolean
        get() = p.getBoolean("matchMusic", true)
        set(v) = p.edit().putBoolean("matchMusic", v).apply()
    /** draw GPU visuals at full resolution (sharper, warmer) instead of half */
    var sharp: Boolean
        get() = p.getBoolean("sharp", false)
        set(v) = p.edit().putBoolean("sharp", v).apply()
    var vizPerSong: Boolean
        get() = p.getBoolean("vizPerSong", true)
        set(v) = p.edit().putBoolean("vizPerSong", v).apply()
    /** how hard the visuals move with the music: 0 soft, 1 mid, 2 punchy, 3 wild */
    var react: Int
        get() = p.getInt("react", 2)
        set(v) = p.edit().putInt("react", v).apply()
    var gestureHelpSeen: Boolean
        get() = p.getBoolean("gestureHelpSeen", false)
        set(v) = p.edit().putBoolean("gestureHelpSeen", v).apply()
    var deckBroken: Boolean
        get() = p.getBoolean("deckBroken", false)
        set(v) = p.edit().putBoolean("deckBroken", v).apply()
    var deck: Boolean
        get() = p.getBoolean("deck", true)
        set(v) = p.edit().putBoolean("deck", v).apply()
    var liveFrames: Boolean
        get() = p.getBoolean("liveFrames", false)
        set(v) = p.edit().putBoolean("liveFrames", v).apply()
    var liveArt: Boolean
        get() = p.getBoolean("liveart", true)
        set(v) = p.edit().putBoolean("liveart", v).apply()

    var autoViz: Boolean
        get() = p.getBoolean("autoviz", true)
        set(v) = p.edit().putBoolean("autoviz", v).apply()

    var viz: Int
        get() = p.getInt("viz", 0)
        set(v) = p.edit().putInt("viz", v).apply()

    var folderAsked: Boolean
        get() = p.getBoolean("folderasked", false)
        set(v) = p.edit().putBoolean("folderasked", v).apply()

    var hapticsOn: Boolean
        get() = p.getBoolean("haptics", true)
        set(v) = p.edit().putBoolean("haptics", v).apply()
}

/** Single source of truth for the queue and the archive. */
object Store {
    private val ids = AtomicLong(System.currentTimeMillis())
    fun nextId() = ids.incrementAndGet()

    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    private val _saved = MutableStateFlow<List<Saved>>(emptyList())
    val saved: StateFlow<List<Saved>> = _saved.asStateFlow()

    /** yt-dlp version string, null while the engine boots. */
    val engineVersion = MutableStateFlow<String?>(null)
    val engineReady = MutableStateFlow(false)
    val engineError = MutableStateFlow<String?>(null)
    val updating = MutableStateFlow(false)

    private var file: File? = null

    fun load(ctx: Context) {
        val f = File(ctx.filesDir, "archive.json")
        file = f
        if (f.exists()) _saved.value = Saved.listFromJson(f.readText())
    }

    private fun persist() {
        val f = file ?: return
        val a = JSONArray()
        _saved.value.forEach { a.put(it.toJson()) }
        runCatching { f.writeText(a.toString()) }
    }

    fun add(job: Job) = _jobs.update { it + job }

    fun edit(id: Long, fn: (Job) -> Job) = _jobs.update { list -> list.map { if (it.id == id) fn(it) else it } }

    fun job(id: Long): Job? = _jobs.value.firstOrNull { it.id == id }

    fun remove(id: Long) = _jobs.update { list -> list.filterNot { it.id == id } }

    fun archive(items: List<Saved>) {
        _saved.update { (items + it).take(500) }
        persist()
    }

    fun forget(id: Long) {
        _saved.update { list -> list.filterNot { it.id == id } }
        persist()
    }
}
