package com.oxzn.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Instant first look at a link through the site's public oEmbed endpoint
 * (title, channel, thumbnail in a few hundred ms), so the card shows up
 * while yt-dlp is still reading the full format list.
 */
object Peek {
    fun oembed(url: String): Probe? = runCatching {
        val site = Links.site(url)
        val endpoint = when (site) {
            "YOUTUBE" -> "https://www.youtube.com/oembed?format=json&url="
            "SOUNDCLOUD" -> "https://soundcloud.com/oembed?format=json&url="
            else -> return null
        } + URLEncoder.encode(url, "UTF-8")
        val c = URL(endpoint).openConnection() as HttpURLConnection
        c.connectTimeout = 3500
        c.readTimeout = 3500
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) oxzn")
        try {
            if (c.responseCode !in 200..299) return null
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            val isAudioSite = site == "SOUNDCLOUD"
            val listish = Links.looksLikePlaylist(url)
            val audio = listOf(320, 256, 192, 128).map { Slot(Kind.AUDIO, "$it", "$it", "KBPS") } +
                Slot(Kind.AUDIO, "orig", "RAW", "ORIGINAL")
            val video = if (isAudioSite) emptyList() else
                listOf(Slot(Kind.VIDEO, "best", "MAX", "BEST")) + listOf(1080, 720, 480, 360).map { Slot(Kind.VIDEO, "$it", "$it", "P") }
            Probe(
                url = url,
                title = o.optString("title").ifBlank { url },
                uploader = o.optString("author_name"),
                durationSec = 0,
                thumb = o.optString("thumbnail_url").ifBlank { null },
                site = site,
                isPlaylist = url.contains("playlist?list=", true) || url.contains("/sets/", true),
                playlistCount = 0,
                canPlaylist = listish,
                audioSlots = audio,
                videoSlots = video,
                partial = true,
            )
        } finally {
            c.disconnect()
        }
    }.getOrNull()
}
