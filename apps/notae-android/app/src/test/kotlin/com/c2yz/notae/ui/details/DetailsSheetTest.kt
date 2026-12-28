package com.c2yz.notae.ui.details

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.assertAllClickablesLabelled
import androidx.compose.ui.test.hasClickAction
import com.c2yz.notae.ui.assertInsideWindow
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** On a phone, and on a tablet under two panes (#163), a score's details are a sheet over the library; two panes keep the pane. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class DetailsSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)
    private var backs = 0

    /** Ave Maria, No. 101 in the Adwent section, with tags, two versions and a score note. */
    private fun aveMaria(): Snapshot {
        val library = Fixture.sectioned()
        val row = library.rows[0].copy(
            title = "Ave Maria",
            composer = "Schubert",
            tags = listOf("Maryjne", "Adwent"),
            relativePath = "Pieśni/101 - Ave Maria.pdf",
            versions = 2u,
            scoreNote = "Tonacja F, wolno",
        )
        return library.copy(rows = listOf(row) + library.rows.drop(1), selection = Selection(row, previous = null, next = "key-1", position = null))
    }

    private fun show(snapshot: Snapshot, dark: Boolean = false) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = dark) { shown?.let { NotaeNavDisplay(it, onAction = { action -> actions += action }, onBack = { backs++ }) } }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private val sheet = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Score details")

    @Test
    fun phone_selection_shows_sheet_not_screen() {
        show(aveMaria())

        compose.onNode(sheet).assertExists()
        // The details screen's back arrow is not there: the library stays under the sheet.
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun tablet_selection_shows_the_sheet_too() {
        show(aveMaria())

        compose.onNode(sheet).assertIsDisplayed()
        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    fun the_sheet_shows_the_score() {
        show(aveMaria())

        compose.onNodeWithTag(DETAILS_SHEET_COVER_TAG).assertExists()
        compose.onNodeWithText("No. 101 · Adwent").assertExists()
        compose.onNode(hasText("Ave Maria") and isHeading()).assertExists()
        compose.onNodeWithText("Schubert").assertExists()
        compose.onNodeWithText("Maryjne").assertExists()
        compose.onNodeWithText("Pieśni/101 - Ave Maria.pdf").assertExists()
        compose.onNodeWithText("Versions").assertExists()
        compose.onNodeWithText("2").assertExists()
        compose.onNodeWithText("Tonacja F, wolno").assertExists()
    }

    @Test
    fun the_buttons_dispatch_their_actions() {
        val snapshot = aveMaria()
        val row = snapshot.selection!!.row
        show(snapshot)

        compose.onNodeWithText("Open score").performClick()
        compose.onNodeWithContentDescription("Add to favorites").performClick()
        compose.onNodeWithContentDescription("Add to set…").performClick()
        compose.onNodeWithContentDescription("Edit details").performClick()

        assertEquals(
            listOf(
                Action.OpenPdf(row.relativePath, row.noteKey, row.itemId),
                Action.ToggleFavorite(row.noteKey),
                Action.AddToSet(row.noteKey),
                Action.EditMetadata(row.noteKey),
            ),
            actions,
        )
    }

    @Test
    fun back_clears_the_selection() {
        show(aveMaria())

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertEquals(listOf<Action>(Action.ClearSelection), actions)
        assertEquals(0, backs)
    }

    @Test
    fun dragging_down_clears_the_selection() {
        show(aveMaria())

        compose.onNode(sheet).performTouchInput { swipeDown() }
        compose.waitForIdle()

        assertEquals(listOf<Action>(Action.ClearSelection), actions)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun portrait_tablet_sheet_is_capped_and_centred() {
        show(aveMaria())

        val bounds = compose.onNode(sheet).fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        assertTrue("at most 640 dp wide: ${bounds.width / density}", bounds.width / density <= 640f + 0.5f)
        assertEquals("centred", 400f, bounds.center.x / density, 1f)
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_small_phone_shows_the_whole_open_label() = assertOpenLabelWhole("Open score")

    @Test
    @Config(qualifiers = "pl-w412dp-h915dp-xhdpi", fontScale = 1.3f)
    fun polish_at_large_text_shows_the_whole_open_label() = assertOpenLabelWhole("Otwórz nuty")

    /** A phone on its side: Open score is on screen when the sheet opens, not below the fold (device check #7). */
    @Test
    @Config(qualifiers = "pl-w800dp-h360dp-xhdpi")
    fun phone_on_its_side_keeps_open_score_in_view() {
        show(aveMaria())
        compose.onNode(hasText("Otwórz nuty") and hasClickAction()).assertInsideWindow(compose)
    }

    private fun assertOpenLabelWhole(label: String) {
        show(aveMaria())
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        assertFalse("$label is cut short", layout.first().isLineEllipsized(0))
    }

    private fun shot(dark: Boolean, tablet: Boolean = false) {
        RuntimeEnvironment.setQualifiers(if (tablet) "+w800dp-h1280dp-xhdpi" else "+w412dp-h915dp-xhdpi")
        show(aveMaria(), dark)
        val device = if (tablet) "tablet-portrait" else "phone"
        compose.onRoot().captureRoboImage("src/test/screenshots/details-sheet-$device-${if (dark) "dark" else "light"}.png")
    }

    @Test fun shot_phone_light() = shot(dark = false)

    @Test fun shot_phone_dark() = shot(dark = true)

    /** #163, T9b: a portrait tablet's sheet, at most 640 dp wide and centred over the library. */
    @Test fun shot_tablet_portrait_light() = shot(dark = false, tablet = true)

    @Test fun shot_tablet_portrait_dark() = shot(dark = true, tablet = true)
}
