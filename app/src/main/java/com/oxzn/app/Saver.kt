package com.oxzn.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File

/** Moves finished files from the private work dir to wherever the user wants them. */
object Saver {
    const val DEFAULT_LABEL = "Download/oxzn"

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus", "ogg" -> "audio/ogg"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            else -> "application/octet-stream"
        }
    }

    fun folderLabel(ctx: Context, uri: String?): String {
        if (uri.isNullOrBlank()) return DEFAULT_LABEL
        return runCatching {
            val u = Uri.parse(uri)
            val seg = u.lastPathSegment ?: return DEFAULT_LABEL
            val path = seg.substringAfter(':', seg)
            val vol = seg.substringBefore(':', "")
            val name = if (path.isBlank()) "root" else path
            if (vol == "primary" || vol.isBlank()) name else "$vol/$name"
        }.getOrDefault(DEFAULT_LABEL)
    }

    /** Returns the Uri the file now lives at. */
    fun save(ctx: Context, src: File, folder: String?): Uri {
        val mime = mimeOf(src.name)
        if (!folder.isNullOrBlank()) {
            val tree = DocumentFile.fromTreeUri(ctx, Uri.parse(folder))
            if (tree != null && tree.canWrite()) {
                val base = src.nameWithoutExtension
                val ext = src.extension
                var name = src.name
                var n = 2
                while (tree.findFile(name) != null) { name = "$base ($n).$ext"; n++ }
                val doc = tree.createFile(mime, name) ?: error("couldn't create file in that folder")
                ctx.contentResolver.openOutputStream(doc.uri)?.use { out -> src.inputStream().use { it.copyTo(out, 1 shl 16) } }
                    ?: error("couldn't write to that folder")
                return doc.uri
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, src.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/oxzn")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val coll = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = ctx.contentResolver.insert(coll, values) ?: error("couldn't save to Downloads")
        ctx.contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out, 1 shl 16) } }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        ctx.contentResolver.update(uri, values, null, null)
        return uri
    }

    fun delete(ctx: Context, uri: String): Boolean = runCatching {
        val u = Uri.parse(uri)
        if (u.authority == MediaStore.AUTHORITY) ctx.contentResolver.delete(u, null, null) > 0
        else DocumentFile.fromSingleUri(ctx, u)?.delete() == true
    }.getOrDefault(false)
}
