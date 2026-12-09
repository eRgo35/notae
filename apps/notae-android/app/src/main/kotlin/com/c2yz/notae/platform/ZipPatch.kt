package com.c2yz.notae.platform

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.GregorianCalendar
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Updating a library that came from a link by downloading only what changed in its ZIP: the ZIP's table of contents
 * (central directory) is read from its tail with HTTP range requests, compared with the files on the device, and only
 * the changed entries' bytes are fetched (docs/superpowers/specs/2026-12-01-incremental-link-updates-design.md).
 */

/** The most data requests one update makes; with the tail and the central directory, at most 5 (the server's burst). */
const val MAX_DATA_REQUESTS = 3

/** One file in a ZIP's central directory; [time] in milliseconds, [localOffset] where its local header starts. */
data class ZipEntryInfo(
    val name: String,
    val crc: Long,
    val compressedSize: Long,
    val size: Long,
    val method: Int,
    val localOffset: Long,
    val time: Long,
)

/** Where a ZIP's central directory is, how many entries it holds, and the length of the comment ending the ZIP. */
data class EndRecord(val cdOffset: Long, val cdSize: Long, val entries: Int, val comment: Int = 0)

/** What differs between a ZIP and the library unpacked from an older one: entries to fetch, paths to delete. */
data class LibraryDiff(val changed: List<ZipEntryInfo>, val removed: List<String>)

private const val END_SIGNATURE = 0x06054b50
private const val END_SIZE = 22
private const val CENTRAL_SIGNATURE = 0x02014b50
private const val CENTRAL_SIZE = 46

private fun ByteArray.le(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

private fun ByteBuffer.u16(at: Int): Int = getShort(at).toInt() and 0xFFFF

private fun ByteBuffer.u32(at: Int): Long = getInt(at).toLong() and 0xFFFFFFFFL

/**
 * The end-of-central-directory record in [tail], the last bytes of a ZIP; null when there is none, or the ZIP is ZIP64
 * or split across disks (an update then downloads the whole ZIP).
 */
fun findEndRecord(tail: ByteArray): EndRecord? {
    val buffer = tail.le()
    for (at in tail.size - END_SIZE downTo 0) {
        if (buffer.getInt(at) != END_SIGNATURE) continue
        // A real record ends exactly where its comment ends: the end of the file.
        if (at + END_SIZE + buffer.u16(at + 20) != tail.size) continue
        val disk = buffer.u16(at + 4)
        val cdDisk = buffer.u16(at + 6)
        val entries = buffer.u16(at + 10)
        val cdSize = buffer.u32(at + 12)
        val cdOffset = buffer.u32(at + 16)
        if (disk != 0 || cdDisk != 0 || entries == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) return null
        return EndRecord(cdOffset, cdSize, entries, buffer.u16(at + 20))
    }
    return null
}

/**
 * The file entries of the central directory [cd] holding [count] entries, folders left out and `\` read as `/`; null
 * when it is malformed or a name is not UTF-8 (the unpack then reads it in the Windows code page).
 */
fun parseCentralDirectory(cd: ByteArray, count: Int): List<ZipEntryInfo>? {
    val buffer = cd.le()
    val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    val entries = ArrayList<ZipEntryInfo>(count)
    var at = 0
    repeat(count) {
        if (at + CENTRAL_SIZE > cd.size || buffer.getInt(at) != CENTRAL_SIGNATURE) return null
        val nameLength = buffer.u16(at + 28)
        val extraLength = buffer.u16(at + 30)
        val commentLength = buffer.u16(at + 32)
        val end = at + CENTRAL_SIZE + nameLength + extraLength + commentLength
        if (end > cd.size) return null
        val name = try {
            utf8.decode(ByteBuffer.wrap(cd, at + CENTRAL_SIZE, nameLength)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }.replace('\\', '/')
        val compressedSize = buffer.u32(at + 20)
        val size = buffer.u32(at + 24)
        val localOffset = buffer.u32(at + 42)
        if (compressedSize == 0xFFFFFFFFL || size == 0xFFFFFFFFL || localOffset == 0xFFFFFFFFL) return null
        if (!name.endsWith("/")) {
            entries += ZipEntryInfo(
                name = name,
                crc = buffer.u32(at + 16),
                compressedSize = compressedSize,
                size = size,
                method = buffer.u16(at + 10),
                localOffset = localOffset,
                time = dosTime(buffer.u16(at + 14), buffer.u16(at + 12)),
            )
        }
        at = end
    }
    return entries
}

/** A ZIP's DOS date and time, in the device's time zone as `ZipEntry.getTime` reads it. */
private fun dosTime(date: Int, time: Int): Long = GregorianCalendar(
    1980 + (date shr 9 and 0x7F),
    (date shr 5 and 0x0F) - 1,
    date and 0x1F,
    time shr 11 and 0x1F,
    time shr 5 and 0x3F,
    (time and 0x1F) * 2,
).timeInMillis

/**
 * Compares the entries a library keeps ([keep]) with the files under [library]: an entry is changed when its file is
 * missing or differs in size or CRC-32 (computed only when the sizes match); a kept file no entry names is removed.
 */
fun diffLibrary(entries: List<ZipEntryInfo>, library: File): LibraryDiff {
    val wanted = entries.filter { keep(it.name) }
    val names = wanted.mapTo(HashSet()) { it.name }
    val changed = wanted.filter { entry ->
        val file = File(library, entry.name)
        !file.isFile || file.length() != entry.size || crc32(file) != entry.crc
    }
    val root = library.absoluteFile
    val removed = if (!root.isDirectory) emptyList() else root.walkTopDown()
        .filter { it.isFile }
        .map { it.relativeTo(root).invariantSeparatorsPath }
        .filter { keep(it) && it !in names }
        .sorted()
        .toList()
    return LibraryDiff(changed, removed)
}

private fun crc32(file: File): Long {
    val crc = CRC32()
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            crc.update(buffer, 0, n)
        }
    }
    return crc.value
}

/**
 * The byte ranges to fetch for [changed] entries: each runs from its local header to the next entry's in [all] (or to
 * the central directory at [cdOffset]). Touching ranges become one; then the ranges with the smallest gap between them
 * are merged until there are at most [maxRequests].
 */
fun dataSpans(changed: List<ZipEntryInfo>, all: List<ZipEntryInfo>, cdOffset: Long, maxRequests: Int = MAX_DATA_REQUESTS): List<LongRange> {
    val offsets = all.map { it.localOffset }.sorted()
    val spans = changed.map { it.localOffset }.sorted().map { start ->
        val next = offsets.firstOrNull { it > start } ?: cdOffset
        start until next
    }.toMutableList()
    var i = 0
    while (i < spans.size - 1) {
        if (spans[i].last + 1 >= spans[i + 1].first) {
            spans[i] = spans[i].first until spans[i + 1].last + 1
            spans.removeAt(i + 1)
        } else {
            i++
        }
    }
    while (spans.size > maxRequests.coerceAtLeast(1)) {
        val at = (0 until spans.size - 1).minBy { spans[it + 1].first - spans[it].last }
        spans[at] = spans[at].first until spans[at + 1].last + 1
        spans.removeAt(at + 1)
    }
    return spans
}

/** The tail asked for first: the largest end-of-central-directory record (22 bytes and a 65535-byte comment). */
private const val TAIL_BYTES = 65_557

/** The largest central directory read; a bigger one (about 100 000 entries) makes the update a full download. */
private const val MAX_CD_BYTES = 16 * 1024 * 1024

/** Above this share of the ZIP's bytes, one full download is cheaper than several range requests. */
private const val FULL_DOWNLOAD_SHARE = 0.6

/** The space an update leaves free at least, as a download does. */
private const val PATCH_SPARE_BYTES = 50L * 1024 * 1024

private const val LOCAL_SIGNATURE = 0x04034b50
private const val LOCAL_SIZE = 30

/**
 * Checks [url] for a newer ZIP than [etag] / [lastModified] and downloads only what differs from [library]: the ZIP's
 * tail and central directory, then the changed entries into [patchDir] (emptied first). It answers [Download.NotModified]
 * on a `304`. It falls back to a whole download into [into] ([Download.Fetched]) when the server does not serve ranges or
 * answers a range with the whole file (the ZIP was replaced meanwhile), when the ZIP is one this cannot read (ZIP64,
 * names not in UTF-8, a method other than stored or deflated, offsets that do not add up), when it keeps no PDF (the
 * full import then refuses it), or when most of it changed. Another answer to a range or an entry that does not match
 * its CRC-32 is a [LinkException], a `429` one with [LinkException.Reason.RATE_LIMITED]; [library] is never touched.
 * Every request carries [appKey] as [request] sends it. Blocking: call it on `Dispatchers.IO`.
 */
fun checkLinkIncremental(
    url: String,
    etag: String?,
    lastModified: String?,
    library: File,
    patchDir: File,
    into: File,
    userAgent: String = "Notae",
    appKey: String = "",
    keyHost: (URL) -> Boolean = ::isKeyHost,
    usableSpace: () -> Long = { into.parentFile?.usableSpace ?: 0L },
    onProgress: (read: Long, total: Long) -> Unit = { _, _ -> },
): Download = mapOffline {
    val conditional = buildMap {
        etag?.let { put("If-None-Match", it) }
        lastModified?.let { put("If-Modified-Since", it) }
    }
    val tail: ByteArray
    val size: Long
    val newEtag: String?
    val newLastModified: String?
    val target: String
    val head = request(url, conditional + ("Range" to "bytes=-$TAIL_BYTES"), userAgent, appKey, keyHost)
    try {
        when (val code = head.responseCode) {
            HttpURLConnection.HTTP_NOT_MODIFIED -> return@mapOffline Download.NotModified
            HttpURLConnection.HTTP_OK -> return@mapOffline fetched(head, into, usableSpace, onProgress)
            HttpURLConnection.HTTP_PARTIAL -> {
                size = totalSize(head.getHeaderField("Content-Range")) ?: -1
                tail = head.inputStream.use { it.readAtMost(TAIL_BYTES) }
                newEtag = head.getHeaderField("ETag")
                newLastModified = head.getHeaderField("Last-Modified")
                target = head.url.toString()
            }
            else -> throw httpFailure(head, code)
        }
    } finally {
        head.disconnect()
    }
    val full = { downloadLink(url, null, null, into, userAgent, appKey, keyHost, usableSpace, onProgress) }
    // A weak ETag (`W/"…"`, as a proxy marks a changed response) never matches `If-Range`: the date does.
    val validator = newEtag?.takeUnless { it.startsWith("W/") } ?: newLastModified
    if (size <= 0 || validator == null) return@mapOffline full()
    val end = findEndRecord(tail) ?: return@mapOffline full()
    // The central directory ends where the end record starts: no bytes before the ZIP, none between.
    if (end.cdOffset + end.cdSize != size - END_SIZE - end.comment || end.cdSize > MAX_CD_BYTES) return@mapOffline full()

    /** Opens [span] while the file is still [validator]; a `200` is the whole new ZIP, saved and thrown as [WholeFile]. */
    fun range(span: LongRange): HttpURLConnection {
        val connection = request(target, mapOf("Range" to "bytes=${span.first}-${span.last}", "If-Range" to validator), userAgent, appKey, keyHost)
        when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_PARTIAL -> return connection
            HttpURLConnection.HTTP_OK -> try {
                throw WholeFile(fetched(connection, into, usableSpace, onProgress))
            } finally {
                connection.disconnect()
            }
            else -> try {
                throw httpFailure(connection, code, "range answered HTTP")
            } finally {
                connection.disconnect()
            }
        }
    }
    try {
        patched(end, size, tail, size - tail.size, library, patchDir, ::range, usableSpace, onProgress)
            ?.copy(etag = newEtag, lastModified = newLastModified)
            ?: full()
    } catch (whole: WholeFile) {
        patchDir.deleteRecursively()
        whole.download
    }
}

/** A range answered with the whole file (the ZIP changed meanwhile): [download] is that file, saved. */
private class WholeFile(val download: Download.Fetched) : Exception()

/**
 * The patch for the ZIP whose end record is [end]: reads the central directory (from [tail], or with [range]), compares
 * it with [library] and fetches the changed entries into [patchDir]; null when a full download is the way.
 */
private fun patched(
    end: EndRecord,
    size: Long,
    tail: ByteArray,
    tailStart: Long,
    library: File,
    patchDir: File,
    range: (LongRange) -> HttpURLConnection,
    usableSpace: () -> Long,
    onProgress: (read: Long, total: Long) -> Unit,
): Download.Patched? {
    val cd = if (end.cdOffset >= tailStart) {
        tail.copyOfRange((end.cdOffset - tailStart).toInt(), (end.cdOffset - tailStart + end.cdSize).toInt())
    } else {
        val connection = range(end.cdOffset until end.cdOffset + end.cdSize)
        try {
            connection.inputStream.use { it.readAtMost(end.cdSize.toInt()) }
        } finally {
            connection.disconnect()
        }
    }
    val entries = parseCentralDirectory(cd, end.entries) ?: return null
    if (entries.any { it.localOffset >= end.cdOffset } || entries.distinctBy { it.localOffset }.size != entries.size) return null
    // A ZIP without PDFs would empty the library; the full import refuses it instead.
    if (entries.none { keep(it.name) && it.name.endsWith(".pdf", ignoreCase = true) }) return null
    val diff = diffLibrary(entries, library)
    patchDir.deleteRecursively()
    if (!patchDir.mkdirs()) throw IOException("cannot create $patchDir")
    if (diff.changed.isEmpty()) return Download.Patched(patchDir, emptyList(), diff.removed, null, null)
    if (diff.changed.any { it.method != 0 && it.method != 8 }) return null
    val spans = dataSpans(diff.changed, entries, end.cdOffset)
    val total = spans.sumOf { it.last - it.first + 1 }
    if (total > size * FULL_DOWNLOAD_SHARE) return null
    if (usableSpace() - diff.changed.sumOf { it.size } < PATCH_SPARE_BYTES) throw LinkException(LinkException.Reason.NO_SPACE)
    val root = patchDir.canonicalFile
    var read = 0L
    val toRead = diff.changed.sumOf { it.compressedSize }
    val byOffset = diff.changed.sortedBy { it.localOffset }
    try {
        for (span in spans) {
            val connection = range(span)
            try {
                connection.inputStream.use { raw ->
                    val input = java.io.DataInputStream(java.io.BufferedInputStream(raw))
                    var position = span.first
                    for (entry in byOffset.filter { it.localOffset in span }) {
                        input.skipFully(entry.localOffset - position)
                        val header = ByteArray(LOCAL_SIZE).also(input::readFully)
                        val buffer = header.le()
                        if (buffer.getInt(0) != LOCAL_SIGNATURE) throw LinkException(LinkException.Reason.HTTP, "no local header for ${entry.name}")
                        input.skipFully((buffer.u16(26) + buffer.u16(28)).toLong())
                        val out = File(root, entry.name).canonicalFile
                        if (!out.path.startsWith(root.path + File.separator)) throw LinkException(LinkException.Reason.HTTP, "an entry leaves the folder: ${entry.name}")
                        out.parentFile?.mkdirs()
                        writeEntry(entry, input, out)
                        position = entry.localOffset + LOCAL_SIZE + buffer.u16(26) + buffer.u16(28) + entry.compressedSize
                        if (entry.time > 0) out.setLastModified(entry.time)
                        read += entry.compressedSize
                        onProgress(read, toRead)
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
    } catch (error: java.io.EOFException) {
        patchDir.deleteRecursively()
        throw LinkException(LinkException.Reason.HTTP, "a range ended early: ${error.message}")
    } catch (error: Exception) {
        patchDir.deleteRecursively()
        throw error
    }
    return Download.Patched(patchDir, diff.changed, diff.removed, null, null)
}

/** The size after the `/` of a `Content-Range: bytes a-b/size` header; null when missing or `*`. */
private fun totalSize(header: String?): Long? = header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()

/** At most [max] bytes of this stream: a server cannot make Notae hold more than it asked for. */
private fun java.io.InputStream.readAtMost(max: Int): ByteArray {
    val out = ByteArray(max)
    var got = 0
    while (got < max) {
        val n = read(out, got, max - got)
        if (n < 0) break
        got += n
    }
    return out.copyOf(got)
}

/**
 * Streams [entry]'s data, the next [ZipEntryInfo.compressedSize] bytes of [input], into [out], inflating it when it is
 * deflated and checking its size and CRC-32 on the way: never more than the entry's own size is written.
 */
private fun writeEntry(entry: ZipEntryInfo, input: java.io.DataInputStream, out: File) {
    val crc = CRC32()
    var written = 0L
    var left = entry.compressedSize
    val chunk = ByteArray(64 * 1024)
    val inflated = ByteArray(64 * 1024)
    val inflater = if (entry.method == 8) Inflater(true) else null
    val mismatch = { LinkException(LinkException.Reason.HTTP, "${entry.name} does not match its size and CRC-32") }
    try {
        out.outputStream().use { file ->
            fun emit(bytes: ByteArray, count: Int) {
                written += count
                if (written > entry.size) throw mismatch()
                crc.update(bytes, 0, count)
                file.write(bytes, 0, count)
            }
            fun drain(inflater: Inflater) {
                while (!inflater.finished()) {
                    val n = try {
                        inflater.inflate(inflated)
                    } catch (error: DataFormatException) {
                        throw LinkException(LinkException.Reason.HTTP, "${entry.name} does not inflate: ${error.message}")
                    }
                    if (n == 0) break
                    emit(inflated, n)
                }
            }
            while (left > 0) {
                val n = input.read(chunk, 0, minOf(chunk.size.toLong(), left).toInt())
                if (n < 0) throw java.io.EOFException("${entry.name} ended early")
                left -= n
                if (inflater == null) {
                    emit(chunk, n)
                } else {
                    inflater.setInput(chunk, 0, n)
                    drain(inflater)
                }
            }
            if (inflater != null && !inflater.finished()) {
                // A raw deflate stream may need one byte past its end to finish.
                inflater.setInput(ByteArray(1))
                drain(inflater)
            }
        }
    } finally {
        inflater?.end()
    }
    if (written != entry.size || crc.value != entry.crc) throw mismatch()
}

private fun java.io.DataInputStream.skipFully(count: Long) {
    var left = count
    while (left > 0) {
        val skipped = skip(left)
        if (skipped <= 0) {
            if (read() < 0) throw java.io.EOFException("skipping $count bytes")
            left--
        } else {
            left -= skipped
        }
    }
}
/**
 * Applies [patch] to the library in `filesDir/zip-library` in place and returns that folder: each changed file is moved
 * over the old one (an atomic rename on the same disk), then the removed files are deleted with the folders they leave
 * empty. A missing patch file throws [ZipImportException] before anything moves; a failure while moving leaves the files
 * moved so far, which the next check compares again like any other. Unchanged files are left alone:
 * Android does not let apps hard-link their files, and copying the whole library to a staging folder would cost as
 * much as the full download did. The patch folder is deleted either way.
 */
fun applyPatch(patch: Download.Patched, filesDir: File): File {
    val target = File(filesDir, ZIP_LIBRARY_DIR)
    try {
        val root = target.canonicalFile
        val moves = patch.changed.map { entry ->
            val from = File(patch.dir, entry.name)
            if (!from.isFile) throw IOException("the patch has no ${entry.name}")
            val out = File(root, entry.name).canonicalFile
            if (!out.path.startsWith(root.path + File.separator)) throw IOException("an entry leaves the folder: ${entry.name}")
            from to out
        }
        for ((from, out) in moves) {
            out.parentFile?.mkdirs()
            val time = from.lastModified()
            if (!from.renameTo(out)) {
                // Not on the same disk: copy beside the file, then rename over it.
                val part = File(out.parentFile, ".${out.name}.part")
                from.copyTo(part, overwrite = true)
                if (!part.renameTo(out)) throw IOException("cannot replace ${out.name}")
            }
            out.setLastModified(time)
        }
        for (path in patch.removed) {
            val file = File(root, path).canonicalFile
            if (!file.path.startsWith(root.path + File.separator) || !file.delete()) continue
            var folder = file.parentFile
            while (folder != null && folder != root && folder.list()?.isEmpty() == true && folder.delete()) folder = folder.parentFile
        }
        return target
    } catch (error: IOException) {
        throw ZipImportException(ZipImportException.Reason.UNREADABLE, error.message)
    } finally {
        patch.dir.deleteRecursively()
    }
}
