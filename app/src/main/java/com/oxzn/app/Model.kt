package com.oxzn.app

import org.json.JSONArray
import org.json.JSONObject

enum class Kind { AUDIO, VIDEO }

/** One slot the user can drop a link into. */
data class Slot(
    val kind: Kind,
    /** "320", "256", "orig" for audio; "best", "1080", "720" for video. */
    val key: String,
    val big: String,
    val unit: String,
    val sizeBytes: Long? = null,
)

data class Probe(
    val url: String,
    val title: String,
    val uploader: String,
    val durationSec: Long,
    val thumb: String?,
    val site: String,
    val isPlaylist: Boolean,
    val playlistCount: Int,
    val canPlaylist: Boolean,
    val audioSlots: List<Slot>,
    val videoSlots: List<Slot>,
    /** true while only the quick oEmbed peek is known; yt-dlp is still reading formats. */
    val partial: Boolean = false,
) {
    val isYoutube get() = site.contains("youtube", true)
    val isSoundcloud get() = site.contains("soundcloud", true)
}

data class Extras(
    val playlist: Boolean = false,
    val sponsorSkip: Boolean = false,
    val trimStart: Long? = null,
    val trimEnd: Long? = null,
)

enum class JobState { QUEUED, RUNNING, DONE, FAILED, CANCELED }

data class Job(
    val id: Long,
    val url: String,
    val title: String,
    val thumb: String?,
    val kind: Kind,
    val key: String,
    val extras: Extras,
    val state: JobState = JobState.QUEUED,
    val progress: Float = 0f,
    val eta: Long = 0,
    val phase: String = "queued",
    val error: String? = null,
    val speed: String? = null,
    val item: String? = null,
) {
    val label: String
        get() = when (kind) {
            Kind.AUDIO -> if (key == "orig") "AUDIO ORIG" else "MP3 ${key}K"
            Kind.VIDEO -> if (key == "best") "MP4 BEST" else "MP4 ${key}P"
        }
}

data class Saved(
    val id: Long,
    val title: String,
    val label: String,
    val kind: Kind,
    val uri: String,
    val mime: String,
    val size: Long,
    val at: Long,
    val thumb: String?,
    val url: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("label", label).put("kind", kind.name)
        .put("uri", uri).put("mime", mime).put("size", size).put("at", at)
        .put("thumb", thumb ?: "").put("url", url)

    companion object {
        fun fromJson(o: JSONObject) = Saved(
            id = o.optLong("id"),
            title = o.optString("title"),
            label = o.optString("label"),
            kind = runCatching { Kind.valueOf(o.optString("kind")) }.getOrDefault(Kind.AUDIO),
            uri = o.optString("uri"),
            mime = o.optString("mime"),
            size = o.optLong("size"),
            at = o.optLong("at"),
            thumb = o.optString("thumb").ifBlank { null },
            url = o.optString("url"),
        )

        fun listFromJson(s: String): List<Saved> = runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }
}

object Links {
    private val urlRe = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val hosts = listOf("youtube.com", "youtu.be", "soundcloud.com", "music.youtube.com", "snd.sc")

    /** Pulls the first link out of any shared text, e.g. "Check this out https://youtu.be/x". */
    fun extract(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val m = urlRe.find(text) ?: return null
        return m.value.trimEnd('.', ',', ')', ']', '!')
    }

    fun isKnown(url: String): Boolean = hosts.any { url.contains(it, ignoreCase = true) }

    fun site(url: String): String = when {
        url.contains("soundcloud", true) || url.contains("snd.sc", true) -> "SOUNDCLOUD"
        url.contains("youtu", true) -> "YOUTUBE"
        else -> runCatching { java.net.URI(url).host?.removePrefix("www.")?.uppercase() }.getOrNull() ?: "WEB"
    }

    fun looksLikePlaylist(url: String): Boolean =
        url.contains("list=", true) || url.contains("/sets/", true) || url.contains("/playlist", true)
}
