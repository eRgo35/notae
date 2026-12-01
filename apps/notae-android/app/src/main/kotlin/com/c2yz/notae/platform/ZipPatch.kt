package com.c2yz.notae.platform

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.nio.file.Files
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

/** Where a ZIP's central directory is, and how many entries it holds. */
data class EndRecord(val cdOffset: Long, val cdSize: Long, val entries: Int)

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
        return EndRecord(cdOffset, cdSize, entries)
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
private const val TAIL_BYTES = 65_557L

/** Above this share of the ZIP's bytes, one full download is cheaper than several range requests. */
private const val FULL_DOWNLOAD_SHARE = 0.6

/** The largest entry read into memory to inflate it; a bigger one makes the update a full download. */
private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

/** The space an update leaves free at least, as a download does. */
private const val PATCH_SPARE_BYTES = 50L * 1024 * 1024

private const val LOCAL_SIGNATURE = 0x04034b50
private const val LOCAL_SIZE = 30

/**
 * Checks [url] for a newer ZIP than [etag] / [lastModified] and downloads only what differs from [library]: the ZIP's
 * tail and central directory, then the changed entries into [patchDir] (emptied first). It answers [Download.NotModified]
 * on a `304`, and falls back to a whole download into [into] ([Download.Fetched]) when the server does not serve ranges,
 * the ZIP is one this cannot read (ZIP64, names not in UTF-8, a method other than stored or deflated), or most of it
 * changed. A range answered with anything but `206` (the ZIP was replaced meanwhile, a rate limit) or an entry that does
 * not match its CRC-32 is a [LinkException]; [library] is never touched. Blocking: call it on `Dispatchers.IO`.
 */
fun checkLinkIncremental(
    url: String,
    etag: String?,
    lastModified: String?,
    library: File,
    patchDir: File,
    into: File,
    userAgent: String = "Notae",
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
    val head = request(url, conditional + ("Range" to "bytes=-$TAIL_BYTES"), userAgent)
    try {
        when (val code = head.responseCode) {
            HttpURLConnection.HTTP_NOT_MODIFIED -> return@mapOffline Download.NotModified
            HttpURLConnection.HTTP_OK -> return@mapOffline fetched(head, into, usableSpace, onProgress)
            HttpURLConnection.HTTP_PARTIAL -> {
                size = totalSize(head.getHeaderField("Content-Range")) ?: -1
                tail = head.inputStream.use { it.readBytes() }
                newEtag = head.getHeaderField("ETag")
                newLastModified = head.getHeaderField("Last-Modified")
                target = head.url.toString()
            }
            else -> throw LinkException(LinkException.Reason.HTTP, "HTTP $code")
        }
    } finally {
        head.disconnect()
    }
    val full = { downloadLink(url, null, null, into, userAgent, usableSpace, onProgress) }
    val validator = newEtag ?: newLastModified
    if (size <= 0 || validator == null) return@mapOffline full()
    val end = findEndRecord(tail) ?: return@mapOffline full()
    val tailStart = size - tail.size
    if (end.cdOffset + end.cdSize > size - 22) return@mapOffline full()
    val range = { span: LongRange -> rangeRequest(target, span, validator, userAgent) }
    val cd = if (end.cdOffset >= tailStart) {
        tail.copyOfRange((end.cdOffset - tailStart).toInt(), (end.cdOffset - tailStart + end.cdSize).toInt())
    } else {
        range(end.cdOffset until end.cdOffset + end.cdSize).let { connection ->
            try {
                connection.inputStream.use { it.readBytes() }
            } finally {
                connection.disconnect()
            }
        }
    }
    val entries = parseCentralDirectory(cd, end.entries) ?: return@mapOffline full()
    val diff = diffLibrary(entries, library)
    patchDir.deleteRecursively()
    if (!patchDir.mkdirs()) throw IOException("cannot create $patchDir")
    if (diff.changed.isEmpty()) return@mapOffline Download.Patched(patchDir, emptyList(), diff.removed, newEtag, newLastModified)
    if (diff.changed.any { (it.method != 0 && it.method != 8) || it.compressedSize > MAX_ENTRY_BYTES }) return@mapOffline full()
    val spans = dataSpans(diff.changed, entries, end.cdOffset)
    val total = spans.sumOf { it.last - it.first + 1 }
    if (total > size * FULL_DOWNLOAD_SHARE) return@mapOffline full()
    if (usableSpace() - diff.changed.sumOf { it.size } < PATCH_SPARE_BYTES) throw LinkException(LinkException.Reason.NO_SPACE)
    val root = patchDir.canonicalFile
    var read = 0L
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
                        val data = ByteArray(entry.compressedSize.toInt()).also(input::readFully)
                        position = entry.localOffset + LOCAL_SIZE + buffer.u16(26) + buffer.u16(28) + entry.compressedSize
                        val out = File(root, entry.name).canonicalFile
                        if (!out.path.startsWith(root.path + File.separator)) throw LinkException(LinkException.Reason.HTTP, "an entry leaves the folder: ${entry.name}")
                        out.parentFile?.mkdirs()
                        out.writeBytes(contents(entry, data))
                        if (entry.time > 0) out.setLastModified(entry.time)
                        read += entry.compressedSize
                        onProgress(read, diff.changed.sumOf { it.compressedSize })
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
    Download.Patched(patchDir, diff.changed, diff.removed, newEtag, newLastModified)
}

/** The size after the `/` of a `Content-Range: bytes a-b/size` header; null when missing or `*`. */
private fun totalSize(header: String?): Long? = header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()

/** Opens [span] of [url] only while the file is still [validator] (`If-Range`); anything but `206` throws. */
private fun rangeRequest(url: String, span: LongRange, validator: String, userAgent: String): HttpURLConnection {
    val connection = request(url, mapOf("Range" to "bytes=${span.first}-${span.last}", "If-Range" to validator), userAgent)
    val code = connection.responseCode
    if (code != HttpURLConnection.HTTP_PARTIAL) {
        connection.disconnect()
        throw LinkException(LinkException.Reason.HTTP, "range answered HTTP $code")
    }
    return connection
}

/** [data] of [entry] uncompressed and checked against its size and CRC-32. */
private fun contents(entry: ZipEntryInfo, data: ByteArray): ByteArray {
    val out = if (entry.method == 0) {
        data
    } else {
        val inflater = Inflater(true)
        try {
            // A raw deflate stream may need one byte past its end to finish.
            inflater.setInput(data + 0)
            val result = java.io.ByteArrayOutputStream(entry.size.toInt().coerceAtLeast(0))
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = try {
                    inflater.inflate(buffer)
                } catch (error: DataFormatException) {
                    throw LinkException(LinkException.Reason.HTTP, "${entry.name} does not inflate: ${error.message}")
                }
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                result.write(buffer, 0, n)
                if (result.size() > entry.size) break
            }
            result.toByteArray()
        } finally {
            inflater.end()
        }
    }
    val crc = CRC32().apply { update(out) }.value
    if (out.size.toLong() != entry.size || crc != entry.crc) throw LinkException(LinkException.Reason.HTTP, "${entry.name} does not match its CRC-32")
    return out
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
 * Applies [patch] to the library in `filesDir/zip-library` and returns that folder: builds `zip-library.new` from the
 * library's files that are neither changed nor removed (hard links, copies where linking fails) and the patch's files,
 * then swaps the folders as [unpackZipLibrary] does. A failure keeps the old library and throws [ZipImportException];
 * the staging folder and the patch are deleted either way.
 */
fun applyPatch(patch: Download.Patched, filesDir: File): File {
    val target = File(filesDir, ZIP_LIBRARY_DIR)
    val staging = File(filesDir, "$ZIP_LIBRARY_DIR.new")
    try {
        staging.deleteRecursively()
        if (!staging.mkdirs()) throw IOException("cannot create $staging")
        val replaced = patch.changed.mapTo(HashSet()) { it.name } + patch.removed
        val root = target.absoluteFile
        if (root.isDirectory) {
            root.walkTopDown().filter { it.isFile }.forEach { file ->
                val path = file.relativeTo(root).invariantSeparatorsPath
                if (path in replaced) return@forEach
                val out = File(staging, path)
                out.parentFile?.mkdirs()
                try {
                    Files.createLink(out.toPath(), file.toPath())
                } catch (_: Exception) {
                    file.copyTo(out)
                    out.setLastModified(file.lastModified())
                }
            }
        }
        for (entry in patch.changed) {
            val from = File(patch.dir, entry.name)
            if (!from.isFile) throw IOException("the patch has no ${entry.name}")
            val out = File(staging, entry.name)
            out.parentFile?.mkdirs()
            val time = from.lastModified()
            if (!from.renameTo(out)) {
                from.copyTo(out, overwrite = true)
            }
            out.setLastModified(time)
        }
        target.deleteRecursively()
        if (!staging.renameTo(target)) throw IOException("cannot move the updated scores into place")
        return target
    } catch (error: IOException) {
        throw ZipImportException(ZipImportException.Reason.UNREADABLE, error.message)
    } finally {
        staging.deleteRecursively()
        patch.dir.deleteRecursively()
    }
}
