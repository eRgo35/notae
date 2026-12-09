package com.c2yz.notae.platform

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The incremental check of a linked ZIP against a server that serves byte ranges as files.c2yz.com does. */
@RunWith(RobolectricTestRunner::class)
class ZipPatchCheckTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** A ZIP server: `If-None-Match`, single `Range` (`a-b` and `-n`) and `If-Range` as nginx reads it, with counters. */
    private inner class ZipServer(var zip: ByteArray, var etag: String = "\"1\"") {
        val lastModified = "Tue, 01 Dec 2026 22:57:04 GMT"
        val ifRanges = mutableListOf<String>()
        val keys = mutableListOf<String?>()
        var requests = 0
        var bodyBytes = 0L
        var ignoreRanges = false
        var answerDataWith: Int? = null
        var answerAllWith: Int? = null
        var retryAfter: String? = null
        var flipByteAt: Long? = null
        var newEtagAfterFirstRequest: String? = null
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> exchange.use(::handle) }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}/nutki"

        private fun handle(exchange: HttpExchange) {
            requests++
            keys += exchange.requestHeaders.getFirst(KEY_HEADER)
            if (requests == 2) newEtagAfterFirstRequest?.let { etag = it }
            exchange.responseHeaders.add("ETag", etag)
            exchange.responseHeaders.add("Last-Modified", lastModified)
            retryAfter?.let { exchange.responseHeaders.add("Retry-After", it) }
            answerAllWith?.let { code -> return exchange.sendResponseHeaders(code, -1) }
            if (exchange.requestHeaders.getFirst("If-None-Match") == etag) return exchange.sendResponseHeaders(304, -1)
            val range = exchange.requestHeaders.getFirst("Range")
            val ifRange = exchange.requestHeaders.getFirst("If-Range")?.also { ifRanges += it }
            // A weak ETag never matches If-Range; the date does.
            val current = ifRange == null || ifRange == lastModified || (ifRange == etag && !etag.startsWith("W/"))
            val data = flipByteAt?.let { at -> zip.copyOf().also { it[at.toInt()] = (it[at.toInt()].toInt() xor 0xFF).toByte() } } ?: zip
            if (range == null || ignoreRanges || !current) return send(exchange, 200, data)
            answerDataWith?.let { code -> if (!range.startsWith("bytes=-")) return exchange.sendResponseHeaders(code, -1) }
            val spec = range.removePrefix("bytes=")
            val (from, to) = if (spec.startsWith("-")) {
                (data.size - spec.drop(1).toLong()).coerceAtLeast(0) to data.size - 1L
            } else {
                spec.substringBefore('-').toLong() to spec.substringAfter('-').toLong().coerceAtMost(data.size - 1L)
            }
            exchange.responseHeaders.add("Content-Range", "bytes $from-$to/${data.size}")
            send(exchange, 206, data.copyOfRange(from.toInt(), to.toInt() + 1))
        }

        private fun send(exchange: HttpExchange, code: Int, body: ByteArray) {
            bodyBytes += body.size
            exchange.sendResponseHeaders(code, body.size.toLong())
            exchange.responseBody.write(body)
        }

        fun stop() = server.stop(0)
    }

    private val servers = mutableListOf<ZipServer>()

    @After
    fun stop() = servers.forEach(ZipServer::stop)

    private fun server(zip: ByteArray) = ZipServer(zip).also { servers += it }

    private val library get() = File(temp.root, "zip-library")
    private val patchDir get() = File(temp.root, "patch")
    private val into get() = File(temp.root, "link.zip")

    /** The library as a first download of [zip] leaves it. */
    private fun unpacked(zip: ByteArray) {
        library.mkdirs()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                File(library, entry.name).apply { parentFile?.mkdirs() }.writeBytes(input.readBytes())
            }
        }
    }

    private fun check(server: ZipServer, etag: String? = "\"0\"") =
        checkLinkIncremental(server.url, etag, null, library, patchDir, into)

    private fun scores(count: Int, size: Int, seed: Int = 0) = (0 until count).map { "%03d - Utwór.pdf".format(it) to bytes(it + seed, size) }

    private fun failsWithHttp(block: () -> Unit) {
        try {
            block()
            fail("expected a LinkException")
        } catch (error: LinkException) {
            assertEquals(LinkException.Reason.HTTP, error.reason)
        }
    }

    /** A ZIP of [entries] stored uncompressed, as `zip` keeps PDFs that do not shrink. */
    private fun storedZipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    compressedSize = data.size.toLong()
                    crc = CRC32().apply { update(data) }.value
                })
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** [zip] with [name]'s uncompressed size in the central directory set to [size]. */
    private fun withClaimedSize(zip: ByteArray, name: String, size: Int): ByteArray {
        val end = findEndRecord(zip)!!
        val buffer = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN)
        var at = end.cdOffset.toInt()
        repeat(end.entries) {
            val nameLength = buffer.getShort(at + 28).toInt()
            if (String(zip, at + 46, nameLength) == name) buffer.putInt(at + 24, size)
            at += 46 + nameLength + buffer.getShort(at + 30) + buffer.getShort(at + 32)
        }
        return zip
    }

    @Test
    fun unchangedZipIsNotModified() {
        val server = server(zipOf(*scores(3, 1000).toTypedArray()))
        unpacked(server.zip)
        assertEquals(Download.NotModified, check(server, etag = server.etag))
        assertEquals(1, server.requests)
    }

    @Test
    fun rebuiltZipDownloadsNothing() {
        val zip = zipOf(*scores(20, 50_000).toTypedArray())
        val server = server(zip)
        unpacked(zip)
        val result = check(server) as Download.Patched
        assertTrue(result.changed.isEmpty() && result.removed.isEmpty())
        assertTrue("requests: ${server.requests}", server.requests <= 2)
        assertTrue("bytes: ${server.bodyBytes}", server.bodyBytes <= 65_558)
    }

    @Test
    fun oneChangedScoreFetchesOnlyItsSpan() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[7] = it[7].first to bytes(99, 50_000) }
        val server = server(zipOf(*new.toTypedArray()))
        val result = check(server) as Download.Patched
        assertEquals(listOf(new[7].first), result.changed.map { it.name })
        assertArrayEquals(new[7].second, File(result.dir, new[7].first).readBytes())
        assertTrue("bytes: ${server.bodyBytes}", server.bodyBytes < 70_000 + 65_558)
    }

    @Test
    fun everyRequestOfAnIncrementalCheckCarriesTheKey() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[7] = it[7].first to bytes(99, 50_000) }
        val server = server(zipOf(*new.toTypedArray()))
        val result = checkLinkIncremental(server.url, "\"0\"", null, library, patchDir, into, appKey = "k3y", keyHost = { true })
        assertTrue(result is Download.Patched)
        assertTrue("requests: ${server.keys.size}", server.keys.size >= 2)
        assertEquals(List(server.keys.size) { "k3y" }, server.keys)
    }

    @Test
    fun theFullFallbackCarriesTheKey() {
        unpacked(zipOf(*scores(10, 10_000).toTypedArray()))
        val server = server(zipOf(*scores(10, 10_000, seed = 3).toTypedArray()))
        val result = checkLinkIncremental(server.url, "\"0\"", null, library, patchDir, into, appKey = "k3y", keyHost = { true })
        assertTrue(result is Download.Fetched)
        assertTrue("requests: ${server.keys.size}", server.keys.size >= 2)
        assertEquals(List(server.keys.size) { "k3y" }, server.keys)
    }

    @Test
    fun addedAndRemovedScores() {
        val old = scores(5, 1000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.drop(1) + ("600 - Asperges me.pdf" to bytes(50, 1000))
        val result = check(server(zipOf(*new.toTypedArray()))) as Download.Patched
        assertEquals(listOf("600 - Asperges me.pdf"), result.changed.map { it.name })
        assertEquals(listOf(old[0].first), result.removed)
    }

    @Test
    fun sidecarChangesAreFetched() {
        val old = scores(3, 1000) + (".notae/library.json" to "{\"v\":1}".toByteArray())
        unpacked(zipOf(*old.toTypedArray()))
        val new = scores(3, 1000) + (".notae/library.json" to "{\"v\":2}".toByteArray())
        val result = check(server(zipOf(*new.toTypedArray()))) as Download.Patched
        assertEquals(listOf(".notae/library.json"), result.changed.map { it.name })
        assertEquals("{\"v\":2}", File(result.dir, ".notae/library.json").readText())
    }

    @Test
    fun serverWithoutRangesFallsBackToFull() {
        val zip = zipOf(*scores(3, 1000).toTypedArray())
        unpacked(zipOf(*scores(3, 1000, seed = 5).toTypedArray()))
        val server = server(zip).apply { ignoreRanges = true }
        val result = check(server) as Download.Fetched
        assertArrayEquals(zip, result.file.readBytes())
    }

    @Test
    fun mostlyChangedFallsBackToFull() {
        unpacked(zipOf(*scores(10, 10_000).toTypedArray()))
        val zip = zipOf(*scores(10, 10_000, seed = 3).toTypedArray())
        assertTrue(check(server(zip)) is Download.Fetched)
    }

    @Test
    fun aMissingLibraryFallsBackToFull() {
        assertTrue(check(server(zipOf(*scores(3, 1000).toTypedArray()))) is Download.Fetched)
    }

    @Test
    fun aZipReplacedMeanwhileIsTheWholeDownload() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[3] = it[3].first to bytes(77, 50_000) }
        // The ZIP is replaced between the tail and the data request: the server answers the whole new file.
        val zip = zipOf(*new.toTypedArray())
        val server = server(zip).apply { newEtagAfterFirstRequest = "\"2\"" }
        val result = check(server) as Download.Fetched
        assertArrayEquals(zip, result.file.readBytes())
        assertEquals(2, server.requests)
        assertFalse(patchDir.exists())
    }

    @Test
    fun aWeakEtagAsksByDate() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[3] = it[3].first to bytes(77, 50_000) }
        val server = server(zipOf(*new.toTypedArray())).apply { etag = "W/\"1\"" }
        val result = check(server) as Download.Patched
        assertEquals(listOf(new[3].first), result.changed.map { it.name })
        assertEquals(listOf(server.lastModified), server.ifRanges)
    }

    @Test
    fun storedEntriesAreFetched() {
        val old = scores(10, 20_000)
        unpacked(storedZipOf(old))
        val new = old.toMutableList().also { it[4] = it[4].first to bytes(44, 20_000) }
        val result = check(server(storedZipOf(new))) as Download.Patched
        assertEquals(listOf(new[4].first), result.changed.map { it.name })
        assertArrayEquals(new[4].second, File(result.dir, new[4].first).readBytes())
    }

    @Test
    fun aCentralDirectoryBeyondTheTailHasItsOwnRequest() {
        // 400 long names: a central directory of about 100 KB, larger than the tail.
        val old = (0 until 400).map { "%03d - ".format(it) + "x".repeat(200) + ".pdf" to bytes(it, 100) }
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[5] = it[5].first to bytes(555, 100) }
        val server = server(zipOf(*new.toTypedArray()))
        val result = check(server) as Download.Patched
        assertEquals(listOf(new[5].first), result.changed.map { it.name })
        assertEquals(3, server.requests)
    }

    @Test
    fun aZipWithoutPdfsIsLeftToTheFullImport() {
        unpacked(zipOf(*scores(3, 1000).toTypedArray()))
        val zip = zipOf(".notae/library.json" to "{}".toByteArray())
        val result = check(server(zip)) as Download.Fetched
        assertArrayEquals(zip, result.file.readBytes())
    }

    @Test
    fun anEntryLargerThanItsSizeFails() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[3] = it[3].first to bytes(77, 50_000) }
        // The central directory claims entry 3 inflates to 1000 bytes: a deflate bomb is cut off there.
        val zip = withClaimedSize(zipOf(*new.toTypedArray()), new[3].first, 1000)
        failsWithHttp { check(server(zip)) }
        assertFalse(patchDir.exists())
    }

    @Test
    fun rateLimitedRangeIsTryLater() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[3] = it[3].first to bytes(77, 50_000) }
        val server = server(zipOf(*new.toTypedArray())).apply {
            answerDataWith = 429
            retryAfter = "30"
        }
        val before = System.currentTimeMillis()
        val error = rateLimited { check(server) }
        assertTrue(error.retryAt >= before + 30_000)
        assertFalse(patchDir.exists())
    }

    @Test
    fun rateLimitedFirstRequestIsTryLater() {
        val old = scores(5, 1_000)
        unpacked(zipOf(*old.toTypedArray()))
        val server = server(zipOf(*old.toTypedArray())).apply { answerAllWith = 429 }
        val before = System.currentTimeMillis()
        val error = rateLimited { check(server) }
        // No Retry-After: a minute.
        assertTrue(error.retryAt >= before + 60_000)
        assertEquals(1, server.requests)
        assertFalse(patchDir.exists())
    }

    @Test
    fun anotherErrorIsStillAFailure() {
        val old = scores(5, 1_000)
        unpacked(zipOf(*old.toTypedArray()))
        failsWithHttp { check(server(zipOf(*old.toTypedArray())).apply { answerAllWith = 503 }) }
    }

    private fun rateLimited(block: () -> Unit): LinkException = try {
        block()
        fail("expected a LinkException")
        error("unreachable")
    } catch (error: LinkException) {
        assertEquals(LinkException.Reason.RATE_LIMITED, error.reason)
        error
    }

    @Test
    fun corruptSpanFailsWithoutTouchingTheLibrary() {
        val old = scores(20, 50_000)
        unpacked(zipOf(*old.toTypedArray()))
        val new = old.toMutableList().also { it[3] = it[3].first to bytes(77, 50_000) }
        val zip = zipOf(*new.toTypedArray())
        val server = server(zip)
        // A byte in the middle of entry 3's compressed data.
        server.flipByteAt = 3L * (zip.size / 20) + 25_000
        failsWithHttp { check(server) }
        assertFalse(patchDir.exists())
    }

    @Test
    fun staysWithinFiveRequests() {
        val old = scores(60, 5_000)
        unpacked(zipOf(*old.toTypedArray()))
        // Four groups of changes: more spans than requests allowed, but well under the full-download share once merged.
        val changedAt = setOf(0, 1, 2, 20, 21, 22, 40, 41, 42, 59)
        val new = old.mapIndexed { i, (name, data) -> if (i in changedAt) name to bytes(1000 + i, 5_000) else name to data }
        val server = server(zipOf(*new.toTypedArray()))
        val result = check(server) as Download.Patched
        assertEquals(10, result.changed.size)
        assertTrue("requests: ${server.requests}", server.requests <= 5)
        result.changed.forEach { entry -> assertArrayEquals(new.first { it.first == entry.name }.second, File(result.dir, entry.name).readBytes()) }
    }
}
