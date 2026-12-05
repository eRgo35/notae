package com.c2yz.notae

import android.app.ActivityManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.c2yz.notae.core.EffectHandler
import com.c2yz.notae.core.ImportStatus
import com.c2yz.notae.core.NotaeViewModel
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.platform.displayName
import com.c2yz.notae.platform.importUri
import com.c2yz.notae.platform.isZip
import com.c2yz.notae.platform.openUrl
import com.c2yz.notae.platform.readImport
import com.c2yz.notae.ui.settings.importStatusText
import com.c2yz.notae.ui.setup.ZipImportStatus
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app's only activity: draws the core's snapshots and carries out its effects, and reads a file opened with or shared
 * to Notae: a ZIP of scores becomes the library, anything else (a shared set, or a backup) goes to the core, which checks
 * what it is.
 */
class MainActivity : AppCompatActivity() {
    private val model: NotaeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Transparent, with no contrast scrim: a dialog's scrim must dim the navigation bar too (3-button navigation).
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        val effects = EffectHandler(this, model)
        val systemSendsHome = systemSendsHome()
        setContent {
            val snapshot by model.snapshot.collectAsState()
            val zipImport by model.zipImport.collectAsState()
            val link by model.link.collectAsState()
            val zip = ZipImports(
                zipImport,
                effects::pickZip,
                { url -> openUrl(this, url) },
                model::confirmZip,
                model::dismissZip,
                download = model::downloadLink,
                link = link,
                check = { model.checkLink(manual = true) },
                stopUpdating = model::stopUpdating,
            )
            NotaeTheme {
                Box {
                    NotaeNavDisplay(snapshot, onAction = model::dispatch, onBack = ::back, voiceAvailable = effects.voiceAvailable, zip = zip, systemSendsHome = systemSendsHome)
                    ZipImportStatus(zip)
                }
            }
        }
        // A recreated activity was handed the same intent again: its file was already read.
        if (savedInstanceState == null) receive(intent)
    }

    /** Each time Notae comes to the foreground: is there a newer ZIP behind the library's link? */
    override fun onStart() {
        super.onStart()
        model.checkLink(manual = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    /**
     * Reads the file [intent] carries, if any, on [Dispatchers.IO], as the Import sets picker does. The core reports the
     * outcome synchronously; a failure (unreadable, or not a Notae file) is also a toast, since Settings, which shows
     * it, may not be open.
     */
    private fun receive(intent: Intent) {
        val uri = importUri(intent) ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            // A ZIP of scores becomes the library; anything else is a shared set or a backup.
            if (isZip(contentResolver, uri)) {
                val name = displayName(contentResolver, uri)
                withContext(Dispatchers.Main) { model.zipReceived(name, uri) }
                return@launch
            }
            readImport(contentResolver, uri).fold(model::importFileRead) { error ->
                val detail = error.message ?: error.toString()
                Log.w(TAG, "received file read failed: $detail")
                model.importFileFailed(detail)
            }
            val failed = model.snapshot.value.settings.importStatus as? ImportStatus.Failed ?: return@launch
            withContext(Dispatchers.Main) {
                Toast.makeText(this@MainActivity, importStatusText(resources, failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Nothing left for the core to close: the app goes to the background (R19). Finishing would clear the view
     * model, and a relaunch would build a second core over the same index while the first one shuts down.
     */
    private fun back() {
        if (!model.back()) moveTaskToBack(true)
    }

    /**
     * Whether the system's own Back sends Notae to the background rather than finishing it: from Android 12, for the
     * root of a task started from the launcher. A task a shared or opened file started is not one, so there Notae keeps
     * taking Back ([back]).
     */
    private fun systemSendsHome(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !isTaskRoot) return false
        val base = getSystemService(ActivityManager::class.java)?.appTasks
            ?.firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo?.baseIntent ?: return false
        return base.action == Intent.ACTION_MAIN && base.hasCategory(Intent.CATEGORY_LAUNCHER)
    }

    private companion object {
        const val TAG = "Notae"
    }
}
