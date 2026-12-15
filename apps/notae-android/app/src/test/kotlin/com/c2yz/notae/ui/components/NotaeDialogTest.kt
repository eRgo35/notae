package com.c2yz.notae.ui.components

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpRect
import com.c2yz.notae.ui.settings.SyncTurnOffDialog
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A short question (Turn off sync): compact and at the bottom on a tablet, as it was on a phone (#162). */
@RunWith(RobolectricTestRunner::class)
class NotaeDialogTest {
    @get:Rule
    val compose = createComposeRule()

    /** The window's and the dialog card's bounds, in dp. */
    private fun turnOffSync(): Pair<DpRect, DpRect> {
        compose.setContent { NotaeTheme { SyncTurnOffDialog({}, {}) } }
        compose.waitForIdle()
        val card = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).getBoundsInRoot()
        return compose.onRoot().getBoundsInRoot() to card
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun tablet_question_dialog_is_440_and_bottom_anchored() {
        val (window, card) = turnOffSync()

        assertEquals(440f, (card.right - card.left).value, 0.5f)
        assertEquals(40f, (window.bottom - card.bottom).value, 0.5f)
        // Centred across the window.
        assertEquals((card.left - window.left).value, (window.right - card.right).value, 0.5f)
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun phone_dialog_unchanged() {
        val (window, card) = turnOffSync()

        // The phone's floating dialog: 12 dp from the sides and the bottom edge.
        assertEquals(12f, (card.left - window.left).value, 0.5f)
        assertEquals(12f, (window.right - card.right).value, 0.5f)
        assertEquals(12f, (window.bottom - card.bottom).value, 0.5f)
    }
}
