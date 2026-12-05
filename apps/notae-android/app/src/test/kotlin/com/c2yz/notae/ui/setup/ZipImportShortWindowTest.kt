package com.c2yz.notae.ui.setup

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A phone in landscape with the soft keyboard up leaves about 150 dp above it (issue 103). The dialog's content scrolls,
 * so the link field can be brought into view, and its buttons stay in view.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h150dp-xhdpi")
class ZipImportShortWindowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun the_link_field_scrolls_into_view_and_the_buttons_stay_in_view() {
        compose.setContent { NotaeTheme { ZipImportDialog(ZipImports.None, onClose = {}) } }

        compose.onNodeWithText("Paste the link to the ZIP").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Choose ZIP file").assertIsDisplayed()
    }
}
