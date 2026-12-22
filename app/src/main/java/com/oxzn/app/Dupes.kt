package com.oxzn.app

import com.oxzn.app.play.Crate
import com.oxzn.app.play.Track

/**
 * "Do I already have this?" Checks a link against what oxzn has grabbed before
 * and what's waiting in the download list, and a song's name against the crate.
 */
object Dupes {
    data class Hit(val why: String, val name: String)

    /** one stable key per song link: the YouTube video id, or the SoundCloud artist/track path */
    fun key(url: String): String? {
        val u = url.trim()
        Regex("""(?:v=|youtu\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{11})""").find(u)?.let { return "yt:" + it.groupValues[1] }
        Regex("""soundcloud\.com/([^/?#]+/[^/?#]+)""", RegexOption.IGNORE_CASE).find(u)?.let {
            val p = it.groupValues[1].lowercase()
            if (!p.startsWith("sets/") && !p.contains("/sets")) return "sc:$p"
        }
        return null
    }

    private val noise = Regex(
        """\b(official|music|video|audio|lyrics?|lyrical|visuali[sz]er|hd|hq|4k|full|song|mv|m/v|clip|remaster(ed)?|explicit|topic|vevo)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** a song's name with the YouTube clutter taken off: brackets, "official video", punctuation, case */
    fun norm(s: String): String = s.lowercase()
        .replace(Regex("""\[[^\]]*]|\([^)]*\)|【[^】]*】"""), " ")
        .substringBefore(" | ")
        .replace(noise, " ")
        .replace(Regex("""\b(ft|feat|featuring)\.?\b.*"""), " ")
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
        .trim().replace(Regex("""\s+"""), " ")

    private fun same(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        if (a == b) return true
        val (s, l) = if (a.length < b.length) a to b else b to a
        // "zikr niyam" inside "niyam zikr official" style names: every word of the shorter one appears in the longer one
        if (s.length >= 6) {
            val lw = l.split(' ').toSet()
            val sw = s.split(' ')
            if (sw.size >= 2 && sw.all { it in lw }) return true
        }
        return false
    }

    /** look for an earlier copy of this link or song; null when it's new */
    fun find(url: String, title: String?, uploader: String? = null): Hit? {
        val k = key(url)
        if (k != null) {
            Store.saved.value.firstOrNull { key(it.url) == k }?.let { return Hit("you grabbed this link before", it.title) }
            Store.jobs.value.firstOrNull { key(it.url) == k && it.state != JobState.FAILED && it.state != JobState.CANCELED }
                ?.let { return Hit("it's already in your download list", it.title) }
        } else {
            Store.saved.value.firstOrNull { it.url == url }?.let { return Hit("you grabbed this link before", it.title) }
        }
        val t = title?.takeIf { it.isNotBlank() && it != url } ?: return null
        val n = norm(t)
        val nu = uploader?.let { norm(it) }.orEmpty()
        Crate.tracks.value.firstOrNull { tr ->
            val (tt, ta) = Track.split(tr.title, tr.artist)
            same(norm(tt), n) || same(norm("$ta $tt"), n) || (nu.isNotBlank() && same(norm(tt), n.removePrefix(nu).trim()))
        }?.let { return Hit("a song with the same name is in your crate", it.title) }
        return null
    }

    /** groups of songs in the crate that look like the same song */
    fun inCrate(): List<List<Track>> {
        val groups = LinkedHashMap<String, MutableList<Track>>()
        for (tr in Crate.tracks.value) {
            val (tt, _) = Track.split(tr.title, tr.artist)
            val n = norm(tt)
            if (n.isBlank()) continue
            val hit = groups.keys.firstOrNull { same(it, n) } ?: n
            groups.getOrPut(hit) { mutableListOf() }.add(tr)
        }
        return groups.values.filter { it.size > 1 }
    }
}
