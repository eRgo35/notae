package com.c2yz.notae.platform

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.GregorianCalendar
import java.util.zip.CRC32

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
