package com.c2yz.notae.platform

import com.c2yz.notae.core.HttpRequest
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetSocketAddress

/** Sync's own request path against local servers (as [ZipServer]): the bearer, the body, no redirects followed. */
class SyncHttpTest {
    private val servers = mutableListOf<SyncServer>()

    private fun server(answer: (SyncServer.Seen) -> Triple<Int, String, Map<String, String>>) = SyncServer(answer).also(servers::add)

    @After
    fun stop() = servers.forEach(SyncServer::stop)

    @Test
    fun sends_bearer_and_body() {
        val server = server { Triple(200, """{"results":[]}""", emptyMap()) }

        val response = syncExchange(HttpRequest("POST", "${server.url}/v1/chains/c/records", "tok", """{"records":[]}"""), "Notae/1.0")

        assertEquals(200, response.status.toInt())
        assertEquals("""{"results":[]}""", response.body)
        val seen = server.seen.single()
        assertEquals("POST", seen.method)
        assertEquals("/v1/chains/c/records", seen.path)
        assertEquals("Bearer tok", seen.authorization)
        assertEquals("Notae/1.0", seen.userAgent)
        assertEquals("application/json", seen.contentType)
        assertEquals("""{"records":[]}""", seen.body)
    }

    @Test
    fun does_not_follow_redirects_and_sends_no_token_elsewhere() {
        val elsewhere = server { Triple(200, "{}", emptyMap()) }
        val server = server { Triple(302, "", mapOf("Location" to "${elsewhere.url}/stolen")) }

        val response = syncExchange(HttpRequest("GET", "${server.url}/v1/chains/c/records?since=0", "tok", null), "Notae/1.0")

        assertEquals(302, response.status.toInt())
        assertEquals(1, server.seen.size)
        // A GET carries no body and says nothing about one.
        assertNull(server.seen.single().contentType)
        assertEquals(emptyList<SyncServer.Seen>(), elsewhere.seen)
    }

    @Test
    fun returns_error_status_with_body() {
        val server = server { Triple(410, """{"error":"deleted"}""", emptyMap()) }

        val response = syncExchange(HttpRequest("DELETE", "${server.url}/v1/chains/c", "tok", null), "Notae/1.0")

        assertEquals(410, response.status.toInt())
        assertEquals("""{"error":"deleted"}""", response.body)
        assertEquals("DELETE", server.seen.single().method)
    }

    /** Answers each request with what [answer] says, and keeps what it was sent. */
    class SyncServer(private val answer: (Seen) -> Triple<Int, String, Map<String, String>>) {
        data class Seen(val method: String, val path: String, val authorization: String?, val userAgent: String?, val contentType: String?, val body: String)

        val seen = mutableListOf<Seen>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> exchange.use(::handle) }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}"

        private fun handle(exchange: HttpExchange) {
            val headers = exchange.requestHeaders
            val request = Seen(
                exchange.requestMethod,
                exchange.requestURI.path,
                headers.getFirst("Authorization"),
                headers.getFirst("User-Agent"),
                headers.getFirst("Content-Type"),
                exchange.requestBody.readBytes().decodeToString(),
            )
            synchronized(seen) { seen += request }
            val (status, body, extra) = answer(request)
            extra.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            val bytes = body.encodeToByteArray()
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
        }

        fun stop() = server.stop(0)
    }
}
