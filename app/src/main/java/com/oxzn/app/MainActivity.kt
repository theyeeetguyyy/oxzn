package com.oxzn.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.oxzn.app.ui.OxRoot
import com.oxzn.app.ui.OxVm

class MainActivity : ComponentActivity() {
    private val vm: OxVm by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && handle(intent)) return
        setContent { OxRoot(vm) }
    }

    override fun onStop() {
        super.onStop()
        (application as OxznApp).maybeUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Returns true if the activity finished itself (instant share). */
    private fun handle(intent: Intent?): Boolean {
        intent ?: return false
        when (intent.action) {
            "com.oxzn.app.PASTE" -> { vm.archiveOpen = false; vm.settingsOpen = false; vm.pendingPaste = true; return false }
            "com.oxzn.app.ARCHIVE" -> { vm.settingsOpen = false; vm.archiveOpen = true; return false }
            "com.oxzn.app.PLAYER" -> { vm.settingsOpen = false; vm.archiveOpen = false; vm.crateOpen = false; vm.pickerOpen = false; if (vm.stage.value is com.oxzn.app.ui.Stage.Idle) vm.grabOpen = false; return false }
        }
        val raw = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return false
        val url = Links.extract(raw)
        if (url == null) {
            vm.say("no link in that share")
            return false
        }
        setIntent(Intent(this, MainActivity::class.java))
        if (intent.action == Intent.ACTION_SEND && vm.prefs.instantShare) {
            vm.instant(url)
            Toast.makeText(this, "oxzn: on it", Toast.LENGTH_SHORT).show()
            finish()
            return true
        }
        vm.archiveOpen = false
        vm.settingsOpen = false
        vm.take(url)
        return false
    }
}
