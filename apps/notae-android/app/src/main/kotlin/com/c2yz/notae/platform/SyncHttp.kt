package com.c2yz.notae.platform

import com.c2yz.notae.core.HttpRequest
import com.c2yz.notae.core.HttpResponse
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sends one of the sync core's requests and returns the server's answer, whatever its status: the core reads errors,
 * and a redirect is one of them. Redirects are never followed, so the bearer token goes only to the address the core
 * named. Only the user agent and the token go with it, and a body as JSON. Blocking: call it on `Dispatchers.IO`.
 *
 * @throws IOException when the server cannot be reached or does not answer in [TIMEOUT_MS].
 */
fun syncExchange(request: HttpRequest, userAgent: String): HttpResponse {
    val url = URL(request.url)
    if (url.protocol != "https" && url.protocol != "http") throw IOException("not a web address: ${url.protocol}")
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.requestMethod = request.method
        connection.setRequestProperty("Authorization", "Bearer ${request.bearer}")
        connection.setRequestProperty("User-Agent", userAgent)
        // The cap counts the bytes as sent, so a small compressed answer cannot grow past it.
        connection.setRequestProperty("Accept-Encoding", "identity")
        request.body?.let { body ->
            val bytes = body.encodeToByteArray()
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        // An error's body is in the error stream; an answer without a body has neither.
        val stream = if (status >= HttpURLConnection.HTTP_BAD_REQUEST) connection.errorStream else connection.inputStream
        val limit = if (status >= HttpURLConnection.HTTP_BAD_REQUEST) MAX_ERROR_BYTES else responseLimit()
        val body = try {
            stream?.use { readAtMost(it, limit).decodeToString() }.orEmpty()
        } catch (_: OutOfMemoryError) {
            throw IOException("the sync server's answer does not fit in memory")
        }
        return HttpResponse(status.toUShort(), body)
    } finally {
        connection.disconnect()
    }
}

/** The largest answer read from a sync server: a pull page of the server's 64 MiB chain, in hex, fits. */
internal const val MAX_RESPONSE_BYTES = 160 * 1024 * 1024

/** [MAX_RESPONSE_BYTES], but never more than an eighth of the heap, so the answer and its copies fit. */
internal fun responseLimit(): Int = minOf(MAX_RESPONSE_BYTES.toLong(), Runtime.getRuntime().maxMemory() / 8).toInt()

/** The largest error body read; the core only needs its short JSON reason. */
internal const val MAX_ERROR_BYTES = 64 * 1024

/** Reads [input] to its end, or throws [IOException] once it is longer than [limit] bytes. */
internal fun readAtMost(input: java.io.InputStream, limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return out.toByteArray()
        if (out.size() + read > limit) throw java.io.IOException("the sync server sent more than $limit bytes")
        out.write(buffer, 0, read)
    }
}
