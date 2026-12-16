package com.c2yz.notae.platform

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import android.Manifest
import android.content.pm.ProviderInfo
import android.provider.DocumentsContract
import org.robolectric.Robolectric
import androidx.activity.ComponentActivity
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Test
import androidx.core.content.FileProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PdfOpenerTest {
    /** FileProvider keeps each authority's paths in a static cache, which would outlive this test's files directory. */
    @Before
    @After
    fun forgetFileProviderPaths() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
    }

    @Test
    fun pdf_intent_grants_read_and_targets_pdf_mime() {
        val document = Uri.parse("content://com.example.documents/tree/root/document/score.pdf")

        val intent = pdfViewIntent(document)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(document, intent.data)
        assertEquals("application/pdf", intent.type)
        // Read only: no write or persistable grant crosses to the viewer.
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
    }

    @Test
    fun a_zip_library_pdf_is_found_as_a_shareable_content_uri() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val pdf = File(activity.filesDir, "$ZIP_LIBRARY_DIR/Nutki/001 - Ave.pdf")
        pdf.parentFile!!.mkdirs()
        pdf.writeText("%PDF-1.4")

        val uri = PdfOpener(activity).find(zipLibraryHandle(activity.filesDir), "Nutki/001 - Ave.pdf")

        assertEquals("content", uri.scheme)
        assertEquals("${activity.packageName}.files", uri.authority)
        assertTrue(activity.contentResolver.openInputStream(uri)!!.use { it.readBytes() }.isNotEmpty())
    }

    @Test
    fun a_folder_library_pdf_is_found_as_its_readable_document_uri() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val info = ProviderInfo().apply {
            authority = DOCUMENTS
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        }
        val provider = Robolectric.buildContentProvider(FakeDocumentsProvider::class.java).create(info).get()
        val pdf = File(activity.cacheDir, "ave.pdf").apply { writeText("%PDF-1.4") }
        provider.add("root", FakeDocument("Nutki", directory = true))
        provider.add("Nutki", FakeDocument("001 - Ave.pdf", pdf))
        val tree = DocumentsContract.buildTreeDocumentUri(DOCUMENTS, "root").toString()

        val uri = PdfOpener(activity).find(tree, "Nutki/001 - Ave.pdf")

        assertEquals("content", uri.scheme)
        assertEquals(DOCUMENTS, uri.authority)
        assertTrue(activity.contentResolver.openInputStream(uri)!!.use { it.readBytes() }.isNotEmpty())
    }

    @Test
    fun one_score_is_shared_as_a_single_pdf_stream() {
        val document = Uri.parse("content://com.example.documents/document/a.pdf")

        val intent = pdfShareIntent(listOf(document))

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/pdf", intent.type)
        @Suppress("DEPRECATION")
        assertEquals(document, intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
    }

    @Test
    fun several_scores_are_shared_as_multiple_pdf_streams() {
        val documents = listOf(
            Uri.parse("content://com.example.documents/document/a.pdf"),
            Uri.parse("content://com.example.documents/document/b.pdf"),
        )

        val intent = pdfShareIntent(documents)

        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals("application/pdf", intent.type)
        @Suppress("DEPRECATION")
        assertEquals(documents, intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
    }

    private companion object {
        const val DOCUMENTS = "com.c2yz.notae.test.shared.documents"
    }

    @Test
    fun sharing_scores_says_whether_anything_was_shared() = kotlinx.coroutines.runBlocking {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val shadow = org.robolectric.Shadows.shadowOf(activity)
        val pdf = Uri.parse("content://scores/Ave.pdf")

        assertTrue(shareScores(activity, listOf("Ave.pdf")) { pdf })
        assertEquals(Intent.ACTION_CHOOSER, shadow.nextStartedActivity.action)

        // A file the library no longer has, or nothing found: nothing is shared, and the caller says so.
        org.junit.Assert.assertFalse(shareScores(activity, listOf("Gone.pdf")) { throw java.io.FileNotFoundException(it) })
        org.junit.Assert.assertFalse(shareScores(activity, emptyList()) { pdf })
        assertEquals(null, shadow.nextStartedActivity)
    }

    /** An activity whose share chooser cannot start, as when the intent is past the Binder limit. */
    class TooLargeActivity : ComponentActivity() {
        override fun startActivity(intent: Intent?) {
            throw RuntimeException("Failure from system", android.os.TransactionTooLargeException())
        }
    }

    @Test
    fun sharing_too_many_scores_says_so_instead_of_crashing() = kotlinx.coroutines.runBlocking {
        val activity = Robolectric.buildActivity(TooLargeActivity::class.java).setup().get()
        val pdf = Uri.parse("content://scores/Ave.pdf")

        org.junit.Assert.assertFalse(shareScores(activity, List(1000) { "Score $it.pdf" }) { pdf })
    }
}
