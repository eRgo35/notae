package com.c2yz.notae.core

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.c2yz.notae.platform.SecretBox
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.io.IOException
import java.time.Duration

/**
 * The view model's sync rounds against a fake server in place of [com.c2yz.notae.platform.syncExchange]. The rounds run
 * on [ManualDispatcher], by hand on the test thread; the core answers each call at once, so the snapshot is current
 * after [ManualDispatcher.runAll]. The `SyncSoon` debounce waits on the main looper, advanced by hand.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SyncRoundTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val io = ManualDispatcher()
    private val store = ViewModelStore()
    private val requests = mutableListOf<String>()
    private val chains = mutableSetOf<String>()
    private var failWith: IOException? = null
    private var version = 0
    private lateinit var model: NotaeViewModel

    @Before
    fun start() {
        // The view model creates a core (OneSandbox.kt).
        assertOneSandbox()
        File(app.filesDir, "sync-state.json").delete()
        File(app.filesDir, "sync-secret.bin").delete()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = NotaeViewModel(app, io, ::server, PlainBox) as T
        }
        model = ViewModelProvider(store, factory)[NotaeViewModel::class.java]
        io.runAll()
    }

    @After
    fun stop() = store.clear()

    @Test
    fun round_loops_requests_until_none() {
        val created = model.syncCreate(SERVER)
        io.runAll()

        assertNull(runBlocking { created.await() })
        // The settings pushed, then the pull that ends the first round.
        assertEquals(listOf("POST", "GET"), requests)
        assertEquals(SyncPhase.ON, sync().phase)
        assertEquals(false, sync().running)

        requests.clear()
        model.syncNow()
        io.runAll()
        assertEquals(listOf("GET"), requests)
        assertNull(sync().lastError)
    }

    @Test
    fun a_pull_down_syncs() {
        model.syncCreate(SERVER)
        io.runAll()
        requests.clear()

        model.refresh()
        io.runAll()

        assertEquals(listOf("GET"), requests)
    }

    /** Pulled again and again, the servers are asked once every five seconds. */
    @Test
    fun pulls_in_quick_succession_ask_the_server_once() {
        model.syncCreate(SERVER)
        io.runAll()
        requests.clear()

        repeat(4) {
            model.refresh()
            io.runAll()
        }
        assertEquals(listOf("GET"), requests)

        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        model.refresh()
        io.runAll()
        assertEquals(listOf("GET", "GET"), requests)
    }

    /** Without sync, a pull does the rest and says nothing about sync. */
    @Test
    fun a_pull_down_without_sync_sends_nothing_and_shows_no_error() {
        model.refresh()
        io.runAll()

        assertEquals(emptyList<String>(), requests)
        assertEquals(SyncPhase.OFF, sync().phase)
        assertNull(sync().lastError)
    }

    @Test
    fun io_exception_reports_transport_failure() {
        failWith = IOException("no route to host")

        model.syncCreate(SERVER)
        io.runAll()

        assertEquals(listOf("POST"), requests)
        // A first round that fails turns sync back off.
        assertEquals(SyncPhase.OFF, sync().phase)
        assertEquals(SyncError.Offline("no route to host"), sync().lastError)
    }

    @Test
    fun two_creates_in_a_row_make_one_chain() {
        model.syncCreate(SERVER)
        model.syncCreate(SERVER)
        io.runAll()

        assertEquals(SyncPhase.ON, sync().phase)
        assertEquals(1, chains.size)
        assertEquals(listOf("POST", "GET"), requests)
    }

    @Test
    fun sync_soon_is_debounced_to_one_round() {
        model.syncCreate(SERVER)
        io.runAll()
        requests.clear()
        val main = shadowOf(Looper.getMainLooper())

        repeat(3) {
            model.syncSoon()
            main.idleFor(Duration.ofMillis(1_000))
            io.runAll()
        }
        main.idleFor(Duration.ofMillis(3_900))
        io.runAll()
        assertEquals(emptyList<String>(), requests)

        // Five seconds after the last change.
        main.idleFor(Duration.ofMillis(100))
        io.runAll()
        assertEquals(listOf("GET"), requests)
    }

    @Test
    fun off_core_makes_no_exchange() {
        model.syncNow()
        model.syncForeground()
        model.syncSoon()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000))
        io.runAll()

        assertEquals(emptyList<String>(), requests)
        assertEquals(SyncPhase.OFF, sync().phase)
    }

    private fun sync() = model.snapshot.value.sync

    /** A sync server that stores nothing: every pushed record is taken, and a pull brings none. */
    private fun server(request: HttpRequest): HttpResponse {
        requests += request.method
        chains += request.url.substringAfter("/v1/chains/").substringBefore('/')
        failWith?.let { throw it }
        return when (request.method) {
            "POST" -> {
                val records = JSONObject(checkNotNull(request.body)).getJSONArray("records")
                val results = JSONArray()
                for (i in 0 until records.length()) {
                    results.put(JSONObject().put("status", "ok").put("id", records.getJSONObject(i).getString("id")).put("version", ++version))
                }
                HttpResponse(200u, JSONObject().put("results", results).toString())
            }
            "GET" -> HttpResponse(200u, """{"records":[],"cursor":$version,"more":false}""")
            else -> HttpResponse(200u, "{}")
        }
    }

    /** Keeps the secret as it is: the Keystore exists only on a device. */
    private object PlainBox : SecretBox {
        override fun seal(plain: ByteArray) = plain

        override fun open(sealed: ByteArray) = sealed
    }

    private companion object {
        const val SERVER = "http://127.0.0.1:9"
    }
}
