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
            val prefs = Prefs(this@OxznApp)
            // YouTube breaks old yt-dlp builds often, so refresh quietly every 3 days.
            val stale = System.currentTimeMillis() - prefs.lastUpdateCheck > 3L * 24 * 3600 * 1000
            if (Store.engineReady.value && prefs.autoUpdate && stale) {
                Engine.update(this@OxznApp, prefs.nightly)
            }
        }
    }
}
