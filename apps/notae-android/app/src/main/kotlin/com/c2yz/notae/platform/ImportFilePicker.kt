package com.c2yz.notae.platform

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * The system open-file picker for an export file ("Import sets"). The chosen file is read on [Dispatchers.IO] and its
 * text reported; a cancelled picker reports nothing. A picker that cannot run, or a file that cannot be read, reports
 * the platform's message, as [FolderPicker] does. Create it before [activity] is started.
 */
class ImportFilePicker(
    private val activity: ComponentActivity,
    private val onRead: (text: String) -> Unit,
    private val onFailed: (detail: String) -> Unit,
) {
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::read)
    }

    /** Opens the picker on JSON files; some providers label a `.json` file as plain text or bytes, so those show too. */
    fun launch() {
        try {
            launcher.launch(arrayOf(JSON, "text/plain", "application/octet-stream"))
        } catch (error: ActivityNotFoundException) {
            onFailed(error.message ?: error.toString())
        }
    }

    private fun read(uri: Uri) {
        activity.lifecycleScope.launch(Dispatchers.IO) {
            readImport(activity.contentResolver, uri).fold(onRead) { error -> onFailed(error.message ?: error.toString()) }
        }
    }

    private companion object {
        const val JSON = "application/json"
    }
}

/** An export file is a few kilobytes; anything past this is not one, and reading it all could run Notae out of memory. */
internal const val MAX_IMPORT_BYTES = 16 * 1024 * 1024

/**
 * The file a received intent carries: the data of a `VIEW` (Open with) or the [Intent.EXTRA_STREAM] of a `SEND` (Share
 * to), when it is a `content:` URI; null for any other action or URI, and for an intent relaunched from Recents, whose
 * file was read when it first came.
 */
internal fun importUri(intent: Intent): Uri? {
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val uri = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }
    return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
}

private val LIBRARY_LINKS = setOf("/nutki", "/nutki-nightly")

/**
 * The library link a received intent opens, such as one scanned with the camera app: one of the manifest's App Links, as
 * another app can send any address straight to the activity. Null for anything else, and for an intent relaunched from
 * Recents.
 */
internal fun libraryLink(intent: Intent): String? {
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 || intent.action != Intent.ACTION_VIEW) return null
    val uri = intent.data ?: return null
    return uri.toString().takeIf { uri.scheme == "https" && uri.authority == "czyz.icu" && uri.path in LIBRARY_LINKS }
}

/** [readImport] of the file at [uri], blocking: call it on [Dispatchers.IO]. */
internal fun readImport(resolver: ContentResolver, uri: Uri): Result<String> = readImport(
    declaredLength = { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: UNKNOWN_LENGTH },
    open = { resolver.openInputStream(uri) ?: throw FileNotFoundException("cannot read $uri") },
)

/** What [android.content.res.AssetFileDescriptor.getLength] reports when the provider does not know the size. */
private const val UNKNOWN_LENGTH = -1L

/**
 * The text of the file [open] reads, or why it cannot be imported, without throwing: a file over [cap] bytes, by its
 * [declaredLength] when the provider knows it and by reading at most [cap] + 1 bytes either way, or any read error.
 */
internal fun readImport(declaredLength: () -> Long, open: () -> InputStream, cap: Int = MAX_IMPORT_BYTES): Result<String> =
    runCatching {
        val tooLarge = IOException("the file is larger than $cap bytes")
        if (declaredLength() > cap) throw tooLarge
        val bytes = ByteArrayOutputStream()
        open().use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer, 0, minOf(buffer.size, cap + 1 - bytes.size()))
                if (read < 0) break
                bytes.write(buffer, 0, read)
                if (bytes.size() > cap) throw tooLarge
            }
        }
        bytes.toString(Charsets.UTF_8.name())
    }
