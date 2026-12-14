package com.c2yz.notae.platform

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** The least time between two automatic checks of the link. */
const val CHECK_INTERVAL_MS = 60L * 60 * 1000

private const val MAX_REDIRECTS = 5

/**
 * The header that carries the app key: a deterrent for bots that find the short links, not a secret from users (anyone
 * can read it in the APK).
 */
internal const val KEY_HEADER = "X-Notae-Key"

/** The only hosts the app key goes to, over https: the library's file server and its short links. */
private val KEY_HOSTS = setOf("files.c2yz.com", "czyz.icu")

/**
 * Whether [url] is a plain https address of one of [KEY_HOSTS]: the default port and no user info. Android's
 * HttpURLConnection (OkHttp) parses the address again and reads `\` as `/`, so `https://evil.example\@files.c2yz.com/`
 * would connect to evil.example; refusing any user info keeps the key from it.
 */
internal fun isKeyHost(url: URL): Boolean =
    url.protocol == "https" && url.userInfo == null && (url.port == -1 || url.port == 443) && url.host.lowercase() in KEY_HOSTS
/** How long a request may take to connect, and to read on: the library link's, and sync's. */
internal const val TIMEOUT_MS = 30_000

/** The space a download leaves free at least, as an unpack does. */
private const val SPARE_BYTES = 50L * 1024 * 1024

/** How long a busy server is left alone when it does not say: a minute, the window of files.c2yz.com's limit. */
private const val RETRY_AFTER_MS = 60_000L

/**
 * The link the library comes from, and what Notae knew about the file behind it at the last check; [retryAt] is the
 * time before which a busy server asked not to be asked again.
 */
data class LinkState(val url: String, val etag: String?, val lastModified: String?, val sha256: String?, val checkedAt: Long, val retryAt: Long = 0)

/** What a request for the link brought. */
sealed interface Download {
    /** The server says the file has not changed since [LinkState.etag] / [LinkState.lastModified]. */
    data object NotModified : Download

    /** The ZIP is in [file]; [sha256] is its hex digest, and [url] the address it came from, after any redirects. */
    data class Fetched(val file: File, val etag: String?, val lastModified: String?, val sha256: String, val url: String) : Download

    /**
     * Only what changed was downloaded: the [changed] entries' files are in [dir] at their paths, and [removed] are the
     * library's paths the ZIP no longer has. Both empty: the ZIP was rebuilt with the same contents.
     */
    data class Patched(val dir: File, val changed: List<ZipEntryInfo>, val removed: List<String>, val etag: String?, val lastModified: String?) : Download
}

/**
 * Why the link could not be downloaded; [detail] is the platform's message, for the log. [RATE_LIMITED][Reason.RATE_LIMITED]
 * is the server's `429`: ask again at [retryAt], not before.
 */
class LinkException(val reason: Reason, detail: String? = null, val retryAt: Long = 0) : IOException(detail ?: reason.name) {
    enum class Reason { OFFLINE, HTTP, NOT_ZIP, NO_SPACE, RATE_LIMITED }
}

/** The failure for an answer [code] that brought no file: a `429` is [LinkException.Reason.RATE_LIMITED]. */
internal fun httpFailure(connection: HttpURLConnection, code: Int, what: String = "HTTP"): LinkException =
    if (code == HTTP_TOO_MANY_REQUESTS) {
        LinkException(LinkException.Reason.RATE_LIMITED, "$what $code", retryAt(connection.getHeaderField("Retry-After"), System.currentTimeMillis()))
    } else {
        LinkException(LinkException.Reason.HTTP, "$what $code")
    }

private const val HTTP_TOO_MANY_REQUESTS = 429

/**
 * When to ask a server again that answered `429` with [retryAfter] (seconds or an HTTP date) at [now]: a minute when it
 * names no time Notae can read, and never more than [CHECK_INTERVAL_MS], so a wrong date cannot stop the updates.
 */
fun retryAt(retryAfter: String?, now: Long): Long {
    val text = retryAfter?.trim()
    val wait = text?.toLongOrNull()?.takeIf { it >= 0 }?.coerceAtMost(CHECK_INTERVAL_MS / 1000)?.times(1000)
        ?: text?.takeIf { it.isNotEmpty() && it.toLongOrNull() == null }?.let {
            try {
                ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now
            } catch (_: DateTimeParseException) {
                null
            }
        }
        ?: RETRY_AFTER_MS
    return now + wait.coerceIn(0, CHECK_INTERVAL_MS)
}

/** [text] as an `https://` address, with the scheme added when it names none; null for anything else. */
fun linkAddress(text: String): String? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val address = if ("://" in trimmed || ':' in trimmed.substringBefore('/')) trimmed else "https://$trimmed"
    val uri = Uri.parse(address)
    return address.takeIf { uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() }
}

/**
 * Downloads [url] into [into], asking only for a file newer than [etag] / [lastModified], with [appKey] where [request]
 * sends it. It follows up to [MAX_REDIRECTS] redirects (to other hosts too), writes beside [into] first and moves the file into place only when
 * it is complete and starts as a ZIP, hashing it on the way. Blocking: call it on `Dispatchers.IO`.
 */
fun downloadLink(
    url: String,
    etag: String?,
    lastModified: String?,
    into: File,
    userAgent: String = "Notae",
    appKey: String = "",
    keyHost: (URL) -> Boolean = ::isKeyHost,
    usableSpace: () -> Long = { into.parentFile?.usableSpace ?: 0L },
    onProgress: (read: Long, total: Long) -> Unit = { _, _ -> },
): Download {
    val headers = buildMap {
        etag?.let { put("If-None-Match", it) }
        lastModified?.let { put("If-Modified-Since", it) }
    }
    return mapOffline {
        val connection = request(url, headers, userAgent, appKey, keyHost)
        try {
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> Download.NotModified
                in 200..299 -> fetched(connection, into, usableSpace, onProgress)
                else -> throw httpFailure(connection, code)
            }
        } finally {
            connection.disconnect()
        }
    }
}

/** Saves the whole ZIP [connection] answers with into [into], through a `.part` file beside it. */
internal fun fetched(connection: HttpURLConnection, into: File, usableSpace: () -> Long, onProgress: (read: Long, total: Long) -> Unit): Download.Fetched {
    val part = File(into.path + ".part")
    try {
        val sha = save(connection, part, usableSpace, onProgress)
        into.delete()
        if (!part.renameTo(into)) throw IOException("cannot move the download into place")
        return Download.Fetched(into, connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"), sha, connection.url.toString())
    } finally {
        part.delete()
    }
}

/**
 * Opens [url] with [headers], following up to [MAX_REDIRECTS] redirects (to other hosts too, never from https to http),
 * and returns the connection holding the first answer that is not a redirect; the caller disconnects it. [appKey], when
 * not empty, goes in [KEY_HEADER] only to an address [keyHost] accepts ([isKeyHost]; tests pass their own). Redirects
 * are followed here, never by the platform, so each one is asked again with the key only if it leads to such an address.
 */
internal fun request(
    url: String,
    headers: Map<String, String>,
    userAgent: String,
    appKey: String = "",
    keyHost: (URL) -> Boolean = ::isKeyHost,
): HttpURLConnection {
    var current = URL(url)
    repeat(MAX_REDIRECTS + 1) {
        if (current.protocol != "https" && current.protocol != "http") {
            throw LinkException(LinkException.Reason.HTTP, "not a web address: $current")
        }
        val connection = current.openConnection() as HttpURLConnection
        var keep = false
        try {
            connection.instanceFollowRedirects = false
            // Only Notae's name and version: the platform's default names the device model and build.
            connection.setRequestProperty("User-Agent", userAgent)
            if (appKey.isNotEmpty() && keyHost(current)) connection.setRequestProperty(KEY_HEADER, appKey)
            // A ZIP gains nothing from gzip, and a server that compresses it on the fly drops its length, which
            // the progress bar needs.
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val code = connection.responseCode
            if (code !in 300..399 || code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                keep = true
                return connection
            }
            val location = connection.getHeaderField("Location") ?: throw LinkException(LinkException.Reason.HTTP, "redirect $code without Location")
            val next = URL(current, location)
            if (current.protocol == "https" && next.protocol != "https") {
                throw LinkException(LinkException.Reason.HTTP, "redirect from https to ${next.protocol}")
            }
            current = next
        } finally {
            if (!keep) connection.disconnect()
        }
    }
    throw LinkException(LinkException.Reason.HTTP, "more than $MAX_REDIRECTS redirects")
}

/** Runs [block], turning a missing network (no host, no connection, a timeout) into [LinkException.Reason.OFFLINE]. */
internal inline fun <T> mapOffline(block: () -> T): T = try {
    block()
} catch (error: UnknownHostException) {
    throw LinkException(LinkException.Reason.OFFLINE, error.message)
} catch (error: ConnectException) {
    throw LinkException(LinkException.Reason.OFFLINE, error.message)
} catch (error: SocketTimeoutException) {
    throw LinkException(LinkException.Reason.OFFLINE, error.message)
}

/** Streams the body into [part], checking the ZIP head and free space; the hex SHA-256. */
/** How often a download reports its progress: every 256 KiB. */
private const val PROGRESS_STEP = 256L * 1024

private fun save(connection: HttpURLConnection, part: File, usableSpace: () -> Long, onProgress: (read: Long, total: Long) -> Unit): String {
    val length = connection.contentLengthLong
    val free = usableSpace()
    if (length > 0 && free - length < SPARE_BYTES) throw LinkException(LinkException.Reason.NO_SPACE)
    val digest = MessageDigest.getInstance("SHA-256")
    var written = 0L
    var reported = 0L
    connection.inputStream.use { input ->
        val head = ByteArray(4)
        var got = 0
        while (got < head.size) {
            val n = input.read(head, got, head.size - got)
            if (n < 0) break
            got += n
        }
        if (got < head.size || !isZipHead(head)) throw LinkException(LinkException.Reason.NOT_ZIP)
        part.outputStream().use { out ->
            digest.update(head)
            out.write(head)
            written = head.size.toLong()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                written += n
                if (written - reported >= PROGRESS_STEP) {
                    reported = written
                    onProgress(written, length)
                }
                if (free - written < SPARE_BYTES) throw LinkException(LinkException.Reason.NO_SPACE)
                digest.update(buffer, 0, n)
                out.write(buffer, 0, n)
            }
        }
    }
    onProgress(written, length)
    if (length >= 0 && written != length) throw IOException("the download stopped after $written of $length bytes")
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Whether a stored [retryAt] still holds at [now]; one more than an hour ahead came from a wrong clock and is ignored. */
fun retryPending(now: Long, retryAt: Long): Boolean = retryAt > now && retryAt - now <= CHECK_INTERVAL_MS

/**
 * Whether to ask the server now: never before [retryAt], when a busy server asked to wait; else always when the user
 * asked, otherwise at most hourly and only off mobile data.
 */
fun shouldCheck(manual: Boolean, now: Long, checkedAt: Long, unmetered: Boolean, retryAt: Long = 0): Boolean =
    !retryPending(now, retryAt) && (manual || (unmetered && now - checkedAt >= CHECK_INTERVAL_MS))

/** Whether [fetched] differs from the ZIP the library was last unpacked from. */
fun needsImport(fetched: Download.Fetched, storedSha: String?): Boolean = fetched.sha256 != storedSha

/** An update downloaded from [url] (a whole ZIP or a patch), waiting to be applied to the library. */
data class Waiting(val url: String, val update: Download)

/** Deletes what this download left on disk: the ZIP file or the patch folder. */
fun Download.discard() {
    when (this) {
        is Download.Fetched -> file.delete()
        is Download.Patched -> dir.deleteRecursively()
        Download.NotModified -> Unit
    }
}

/** A downloaded update, held until no score is open. */
class PendingUpdate {
    private var waiting: Waiting? = null

    @Synchronized
    fun offer(waiting: Waiting) {
        this.waiting?.update?.discard()
        this.waiting = waiting
    }

    /** Whether an update is waiting, so a check need not download it again. */
    @Synchronized
    fun isWaiting(): Boolean = waiting != null

    /** The waiting update, once, when [viewerOpen] is false. */
    @Synchronized
    fun takeIfIdle(viewerOpen: Boolean): Waiting? {
        if (viewerOpen) return null
        return waiting.also { waiting = null }
    }

    /** Drops the waiting update and its file: the link it came from is gone. */
    @Synchronized
    fun clear() {
        waiting?.update?.discard()
        waiting = null
    }
}

/**
 * How the last check of the link went, as Settings shows it; [LATER] answers a Check now while the server asked to
 * wait.
 */
enum class LinkResult { CHECKING, UP_TO_DATE, UPDATED, WAITING, OFFLINE, FAILED, LATER }

/** The link the library is kept up to date from, as Settings shows it; [read] of [total] bytes while a check downloads. */
data class LinkStatus(val url: String, val checkedAt: Long, val result: LinkResult, val read: Long = 0, val total: Long = -1)

/** A name for the library from [url]: its last path part without `.zip` or `.ntz`, or its host. */
fun linkName(url: String): String {
    val uri = Uri.parse(url)
    val last = uri.lastPathSegment?.let(::withoutZipSuffix)
    return last?.takeIf { it.isNotBlank() } ?: uri.host ?: url
}

/** The link and its last check, kept in Notae's preferences. */
class LinkStore(context: Context) {
    private val prefs = context.getSharedPreferences("library-link", Context.MODE_PRIVATE)

    fun load(): LinkState? {
        val url = prefs.getString("url", null) ?: return null
        return LinkState(url, prefs.getString("etag", null), prefs.getString("lastModified", null), prefs.getString("sha256", null), prefs.getLong("checkedAt", 0L), prefs.getLong("retryAt", 0L))
    }

    fun save(state: LinkState) {
        prefs.edit()
            .putString("url", state.url)
            .putString("etag", state.etag)
            .putString("lastModified", state.lastModified)
            .putString("sha256", state.sha256)
            .putLong("checkedAt", state.checkedAt)
            .putLong("retryAt", state.retryAt)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
