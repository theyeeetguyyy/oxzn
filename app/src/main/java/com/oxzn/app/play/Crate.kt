package com.oxzn.app.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.oxzn.app.Kind
import com.oxzn.app.Prefs
import com.oxzn.app.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Track(
    val uri: String,
    val name: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val size: Long,
    val modified: Long,
    val cover: String?,
    /** three colours pulled from the cover: vivid, deep, light */
    val pal: List<Int>,
) {
    val key get() = uri
    fun toJson(): JSONObject = JSONObject().put("uri", uri).put("name", name).put("title", title).put("artist", artist)
        .put("dur", durationMs).put("size", size).put("mod", modified).put("cover", cover ?: "")
        .put("pal", JSONArray(pal))

    companion object {
        fun of(o: JSONObject) = Track(
            o.optString("uri"), o.optString("name"), o.optString("title"), o.optString("artist"),
            o.optLong("dur"), o.optLong("size"), o.optLong("mod"), o.optString("cover").ifBlank { null },
            o.optJSONArray("pal")?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: DEFAULT_PAL,
        )
        /** "Artist - Song (Official Video)" -> ("Song", "Artist") when the file has no artist tag */
        fun split(title: String, artist: String): Pair<String, String> {
            var t = title; var a = artist
            if ((a.isBlank() || a.equals("unknown", true) || a == "oxzn") && " - " in t) { a = t.substringBefore(" - ").trim(); t = t.substringAfter(" - ").trim() }
            t = t.replace(Regex("""\s*[(\[][^)\]]*(official|video|audio|lyric|visuali[sz]er|hd|4k|mv)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "").trim()
            a = a.removeSuffix(" - Topic").trim()
            return t.ifBlank { title } to a
        }
        val DEFAULT_PAL = listOf(0xFFCCFF00.toInt(), 0xFF141416.toInt(), 0xFFEDE9E0.toInt())
    }
}

/** The library: everything audio in your oxzn folder(s), with covers and colours. */
object Crate {
    val tracks = MutableStateFlow<List<Track>>(emptyList())
    val scanning = MutableStateFlow(false)
    private val audioExt = setOf("mp3", "m4a", "aac", "opus", "ogg", "oga", "flac", "wav", "weba", "mka", "alac")
    private var loaded = false

    fun loadCache(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = File(ctx.filesDir, "crate.json")
        if (f.exists()) runCatching {
            val a = JSONArray(f.readText())
            tracks.value = (0 until a.length()).map { Track.of(a.getJSONObject(it)) }
        }
    }

    private data class Found(val uri: String, val name: String, val size: Long, val modified: Long, val thumb: String?)

    suspend fun scan(ctx: Context) = withContext(Dispatchers.IO) {
        if (scanning.value) return@withContext
        scanning.value = true
        try {
            loadCache(ctx)
            val found = LinkedHashMap<String, Found>()
            val prefs = Prefs(ctx)
            // 1) the folder you picked (oxzn/ in main storage by default)
            prefs.folderUri?.let { tree -> runCatching { walkTree(ctx, Uri.parse(tree), found) } }
            // 2) anything oxzn saved into Download/oxzn
            runCatching { queryDownloads(ctx, found) }
            // 3) the archive (knows the thumbnails)
            val thumbs = HashMap<String, String>()
            Store.saved.value.filter { it.kind == Kind.AUDIO }.forEach { s ->
                s.thumb?.let { thumbs[s.title.lowercase()] = it }
                if (found.values.none { it.uri == s.uri }) found[s.uri] = Found(s.uri, s.title + "." + ext(s.mime), s.size, s.at, s.thumb)
            }
            // de-dupe the same file seen through two doors
            val seen = HashSet<String>()
            val unique = found.values.filter { seen.add(it.name.lowercase() + "|" + it.size) }

            val old = tracks.value.associateBy { it.uri + "|" + it.size }
            val out = ArrayList<Track>()
            for (fnd in unique) {
                val cached = old[fnd.uri + "|" + fnd.size]
                if (cached != null) { out += cached; continue }
                val t = runCatching { readTrack(ctx, fnd, fnd.thumb ?: thumbs[fnd.name.substringBeforeLast('.').lowercase()]) }.getOrNull()
                if (t != null) {
                    out += t
                    tracks.value = (out + tracks.value.filter { o -> out.none { it.uri == o.uri } }).sortedByDescending { it.modified }
                }
            }
            val sorted = out.sortedByDescending { it.modified }
            tracks.value = sorted
            val a = JSONArray(); sorted.forEach { a.put(it.toJson()) }
            runCatching { File(ctx.filesDir, "crate.json").writeText(a.toString()) }
        } finally {
            scanning.value = false
        }
    }

    private fun ext(mime: String) = when (mime) { "audio/mpeg" -> "mp3"; "audio/mp4" -> "m4a"; "audio/ogg" -> "ogg"; else -> "mp3" }

    private fun isAudio(name: String, mime: String?) =
        (mime?.startsWith("audio/") == true) || name.substringAfterLast('.', "").lowercase() in audioExt

    private fun walkTree(ctx: Context, tree: Uri, out: MutableMap<String, Found>) {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val stack = ArrayDeque<String>().apply { add(rootId) }
        var guard = 0
        while (stack.isNotEmpty() && guard++ < 400) {
            val id = stack.removeLast()
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            ctx.contentResolver.query(
                kids,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0); val name = c.getString(1) ?: continue; val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { stack.add(docId); continue }
                    if (name.endsWith(".lrc", true)) { Lyrics.sidecars[name.substringBeforeLast('.').lowercase()] = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString(); continue }
                    if (!isAudio(name, mime)) continue
                    val u = DocumentsContract.buildDocumentUriUsingTree(tree, docId).toString()
                    out[u] = Found(u, name, c.getLong(3), c.getLong(4), null)
                }
            }
        }
    }

    private fun queryDownloads(ctx: Context, out: MutableMap<String, Found>) {
        val coll = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        ctx.contentResolver.query(
            coll,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("Download/oxzn%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.endsWith(".lrc", true)) { Lyrics.sidecars[name.substringBeforeLast('.').lowercase()] = android.content.ContentUris.withAppendedId(coll, c.getLong(0)).toString(); continue }
                if (!isAudio(name, c.getString(2))) continue
                val u = android.content.ContentUris.withAppendedId(coll, c.getLong(0)).toString()
                out[u] = Found(u, name, c.getLong(3), c.getLong(4) * 1000, null)
            }
        }
    }

    private fun readTrack(ctx: Context, f: Found, thumbUrl: String?): Track {
        val mmr = MediaMetadataRetriever()
        var title = f.name.substringBeforeLast('.')
        var artist = ""
        var dur = 0L
        var art: ByteArray? = null
        try {
            mmr.setDataSource(ctx, Uri.parse(f.uri))
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: ""
            dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            art = mmr.embeddedPicture
        } catch (_: Throwable) {
        } finally {
            runCatching { mmr.release() }
        }
        if (art == null && thumbUrl != null) art = runCatching { fetch(thumbUrl) }.getOrNull()
        var coverPath: String? = null
        var pal = Track.DEFAULT_PAL
        if (art != null) {
            val bmp = decodeSmall(art, 512)
            if (bmp != null) {
                val dir = File(ctx.filesDir, "covers").apply { mkdirs() }
                val out = File(dir, md5(f.uri + f.size) + ".jpg")
                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                coverPath = out.absolutePath
                pal = palette(bmp)
            }
        }
        return Track(f.uri, f.name, title, artist, dur, f.size, f.modified, coverPath, pal)
    }

    private fun fetch(u: String): ByteArray {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 6000
        return try { c.inputStream.readBytes() } finally { c.disconnect() }
    }

    fun decodeSmall(bytes: ByteArray, target: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= target && o.outHeight / (s * 2) >= target) s *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        // centre-square crop: covers become squares everywhere
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        return if (side > target) Bitmap.createScaledBitmap(sq, target, target, true) else sq
    }

    /** vivid, deep, light picked from a 24x24 thumbnail */
    fun palette(b: Bitmap): List<Int> {
        val s = Bitmap.createScaledBitmap(b, 24, 24, true)
        val hsv = FloatArray(3)
        var vivid = Color.parseColor("#CCFF00"); var vScore = -1f
        var deep = Color.parseColor("#141416"); var dScore = 9f
        var light = Color.parseColor("#EDE9E0"); var lScore = -1f
        for (y in 0 until 24) for (x in 0 until 24) {
            val c = s.getPixel(x, y)
            Color.colorToHSV(c, hsv)
            val vs = hsv[1] * hsv[2] * (0.6f + 0.4f * hsv[2])
            if (vs > vScore) { vScore = vs; vivid = c }
            val ds = hsv[2] - hsv[1] * 0.2f
            if (ds < dScore) { dScore = ds; deep = c }
            val ls = hsv[2] - hsv[1] * 0.5f
            if (ls > lScore) { lScore = ls; light = c }
        }
        // push the vivid colour to full punch
        Color.colorToHSV(vivid, hsv); hsv[1] = maxOf(hsv[1], 0.75f); hsv[2] = maxOf(hsv[2], 0.9f)
        vivid = Color.HSVToColor(hsv)
        return listOf(vivid, deep, light)
    }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
