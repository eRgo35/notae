package com.c2yz.notae.ui.setup

import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performImeAction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.c2yz.notae.ui.theme.Tokens
import com.c2yz.notae.platform.LinkException
import com.c2yz.notae.platform.ZipImport
import com.c2yz.notae.platform.ZipImportException
import com.c2yz.notae.ui.editorInfo
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Importing scores from a ZIP: the dialog that starts it and the questions and progress over the app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ZipImportTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private fun imports(state: ZipImport? = null) = ZipImports(
        state,
        choose = { calls += "choose" },
        openLink = { calls += "open $it" },
        confirm = { calls += "confirm" },
        dismiss = { calls += "dismiss" },
        download = { url, keep -> calls += "download $url $keep" },
    )

    @Test
    fun the_dialog_downloads_the_link_and_keeps_it_up_to_date() {
        compose.setContent { NotaeTheme { ZipImportDialog(imports(), onClose = { calls += "close" }) } }
        compose.onNodeWithText("Download").assertIsNotEnabled()
        compose.onNodeWithText("Paste the link to the ZIP").performTextInput("czyz.icu/nutki")
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf("close", "download https://czyz.icu/nutki true"), calls)
    }

    @Test
    fun an_opened_link_waits_for_the_user_to_download_it() {
        compose.setContent {
            NotaeTheme { ZipImportDialog(imports(), opened = "https://czyz.icu/nutki", onClose = { calls += "close" }) }
        }
        compose.onNodeWithText("https://czyz.icu/nutki").assertExists()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf("close", "download https://czyz.icu/nutki true"), calls)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun the_keep_updated_switch_off_shows_its_thumb_in_the_muted_colour() {
        compose.setContent { NotaeTheme(dark = false) { ZipImportDialog(imports(), onClose = {}) } }
        val row = compose.onNode(hasText("Keep up to date", substring = true) and isToggleable())
        row.performClick()
        row.assertIsOff()
        // The switch ends the row; its off thumb is centred 16 dp into the 52 dp track.
        val image = row.captureToImage()
        val thumb = image.toPixelMap()[image.width - with(Density(2f)) { 36.dp.roundToPx() }, image.height / 2]
        assertEquals(Tokens.light.muted.toArgb(), thumb.toArgb())
    }

    @Test
    fun the_link_field_takes_a_web_address_without_autocorrect_and_go_downloads_it() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            NotaeTheme { ZipImportDialog(imports(), onClose = { calls += "close" }) }
        }
        val field = compose.onNode(hasContentDescription("Paste the link to the ZIP") and hasSetTextAction())
        field.performTextInput("czyz.icu/nutki")
        val info = compose.editorInfo(view)
        assertEquals(InputType.TYPE_TEXT_VARIATION_URI, info.inputType and InputType.TYPE_MASK_VARIATION)
        assertEquals(0, info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals(EditorInfo.IME_ACTION_GO, info.imeOptions and EditorInfo.IME_MASK_ACTION)
        field.performImeAction()
        assertEquals(listOf("close", "download https://czyz.icu/nutki true"), calls)
    }

    @Test
    fun go_on_a_link_that_is_not_one_does_nothing() {
        compose.setContent { NotaeTheme { ZipImportDialog(imports(), onClose = { calls += "close" }) } }
        val field = compose.onNode(hasContentDescription("Paste the link to the ZIP") and hasSetTextAction())
        field.performTextInput("http://c2yz.com/schola.zip")
        field.performImeAction()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun the_dialog_titles_are_headings() {
        compose.setContent { NotaeTheme { ZipImportDialog(imports(), onClose = {}) } }
        compose.onNodeWithText("Import scores from a ZIP").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun the_replace_question_is_a_heading() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.Confirm("Nutki.zip", Uri.parse("content://x/1")))) } }
        compose.onNodeWithText("Replace your library with the scores in “Nutki.zip”?").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    /** The replace question is a short one: on a tablet, compact and at the bottom like Turn off sync. */
    @Test
    fun the_replace_question_is_compact_at_the_bottom_on_a_tablet() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.Confirm("Nutki.zip", Uri.parse("content://x/1")))) } }
        val card = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).getBoundsInRoot()
        val window = compose.onRoot().getBoundsInRoot()

        assertEquals(440f, (card.right - card.left).value, 0.5f)
        assertEquals(40f, (window.bottom - card.bottom).value, 0.5f)
    }

    @Test
    fun keep_up_to_date_can_be_turned_off() {
        compose.setContent { NotaeTheme { ZipImportDialog(imports(), onClose = {}) } }
        compose.onNodeWithText("Paste the link to the ZIP").performTextInput("https://c2yz.com/schola.zip")
        compose.onNodeWithText("Keep up to date").performClick()
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf("download https://c2yz.com/schola.zip false"), calls)
    }

    @Test
    fun a_plain_http_link_is_not_downloaded() {
        compose.setContent { NotaeTheme { ZipImportDialog(imports(), onClose = {}) } }
        compose.onNodeWithText("Paste the link to the ZIP").performTextInput("http://c2yz.com/schola.zip")
        compose.onNodeWithText("Download").assertIsNotEnabled()
    }

    @Test
    fun a_download_shows_how_far_it_is() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.Downloading("nutki", 12_000_000, 80_000_000))) } }
        compose.onNodeWithText("Downloading “nutki”…").assertExists()
        compose.onNodeWithText("12 MB of 80 MB").assertExists()
    }

    @Test
    fun a_link_to_a_page_offers_the_browser() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.LinkFailed(LinkException.Reason.NOT_ZIP, "https://drive.google.com/x", true))) } }
        compose.onNodeWithText("Open in browser").performClick()
        assertEquals(listOf("dismiss", "open https://drive.google.com/x"), calls)
    }

    @Test
    fun an_offline_download_can_be_tried_again() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.LinkFailed(LinkException.Reason.OFFLINE, "https://czyz.icu/nutki", false))) } }
        compose.onNodeWithText("Notae could not reach the link. Check the connection and try again.").assertExists()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("dismiss", "download https://czyz.icu/nutki false"), calls)
    }

    @Test
    fun the_dialog_chooses_a_zip_file() {
        compose.setContent { NotaeTheme { ZipImportDialog(imports(), onClose = { calls += "close" }) } }
        compose.onNodeWithText("Choose ZIP file").performClick()
        assertEquals(listOf("close", "choose"), calls)
    }

    @Test
    fun a_shared_zip_asks_before_replacing_the_library() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.Confirm("Nutki.zip", Uri.parse("content://x/1")))) } }
        compose.onNodeWithText("Replace your library with the scores in “Nutki.zip”?").assertExists()
        compose.onNodeWithText("Replace").performClick()
        assertEquals(listOf("confirm"), calls)
    }

    @Test
    fun unpacking_and_failures_are_shown() {
        var state by androidx.compose.runtime.mutableStateOf<ZipImport?>(ZipImport.Unpacking("Nutki.zip"))
        compose.setContent { NotaeTheme { ZipImportStatus(imports(state)) } }
        compose.onNodeWithText("Unpacking “Nutki.zip”…").assertExists()
        state = ZipImport.Failed(ZipImportException.Reason.NO_PDFS, null)
        compose.onNodeWithText("There are no PDFs in this ZIP.").assertExists()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("dismiss"), calls)
    }

    @Test
    fun a_package_without_a_sidecar_says_what_is_missing_until_closed() {
        compose.setContent { NotaeTheme { ZipImportStatus(imports(ZipImport.NoSidecar)) } }
        compose.onNodeWithText("Notae found no library data in this package, so titles and numbers come from the file names.").assertExists()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("dismiss"), calls)
    }

    private fun page(offerSync: Boolean = true) = compose.setContent {
        NotaeTheme { LibraryLinkPage(imports(), offerSync = offerSync, onJoinSync = { calls += "join sync" }, onBack = { calls += "back" }) }
    }

    @Test
    fun the_link_page_downloads_the_address_kept_up_to_date() {
        page()
        compose.onNodeWithText("Library from a link").assertExists()
        compose.onNodeWithText("Download").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("https://czyz.icu/nutki.zip")
        compose.onNode(isToggleable()).assertIsOn()
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf("download https://czyz.icu/nutki.zip true"), calls)
    }

    @Test
    fun the_link_page_can_download_once() {
        page()
        compose.onNode(hasSetTextAction()).performTextInput("https://czyz.icu/nutki.zip")
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("Download").performClick()
        assertEquals(listOf("download https://czyz.icu/nutki.zip false"), calls)
    }

    @Test
    fun the_link_page_offers_sync_until_not_now() {
        page()
        compose.onNodeWithText("Also sync with my other devices?").assertExists()
        compose.onNodeWithText("Join sync").performClick()
        assertEquals(listOf("join sync"), calls)
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithText("Also sync with my other devices?").assertDoesNotExist()
    }

    @Test
    fun the_link_page_does_not_offer_sync_that_is_on() {
        page(offerSync = false)
        compose.onNodeWithText("Also sync with my other devices?").assertDoesNotExist()
    }

    @Test
    fun the_link_page_goes_back() {
        page()
        compose.onNode(hasContentDescription("Back to welcome")).performClick()
        assertEquals(listOf("back"), calls)
    }
}
