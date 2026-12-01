package com.c2yz.notae.platform

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Building a ZIP's table of contents from its tail and comparing it with the library on the device. */
class ZipPatchTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun findsEndRecordInTail() {
        val zip = zipOf("a.pdf" to bytes(1, 300), "b.pdf" to bytes(2, 300), "c.pdf" to bytes(3, 300))
        val end = findEndRecord(zip.copyOfRange(zip.size - 200, zip.size))
        assertNotNull(end)
        end!!
        assertEquals(3, end.entries)
        assertEquals(zip.size.toLong() - 22, end.cdOffset + end.cdSize)
    }

    @Test
    fun noEndRecordIsNull() {
        assertNull(findEndRecord(ByteArray(500) { (it * 7).toByte() }))
    }

    @Test
    fun zip64IsNull() {
        val zip = zipOf("a.pdf" to bytes(1, 10))
        val eocd = zip.size - 22
        for (i in 16 until 20) zip[eocd + i] = 0xFF.toByte() // central directory offset 0xFFFFFFFF
        assertNull(findEndRecord(zip))
    }

    @Test
    fun parsesEntriesWithOffsetsAndUtf8Names() {
        val contents = listOf("001 - Adeste.pdf" to bytes(1, 400), "Będę.pdf" to bytes(2, 500), ".notae/library.json" to "{}".toByteArray())
        val zip = zipOf(*contents.toTypedArray())
        val entries = entriesOf(zip)
        assertEquals(contents.map { it.first }, entries.map { it.name })
        assertTrue(entries.zipWithNext().all { (a, b) -> a.localOffset < b.localOffset })
        contents.zip(entries).forEach { (content, entry) ->
            assertEquals(crc(content.second), entry.crc)
            assertEquals(content.second.size.toLong(), entry.size)
        }
    }

    @Test
    fun skipsDirectoryEntries() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(".notae/"))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("a.pdf"))
            zip.write(bytes(1, 10))
            zip.closeEntry()
        }
        assertEquals(listOf("a.pdf"), entriesOf(out.toByteArray()).map { it.name })
    }

    @Test
    fun diffFindsChangedAddedAndRemoved() {
        val library = temp.newFolder("zip-library")
        File(library, "a.pdf").writeBytes(bytes(1, 100))
        File(library, "b.pdf").writeBytes(bytes(9, 100))
        File(library, "gone.pdf").writeBytes(bytes(3, 10))
        val zip = zipOf("a.pdf" to bytes(1, 100), "b.pdf" to bytes(2, 100), "new.pdf" to bytes(4, 10), "notes.txt" to bytes(5, 10))
        val diff = diffLibrary(entriesOf(zip), library)
        assertEquals(listOf("b.pdf", "new.pdf"), diff.changed.map { it.name })
        assertEquals(listOf("gone.pdf"), diff.removed)
    }

    @Test
    fun spansMergeToTheLimit() {
        val all = listOf(0L, 100L, 1000L, 1100L, 5000L).map { entry("x$it.pdf", it) }
        val changed = listOf(all[0], all[2], all[4])
        // Spans 0..100, 1000..1100, 5000..6000: the 900-byte gap is merged before the 3900-byte one.
        assertEquals(listOf(0L until 1100L, 5000L until 6000L), dataSpans(changed, all, cdOffset = 6000, maxRequests = 2))
        assertEquals(listOf(0L until 100L, 1000L until 1100L, 5000L until 6000L), dataSpans(changed, all, cdOffset = 6000, maxRequests = 3))
        // Touching spans always become one.
        assertEquals(listOf(0L until 6000L), dataSpans(all, all, cdOffset = 6000))
    }

    @Test
    fun spansCoverOnlyChangedEntries() {
        val all = listOf(entry("a.pdf", 0), entry("b.pdf", 100), entry("c.pdf", 300))
        assertEquals(listOf(100L until 300L), dataSpans(listOf(all[1]), all, cdOffset = 400))
    }

    @Test
    fun applyRemovesAndReplaces() {
        val filesDir = temp.newFolder("files")
        val library = File(filesDir, ZIP_LIBRARY_DIR).apply { mkdirs() }
        File(library, "keep.pdf").apply { writeBytes(bytes(1, 100)); setLastModified(1_000_000_000_000) }
        File(library, "old.pdf").writeBytes(bytes(2, 100))
        File(library, "gone.pdf").writeBytes(bytes(3, 100))
        File(library, "Advent").mkdirs()
        File(library, "Advent/gone.pdf").writeBytes(bytes(5, 100))
        val patch = temp.newFolder("patch")
        File(patch, "old.pdf").writeBytes(bytes(4, 100))
        File(patch, ".notae").mkdirs()
        File(patch, ".notae/library.json").writeText("{}")
        val changed = listOf(entry("old.pdf", 0), entry(".notae/library.json", 10))
        val result = applyPatch(Download.Patched(patch, changed, listOf("gone.pdf", "Advent/gone.pdf"), "\"2\"", null), filesDir)
        assertEquals(library.canonicalPath, result.canonicalPath)
        assertEquals(setOf("keep.pdf", "old.pdf", ".notae/library.json"), library.walkTopDown().filter { it.isFile }.map { it.relativeTo(library).invariantSeparatorsPath }.toSet())
        assertArrayEquals(bytes(1, 100), File(library, "keep.pdf").readBytes())
        assertEquals(1_000_000_000_000, File(library, "keep.pdf").lastModified())
        assertArrayEquals(bytes(4, 100), File(library, "old.pdf").readBytes())
        assertFalse("a folder its scores left", File(library, "Advent").exists())
        assertFalse(patch.exists())
    }

    @Test
    fun failedApplyKeepsTheLibrary() {
        val filesDir = temp.newFolder("files")
        val library = File(filesDir, ZIP_LIBRARY_DIR).apply { mkdirs() }
        File(library, "a.pdf").writeBytes(bytes(1, 100))
        val patch = temp.newFolder("patch")
        try {
            applyPatch(Download.Patched(patch, listOf(entry("missing.pdf", 0)), emptyList(), null, null), filesDir)
            fail("expected a ZipImportException")
        } catch (error: ZipImportException) {
            assertEquals(ZipImportException.Reason.UNREADABLE, error.reason)
        }
        assertEquals(listOf("a.pdf"), library.list()!!.toList())
    }

    private fun entry(name: String, offset: Long) = ZipEntryInfo(name, 0, 1, 1, 0, offset, 0)

    private fun entriesOf(zip: ByteArray): List<ZipEntryInfo> {
        val end = findEndRecord(zip)!!
        return parseCentralDirectory(zip.copyOfRange(end.cdOffset.toInt(), (end.cdOffset + end.cdSize).toInt()), end.entries)!!
    }

    private fun crc(data: ByteArray) = CRC32().apply { update(data) }.value
}

/** Bytes that compress poorly, so entries keep their size in the ZIP. */
internal fun bytes(seed: Int, size: Int): ByteArray {
    val random = java.util.Random(seed.toLong())
    return ByteArray(size).also(random::nextBytes)
}

/** A ZIP of [entries], deflated, as `zip` writes them. */
internal fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, data) in entries) {
            zip.putNextEntry(ZipEntry(name).apply { time = 1_764_000_000_000L })
            zip.write(data)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}
