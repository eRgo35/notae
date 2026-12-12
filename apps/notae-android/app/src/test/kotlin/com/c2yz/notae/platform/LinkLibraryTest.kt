package com.c2yz.notae.platform

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import java.net.URL
import java.security.MessageDigest

/** Downloading the library ZIP from its link, and deciding when to check and apply. */
@RunWith(RobolectricTestRunner::class)
class LinkLibraryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val servers = mutableListOf<HttpServer>()

    @After
    fun stop() = servers.forEach { it.stop(0) }

    private val zipBytes = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) + ByteArray(1000) { it.toByte() }

    /** A local server answering `/` with [handle]; its base URL. */
    private fun serve(handle: (com.sun.net.httpserver.HttpExchange) -> Unit): String {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> exchange.use(handle) }
        server.start()
        servers += server
        return "http://127.0.0.1:${server.address.port}/"
    }

    private fun send(exchange: com.sun.net.httpserver.HttpExchange, code: Int, body: ByteArray, vararg headers: Pair<String, String>) {
        headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
        exchange.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) exchange.responseBody.write(body)
    }

    private val into get() = File(temp.root, "link.zip")

    private fun reason(block: () -> Unit): LinkException.Reason = try {
        block()
        fail("expected a LinkException")
        error("unreachable")
    } catch (error: LinkException) {
        error.reason
    }

    @Test
    fun fetchesZipAndHashes() {
        val url = serve { send(it, 200, zipBytes, "ETag" to "\"a\"", "Last-Modified" to "Mon, 30 Nov 2026 18:50:10 GMT") }
        val result = downloadLink(url, null, null, into) as Download.Fetched
        assertEquals("\"a\"", result.etag)
        assertEquals("Mon, 30 Nov 2026 18:50:10 GMT", result.lastModified)
        val expected = MessageDigest.getInstance("SHA-256").digest(zipBytes).joinToString("") { "%02x".format(it) }
        assertEquals(expected, result.sha256)
        assertArrayEquals(zipBytes, result.file.readBytes())
    }

    @Test
    fun reportsProgressUpToTheWholeFile() {
        val big = zipBytes + ByteArray(600 * 1024)
        val url = serve { send(it, 200, big) }
        val seen = mutableListOf<Pair<Long, Long>>()
        downloadLink(url, null, null, into, onProgress = { read, total -> seen += read to total })
        assertTrue(seen.size >= 2)
        assertEquals(big.size.toLong() to big.size.toLong(), seen.last())
        assertTrue(seen.zipWithNext().all { (a, b) -> a.first <= b.first })
    }

    @Test
    fun sendsConditionalHeaders() {
        var seen: String? = null
        var since: String? = null
        val url = serve {
            seen = it.requestHeaders.getFirst("If-None-Match")
            since = it.requestHeaders.getFirst("If-Modified-Since")
            send(it, 304, ByteArray(0))
        }
        assertEquals(Download.NotModified, downloadLink(url, "\"a\"", "Mon, 30 Nov 2026 18:50:10 GMT", into))
        assertEquals("\"a\"", seen)
        assertEquals("Mon, 30 Nov 2026 18:50:10 GMT", since)
        assertFalse(into.exists())
    }

    @Test
    fun followsRedirectToAnotherHost() {
        val target = serve { send(it, 200, zipBytes) }
        val url = serve { send(it, 302, ByteArray(0), "Location" to target) }
        assertEquals(target, (downloadLink(url, null, null, into) as Download.Fetched).url)
    }

    @Test
    fun sendsTheLibraryKey() {
        var key: String? = null
        var agent: String? = null
        val url = serve {
            key = it.requestHeaders.getFirst(KEY_HEADER)
            agent = it.requestHeaders.getFirst("User-Agent")
            send(it, 200, zipBytes)
        }
        downloadLink(url, null, null, into, userAgent = "Notae/0.16.0", appKey = "k3y", keyHost = { true })
        assertEquals("k3y", key)
        assertEquals("Notae/0.16.0", agent)
    }

    @Test
    fun sendsNoKeyHeaderWithoutAKey() {
        var keyed = true
        val url = serve {
            keyed = it.requestHeaders.containsKey(KEY_HEADER)
            send(it, 200, zipBytes)
        }
        downloadLink(url, null, null, into, keyHost = { true })
        assertFalse(keyed)
    }

    @Test
    fun sendsNoKeyToAHostOutsideTheList() {
        var keyed = true
        val url = serve {
            keyed = it.requestHeaders.containsKey(KEY_HEADER)
            send(it, 200, zipBytes)
        }
        downloadLink(url, null, null, into, appKey = "k3y")
        assertFalse(keyed)
    }

    @Test
    fun keyHostsAreOnlyTheLibraryServersOverHttps() {
        assertTrue(isKeyHost(URL("https://files.c2yz.com/nutki.zip")))
        assertTrue(isKeyHost(URL("https://czyz.icu/nutki")))
        assertFalse(isKeyHost(URL("http://czyz.icu/nutki")))
        assertFalse(isKeyHost(URL("https://example.com/nutki.zip")))
        assertFalse(isKeyHost(URL("https://files.c2yz.com.example.com/nutki.zip")))
        assertFalse(isKeyHost(URL("http://127.0.0.1:8080/nutki.zip")))
        assertTrue(isKeyHost(URL("https://FILES.C2YZ.COM/nutki.zip")))
        assertTrue(isKeyHost(URL("https://czyz.icu:443/nutki")))
        assertFalse(isKeyHost(URL("https://czyz.icu:8443/nutki")))
        assertFalse(isKeyHost(URL("https://czyz.icu./nutki")))
        assertFalse(isKeyHost(URL("https://xczyz.icu/nutki")))
        assertFalse(isKeyHost(URL("https://files.c2yz.com@evil.example/nutki.zip")))
        assertFalse(isKeyHost(URL("https://evil.example@files.c2yz.com/nutki.zip")))
        // `https://evil.example\@files.c2yz.com/` (OkHttp, behind Android's HttpURLConnection, reads `\` as `/` and
        // connects to evil.example) is not tested here: the JVM's java.net.URL refuses it (a `\` in the user info). Where
        // a URL parses it, its user info is not null, which the case above refuses.
    }

    @Test
    fun keepsTheKeyAcrossARedirect() {
        var key: String? = null
        val files = serve {
            key = it.requestHeaders.getFirst(KEY_HEADER)
            send(it, 200, zipBytes)
        }
        var shortKey: String? = null
        val short = serve {
            shortKey = it.requestHeaders.getFirst(KEY_HEADER)
            send(it, 302, ByteArray(0), "Location" to files)
        }
        downloadLink(short, null, null, into, appKey = "k3y", keyHost = { true })
        assertEquals("k3y", shortKey)
        assertEquals("k3y", key)
    }

    @Test
    fun aRedirectToAnotherHostCarriesNoKey() {
        var keyed = true
        val elsewhere = serve {
            keyed = it.requestHeaders.containsKey(KEY_HEADER)
            send(it, 200, zipBytes)
        }
        var shortKey: String? = null
        val short = serve {
            shortKey = it.requestHeaders.getFirst(KEY_HEADER)
            send(it, 302, ByteArray(0), "Location" to elsewhere)
        }
        val shortPort = URL(short).port
        assertTrue(downloadLink(short, null, null, into, appKey = "k3y", keyHost = { it.port == shortPort }) is Download.Fetched)
        assertEquals("k3y", shortKey)
        assertFalse(keyed)
    }

    @Test
    fun tooManyRedirectsFails() {
        var url = serve { send(it, 200, zipBytes) }
        repeat(6) {
            val next = url
            url = serve { send(it, 302, ByteArray(0), "Location" to next) }
        }
        assertEquals(LinkException.Reason.HTTP, reason { downloadLink(url, null, null, into) })
    }

    @Test
    fun htmlBodyIsNotAZip() {
        val url = serve { send(it, 200, "<html>sign in</html>".toByteArray()) }
        assertEquals(LinkException.Reason.NOT_ZIP, reason { downloadLink(url, null, null, into) })
        assertFalse(into.exists())
        assertFalse(File(into.path + ".part").exists())
    }

    @Test
    fun serverErrorFails() {
        val url = serve { send(it, 500, "no".toByteArray()) }
        assertEquals(LinkException.Reason.HTTP, reason { downloadLink(url, null, null, into) })
    }

    @Test
    fun truncatedBodyFails() {
        val url = serve {
            it.sendResponseHeaders(200, zipBytes.size.toLong() * 2)
            it.responseBody.write(zipBytes)
            it.responseBody.flush()
            it.close()
        }
        try {
            downloadLink(url, null, null, into)
            fail("expected a failure")
        } catch (_: java.io.IOException) {
        }
        assertFalse(into.exists())
        assertFalse(File(into.path + ".part").exists())
    }

    @Test
    fun noSpaceFails() {
        val url = serve { send(it, 200, zipBytes) }
        assertEquals(LinkException.Reason.NO_SPACE, reason { downloadLink(url, null, null, into, usableSpace = { 0 }) })
        assertFalse(into.exists())
    }

    @Test
    fun rateLimitIsTryLaterAtTheServersTime() {
        val url = serve { send(it, 429, "slow down".toByteArray(), "Retry-After" to "120") }
        val before = System.currentTimeMillis()
        try {
            downloadLink(url, null, null, into)
            fail("expected a LinkException")
        } catch (error: LinkException) {
            assertEquals(LinkException.Reason.RATE_LIMITED, error.reason)
            assertTrue(error.retryAt in before + 120_000..System.currentTimeMillis() + 120_000)
        }
    }

    @Test
    fun retryAfterReadsSecondsOrADate() {
        val now = 1_796_165_824_000L // Tue, 01 Dec 2026 22:57:04 GMT
        assertEquals(now + 30_000, retryAt("30", now))
        assertEquals(now + 90_000, retryAt("Tue, 01 Dec 2026 22:58:34 GMT", now))
        // No time, or one Notae cannot read: a minute, the server's window.
        assertEquals(now + 60_000, retryAt(null, now))
        assertEquals(now + 60_000, retryAt("soon", now))
        // A date already past: the next check may run at once.
        assertEquals(now, retryAt("Tue, 01 Dec 2026 22:00:00 GMT", now))
        // Never longer than the hour between automatic checks.
        assertEquals(now + CHECK_INTERVAL_MS, retryAt("86400", now))
    }

    @Test
    fun oddRetryAfterValuesFallBackToTheDefault() {
        val now = 1_796_165_824_000L
        assertEquals(now + 60_000, retryAt("-5", now))
        assertEquals(now + 60_000, retryAt("", now))
        assertEquals(now + 60_000, retryAt("  ", now))
        assertEquals(now + CHECK_INTERVAL_MS, retryAt("9223372036854775807", now))
        assertEquals(now, retryAt("0", now))
    }

    @Test
    fun aStoredRetryTimeFarAheadIsIgnored() {
        val now = 1_000_000L
        assertTrue(retryPending(now, now + 1))
        assertTrue(retryPending(now, now + CHECK_INTERVAL_MS))
        assertFalse(retryPending(now, now))
        assertFalse(retryPending(now, now + CHECK_INTERVAL_MS + 1))
        // A clock that was two days ahead must not block the checks.
        assertTrue(shouldCheck(manual = true, now = now, checkedAt = 1, unmetered = true, retryAt = now + 2 * 24 * 60 * 60 * 1000L))
    }

    @Test
    fun offlineIsItsOwnReason() {
        assertEquals(LinkException.Reason.OFFLINE, reason { downloadLink("http://127.0.0.1:1/", null, null, into) })
    }

    @Test
    fun storeRoundTrip() {
        val store = LinkStore(ApplicationProvider.getApplicationContext())
        assertNull(store.load())
        val state = LinkState("https://czyz.icu/nutki", "\"a\"", null, "abc", 42L, retryAt = 99L)
        store.save(state)
        assertEquals(state, store.load())
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun checksAtMostHourlyAndOnlyOnWifiUnlessAsked() {
        val hour = CHECK_INTERVAL_MS
        assertTrue(shouldCheck(manual = true, now = 10, checkedAt = 10, unmetered = false))
        assertFalse(shouldCheck(manual = false, now = hour, checkedAt = 1, unmetered = true))
        assertTrue(shouldCheck(manual = false, now = hour + 1, checkedAt = 1, unmetered = true))
        assertFalse(shouldCheck(manual = false, now = hour + 1, checkedAt = 1, unmetered = false))
    }

    @Test
    fun noCheckBeforeTheServerAllowsOneNotEvenWhenAsked() {
        val hour = CHECK_INTERVAL_MS
        assertFalse(shouldCheck(manual = false, now = hour + 1, checkedAt = 1, unmetered = true, retryAt = hour + 2))
        assertFalse(shouldCheck(manual = true, now = hour + 1, checkedAt = 1, unmetered = true, retryAt = hour + 2))
        assertTrue(shouldCheck(manual = false, now = hour + 2, checkedAt = 1, unmetered = true, retryAt = hour + 2))
        assertTrue(shouldCheck(manual = true, now = hour + 2, checkedAt = 1, unmetered = false, retryAt = hour + 2))
    }

    @Test
    fun sameHashSkipsImport() {
        val fetched = Download.Fetched(into, "\"b\"", null, "abc", "https://czyz.icu/nutki")
        assertFalse(needsImport(fetched, "abc"))
        assertTrue(needsImport(fetched, "def"))
        assertTrue(needsImport(fetched, null))
    }

    @Test
    fun updateWaitsForViewerToClose() {
        val pending = PendingUpdate()
        val update = Waiting("https://czyz.icu/nutki", Download.Fetched(into, "\"b\"", null, "abc", "https://czyz.icu/nutki"))
        assertNull(pending.takeIfIdle(viewerOpen = false))
        pending.offer(update)
        assertTrue(pending.isWaiting())
        assertNull(pending.takeIfIdle(viewerOpen = true))
        assertEquals(update, pending.takeIfIdle(viewerOpen = false))
        assertFalse(pending.isWaiting())
        assertNull(pending.takeIfIdle(viewerOpen = false))
    }

    @Test
    fun clearingDropsTheWaitingFile() {
        into.writeBytes(zipBytes)
        val pending = PendingUpdate()
        pending.offer(Waiting("https://czyz.icu/nutki", Download.Fetched(into, null, null, "abc", "https://czyz.icu/nutki")))
        pending.clear()
        assertFalse(into.exists())
        assertNull(pending.takeIfIdle(viewerOpen = false))
    }

    @Test
    fun offeringANewUpdateDropsTheOldPatch() {
        val old = File(temp.root, "link-patch-1").apply { mkdirs(); File(this, "a.pdf").writeBytes(zipBytes) }
        val new = File(temp.root, "link-patch-2").apply { mkdirs() }
        val pending = PendingUpdate()
        pending.offer(Waiting("https://czyz.icu/nutki", Download.Patched(old, emptyList(), listOf("b.pdf"), null, null)))
        pending.offer(Waiting("https://czyz.icu/nutki", Download.Patched(new, emptyList(), listOf("c.pdf"), null, null)))
        assertFalse(old.exists())
        assertTrue(new.exists())
        pending.clear()
        assertFalse(new.exists())
    }

    @Test
    fun sendsOnlyNotaesNameAsUserAgent() {
        var agent: String? = null
        val url = serve {
            agent = it.requestHeaders.getFirst("User-Agent")
            send(it, 200, zipBytes)
        }
        downloadLink(url, null, null, into, userAgent = "Notae/0.13.0")
        assertEquals("Notae/0.13.0", agent)
    }

    @Test
    fun asksForTheFileUncompressed() {
        var encoding: String? = null
        val url = serve {
            encoding = it.requestHeaders.getFirst("Accept-Encoding")
            send(it, 200, zipBytes)
        }
        downloadLink(url, null, null, into)
        assertEquals("identity", encoding)
    }

    @Test
    fun aLinkNamesItsLibrary() {
        assertEquals("nutki", linkName("https://czyz.icu/nutki"))
        assertEquals("schola", linkName("https://c2yz.com/schola.zip"))
        assertEquals("c2yz.com", linkName("https://c2yz.com/"))
    }

    @Test
    fun ntzSuffixIsDroppedFromTheLibraryName() {
        assertEquals("schola", linkName("https://c2yz.com/schola.ntz"))
        assertEquals("schola", linkName("https://c2yz.com/schola.NTZ?dl=1"))
    }

    @Test
    fun onlyHttpsAddressesAreAccepted() {
        assertEquals("https://czyz.icu/nutki", linkAddress("czyz.icu/nutki"))
        assertEquals("https://c2yz.com/schola.zip", linkAddress(" https://c2yz.com/schola.zip "))
        assertNull(linkAddress("http://c2yz.com/schola.zip"))
        assertNull(linkAddress("ftp://x"))
        assertNull(linkAddress(""))
    }
}
