package com.c2yz.notae.core

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.platform.LinkStore
import com.c2yz.notae.platform.ZIP_LIBRARY_DIR
import com.c2yz.notae.platform.ZipImport
import com.c2yz.notae.platform.ZipServer
import com.c2yz.notae.platform.bytes
import com.c2yz.notae.platform.zipOf
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowPausedLooper
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * The view model's link update flow (#81, #82) against a local server that serves byte ranges as files.c2yz.com does.
 * The view model's IO work runs on [ManualDispatcher], by hand on the test thread, so each step is deterministic; only
 * the core's snapshots arrive from its own threads, and those are awaited on the snapshot flow.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkUpdateTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val io = ManualDispatcher()
    private val store = ViewModelStore()
    private val servers = mutableListOf<ZipServer>()
    private lateinit var model: NotaeViewModel
    private lateinit var linkStore: LinkStore

    private val library get() = File(app.filesDir, ZIP_LIBRARY_DIR)

    /** The library's scores; each has its own contents. */
    private val names = (1..10).map { "%02d - Utwór.pdf".format(it) }

    private fun score(seed: Int) = "%PDF-1.4\n".toByteArray() + bytes(seed, 4_000)

    private val first = zipOf(*names.mapIndexed { i, name -> name to score(i) }.toTypedArray())

    @Before
    fun start() {
        // The view model creates a core (OneSandbox.kt).
        assertOneSandbox()
        linkStore = LinkStore(app)
        linkStore.clear()
        library.deleteRecursively()
        create()
    }

    private fun create() {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = NotaeViewModel(app, io) as T
        }
        model = ViewModelProvider(store, factory)[NotaeViewModel::class.java]
    }

    @After
    fun stop() {
        store.clear()
        servers.forEach(ZipServer::stop)
    }

    /** Inside a set the first rows are its pieces, missing until the library's own rows come. */
    @Test
    fun aSelectionInASetIsKnownAsRestoredAtTheNextStart() {
        linked(first)
        model.dispatch(Action.AddToSet(model.snapshot.value.rows.first().noteKey))
        awaitSnapshot("the checklist") { it.addToSet != null }
        model.dispatch(Action.AddToSetNewSet)
        model.dispatch(Action.SaveSetDialog("Adwent", null, null))
        awaitSnapshot("the set") { it.setCards.size == 1 }
        model.dispatch(Action.OpenSet(model.snapshot.value.setCards.single().id))
        awaitSnapshot("the open set") { it.setEntries.size == 1 }
        val piece = model.snapshot.value.rows.single().selectionId
        model.dispatch(Action.SelectScore(piece))
        awaitSnapshot("the details") { it.selection != null }
        store.clear()
        create()
        awaitSnapshot("the details again") { it.selection?.row?.selectionId == piece }
        assertEquals(piece, model.restoredSelection.value)
    }

    @Test
    fun aPullDownAsksTheLink() {
        val server = linked(first)
        server.zip = zipOf(*names.mapIndexed { i, name -> name to if (i == 2) score(99) else score(i) }.toTypedArray())
        server.etag = "\"2\""
        model.refresh()
        settle()
        assertEquals(LinkResult.UPDATED, model.link.value?.result)
    }

    /** Notae was killed while a new library replaced this one. */
    @Test
    fun aLibraryLeftAsideIsBackAtTheNextStart() {
        linked(first)
        store.clear()
        assertTrue(library.renameTo(File(app.filesDir, "$ZIP_LIBRARY_DIR.old")))
        create()
        assertTrue(File(library, names.first()).isFile)
    }

    @Test
    fun aRebuiltZipWithTheSameScoresSavesItsEtagAndIsUpToDate() {
        val server = linked(first)
        val before = checkNotNull(linkStore.load())
        server.etag = "\"2\""

        model.checkLink(manual = true)
        assertEquals(LinkResult.CHECKING, model.link.value?.result)
        settle()

        val status = checkNotNull(model.link.value)
        assertEquals(LinkResult.UP_TO_DATE, status.result)
        val after = checkNotNull(linkStore.load())
        assertEquals("\"2\"", after.etag)
        assertEquals(before.sha256, after.sha256)
        assertTrue(after.checkedAt >= before.checkedAt)
        assertEquals(after.checkedAt, status.checkedAt)
        // The download and the tail of the ZIP: the check reached the server, and nothing more was asked.
        assertEquals(2, server.requests)
        // The view model passes the app key on, which goes only to the library's own hosts: never to this one.
        assertEquals(listOf<String?>(null, null), server.keys)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun aPatchWaitsForTheOpenScoreThenIsAppliedAndRescanned() {
        val server = linked(first)
        val before = checkNotNull(linkStore.load())
        openScore()
        val changed = score(99)
        server.zip = zipOf(*(names.mapIndexed { i, name -> name to if (i == 2) changed else score(i) } + (ADDED to score(50))).toTypedArray())
        server.etag = "\"2\""

        model.checkLink(manual = true)
        settle()

        // The score stays open, and the library and the stored link stay as they were.
        assertEquals(LinkResult.WAITING, model.link.value?.result)
        assertArrayEquals(score(2), File(library, names[2]).readBytes())
        assertEquals(before, linkStore.load())
        assertEquals(1, patchFolders().size)

        closeScore()
        settle()

        assertEquals(LinkResult.UPDATED, model.link.value?.result)
        assertArrayEquals(changed, File(library, names[2]).readBytes())
        assertArrayEquals(score(50), File(library, ADDED).readBytes())
        val after = checkNotNull(linkStore.load())
        assertEquals("\"2\"", after.etag)
        assertEquals(server.lastModified, after.lastModified)
        // The library no longer matches one whole ZIP.
        assertNull(after.sha256)
        assertEquals(model.link.value?.checkedAt, after.checkedAt)
        assertEquals(emptyList<String>(), leftovers())
        awaitRows("the rescanned library") { ADDED in it }
    }

    @Test
    fun anUpdateAppliedUnderTheLastScansBannerDismissesItAndRescans() {
        val server = linked(first, dismissed = false)
        waitingAddition(server)

        closeScore()
        settle()

        assertEquals(LinkResult.UPDATED, model.link.value?.result)
        awaitRows("the rescanned library") { ADDED in it }
    }

    @Test
    fun anUpdateAppliedWhileAScanRunsIsRescannedAfterIt() {
        val server = linked(first)
        waitingAddition(server)
        // A scan that stops on hashing a score new to it, until the test lets it go on.
        val slow = File(library, "12 - Wolny.pdf").apply { writeBytes(score(60)) }
        val hashing = CountDownLatch(1)
        val resume = CountDownLatch(1)
        shadowOf(app.contentResolver).registerInputStreamSupplier(Uri.fromFile(slow.canonicalFile)) {
            hashing.countDown()
            resume.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            slow.inputStream()
        }
        model.dispatch(Action.Rescan)
        // Past listing the library: the scan cannot see the update's files.
        assertTrue(hashing.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))

        closeScore()
        settle()
        assertEquals(LinkResult.UPDATED, model.link.value?.result)
        assertTrue("the scan still runs", model.snapshot.value.banner.busy)

        resume.countDown()
        awaitRows("the rescanned library") { ADDED in it }
    }

    @Test
    fun anUpdateAppliedUnderAFailureKeepsItAndRescansAfterDismiss() {
        val server = linked(first)
        waitingAddition(server)
        failedScan()

        closeScore()
        settle()
        model.awaitActions()

        assertEquals(LinkResult.UPDATED, model.link.value?.result)
        assertTrue("the failure the user has not seen stays", model.snapshot.value.banner.failed)
        assertFalse(ADDED in model.snapshot.value.rows.map { it.relativePath })

        model.dispatch(Action.AcknowledgeOperation)
        awaitRows("the rescanned library") { ADDED in it }
    }

    @Test
    fun anotherLibraryOpeningForgetsAnOwedRescan() {
        val server = linked(first)
        waitingAddition(server)
        failedScan()
        closeScore()
        settle()
        assertTrue("the rescan is owed", model.snapshot.value.banner.failed)
        val others = (1..3).map { "Inny %02d.pdf".format(it) }
        val other = ZipServer(zipOf(*others.mapIndexed { i, name -> name to score(i + 30) }.toTypedArray())).also { servers += it }

        model.downloadLink(other.url, keepUpdated = true)
        settle()
        val opened = awaitSnapshot("the other library's scan") { snapshot ->
            snapshot.banner.message is StatusMessage.Finished && snapshot.rows.map { it.relativePath }.containsAll(others)
        }
        model.awaitActions()
        shadowOf(Looper.getMainLooper()).idle()
        model.awaitActions()

        // Its first scan's summary stays until the user dismisses it.
        assertEquals(opened.banner, model.snapshot.value.banner)
    }

    @Test
    fun anNtzWithoutASidecarWarns() {
        chosen("schola.ntz", first)
        assertEquals(ZipImport.NoSidecar, model.zipImport.value)
        // Nothing is refused, and the library is named without the suffix.
        awaitRows("the imported library") { it.containsAll(names) }
        assertEquals("schola", model.snapshot.value.settings.libraryName)

        model.dismissZip()
        assertNull(model.zipImport.value)
    }

    @Test
    fun anNtzLinkWithoutASidecarWarns() {
        val server = ZipServer(first).also { servers += it }
        model.downloadLink("${server.url}/schola.ntz?dl=1", keepUpdated = true)
        settle()

        assertEquals(ZipImport.NoSidecar, model.zipImport.value)
        assertEquals(LinkResult.UP_TO_DATE, model.link.value?.result)
        awaitRows("the imported library") { it.containsAll(names) }
    }

    /** A short link names no `.ntz` itself; the file it leads to does. */
    @Test
    fun aLinkRedirectedToAnNtzWithoutASidecarWarns() {
        val server = ZipServer(first).also { servers += it }
        server.redirectTo = "/scores/schola.ntz"
        model.downloadLink(server.url, keepUpdated = true)
        settle()

        assertEquals(ZipImport.NoSidecar, model.zipImport.value)
        awaitRows("the imported library") { it.containsAll(names) }
        assertEquals("nutki", model.snapshot.value.settings.libraryName)
    }

    @Test
    fun anNtzLinkRedirectedElsewhereWarnsToo() {
        val server = ZipServer(first).also { servers += it }
        server.redirectTo = "/blob/42"
        model.downloadLink("${server.url}/schola.ntz", keepUpdated = true)
        settle()

        assertEquals(ZipImport.NoSidecar, model.zipImport.value)
    }

    @Test
    fun anNtzWithASidecarDoesNot() {
        chosen("schola.ntz", zipOf(names[0] to score(0), ".notae/library.json" to "{\"version\":1,\"scores\":[]}".toByteArray()))
        assertNull(model.zipImport.value)
    }

    @Test
    fun aPlainZipWithoutASidecarDoesNot() {
        chosen("schola.zip", first)
        assertNull(model.zipImport.value)
    }

    /** Imports [zip] as a file called [name]. */
    private fun chosen(name: String, zip: ByteArray) {
        val uri = Uri.parse("content://downloads/$name")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { zip.inputStream() }
        model.zipChosen(name, uri)
        settle()
    }

    @Test
    fun forgettingTheLinkDiscardsTheWaitingPatch() {
        val server = linked(first)
        waitingPatch(server)

        model.stopUpdating()

        assertEquals(emptyList<File>(), patchFolders())
        assertNull(model.link.value)
        assertNull(linkStore.load())
        closeScore()
        settle()
        assertArrayEquals("not applied", score(2), File(library, names[2]).readBytes())
    }

    @Test
    fun changingTheLinkDiscardsTheWaitingPatch() {
        val server = linked(first)
        waitingPatch(server)
        val other = ZipServer(zipOf(*names.mapIndexed { i, name -> name to score(i + 20) }.toTypedArray())).also { servers += it }

        model.downloadLink(other.url, keepUpdated = true)
        settle()

        assertEquals(emptyList<File>(), patchFolders())
        assertEquals(other.url, linkStore.load()?.url)
        assertEquals(LinkResult.UP_TO_DATE, model.link.value?.result)
        assertArrayEquals(score(22), File(library, names[2]).readBytes())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun noCheckRunsWhileAnUpdateIsApplied() {
        val server = linked(first)
        waitingPatch(server)
        closeScore()
        // The apply has started and waits on the IO dispatcher.
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, io.pending)
        val requests = server.requests

        model.checkLink(manual = true)

        assertEquals("no check was started", 1, io.pending)
        assertEquals(LinkResult.WAITING, model.link.value?.result)
        settle()
        assertEquals(LinkResult.UPDATED, model.link.value?.result)
        assertEquals(requests, server.requests)
    }

    @Test
    fun anApplyThatFailsPartWayStillRescans() {
        val server = linked(first)
        val before = checkNotNull(linkStore.load())
        openScore()
        // The patch moves the added score, then the first, then fails on the second.
        val changed = names.mapIndexed { i, name -> name to if (i < 2) score(i + 70) else score(i) }
        server.zip = zipOf(*(listOf(ADDED to score(50)) + changed).toTypedArray())
        server.etag = "\"2\""
        model.checkLink(manual = true)
        settle()
        assertEquals(LinkResult.WAITING, model.link.value?.result)
        // A folder where the second score was: the move over it fails.
        File(library, names[1]).apply { delete(); mkdirs() }
        File(library, "${names[1]}/keep").writeText("x")

        closeScore()
        settle()

        val status = checkNotNull(model.link.value)
        assertEquals(LinkResult.FAILED, status.result)
        assertEquals(before.checkedAt, status.checkedAt)
        assertEquals("nothing saved", before, linkStore.load())
        assertArrayEquals("moved before the failure", score(70), File(library, names[0]).readBytes())
        assertEquals(emptyList<File>(), patchFolders())
        awaitRows("the rescanned library") { ADDED in it }
    }

    @Test
    fun anAutomaticCheckThatIsRateLimitedKeepsTheStatusAndSavesOnlyTheRetryTime() {
        val server = linked(first)
        // A failed check before: the status a busy server must not hide.
        server.answerAllWith = 500
        model.checkLink(manual = true)
        settle()
        assertEquals(LinkResult.FAILED, model.link.value?.result)
        // The hourly check is due, and the device is on Wi-Fi.
        unmetered()
        val due = checkNotNull(linkStore.load()).let { it.copy(checkedAt = it.checkedAt - 2 * 60 * 60 * 1000) }
        linkStore.save(due)
        server.answerAllWith = 429
        server.retryAfter = "120"
        val requests = server.requests

        val asked = System.currentTimeMillis()
        model.checkLink(manual = false)
        settle()

        assertEquals("the automatic check ran", requests + 1, server.requests)
        val status = checkNotNull(model.link.value)
        assertEquals(LinkResult.FAILED, status.result)
        assertEquals(due.checkedAt, status.checkedAt)
        val after = checkNotNull(linkStore.load())
        assertTrue("retryAt ${after.retryAt}", after.retryAt in asked + 120_000..System.currentTimeMillis() + 120_000)
        assertEquals(due.copy(retryAt = after.retryAt), after)
    }

    @Test
    fun aManualCheckThatIsRateLimitedShowsLaterAndTheNextAsksNothingBeforeTheRetryTime() {
        val server = linked(first)
        val before = checkNotNull(linkStore.load())
        server.answerAllWith = 429
        server.retryAfter = "120"

        model.checkLink(manual = true)
        settle()

        assertEquals(LinkStatus(before.url, before.checkedAt, LinkResult.LATER), model.link.value)
        val limited = checkNotNull(linkStore.load())
        assertTrue(limited.retryAt > System.currentTimeMillis())
        assertEquals(before.copy(retryAt = limited.retryAt), limited)
        val requests = server.requests

        // The user asks again; the server asked to wait.
        server.answerAllWith = null
        model.checkLink(manual = true)
        settle()

        assertEquals(requests, server.requests)
        assertEquals(LinkStatus(before.url, before.checkedAt, LinkResult.LATER), model.link.value)
        assertEquals(limited, linkStore.load())
    }

    /**
     * A library downloaded from a new server of [zip], kept up to date from it and scanned; [dismissed], the banner with
     * the scan's outcome too, as the core starts a rescan only then.
     */
    private fun linked(zip: ByteArray, dismissed: Boolean = true): ZipServer {
        val server = ZipServer(zip).also { servers += it }
        model.downloadLink(server.url, keepUpdated = true)
        settle()
        assertNull(model.zipImport.value)
        assertEquals(LinkResult.UP_TO_DATE, model.link.value?.result)
        // Opening the library scans it, and the scan's outcome waits in the banner.
        awaitSnapshot("the scanned library") { snapshot ->
            snapshot.banner.message is StatusMessage.Finished && snapshot.rows.map { it.relativePath }.containsAll(names)
        }
        if (dismissed) {
            model.dispatch(Action.AcknowledgeOperation)
            awaitSnapshot("the banner dismissed") { it.rescanEnabled }
        }
        return server
    }

    /** A patch changing the third score, downloaded while a score is open and waiting for it to close. */
    private fun waitingPatch(server: ZipServer) {
        openScore()
        server.zip = zipOf(*names.mapIndexed { i, name -> name to if (i == 2) score(99) else score(i) }.toTypedArray())
        server.etag = "\"2\""
        model.checkLink(manual = true)
        settle()
        assertEquals(LinkResult.WAITING, model.link.value?.result)
        assertEquals(1, patchFolders().size)
    }

    private fun unmetered() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val wifi = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED)
        shadowOf(connectivity).setActiveNetworkInfo(wifi)
        assertFalse(connectivity.isActiveNetworkMetered)
    }

    /** Fails a scan on a folder it cannot list, leaving the failure in the banner. */
    private fun failedScan() {
        val locked = File(library, "Zamknięte").apply { mkdirs() }
        try {
            locked.setReadable(false, false)
            locked.setExecutable(false, false)
            // As root every folder can be listed.
            assumeFalse("permissions are not enforced", locked.canRead())
            model.dispatch(Action.Rescan)
            awaitSnapshot("the failed scan") { it.banner.failed }
        } finally {
            locked.setReadable(true, false)
            locked.setExecutable(true, false)
            locked.delete()
        }
    }

    /** An update adding a score, downloaded while a score is open and waiting for it to close. */
    private fun waitingAddition(server: ZipServer) {
        openScore()
        server.zip = zipOf(*(names.mapIndexed { i, name -> name to score(i) } + (ADDED to score(50))).toTypedArray())
        server.etag = "\"2\""
        model.checkLink(manual = true)
        settle()
        assertEquals(LinkResult.WAITING, model.link.value?.result)
    }

    private fun openScore() {
        val row = model.snapshot.value.rows.first()
        model.dispatch(Action.OpenPdf(row.relativePath, row.noteKey, null))
        awaitSnapshot("the viewer") { it.viewer != null }
        settle()
    }

    /**
     * Closes the score and, when an update waits for that, returns once its apply is queued: the core's thread shows the
     * snapshot a moment before it wakes the view model's collector, so an idle main looper alone does not mean it ran.
     */
    private fun closeScore() {
        val waiting = model.link.value?.result == LinkResult.WAITING
        model.dispatch(Action.CloseViewer)
        awaitSnapshot("the viewer closed") { it.viewer == null }
        if (waiting) awaitMain("the update to start") { io.pending > 0 }
    }

    /** Runs the view model's IO work and the main looper until neither has anything left. */
    private fun settle() {
        do {
            shadowOf(Looper.getMainLooper()).idle()
        } while (io.runAll())
    }

    /**
     * Waits for a snapshot satisfying [done]. The core pushes them from its own threads; the view model's own reaction to
     * one (an update applied, a rescan sent) runs on the main looper on the way.
     */
    private fun awaitSnapshot(what: String, done: (Snapshot) -> Boolean): Snapshot {
        var shown = model.snapshot.value
        awaitMain(what) {
            shown = model.snapshot.value
            done(shown)
        }
        return shown
    }

    /**
     * Runs the main looper until [done]. It waits for the looper's next task, not for the next snapshot: a snapshot is
     * readable a moment before the view model's collector is posted, and a wait for a newer one would keep this thread
     * from ever running that collector. Every snapshot posts it, so none is missed.
     */
    private fun awaitMain(what: String, done: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper()) as ShadowPausedLooper
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        main.idle()
        while (!done()) {
            val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (left <= 0) throw AssertionError("timed out waiting for $what; last snapshot: ${model.snapshot.value}")
            main.poll(left)
            main.idle()
        }
    }

    private fun awaitRows(what: String, done: (List<String>) -> Boolean) =
        awaitSnapshot(what) { snapshot -> done(snapshot.rows.map { it.relativePath }) }

    private fun patchFolders(): List<File> = app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("link-patch-") }

    /** What a check or an update left in the cache. */
    private fun leftovers(): List<String> = app.cacheDir.list().orEmpty().filter { it.startsWith("link") }

    private companion object {
        const val ADDED = "11 - Nowy.pdf"
        const val TIMEOUT_MS = 30_000L
    }
}

/** Runs what is dispatched to it only when [runAll] is called, on the caller's thread. */
internal class ManualDispatcher : CoroutineDispatcher() {
    private val tasks = ConcurrentLinkedQueue<Runnable>()

    val pending get() = tasks.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks += block
    }

    /** Runs the tasks waiting and those they dispatch; whether there were any. */
    fun runAll(): Boolean {
        var ran = false
        while (true) {
            val task = tasks.poll() ?: return ran
            task.run()
            ran = true
        }
    }
}
