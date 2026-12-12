package com.c2yz.notae.platform

import android.Manifest
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import com.c2yz.notae.core.DocumentContent
import com.c2yz.notae.core.DocumentEntry
import com.c2yz.notae.core.PlatformException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class SafLibraryTest {
    @get:Rule
    val files = TemporaryFolder()

    private lateinit var provider: FakeDocumentsProvider
    private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root").toString()
    private val library = SafLibrary(RuntimeEnvironment.getApplication())

    @Before
    fun registerProvider() {
        val info = ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        }
        provider = Robolectric.buildContentProvider(FakeDocumentsProvider::class.java).create(info).get()
    }

    @Test
    fun enumerate_lists_size_and_modified_without_opening() {
        val first = "%PDF-1.4\nroot".toByteArray()
        val nested = "%PDF-1.7\nnested".toByteArray()
        provider.add("root", FakeDocument("root.pdf", file(first), modified = 1_700_000_000_000L))
        provider.add("root", FakeDocument("nested", directory = true))
        provider.add("nested", FakeDocument("practice.PDF", file(nested)))
        provider.add("root", FakeDocument("notes.txt", file("text".toByteArray())))

        val entries = library.enumerate(tree)

        assertEquals(
            listOf(
                DocumentEntry("root.pdf", "root.pdf", first.size.toULong(), 1_700_000_000_000L),
                DocumentEntry("nested/practice.PDF", "practice.PDF", nested.size.toULong(), null),
            ),
            entries,
        )
        assertEquals(0, provider.openCount)
    }

    @Test
    fun enumerate_skips_the_notae_folder() {
        provider.add("root", FakeDocument("root.pdf", file("%PDF-1.4\nroot".toByteArray())))
        provider.add("root", FakeDocument(".notae", directory = true))
        provider.add(".notae", FakeDocument("x.pdf", file("%PDF-1.4\nx".toByteArray())))
        provider.add("root", FakeDocument("sub", directory = true))
        provider.add("sub", FakeDocument(".notae", directory = true, id = "sub-notae"))
        provider.add("sub-notae", FakeDocument("y.pdf", file("%PDF-1.4\ny".toByteArray())))

        assertEquals(listOf("root.pdf"), library.enumerate(tree).map { it.path })
    }

    @Test
    fun enumerate_skips_hidden_places_at_any_depth_and_macosx_in_the_root() {
        val pdf = file("%PDF-1.4\nx".toByteArray())
        provider.add("root", FakeDocument("root.pdf", pdf))
        provider.add("root", FakeDocument("._root.pdf", pdf))
        provider.add("root", FakeDocument(".Trash-1000", directory = true))
        provider.add(".Trash-1000", FakeDocument("files", directory = true))
        provider.add("files", FakeDocument("a.pdf", pdf))
        provider.add("root", FakeDocument("__MACOSX", directory = true))
        provider.add("__MACOSX", FakeDocument("b.pdf", pdf))
        provider.add("root", FakeDocument("sub", directory = true))
        provider.add("sub", FakeDocument(".old", directory = true))
        provider.add(".old", FakeDocument("c.pdf", pdf))
        provider.add("sub", FakeDocument("__MACOSX", directory = true, id = "sub-macosx"))
        provider.add("sub-macosx", FakeDocument("d.pdf", pdf))

        assertEquals(listOf("root.pdf", "sub/__MACOSX/d.pdf"), library.enumerate(tree).map { it.path })
    }

    @Test
    fun enumerate_treats_unknown_modified_time_as_null() {
        provider.add("root", FakeDocument("a.pdf", file("%PDF-1.4\na".toByteArray()), modified = 0L))

        assertNull(library.enumerate(tree).single().modifiedMillis)
    }

    @Test
    fun repeated_lookups_in_one_directory_list_it_once() {
        provider.add("root", FakeDocument(".notae", directory = true))
        provider.add(".notae", FakeDocument("thumbnails", directory = true))
        provider.add("thumbnails", FakeDocument("a.png", file(byteArrayOf(1))))
        provider.add("thumbnails", FakeDocument("b.png", file(byteArrayOf(2))))

        assertArrayEquals(byteArrayOf(1), library.readFile(tree, ".notae/thumbnails/a.png"))
        val before = provider.listCount("thumbnails")
        assertArrayEquals(byteArrayOf(2), library.readFile(tree, ".notae/thumbnails/b.png"))

        assertEquals(1, before)
        assertEquals(1, provider.listCount("thumbnails"))
    }

    @Test
    fun hash_reports_sha256_and_unreadable() {
        val bytes = "%PDF-1.4\nroot".toByteArray()
        provider.add("root", FakeDocument("root.pdf", file(bytes)))
        provider.add("root", FakeDocument("locked.pdf", null))

        assertEquals(sha256(bytes), library.hash(tree, "root.pdf"))
        assertEquals(1, provider.openCount)
        assertEquals(DocumentContent.Unreadable, library.hash(tree, "locked.pdf"))
        assertEquals(DocumentContent.Unreadable, library.hash(tree, "gone.pdf"))
    }

    @Test
    fun read_file_returns_bytes_or_null() {
        val json = """{"version":1}""".toByteArray()
        provider.add("root", FakeDocument(".notae", directory = true))
        provider.add(".notae", FakeDocument("library.json", file(json)))

        assertArrayEquals(json, library.readFile(tree, ".notae/library.json"))
        assertNull(library.readFile(tree, ".notae/missing.json"))
        assertNull(library.readFile(tree, "nowhere/library.json"))
    }

    @Test
    fun revoked_tree_maps_to_permission_lost() {
        provider.add("root", FakeDocument("root.pdf", file("%PDF-1.4\nroot".toByteArray())))
        provider.revoked = true

        assertThrows(PlatformException.PermissionLost::class.java) { library.enumerate(tree) }
        assertThrows(PlatformException.PermissionLost::class.java) { library.checkRoot(tree) }
        assertThrows(PlatformException.PermissionLost::class.java) { library.extractTextLayer(tree, "root.pdf") }
        assertThrows(PlatformException.PermissionLost::class.java) { library.hash(tree, "root.pdf") }
        assertThrows(PlatformException.PermissionLost::class.java) { library.readFile(tree, ".notae/library.json") }
    }

    @Test
    fun missing_root_maps_to_permission_lost() {
        for (missing in listOf(IllegalArgumentException("Failed to determine if root is child"), FileNotFoundException("root"))) {
            provider.rootFailure = missing

            assertThrows(PlatformException.PermissionLost::class.java) { library.checkRoot(tree) }
        }
    }

    @Test
    fun a_throwable_that_is_not_an_exception_becomes_unavailable() {
        val error = assertThrows(PlatformException.Unavailable::class.java) {
            platformCall<Unit> { throw OutOfMemoryError("bitmap too large") }
        }

        assertEquals("bitmap too large", error.detail)
    }

    @Test
    fun a_zip_library_folder_is_read_through_its_file_handle() {
        val root = files.newFolder("zip-library")
        val pdf = "%PDF-1.4\nave".toByteArray()
        File(root, "Nutki/sub").mkdirs()
        File(root, "Nutki/001 - Ave.pdf").writeBytes(pdf)
        File(root, "Nutki/sub/002 - Credo.PDF").writeBytes("%PDF-1.4\ncredo".toByteArray())
        File(root, "Nutki/readme.txt").writeText("t")
        File(root, ".notae").mkdirs()
        File(root, ".notae/library.json").writeText("{}")
        File(root, ".notae/hidden.pdf").writeText("x")
        for (hidden in listOf(".Trash-1000/files/a.pdf", "Nutki/.old/b.pdf", "Nutki/._001 - Ave.pdf", "__MACOSX/c.pdf")) {
            File(root, hidden).apply { parentFile!!.mkdirs() }.writeText("x")
        }
        val handle = android.net.Uri.fromFile(root).toString()

        library.checkRoot(handle)
        val entries = library.enumerate(handle).sortedBy { it.path }

        assertEquals(listOf("Nutki/001 - Ave.pdf", "Nutki/sub/002 - Credo.PDF"), entries.map { it.path })
        assertEquals("001 - Ave.pdf", entries[0].displayName)
        assertEquals(pdf.size.toULong(), entries[0].size)
        assertEquals(sha256(pdf), library.hash(handle, "Nutki/001 - Ave.pdf"))
        assertArrayEquals("{}".toByteArray(), library.readFile(handle, ".notae/library.json"))
        assertNull(library.readFile(handle, ".notae/missing.json"))
        assertThrows(PlatformException.Unavailable::class.java) { library.readFile(handle, "../outside.pdf") }
    }

    @Test
    fun a_missing_zip_library_folder_is_a_lost_root() {
        val handle = android.net.Uri.fromFile(File(files.root, "gone")).toString()
        assertThrows(PlatformException.PermissionLost::class.java) { library.checkRoot(handle) }
    }

    private fun file(bytes: ByteArray): File = files.newFile().apply { writeBytes(bytes) }

    private fun sha256(bytes: ByteArray) = DocumentContent.Sha256(sha256Hex(bytes.inputStream()))

    private companion object {
        const val AUTHORITY = "com.c2yz.notae.test.documents"
    }
}

/** A document the fake provider lists; a null [file] throws on open. */
data class FakeDocument(
    val name: String,
    val file: File? = null,
    val directory: Boolean = false,
    val modified: Long? = null,
    val id: String = name,
)

/** A document tree in memory; [revoked] makes every call fail as a revoked grant does. */
class FakeDocumentsProvider : DocumentsProvider() {
    private val children = mutableMapOf<String, MutableList<Pair<String, FakeDocument>>>()
    var revoked = false

    /** How many times a document was opened, so a test can show a listing reads nothing. */
    var openCount = 0
        private set

    /** Thrown when the root itself is queried, as a provider does for a deleted or moved tree. */
    var rootFailure: Exception? = null

    fun add(parent: String, document: FakeDocument) {
        children.getOrPut(parent) { mutableListOf() } += document.id to document
    }

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf("root_id"))

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        checkGrant()
        rootFailure?.takeIf { documentId == "root" }?.let { throw it }
        val cursor = cursor()
        if (documentId == "root") {
            cursor.addRow(arrayOf<Any?>("root", "Scores", Document.MIME_TYPE_DIR, 0, null))
        } else {
            find(documentId)?.let { cursor.addRow(row(documentId, it)) }
        }
        return cursor
    }

    private val listCounts = mutableMapOf<String, Int>()

    /** How many times the children of [parentId] were queried. */
    fun listCount(parentId: String) = listCounts[parentId] ?: 0

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        checkGrant()
        listCounts[parentDocumentId] = listCount(parentDocumentId) + 1
        val cursor = cursor()
        children[parentDocumentId].orEmpty().forEach { (id, document) -> cursor.addRow(row(id, document)) }
        return cursor
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        checkGrant()
        openCount++
        val file = find(documentId)?.file ?: throw FileNotFoundException("cannot open $documentId")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) = true

    private fun checkGrant() {
        if (revoked) throw SecurityException("Permission Denial: the tree grant was revoked")
    }

    private fun find(id: String) = children.values.flatten().firstOrNull { it.first == id }?.second

    private fun cursor() = MatrixCursor(
        arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED),
    )

    private fun row(id: String, document: FakeDocument): Array<Any?> = arrayOf(
        id,
        document.name,
        if (document.directory) Document.MIME_TYPE_DIR else if (document.name.endsWith(".txt")) "text/plain" else "application/pdf",
        document.file?.length() ?: 0,
        document.modified,
    )
}
