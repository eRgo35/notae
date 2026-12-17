package com.c2yz.notae.nav

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performScrollToIndex
import com.c2yz.notae.ui.library.GRID_TAG
import androidx.compose.ui.test.onRoot
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.RAIL_TAG
import com.c2yz.notae.ui.library.REORDER_TAG
import com.c2yz.notae.ui.library.SIDE_PANEL_TAG
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #160 and #163 on a tablet: the library and the details pane split 38/62 from 960 dp, the library has the whole width
 * without a selection, one tap shows a score in the pane at once and a double tap opens it; a phone's tap still opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ListDetailTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()
    private var snapshot by mutableStateOf(Fixture.library())
    private val rows = Fixture.rows
    private val ave = rows.indexOfFirst { it.title == "Ave Maria" }
    private val sheet = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Score details")

    private fun show(first: Snapshot, answer: Boolean = false) {
        snapshot = first
        compose.setContent {
            NotaeTheme {
                NotaeNavDisplay(
                    snapshot,
                    onAction = { action ->
                        actions += action
                        // As the core does: SelectScore shows the score, so the pane opens and the grid reflows.
                        if (answer && action is Action.SelectScore) snapshot = selecting(rows.indexOfFirst { it.selectionId == action.selectionId })
                    },
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun selecting(index: Int): Snapshot {
        val library = Fixture.library()
        return library.copy(
            selection = Selection(
                row = rows[index],
                previous = rows.getOrNull(index - 1)?.selectionId,
                next = rows.getOrNull(index + 1)?.selectionId,
                position = PositionOf((index + 1).toUInt(), rows.size.toUInt()),
            ),
        )
    }

    private fun widthDp(tag: String): Float {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        return node.size.width / compose.density.density
    }

    @Test
    fun pane_splits_38_62() {
        show(selecting(ave))

        val list = widthDp(LIST_PANE_TAG)
        assertEquals("the library takes 38 % of 1280 dp", 486.4f, list, 1f)
        compose.onNodeWithContentDescription("Back to library").assertIsDisplayed()
    }

    @Test
    fun library_full_width_without_selection() {
        show(Fixture.library())

        assertEquals(1280f, widthDp(LIST_PANE_TAG), 1f)
        // No "Select an item" placeholder: the details pane is not there at all.
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
        compose.onNodeWithText("Select", substring = true).assertDoesNotExist()
    }

    @Test
    fun menu_folds_while_pane_open_and_returns() {
        show(Fixture.library())
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()

        snapshot = selecting(ave)
        compose.waitForIdle()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()

        snapshot = Fixture.library()
        compose.waitForIdle()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()
    }

    @Test
    fun tablet_tap_selects_without_waiting() {
        show(Fixture.library())
        compose.mainClock.autoAdvance = false

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()

        assertEquals(listOf<Action>(Action.SelectScore(rows[ave].selectionId)), actions)
    }

    @Test
    fun double_tap_opens_once() {
        // Nothing selected: the first tap opens the pane, and the grid reflows from five columns beside the menu to two
        // beside the rail under the finger before the second tap, so another tile lies there then.
        show(Fixture.library(), answer = true)
        compose.mainClock.autoAdvance = false
        val barka = rows.indexOfFirst { it.title == "Barka" }
        val at = compose.onNodeWithContentDescription("Barka").fetchSemanticsNode().boundsInRoot.center

        compose.onRoot().performTouchInput { click(at) }
        compose.mainClock.advanceTimeBy(120)
        compose.onRoot().performTouchInput { click(at) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        val row = rows[barka]
        assertEquals(listOf(Action.SelectScore(row.selectionId), Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)), actions)
    }

    @Test
    fun a_tap_that_turns_into_a_scroll_is_not_a_double_tap() {
        show(Fixture.library())
        val ave = compose.onNodeWithContentDescription("Ave Maria, Favorite")

        compose.mainClock.autoAdvance = false
        ave.performTouchInput { click() }
        compose.mainClock.advanceTimeBy(50)
        // A second touch, soon after, that scrolls rather than taps; then the keyboard or TalkBack activates the tile.
        ave.performTouchInput { swipeUp(durationMillis = 100) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(GRID_TAG).performScrollToIndex(0)
        compose.onNodeWithContentDescription("Ave Maria, Favorite").performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(List(2) { Action.SelectScore(rows[this.ave].selectionId) }, actions)
    }

    @Test
    fun two_slow_taps_do_not_open() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performTouchInput {
            click()
            advanceEventTime(1_000)
            click()
        }
        compose.waitForIdle()

        assertEquals(List(2) { Action.SelectScore(rows[ave].selectionId) }, actions)
    }

    @Test
    @Config(qualifiers = "w960dp-h1500dp-xhdpi")
    fun wide_portrait_tablet_shows_details_as_sheet() {
        // #211: a portrait window never has the side pane, however wide; the details are the sheet.
        show(selecting(ave))

        compose.onNode(sheet).assertExists()
        compose.onNodeWithTag(LIST_PANE_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w960dp-h1500dp-xhdpi")
    fun wide_portrait_tablet_set_is_its_own_screen() {
        // #211: an open set has the full width in portrait too.
        show(palm())

        compose.onNodeWithTag(LIST_PANE_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to sets").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1500dp-h960dp-xhdpi")
    fun landscape_tablet_keeps_details_pane() {
        show(selecting(ave))

        compose.onNodeWithContentDescription("Back to library").assertIsDisplayed()
        compose.onNode(sheet).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun sideways_phone_tap_opens() {
        // A phone on its side (slim rail) is a phone: a tap opens the score, as upright.
        show(Fixture.library())

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()
        compose.waitForIdle()

        val row = rows[ave]
        assertEquals(listOf<Action>(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)), actions)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun phone_tap_still_opens() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()
        compose.waitForIdle()

        val row = rows[ave]
        assertEquals(listOf<Action>(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)), actions)
    }

    @Test
    fun rotation_keeps_selection() {
        val selected = selecting(ave)
        snapshot = selected
        val base = Configuration(compose.activity.resources.configuration)
        var landscape by mutableStateOf(true)
        compose.setContent {
            val turned = Configuration(base).apply {
                screenWidthDp = if (landscape) 1280 else 800
                screenHeightDp = if (landscape) 800 else 1280
                orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(LocalConfiguration provides turned) {
                NotaeTheme { NotaeNavDisplay(snapshot, onAction = { actions += it }, onBack = {}) }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back to library").assertIsDisplayed()
        compose.onNode(sheet).assertDoesNotExist()

        landscape = false
        compose.waitForIdle()
        compose.onNode(sheet).assertExists()
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()

        landscape = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back to library").assertIsDisplayed()
        compose.onNode(sheet).assertDoesNotExist()
        // Turning never asked the core for anything: the selection is the core's and stays.
        assertEquals(rows[ave].selectionId, snapshot.selection?.row?.selectionId)
        assertEquals(emptyList<Action>(), actions)
    }

    /** Inside Niedziela Palmowa, with the sets the core always sends. */
    private fun palm(): Snapshot = Fixture.palmSunday().copy(setCards = Fixture.setCards)

    @Test
    fun tablet_set_opens_beside_sets_list() {
        show(palm())

        // T4: the sets on the left at 38 %, the open set on the right at 62 %.
        assertEquals("the sets take 38 % of 1280 dp", 486.4f, widthDp(LIST_PANE_TAG), 1f)
        assertEquals("the set takes 62 % of 1280 dp", 793.6f, widthDp(DETAIL_PANE_TAG), 1f)
        // The open set is marked in the list (T4), the others not.
        compose.onNodeWithContentDescription("Niedziela Palmowa").assertIsSelected()
        compose.onNodeWithContentDescription("Pusty zestaw").assertIsDisplayed().assertIsNotSelected()
        // Beside the list, the set's rows move by press and drag.
        compose.onNodeWithTag(REORDER_TAG).assertIsDisplayed()
        compose.onNodeWithText("Start").assertIsDisplayed()
        compose.onNodeWithText("Msza 10:00, kantor: Anna").assertIsDisplayed()
        // The set needs no way back to a list that is already beside it.
        compose.onNodeWithContentDescription("Back to sets").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun portrait_set_is_its_own_screen() {
        show(palm())

        compose.onNodeWithTag(LIST_PANE_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Pusty zestaw").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to sets").assertIsDisplayed()
        compose.onNodeWithText("Msza 10:00, kantor: Anna").assertIsDisplayed()
    }
}
