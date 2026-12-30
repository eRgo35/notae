package com.c2yz.notae.core

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.AndroidViewModel
import android.net.Uri
import androidx.lifecycle.viewModelScope
import android.net.ConnectivityManager
import com.c2yz.notae.platform.Download
import com.c2yz.notae.platform.LinkException
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkState
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.platform.LinkStore
import com.c2yz.notae.platform.PendingUpdate
import com.c2yz.notae.platform.SafLibrary
import com.c2yz.notae.platform.Waiting
import com.c2yz.notae.platform.ZIP_LIBRARY_DIR
import com.c2yz.notae.platform.applyPatch
import com.c2yz.notae.platform.checkLinkIncremental
import com.c2yz.notae.platform.discard
import com.c2yz.notae.platform.downloadLink
import com.c2yz.notae.platform.linkName
import com.c2yz.notae.platform.needsImport
import com.c2yz.notae.platform.shouldCheck
import com.c2yz.notae.platform.sidecarWarning
import com.c2yz.notae.platform.ZipImport
import com.c2yz.notae.platform.ZipImportException
import com.c2yz.notae.platform.removeZipLibrary
import com.c2yz.notae.platform.repairZipLibrary
import com.c2yz.notae.platform.retryPending
import com.c2yz.notae.platform.unpackZipLibrary
import com.c2yz.notae.platform.withoutZipSuffix
import com.c2yz.notae.platform.zipLibraryHandle
import com.c2yz.notae.platform.KeystoreSecretBox
import com.c2yz.notae.platform.SecretBox
import com.c2yz.notae.platform.SyncSecretStore
import com.c2yz.notae.platform.appLanguage
import com.c2yz.notae.platform.syncExchange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.c2yz.notae.BuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Owns the Rust core, built over the app's files directory and the SAF library. The core pushes a
 * [Snapshot] after every change, from whichever thread made it; [snapshot] keeps the highest
 * revision, since deliveries from different threads can arrive out of order. Effects wait in
 * [effects] for the activity, so one asked for while the activity is being recreated is not lost.
 *
 * `dispatch`, `back` and `snapshot` never wait for platform work in the core, so the main thread
 * may call them.
 *
 * Blocking platform work (downloads, unpacking, sync requests) runs on [io]; a test passes a dispatcher it runs by hand,
 * a sync server in place of [exchange] and a [SecretBox] in place of the Keystore.
 */
class NotaeViewModel internal constructor(
    app: Application,
    private val io: CoroutineDispatcher,
    private val exchange: (HttpRequest) -> HttpResponse = { syncExchange(it, USER_AGENT) },
    secretBox: SecretBox = KeystoreSecretBox(),
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, Dispatchers.IO)

    private val flow = AtomicReference<MutableStateFlow<Snapshot>?>(null)

    /** Whether a snapshot with rows has come yet; the first one says which selection this process started with. */
    private val started = AtomicBoolean(false)
    private val restored = MutableStateFlow<String?>(null)

    /**
     * The selection the core brought back from before this process (process death, a force stop), until
     * [restoredSelectionHandled]: the first snapshot with rows holds it, as a selection needs its row. Any selection made
     * afterwards, by whatever action, is not one. A phone, which shows the selection as the details sheet, closes it.
     */
    val restoredSelection: StateFlow<String?> = restored.asStateFlow()

    fun restoredSelectionHandled() {
        restored.value = null
    }
    private val pendingEffects = Channel<Effect>(Channel.UNLIMITED)
    private val core = NotaeCore(app.filesDir.also(::repairZipLibrary).path, SafLibrary(app), Listener())

    /** The newest state. */
    val snapshot: StateFlow<Snapshot>

    private val linkStore = LinkStore(app)
    private val pendingUpdate = PendingUpdate()
    private val checking = AtomicBoolean(false)
    private val applying = AtomicBoolean(false)
    private val linkState = MutableStateFlow(linkStore.load()?.let { LinkStatus(it.url, it.checkedAt, LinkResult.UP_TO_DATE) })

    /** The link the library is kept up to date from, and how its last check went; null when there is none. */
    val link: StateFlow<LinkStatus?> = linkState.asStateFlow()

    /** Platform work the core asked for, in order, each delivered once. */
    val effects: Flow<Effect> = pendingEffects.receiveAsFlow()

    /** The export waiting for the save-file picker, kept here so it outlives the activity. */
    var pendingExport: String? = null

    init {
        // Snapshots pushed before the flow exists are older than this read; offering a second
        // read covers any pushed between the first and the flow's publication.
        val state = MutableStateFlow(core.snapshot())
        flow.set(state)
        offer(core.snapshot())
        snapshot = state.asStateFlow()
    }

    /**
     * The user's actions, one at a time in the order they came, off the main thread: an action that changes a store (a
     * star, a section, a set) writes and syncs its file, which must not hold up a frame. The snapshot follows through
     * the listener as for any other change.
     */
    private val actions = Executors.newSingleThreadExecutor { Thread(it, "notae-actions") }

    fun dispatch(action: Action) {
        if (!actions.isShutdown) actions.execute { core.dispatch(action) }
    }

    /**
     * Closes the innermost thing open; false when nothing is, and the app should go to the background. It waits for the
     * actions sent before it, so it closes what they opened.
     */
    fun back(): Boolean = actions.submit<Boolean> { core.back() }.get()

    /** Waits for the actions sent so far, for a test that reads the snapshot right after them. */
    @VisibleForTesting
    fun awaitActions() {
        actions.submit {}.get()
    }

    /** A folder was picked: it becomes the library, and the copy of an imported ZIP, if any, is no longer needed. */
    fun libraryRootPicked(displayName: String, handle: String) {
        stopUpdating()
        rescanOwed.set(false)
        core.libraryRootPicked(displayName, handle)
        val app = getApplication<Application>()
        viewModelScope.launch(io) { removeZipLibrary(app.filesDir) }
    }

    fun libraryRootPickFailed(detail: String) = core.libraryRootPickFailed(detail)

    fun fileWritten(error: String?) = core.fileWritten(error)

    fun importFileRead(text: String) = core.importFileRead(text)

    fun importFileFailed(detail: String) = core.importFileFailed(detail)

    fun pdfOpened(error: PdfOpenError?) = core.pdfOpened(error)

    private val zipState = MutableStateFlow<ZipImport?>(null)

    /** The ZIP import waiting for the user or being unpacked; kept here so it outlives the activity. */
    val zipImport: StateFlow<ZipImport?> = zipState.asStateFlow()

    /** A ZIP chosen in Notae: it becomes the library at once. */
    fun zipChosen(name: String, uri: Uri) = importZip(name, uri)

    /** A ZIP shared to or opened with Notae: asked about first when it would replace an open library. */
    fun zipReceived(name: String, uri: Uri) {
        // One import at a time: a second one would unpack into the same staging folder.
        if (busy()) return
        if (snapshot.value.screen is Screen.Setup) importZip(name, uri) else zipState.value = ZipImport.Confirm(name, uri)
    }

    fun confirmZip() {
        (zipState.value as? ZipImport.Confirm)?.let { importZip(it.name, it.uri) }
    }

    fun dismissZip() {
        if (!busy()) zipState.value = null
    }

    /**
     * Unpacks the ZIP at [uri] into Notae's storage on [io] and opens it as the library, named [name] without
     * its extension. Unpacked again into the same folder, it is the same library: its notes, sets and drawings stay.
     */
    private fun importZip(name: String, uri: Uri) {
        if (busy()) return
        stopUpdating()
        zipState.value = ZipImport.Unpacking(name)
        val app = getApplication<Application>()
        viewModelScope.launch(io) {
            zipState.value = try {
                val library = unpackZipLibrary({ app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("cannot read $uri") }, app.filesDir)
                rescanOwed.set(false)
                core.libraryRootPicked(withoutZipSuffix(name).ifEmpty { name }, zipLibraryHandle(app.filesDir))
                sidecarWarning(name, library)
            } catch (error: ZipImportException) {
                Log.w(TAG, "ZIP import failed: ${error.message}")
                ZipImport.Failed(error.reason, error.message)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "ZIP import failed", error)
                ZipImport.Failed(ZipImportException.Reason.UNREADABLE, error.message ?: error.toString())
            }
        }
    }

    /** One import at a time: a second one would unpack into the same staging folder. */
    private fun busy() = zipState.value.let { it is ZipImport.Unpacking || it is ZipImport.Downloading } || applying.get()

    /**
     * Downloads the ZIP behind [url] and makes it the library, as a chosen ZIP is; with [keepUpdated] Notae then
     * checks the link for a newer ZIP ([checkLink]).
     */
    fun downloadLink(url: String, keepUpdated: Boolean) {
        if (busy()) return
        val app = getApplication<Application>()
        val name = linkName(url)
        zipState.value = ZipImport.Downloading(name)
        viewModelScope.launch(io) {
            val file = File(app.cacheDir, "link.zip")
            zipState.value = try {
                val fetched = downloadLink(url, null, null, file, userAgent = USER_AGENT, onProgress = { read, total -> zipState.value = ZipImport.Downloading(name, read, total) }) as? Download.Fetched
                    ?: throw LinkException(LinkException.Reason.HTTP, "not modified, with nothing asked")
                zipState.value = ZipImport.Unpacking(name)
                val library = unpackZipLibrary({ fetched.file.inputStream() }, app.filesDir)
                rescanOwed.set(false)
                core.libraryRootPicked(name, zipLibraryHandle(app.filesDir))
                val now = System.currentTimeMillis()
                // An update from the link before is no longer wanted.
                pendingUpdate.clear()
                if (keepUpdated) {
                    linkStore.save(LinkState(url, fetched.etag, fetched.lastModified, fetched.sha256, now))
                    linkState.value = LinkStatus(url, now, LinkResult.UP_TO_DATE)
                } else {
                    stopUpdating()
                }
                // A short link names its file only once it is followed.
                listOf(url, fetched.url).firstNotNullOfOrNull { sidecarWarning(Uri.parse(it).lastPathSegment.orEmpty(), library) }
            } catch (error: LinkException) {
                Log.w(TAG, "link download failed: ${error.message}")
                ZipImport.LinkFailed(error.reason, url, keepUpdated)
            } catch (error: ZipImportException) {
                Log.w(TAG, "link import failed: ${error.message}")
                ZipImport.Failed(error.reason, error.message)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "link download failed", error)
                ZipImport.LinkFailed(LinkException.Reason.HTTP, url, keepUpdated)
            } finally {
                file.delete()
            }
        }
    }

    /**
     * Asks the link whether its ZIP changed: on the user's request ([manual]) at once, otherwise at most hourly and
     * only on an unmetered network. A changed ZIP is downloaded and waits until no score is open, then replaces the
     * library's files and the library is scanned again. A result for a link that was changed or forgotten meanwhile
     * is dropped.
     */
    fun checkLink(manual: Boolean) {
        val state = linkStore.load() ?: return
        // One downloaded update is enough until it is applied.
        if (pendingUpdate.isWaiting()) return
        // The library is half replaced while an update is applied: a check now would compare against that.
        if (applying.get()) return
        val app = getApplication<Application>()
        val unmetered = app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
        val started = System.currentTimeMillis()
        if (!shouldCheck(manual, started, state.checkedAt, unmetered, state.retryAt)) {
            // The server asked to wait: no request until then, and the user hears why.
            val pending = retryPending(started, state.retryAt)
            if (!checking.get()) {
                val shown = linkState.value
                if (manual && pending) linkState.value = LinkStatus(state.url, state.checkedAt, LinkResult.LATER)
                // The wait is over: the status from before it comes back.
                else if (!pending && shown?.url == state.url && shown.result == LinkResult.LATER) linkState.value = shown.copy(result = LinkResult.UP_TO_DATE)
            }
            return
        }
        if (!checking.compareAndSet(false, true)) return
        // What Settings showed before: a busy server keeps it.
        val before = linkState.value?.takeIf { it.url == state.url && it.result != LinkResult.CHECKING }?.result ?: LinkResult.UP_TO_DATE
        linkState.value = LinkStatus(state.url, state.checkedAt, LinkResult.CHECKING)
        viewModelScope.launch(io) {
            val now = System.currentTimeMillis()
            var waiting: Waiting? = null
            var limited = false
            val file = File.createTempFile("link-update", ".zip", app.cacheDir)
            // Its own folder per check: a patch waiting from an earlier one is never overwritten.
            val patchDir = File(app.cacheDir, "link-patch-${System.nanoTime()}")
            val result = try {
                val progress = { read: Long, total: Long ->
                    // Only while the link is still the one being checked.
                    if (linkState.value?.url == state.url) linkState.value = LinkStatus(state.url, state.checkedAt, LinkResult.CHECKING, read, total)
                }
                val library = File(app.filesDir, ZIP_LIBRARY_DIR)
                when (val download = checkLinkIncremental(state.url, state.etag, state.lastModified, library, patchDir, file, userAgent = USER_AGENT, onProgress = progress)) {
                    Download.NotModified -> {
                        saveIfCurrent(state.url) { it.copy(checkedAt = now) }
                        LinkResult.UP_TO_DATE
                    }
                    is Download.Patched -> if (download.changed.isNotEmpty() || download.removed.isNotEmpty()) {
                        waiting = Waiting(state.url, download)
                        LinkResult.WAITING
                    } else {
                        // The ZIP was rebuilt with the same scores.
                        saveIfCurrent(state.url) { it.copy(etag = download.etag, lastModified = download.lastModified, checkedAt = now) }
                        LinkResult.UP_TO_DATE
                    }
                    is Download.Fetched -> if (needsImport(download, state.sha256)) {
                        waiting = Waiting(state.url, download)
                        LinkResult.WAITING
                    } else {
                        saveIfCurrent(state.url) { it.copy(etag = download.etag, lastModified = download.lastModified, checkedAt = now) }
                        LinkResult.UP_TO_DATE
                    }
                }
            } catch (error: LinkException) {
                Log.w(TAG, "link check failed: ${error.message}")
                when (error.reason) {
                    LinkException.Reason.OFFLINE -> LinkResult.OFFLINE
                    LinkException.Reason.RATE_LIMITED -> {
                        // Not a failure: the library and the last check stand, and no check runs before the server's time.
                        saveIfCurrent(state.url) { it.copy(retryAt = error.retryAt) }
                        limited = true
                        if (manual) LinkResult.LATER else before
                    }
                    else -> LinkResult.FAILED
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "link check failed", error)
                LinkResult.FAILED
            } finally {
                checking.set(false)
                val kept = waiting?.update
                if (kept !is Download.Fetched) file.delete()
                if (kept !is Download.Patched) patchDir.deleteRecursively()
            }
            withContext(Dispatchers.Main) {
                // The user may have forgotten the link, or downloaded another, while this ran.
                if (linkStore.load()?.url != state.url) {
                    waiting?.update?.discard()
                    return@withContext
                }
                waiting?.let(pendingUpdate::offer)
                val failed = limited || result == LinkResult.OFFLINE || result == LinkResult.FAILED
                linkState.value = LinkStatus(state.url, if (failed) state.checkedAt else now, result)
                if (waiting != null) applyUpdateIfIdle(snapshot.value.viewer != null)
            }
        }
    }

    /** Saves [change] of the stored link, unless it is no longer [url]. */
    private fun saveIfCurrent(url: String, change: (LinkState) -> LinkState) {
        val current = linkStore.load() ?: return
        if (current.url == url) linkStore.save(change(current))
    }

    /** Forgets the link and any update it brought that waits; the scores it brought stay. */
    fun stopUpdating() {
        linkStore.clear()
        pendingUpdate.clear()
        linkState.value = null
    }

    /**
     * Unpacks a waiting update when no score is open and no import runs, then scans the library again. Called on the
     * main thread only, so it and an import cannot both start.
     */
    private fun applyUpdateIfIdle(viewerOpen: Boolean) {
        if (zipState.value != null || applying.get()) return
        val waiting = pendingUpdate.takeIfIdle(viewerOpen) ?: return
        val state = linkStore.load()
        if (state?.url != waiting.url) {
            waiting.update.discard()
            return
        }
        applying.set(true)
        val update = waiting.update
        val app = getApplication<Application>()
        viewModelScope.launch(io) {
            try {
                val now = System.currentTimeMillis()
                when (update) {
                    is Download.Fetched -> {
                        unpackZipLibrary({ update.file.inputStream() }, app.filesDir)
                        rescanAfterUpdate()
                        saveIfCurrent(state.url) { it.copy(etag = update.etag, lastModified = update.lastModified, sha256 = update.sha256, checkedAt = now) }
                    }
                    is Download.Patched -> {
                        try {
                            applyPatch(update, app.filesDir)
                        } finally {
                            // Files moved before a failure are already in the library.
                            rescanAfterUpdate()
                        }
                        // The library no longer matches one whole ZIP's hash.
                        saveIfCurrent(state.url) { it.copy(etag = update.etag, lastModified = update.lastModified, sha256 = null, checkedAt = now) }
                    }
                    Download.NotModified -> Unit
                }
                if (linkStore.load()?.url == state.url) linkState.value = LinkStatus(state.url, now, LinkResult.UPDATED)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "link update failed", error)
                linkState.value = LinkStatus(state.url, state.checkedAt, LinkResult.FAILED)
            } finally {
                update.discard()
                applying.set(false)
            }
        }
    }

    /**
     * Whether an applied update still waits for its rescan, which the core starts only when idle. Forgotten when another
     * library opens: its own first scan covers it, and the owed one would dismiss that scan's summary.
     */
    private val rescanOwed = AtomicBoolean(false)

    /** The rescan an applied update needs: at once when the core can take it, otherwise when it can ([rescanIfOwed]). */
    private fun rescanAfterUpdate() {
        rescanOwed.set(true)
        rescanIfOwed(snapshot.value)
    }

    /**
     * Sends the owed rescan when [shown] allows one: the core is idle, or shows a finished scan, whose banner is
     * dismissed first. A running scan or a failure the user has not seen keeps it waiting for a later snapshot.
     */
    private fun rescanIfOwed(shown: Snapshot) {
        val finished = shown.banner.message is StatusMessage.Finished
        if (!shown.rescanEnabled && !finished) return
        if (!rescanOwed.compareAndSet(true, false)) return
        // [shown] may be a moment old: an acknowledge the core rejects because the banner already went is harmless.
        if (finished) dispatch(Action.AcknowledgeOperation)
        dispatch(Action.Rescan)
    }

    /** The sync secret, kept sealed by the Keystore. Read and written in order, one at a time, on [secretIo]. */
    private val syncSecrets = SyncSecretStore(File(app.filesDir, "sync-secret.bin"), secretBox)
    private val secretIo = io.limitedParallelism(1)

    /** One sync round at a time: a request is answered before the next one, of this round or another, is asked for. */
    private val roundLock = Mutex()

    /** Sync back on from the kept secret, if any; every round waits for it. */
    private val resumed: Job = viewModelScope.launch(secretIo) {
        contained("reading the sync secret") {
            syncSecrets.load()?.let { core.syncResume(it.server, it.seedHex) }
        }
    }

    /** The round a local change asks for ([syncSoon]), waiting for more changes. */
    private var soon: Job? = null

    /** The 24 words of the sync code while sync is on, for the card. */
    fun syncWords(): String? = core.syncWords()

    /** The sync code as a QR matrix while sync is on, for the card. */
    fun syncQr(): QrMatrix? = core.syncQr()

    /** The open library's handle (its tree URI, or the unpacked ZIP's folder), null with none open. */
    fun libraryHandle(): String? = core.libraryHandle()

    /** Whether the open library was unpacked from a ZIP or a link into Notae's storage, not read from a folder. */
    fun zipLibraryOpen(): Boolean = core.libraryHandle() == zipLibraryHandle(getApplication<Application>().filesDir)

    /** Finds a Notae sync QR code in a grey camera frame; called on the camera's thread. */
    fun syncDecodeQr(gray: ByteArray, width: Int, height: Int): QrPayload? =
        core.syncDecodeQr(gray, width.toUInt(), height.toUInt())

    /** When a pull last asked the servers, on the clock that only counts up; null before the first. */
    private var askedAt: Long? = null

    /**
     * The library pulled down: a library from a link asks it for a newer ZIP, a folder is scanned; then sync runs. A pull
     * within [PULL_INTERVAL_MS] of the last one that asked the servers asks them nothing: that answer still stands.
     */
    fun refresh() {
        val now = SystemClock.elapsedRealtime()
        val ask = askedAt.let { it == null || now - it >= PULL_INTERVAL_MS }
        if (ask) askedAt = now
        if (linkStore.load() != null) {
            if (ask) checkLink(manual = true)
        } else if (!snapshot.value.banner.busy) {
            // A result still showing would hold the scan back.
            if (!snapshot.value.rescanEnabled) dispatch(Action.AcknowledgeOperation)
            dispatch(Action.Rescan)
        }
        if (ask) syncNow()
    }

    /** Sync now, on the user's request. */
    fun syncNow() {
        syncRound { core.syncStartRound(SyncTrigger.MANUAL) }
    }

    /** Notae came to the foreground: the core runs a round unless one ran in the last few minutes. */
    fun syncForeground() {
        syncRound { core.syncStartRound(SyncTrigger.FOREGROUND) }
    }

    /** Synced data changed: a round [SYNC_SOON_MS] after the last such change. Called on the main thread. */
    fun syncSoon() {
        soon?.cancel()
        soon = viewModelScope.launch {
            delay(SYNC_SOON_MS)
            syncRound { core.syncStartRound(SyncTrigger.LOCAL_CHANGE) }
        }
    }

    /**
     * Starts a chain on [server] and runs its first round. Completes when the round is over: null, or why it could not
     * begin (the round's own outcome is in the snapshot).
     */
    fun syncCreate(server: String): Deferred<SyncError?> = syncBegin { core.syncCreate(server) }

    /** Joins the chain of [words] on [server] and runs its first round; completes as [syncCreate] does. */
    fun syncJoin(server: String, words: String): Deferred<SyncError?> = syncBegin { core.syncJoin(server, words) }

    fun syncSetKinds(kinds: SyncKinds) {
        viewModelScope.launch(io) { core.syncSetKinds(kinds) }
    }

    /** Sync off on this device; the data stays, here and on the server. */
    fun syncLeave() {
        viewModelScope.launch(io) { core.syncLeave() }
    }

    /** Deletes the chain on the server, after any round that runs; sync then turns off. */
    fun syncDelete() {
        syncRound { core.syncDeleteChain() }
    }

    /** The core asked to keep the secret ([Effect.StoreSyncSecret]). */
    fun storeSyncSecret(server: String, seedHex: String) {
        viewModelScope.launch(secretIo) { contained("saving the sync secret") { syncSecrets.save(server, seedHex) } }
    }

    /** The core asked to forget the secret ([Effect.ForgetSyncSecret]). */
    fun forgetSyncSecret() {
        viewModelScope.launch(secretIo) { contained("forgetting the sync secret") { syncSecrets.forget() } }
    }

    private fun syncRound(begin: () -> Boolean) {
        viewModelScope.launch(io) { runRound(begin) }
    }

    private fun syncBegin(begin: () -> SyncError?): Deferred<SyncError?> = viewModelScope.async(io) {
        var error: SyncError? = null
        // Sync may be on by the time an earlier round is over: a second tap would put a new chain in place of the
        // first one's, which no device could then delete.
        runRound { snapshot.value.sync.phase == SyncPhase.OFF && begin().also { error = it } == null }
        error
    }

    /** Begins a round with [begin], once no other runs, then sends its requests until the core has none. */
    private suspend fun runRound(begin: () -> Boolean) {
        resumed.join()
        roundLock.withLock {
            if (!begin()) return
            while (true) {
                val request = core.syncNextRequest() ?: return
                val response = try {
                    exchange(request)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Any failure ends the round: one left waiting for an answer would block every later round.
                    Log.w(TAG, "sync request failed: $error")
                    core.syncTransportFailed(error.message ?: error.toString())
                    continue
                }
                core.syncHandleResponse(response)
            }
        }
    }

    /** Runs [block], logging what it throws: the secret's file and the Keystore may fail, and the app goes on. */
    private inline fun contained(what: String, block: () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "$what failed", error)
        }
    }

    init {
        // The core learns the language Notae shows, so the synced settings carry it; not a choice, so it wins no merge.
        dispatch(Action.SetLanguage(appLanguage(), chosen = false))
    }

    init {
        // After every property above exists: a downloaded update waits until no score is open, its rescan until the
        // core is idle.
        viewModelScope.launch {
            snapshot.collect {
                applyUpdateIfIdle(it.viewer != null)
                rescanIfOwed(it)
            }
        }
    }

    override fun onCleared() {
        pendingEffects.close()
        actions.shutdown()
        // Dropping the core joins its thread, which may be waiting for a platform call.
        thread(name = "notae-core-close") {
            actions.awaitTermination(ACTIONS_DRAIN_SECONDS, TimeUnit.SECONDS)
            core.close()
        }
    }

    private fun offer(next: Snapshot) {
        // Inside a set the first rows are its pieces, all missing until the library's own come.
        // Before the flow shows it, so the activity never sees the restored selection without knowing it is one.
        if (next.rows.any { !it.missing } && started.compareAndSet(false, true)) {
            restored.value = next.selection?.row?.selectionId
        }
        flow.get()?.update { shown -> if (next.revision > shown.revision) next else shown }
    }

    /** Called on the core's threads. Nothing may escape into Rust, where it would panic. */
    private inner class Listener : CoreListener {
        override fun onSnapshot(snapshot: Snapshot) = contained("snapshot") { offer(snapshot) }

        // The sync secret is kept here, not by the activity: a first round may end while the
        // app is in the background, and the secret must be saved before the process can die.
        override fun onEffect(effect: Effect) = contained("effect") {
            when (effect) {
                is Effect.StoreSyncSecret -> storeSyncSecret(effect.server, effect.seedHex)
                Effect.ForgetSyncSecret -> forgetSyncSecret()
                else -> pendingEffects.trySend(effect)
            }
        }

        private inline fun contained(what: String, block: () -> Unit) {
            try {
                block()
            } catch (error: Throwable) {
                Log.e(TAG, "dropped a $what from the core", error)
            }
        }
    }

    private companion object {
        /** How long a closing view model lets the queued actions finish, so their files are written. */
        const val ACTIONS_DRAIN_SECONDS = 5L

        /** How long a local change waits for more before they are synced together. */
        const val SYNC_SOON_MS = 5_000L

        /** How long after a pull asked the servers the next pull may ask them again. */
        const val PULL_INTERVAL_MS = 5_000L
        const val TAG = "Notae"

        /** All a link's server learns about the app: its name and version. */
        val USER_AGENT = "Notae/${BuildConfig.VERSION_NAME}"
    }
}
