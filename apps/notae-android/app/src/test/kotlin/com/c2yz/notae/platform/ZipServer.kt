package com.c2yz.notae.platform

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

/** A ZIP server: `If-None-Match`, single `Range` (`a-b` and `-n`) and `If-Range` as nginx reads it, with counters. */
internal class ZipServer(var zip: ByteArray, var etag: String = "\"1\"") {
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

    /** A path every other path redirects to. */
    var redirectTo: String? = null
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange -> exchange.use(::handle) }
        start()
    }
    val url = "http://127.0.0.1:${server.address.port}/nutki"

    private fun handle(exchange: HttpExchange) {
        redirectTo?.takeIf { it != exchange.requestURI.path }?.let {
            exchange.responseHeaders.add("Location", it)
            return exchange.sendResponseHeaders(302, -1)
        }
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

/** The header the apps used to send a library key in; they send none now, and the tests check that. */
internal const val KEY_HEADER = "X-Notae-Key"
