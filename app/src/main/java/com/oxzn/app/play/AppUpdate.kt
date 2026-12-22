package com.oxzn.app.play

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * oxzn updates itself from the GitHub Releases page: check, download the right APK for
 * this phone, then hand it to Android's installer (one tap). Works once the oxzn repo is public.
 */
object AppUpdate {
    private const val LATEST = "https://api.github.com/repos/theyeeetguyyy/oxzn/releases/latest"

    sealed class State {
        object Idle : State()
        object Checking : State()
        object UpToDate : State()
        data class Available(val tag: String, val url: String, val size: Long) : State()
        data class Downloading(val tag: String, val frac: Float) : State()
        data class Ready(val tag: String, val file: File) : State()
        data class Failed(val why: String) : State()
    }

    val state = MutableStateFlow<State>(State.Idle)

    private fun buildOf(tag: String) = tag.substringAfterLast('.').toIntOrNull() ?: 0

    fun current(ctx: Context): Int = runCatching {
        val v = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        v.substringAfterLast('.').toInt()
    }.getOrDefault(0)

    suspend fun check(ctx: Context, quiet: Boolean = false) = withContext(Dispatchers.IO) {
        if (!quiet) state.value = State.Checking
        try {
            val c = URL(LATEST).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "oxzn-updater")
            val code = c.responseCode
            if (code == 404) { state.value = if (quiet) State.Idle else State.Failed("oxzn is private on GitHub, so grab new versions from its Releases page"); return@withContext }
            if (code != 200) { state.value = if (quiet) State.Idle else State.Failed("GitHub said $code"); return@withContext }
            val o = JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
            val tag = o.getString("tag_name")
            val want = if (Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm64") == true) "oxzn-arm64.apk"
                else if (Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86_64") == true) "oxzn-x86_64.apk" else "oxzn-arm32.apk"
            val assets = o.getJSONArray("assets")
            var url: String? = null; var size = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name") == want) { url = a.getString("browser_download_url"); size = a.optLong("size") }
            }
            state.value = when {
                url == null -> if (quiet) State.Idle else State.Failed("no APK for this phone in $tag")
                buildOf(tag) <= current(ctx) -> if (quiet) State.Idle else State.UpToDate
                else -> State.Available(tag, url, size)
            }
        } catch (e: Throwable) {
            state.value = if (quiet) State.Idle else State.Failed("couldn't reach GitHub")
        }
    }

    suspend fun download(ctx: Context, a: State.Available) = withContext(Dispatchers.IO) {
        try {
            val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
            val out = File(dir, "oxzn-update.apk")
            var u = URL(a.url)
            var c: HttpURLConnection
            var hops = 0
            while (true) {
                c = u.openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "oxzn-updater")
                c.connectTimeout = 10000; c.readTimeout = 20000
                val code = c.responseCode
                if (code in 300..399 && hops++ < 5) { u = URL(u, c.getHeaderField("Location")); c.disconnect(); continue }
                if (code != 200) error("download failed ($code)")
                break
            }
            val total = c.contentLengthLong.takeIf { it > 0 } ?: a.size
            c.inputStream.use { ins ->
                out.outputStream().use { os ->
                    val buf = ByteArray(64 * 1024)
                    var got = 0L
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        os.write(buf, 0, n); got += n
                        if (total > 0) state.value = State.Downloading(a.tag, (got.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            state.value = State.Ready(a.tag, out)
        } catch (e: Throwable) {
            state.value = State.Failed(e.message ?: "download failed")
        }
    }

    /** hands the APK to Android's installer; the first time, Android asks to allow installs from oxzn */
    fun install(ctx: Context, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
