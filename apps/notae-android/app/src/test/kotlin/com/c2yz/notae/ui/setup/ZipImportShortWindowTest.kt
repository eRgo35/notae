package com.c2yz.notae.ui.setup

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A Pixel 7 in landscape with the soft keyboard up leaves the dialog 121 dp between the status bar and the keyboard
 * (issue 103). The dialog's fixed chrome (26 dp top padding, 20 dp spacing, 56 dp buttons, 8 dp bottom padding) took
 * 110 dp of it while the buttons were pinned, which left an 11 dp strip for the link field. Each part must be shown
 * whole once scrolled to, not merely a sliver of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w914dp-h121dp-xxhdpi")
class ZipImportShortWindowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun the_focused_link_field_its_download_and_the_buttons_are_shown_whole() {
        compose.setContent { NotaeTheme { ZipImportDialog(ZipImports.None, onClose = {}) } }

        val field = compose.onNode(hasSetTextAction())
        field.performScrollTo().performClick().performTextInput("https://example.com/a.zip")
        field.assertShownWhole()
        compose.onNodeWithText("Download").performScrollTo().assertShownWhole()
        compose.onNodeWithText("Choose ZIP file").performScrollTo().assertShownWhole()
        compose.onNodeWithText("Cancel").performScrollTo().assertShownWhole()
    }

    /** The node's bounds clipped by the scrolling area and the card are as tall as the node itself. */
    private fun SemanticsNodeInteraction.assertShownWhole() {
        val node = fetchSemanticsNode()
        assertEquals("visible height, px", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }
}
