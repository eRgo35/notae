package com.c2yz.notae.core

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.c2yz.notae.platform.FolderPicker
import com.c2yz.notae.platform.ImportFilePicker
import com.c2yz.notae.platform.PdfOpener
import com.c2yz.notae.platform.SetSharer
import com.c2yz.notae.platform.VoiceSearch
import com.c2yz.notae.platform.displayName
import com.c2yz.notae.platform.openUrl
import com.c2yz.notae.platform.pdfOpenFailure
import com.c2yz.notae.platform.pdfShareIntent
import com.c2yz.notae.platform.setAppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Carries out the core's [Effect]s for [activity] and reports each outcome back through [model].
 * Pickers, the viewer, the browser and the share sheet start on the main thread; file and folder walks run on [Dispatchers.IO].
 * Create it in `onCreate`: its activity-result launchers must be registered before the activity
 * is started. It handles effects while the activity is started; the rest wait in the view model.
 */
class EffectHandler(private val activity: AppCompatActivity, private val model: NotaeViewModel) {
    private val folderPicker = FolderPicker(
        activity,
        onPicked = model::libraryRootPicked,
        onFailed = { detail ->
            Log.w(TAG, "folder picker failed: $detail")
            model.libraryRootPickFailed(detail)
        },
    )
    private val voiceSearch = VoiceSearch(activity) { phrase -> model.dispatch(Action.SearchChanged(phrase)) }

    /** Whether Search shows the microphone: a recognizer is installed, until one fails to start (as 0.3.0 hides it). */
    var voiceAvailable by mutableStateOf(voiceSearch.isAvailable())
        private set
    private val pdfOpener = PdfOpener(activity)
    private val setSharer = SetSharer(activity)
    private val exportFile = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(JSON),
    ) { uri -> uri?.let(::writeExport) }
    private val importPicker = ImportFilePicker(
        activity,
        onRead = model::importFileRead,
        onFailed = { detail ->
            Log.w(TAG, "import file picker failed: $detail")
            model.importFileFailed(detail)
        },
    )

    private val zipPicker = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        activity.lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { displayName(activity.contentResolver, uri) }
            model.zipChosen(name, uri)
        }
    }

    /** The open-file picker on ZIP files, for "Import scores from a ZIP"; a cancelled picker does nothing. */
    fun pickZip() {
        try {
            zipPicker.launch(ZIP_TYPES)
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "no file picker: ${error.message}")
        }
    }

    init {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.effects.collect(::handle)
            }
        }
    }

    private fun handle(effect: Effect) {
        when (effect) {
            is Effect.PickLibraryRoot -> folderPicker.launch(effect.initialUri)
            is Effect.OpenPdf -> openPdf(effect.uri, effect.relativePath)
            Effect.StartVoiceSearch -> if (!voiceSearch.start()) {
                Log.w(TAG, "no speech recognizer could start")
                voiceAvailable = false
            }
            is Effect.WriteExport -> {
                model.pendingExport = effect.json
                exportFile.launch(effect.suggestedName)
            }
            is Effect.OpenUrl -> openUrl(activity, effect.url)
            Effect.PickImportFile -> importPicker.launch()
            is Effect.ShareSet -> shareSet(effect.fileName, effect.json, effect.text)
            is Effect.ShareScores -> shareScores(effect.uri, effect.relativePaths)
            Effect.SyncSoon -> model.syncSoon()
            // Handled by the view model as they arrive.
            is Effect.StoreSyncSecret, Effect.ForgetSyncSecret -> Unit
            // A language pulled from another device.
            is Effect.ApplyLanguage -> setAppLanguage(effect.tag)
        }
    }

    private fun openPdf(treeUri: String, relativePath: String) {
        activity.lifecycleScope.launch {
            val error = try {
                val document = withContext(Dispatchers.IO) { pdfOpener.find(treeUri, relativePath) }
                pdfOpener.open(document)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                pdfOpenFailure(error)
            }
            model.pdfOpened(error)
        }
    }

    private fun shareSet(fileName: String, json: String, text: String) {
        activity.lifecycleScope.launch {
            try {
                setSharer.share(fileName, json, text)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "sharing the set failed", error)
            }
        }
    }

    /**
     * Shares the library's PDFs at [relativePaths] below [treeUri] (the selection bar's Share): each found as Open finds
     * one, a folder library's through its documents provider and a ZIP or link library's through Notae's own, off the
     * main thread; then the chooser. A failure is only logged, as a set's share is.
     */
    private fun shareScores(treeUri: String, relativePaths: List<String>) {
        activity.lifecycleScope.launch {
            try {
                val documents = withContext(Dispatchers.IO) { relativePaths.map { pdfOpener.find(treeUri, it) } }
                if (documents.isNotEmpty()) activity.startActivity(Intent.createChooser(pdfShareIntent(documents), null))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "sharing the scores failed", error)
            }
        }
    }

    private fun writeExport(uri: Uri) {
        val json = model.pendingExport
        model.pendingExport = null
        activity.lifecycleScope.launch(Dispatchers.IO) {
            val error = try {
                checkNotNull(json) { "the export was lost while the file picker was open" }
                val stream = activity.contentResolver.openOutputStream(uri, "wt")
                    ?: throw FileNotFoundException("cannot write $uri")
                stream.use { it.write(json.toByteArray()) }
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error.message ?: error.toString()
            }
            model.fileWritten(error)
        }
    }

    private companion object {
        const val TAG = "Notae"
        const val JSON = "application/json"

        /** Some providers label a downloaded ZIP as bytes; anything that is not one fails as "not a ZIP". */
        val ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
    }
}
