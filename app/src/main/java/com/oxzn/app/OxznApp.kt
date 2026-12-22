package com.oxzn.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OxznApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Store.load(this)
        Sfx.init(this)
        scope.launch {
            Engine.boot(this@OxznApp)
        }
        // Warm up (and sanity-check) the GPU visual engines off the main thread.
        scope.launch {
            val bad = com.oxzn.app.viz.Gpu.selfTest()
            android.util.Log.i("oxzn", "gpu engines ok=${com.oxzn.app.viz.Gpu.ok} broken=$bad")
        }
    }

    /**
     * YouTube breaks old yt-dlp builds often, so refresh quietly every 3 days,
     * but only once you've left the app and nothing is downloading, so an
     * update never sits in front of a link you just pasted.
     */
    fun maybeUpdate() {
        val prefs = Prefs(this)
        val stale = System.currentTimeMillis() - prefs.lastUpdateCheck > 3L * 24 * 3600 * 1000
        val busy = Store.jobs.value.any { it.state == JobState.QUEUED || it.state == JobState.RUNNING }
        if (Store.engineReady.value && prefs.autoUpdate && stale && !busy && !Store.updating.value) {
            scope.launch { Engine.update(this@OxznApp, prefs.nightly) }
        }
    }
}
