package com.c2yz.notae

import android.app.ActivityManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.EffectHandler
import com.c2yz.notae.core.ImportStatus
import com.c2yz.notae.core.NotaeViewModel
import com.c2yz.notae.core.QrPayload
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SyncError
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.nav.ReportCompactWindow
import com.c2yz.notae.nav.windowDetailsAsSheet
import com.c2yz.notae.platform.PdfPageSource
import com.c2yz.notae.platform.displayName
import com.c2yz.notae.platform.importUri
import com.c2yz.notae.platform.isZip
import com.c2yz.notae.platform.libraryLink
import com.c2yz.notae.platform.openUrl
import com.c2yz.notae.platform.readImport
import com.c2yz.notae.ui.settings.QrScanScreen
import com.c2yz.notae.ui.settings.SyncActions
import com.c2yz.notae.ui.settings.SyncJoinScannedDialog
import com.c2yz.notae.ui.settings.importStatusText
import com.c2yz.notae.ui.settings.syncErrorText
import com.c2yz.notae.ui.setup.ZipImportDialog
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeTheme
import java.io.FileNotFoundException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app's only activity: draws the core's snapshots and carries out its effects, and reads a file opened with or shared
 * to Notae: a ZIP of scores becomes the library, anything else (a shared set, or a backup) goes to the core, which checks
 * what it is. A library link opened in Notae is offered for download.
 */
class MainActivity : AppCompatActivity() {
    private val model: NotaeViewModel by viewModels()

    /** A library link opened in Notae, until the user downloads it or closes the dialog that shows it. */
    private var openedLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Transparent, with no contrast scrim: a dialog's scrim must dim the navigation bar too (3-button navigation).
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        val effects = EffectHandler(this, model)
        val systemSendsHome = systemSendsHome()
        setContent {
            val snapshot by model.snapshot.collectAsState()
            ReportCompactWindow(model::dispatch)
            val zipImport by model.zipImport.collectAsState()
            val link by model.link.collectAsState()
            // A phone, a phone on its side and a tablet under the two panes show the selection as the details sheet; one
            // restored from before the process died stays closed there.
            val sheet = windowDetailsAsSheet()
            val restored by model.restoredSelection.collectAsState()
            val selected = snapshot.selection?.row?.selectionId
            // Once: the two panes keep it, and so does the sheet once it is gone or another took its place. Keyed by the
            // banner too: while a result shows, Clear selection closes that first, so it is sent again after.
            LaunchedEffect(restored, selected, sheet, snapshot.banner) {
                val id = restored ?: return@LaunchedEffect
                // A snapshot from before the rows came cannot hold it yet.
                if (snapshot.rows.isEmpty()) return@LaunchedEffect
                if (sheet && selected == id) model.dispatch(Action.ClearSelection) else model.restoredSelectionHandled()
            }
            // Asked again whenever another library opens; the core knows its handle. Off the main thread, as the core's
            // lock may be held by a scan.
            val zipLibrary by produceState(false, snapshot.screen, snapshot.settings.libraryName) {
                value = withContext(Dispatchers.IO) { model.zipLibraryOpen() }
            }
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
                zipLibrary = zipLibrary,
            )
            var scanning by rememberSaveable { mutableStateOf(false) }
            // The scanned code waits in memory only (it is a secret) until the user confirms its server.
            var scanned by remember { mutableStateOf<QrPayload?>(null) }
            val sync = SyncActions(
                create = { server -> started(model.syncCreate(server)) },
                join = { server, words -> started(model.syncJoin(server, words)) },
                scan = { scanning = true },
                syncNow = model::syncNow,
                setKinds = model::syncSetKinds,
                turnOff = model::syncLeave,
                deleteOnServer = model::syncDelete,
            )
            NotaeTheme {
                NotaeNavDisplay(
                    snapshot,
                    onAction = model::dispatch,
                    onBack = ::back,
                    voiceAvailable = effects.voiceAvailable,
                    zip = zip,
                    systemSendsHome = systemSendsHome,
                    syncActions = sync,
                    syncWords = model::syncWords,
                    syncQr = model::syncQr,
                    // The details pane pages through the score from the open library (#160). The handle is asked off
                    // the main thread, as the core's lock may be held by a scan.
                    detailsPages = { path ->
                        val handle = withContext(Dispatchers.IO) { model.libraryHandle() }
                            ?: throw FileNotFoundException("no library is open")
                        PdfPageSource.open(contentResolver, handle, path)
                    },
                )
                openedLink?.let { link -> ZipImportDialog(zip, opened = link) { openedLink = null } }
                // The scanned code names its server; joining waits until the user has seen and confirmed it.
                scanned?.let { payload ->
                    SyncJoinScannedDialog(payload.server, onCancel = { scanned = null }) {
                        scanned = null
                        started(model.syncJoin(payload.server, payload.words))
                    }
                }
                if (scanning) {
                    QrScanScreen(
                        onPayload = { payload ->
                            scanning = false
                            scanned = payload
                        },
                        onCancel = { scanning = false },
                        onDenied = {
                            scanning = false
                            Toast.makeText(this, R.string.sync_camera_denied, Toast.LENGTH_LONG).show()
                        },
                        decode = model::syncDecodeQr,
                        backLabel = stringResource(if (snapshot.screen is Screen.Setup) R.string.sync_scan_back_welcome else R.string.sync_scan_back),
                    )
                }
            }
        }
        // A recreated activity was handed the same intent again: its file was already read.
        if (savedInstanceState == null) receive(intent)
    }

    /** Create and Join refuse a bad address or code at once; the snapshot does not carry that, so it is a toast. */
    private fun started(result: Deferred<SyncError?>) {
        lifecycleScope.launch {
            val error = result.await() ?: return@launch
            Toast.makeText(this@MainActivity, syncErrorText(resources, error), Toast.LENGTH_LONG).show()
        }
    }

    /** Each time Notae comes to the foreground: is there a newer ZIP behind the library's link, and a sync round. */
    override fun onStart() {
        super.onStart()
        model.checkLink(manual = false)
        model.syncForeground()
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
        libraryLink(intent)?.let {
            openedLink = it
            return
        }
        val uri = importUri(intent) ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            // A ZIP of scores becomes the library; anything else is a shared set or a backup.
            val name = displayName(contentResolver, uri)
            if (isZip(contentResolver, uri, name)) {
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
