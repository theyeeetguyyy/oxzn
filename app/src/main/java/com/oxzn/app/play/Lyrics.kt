package com.oxzn.app.play

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Time-synced lyrics. Looks for a .lrc next to the song first, then a copy oxzn
 * saved earlier, then (only if you're online) asks LRCLIB once and keeps the answer
 * so it works offline from then on.
 */
object Lyrics {
    data class Line(val ms: Long, val text: String)

    /** song base name (lowercase) -> .lrc file found during the library scan */
    val sidecars = ConcurrentHashMap<String, String>()
    private val mem = ConcurrentHashMap<String, List<Line>>()

    fun parse(lrc: String): List<Line> {
        val out = ArrayList<Line>()
        val tag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
        for (raw in lrc.lineSequence()) {
            val stamps = tag.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val text = raw.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val mm = m.groupValues[1].toLong(); val ss = m.groupValues[2].toLong()
                val fr = m.groupValues[3].let { if (it.isEmpty()) 0L else it.padEnd(3, '0').take(3).toLong() }
                out += Line(mm * 60_000 + ss * 1000 + fr, text)
            }
        }
        return out.sortedBy { it.ms }
    }

    private fun key(t: Track) = MessageDigest.getInstance("MD5").digest((t.title + "|" + t.artist).lowercase().toByteArray()).joinToString("") { "%02x".format(it) }

    /** Lyrics already on the phone. Never touches the network. */
    suspend fun local(ctx: Context, t: Track): List<Line>? = withContext(Dispatchers.IO) {
        mem[t.uri]?.let { return@withContext it }
        val base = t.name.substringBeforeLast('.').lowercase()
        val side = sidecars[base] ?: sidecars[t.title.lowercase()]
        val text = side?.let { u -> runCatching { ctx.contentResolver.openInputStream(Uri.parse(u))?.use { it.readBytes().decodeToString() } }.getOrNull() }
            ?: File(ctx.filesDir, "lyrics/${key(t)}.lrc").takeIf { it.exists() }?.readText()
        text?.let { parse(it) }?.takeIf { it.isNotEmpty() }?.also { mem[t.uri] = it }
    }

    /** Ask LRCLIB (free, no account) for synced lyrics and keep them. Null if nothing synced exists. */
    suspend fun fetch(ctx: Context, t: Track): List<Line>? = withContext(Dispatchers.IO) {
        val miss = File(ctx.filesDir, "lyrics/${key(t)}.none")
        if (miss.exists() && System.currentTimeMillis() - miss.lastModified() < 3 * 86_400_000L) return@withContext null
        val (artist, title) = guess(t)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val urls = buildList {
            if (artist.isNotBlank()) add("https://lrclib.net/api/get?artist_name=${enc(artist)}&track_name=${enc(title)}" + (if (t.durationMs > 0) "&duration=${t.durationMs / 1000}" else ""))
            add("https://lrclib.net/api/search?q=${enc(listOf(artist, title).filter { it.isNotBlank() }.joinToString(" "))}")
        }
        for (u in urls) {
            val body = runCatching { get(u) }.getOrNull() ?: continue
            val synced = runCatching {
                if (body.trimStart().startsWith("[")) {
                    val a = org.json.JSONArray(body)
                    (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("syncedLyrics").isNotBlank() }?.optString("syncedLyrics")
                } else JSONObject(body).optString("syncedLyrics").takeIf { it.isNotBlank() }
            }.getOrNull() ?: continue
            val lines = parse(synced)
            if (lines.isNotEmpty()) {
                File(ctx.filesDir, "lyrics").mkdirs()
                File(ctx.filesDir, "lyrics/${key(t)}.lrc").writeText(synced)
                mem[t.uri] = lines
                return@withContext lines
            }
        }
        File(ctx.filesDir, "lyrics").mkdirs(); miss.writeText("")
        null
    }

    /** "Artist - Title (Official Video)" style names: pull out the useful bits */
    private fun guess(t: Track): Pair<String, String> {
        var title = t.title
        var artist = t.artist.removeSuffix(" - Topic").removeSuffix("VEVO").trim()
        // YouTube titles are often "Artist - Song (Official Video)"; the uploader tag may or may not be the artist
        if (" - " in title) {
            val left = title.substringBefore(" - ").trim()
            if (artist.isBlank() || artist.equals("unknown", true) || artist == "oxzn" ||
                left.contains(artist, true) || artist.contains(left, true)) {
                artist = left; title = title.substringAfter(" - ")
            }
        }
        title = title.replace(Regex("""[(\[][^)\]]*(official|video|audio|lyric|visuali[sz]er|hd|4k|mv)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "").trim()
        title = title.replace(Regex("""\s*\|.*$"""), "").trim()  // "Song | Album | Label" -> "Song"
        return artist to title
    }

    private fun get(u: String): String? {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "oxzn/2.0")
        return try { if (c.responseCode == 200) c.inputStream.use { it.readBytes().decodeToString() } else null } finally { c.disconnect() }
    }
}
