package com.c2yz.notae.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.height
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.SectionEntry
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.components.Chrome
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The tablet library's chrome (T1, T9): the side menu with counts that folds into a rail, the large title over the
 * filter row, and the grid's fixed columns; and a phone on its side, which takes the same chrome.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class TabletLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)

    /** The library with All scores counting 223, as T1. */
    private val library = Fixture.library().let { base ->
        base.copy(sections = listOf(SectionEntry("all", SectionTitle.All, 223u)) + base.sections.drop(1))
    }

    /** Shows [snapshot]; a fold or unfold from the menu changes the shown snapshot, as the core does. */
    private fun show(snapshot: Snapshot) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme {
                shown?.let { now ->
                    LibraryScreen(now, { action ->
                        actions += action
                        if (action is Action.SetSidebarCollapsed) {
                            shown = now.copy(
                                layout = if (action.portrait) now.layout.copy(sidebarCollapsedPortrait = action.collapsed)
                                else now.layout.copy(sidebarCollapsedLandscape = action.collapsed),
                            )
                        }
                    })
                }
            }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    /** The grid's columns: the score cards level with the first one. */
    private fun columns(): Int {
        val cards = compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(GRID_TAG)) and !hasContentDescription("More actions", substring = true))
            .fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.ContentDescription) != null }
        val top = cards.first().boundsInRoot.top
        return cards.count { abs(it.boundsInRoot.top - top) < 1f }
    }

    @Test
    fun grid_columns_follow_the_chrome() {
        assertEquals(5, gridColumns(Chrome.SIDE_PANEL, paneOpen = false, selecting = false, portrait = false))
        assertEquals(6, gridColumns(Chrome.SIDE_PANEL, paneOpen = false, selecting = true, portrait = false))
        assertEquals(2, gridColumns(Chrome.SIDE_PANEL, paneOpen = true, selecting = false, portrait = false))
        assertEquals(2, gridColumns(Chrome.SIDE_PANEL, paneOpen = true, selecting = true, portrait = false))
        // Upright beside the unfolded menu, three fit the rest of the width (device check #4).
        assertEquals(3, gridColumns(Chrome.SIDE_PANEL, paneOpen = false, selecting = false, portrait = true))
        assertEquals(3, gridColumns(Chrome.RAIL, paneOpen = false, selecting = false, portrait = true))
        assertEquals(4, gridColumns(Chrome.RAIL, paneOpen = false, selecting = true, portrait = true))
        assertEquals(4, gridColumns(Chrome.SLIM_RAIL, paneOpen = false, selecting = false, portrait = false))
        assertEquals(2, gridColumns(Chrome.BOTTOM_BAR, paneOpen = false, selecting = false, portrait = true))
    }

    @Test
    fun the_menu_shows_only_when_nothing_folds_it() {
        assertTrue(sidebarShown(collapsedPref = false, paneOpen = false, selecting = false))
        assertFalse(sidebarShown(collapsedPref = true, paneOpen = false, selecting = false))
        assertFalse(sidebarShown(collapsedPref = false, paneOpen = true, selecting = false))
        assertFalse(sidebarShown(collapsedPref = false, paneOpen = false, selecting = true))
        assertFalse(sidebarShown(collapsedPref = true, paneOpen = true, selecting = true))
    }

    @Test
    fun landscape_shows_side_menu_with_counts_and_settings() {
        show(library)

        val inMenu = hasAnyAncestor(hasTestTag(SIDE_PANEL_TAG))
        compose.onNode(hasText("All scores") and inMenu).assertIsDisplayed()
        compose.onNode(hasText("223") and inMenu).assertIsDisplayed()
        listOf("Recent", "Favorites", "Sets", "Settings").forEach { compose.onNode(hasText(it) and inMenu).assertIsDisplayed() }
        // The ☰ that folds the menu sits in the menu's own head, not in the title's row.
        compose.onNode(hasContentDescription("Hide sidebar") and inMenu).assertIsDisplayed()
        compose.onNodeWithTag(RAIL_TAG).assertDoesNotExist()
        assertEquals(5, columns())
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun portrait_shows_rail() {
        show(library)

        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        compose.onNode(hasContentDescription("Settings") and hasAnyAncestor(hasTestTag(RAIL_TAG))).assertIsDisplayed()
        assertEquals(4, columns())
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun portrait_on_the_rail_unfolds_the_menu() = portraitUnfoldsAndFolds()

    @Test
    @Config(qualifiers = "w900dp-h1400dp-xhdpi")
    fun wide_portrait_starts_on_the_rail_and_unfolds_the_menu() = portraitUnfoldsAndFolds()

    /** A tablet upright starts on the rail at every width (T9); its ☰ unfolds the menu and the menu's ☰ folds it back. */
    private fun portraitUnfoldsAndFolds() {
        show(library)
        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()

        compose.onNode(hasContentDescription("Show sidebar") and hasAnyAncestor(hasTestTag(RAIL_TAG))).performClick()
        compose.waitForIdle()
        assertEquals(Action.SetSidebarCollapsed(portrait = true, collapsed = false), actions.last())
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(RAIL_TAG).assertDoesNotExist()
        compose.onNode(hasText("223") and hasAnyAncestor(hasTestTag(SIDE_PANEL_TAG))).assertIsDisplayed()
        assertEquals(3, columns())

        compose.onNode(hasContentDescription("Hide sidebar") and hasAnyAncestor(hasTestTag(SIDE_PANEL_TAG))).performClick()
        compose.waitForIdle()
        assertEquals(Action.SetSidebarCollapsed(portrait = true, collapsed = true), actions.last())
        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
    }

    /** The menu's Polish "Wszystkie utwory" is whole, at 1.0 and 1.3: it wraps rather than ends in "…" (device check #5). */
    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi")
    fun polish_menu_label_is_whole() = menuLabelWhole()

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun polish_menu_label_is_whole_in_large_text() = menuLabelWhole()

    private fun menuLabelWhole() {
        show(library)
        val label = compose.onNode(hasText("Wszystkie utwory") and hasAnyAncestor(hasTestTag(SIDE_PANEL_TAG)), useUnmergedTree = true)
        val layout = mutableListOf<TextLayoutResult>()
        label.assertIsDisplayed().fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        val text = layout.first()
        assertFalse("the label is cut short", (0 until text.lineCount).any { text.isLineEllipsized(it) } || text.hasVisualOverflow)
    }

    /** Upright beside the unfolded menu in Polish, the layout button stays in the filter row, not scrolled off it (device check #4). */
    @Test
    @Config(qualifiers = "pl-w800dp-h1280dp-xhdpi")
    fun portrait_menu_keeps_the_layout_button_in_the_filter_row() {
        val long = Fixture.sectioned("Uroczystości i święta Pańskie", "Boże Narodzenie").copy(librarySection = 0u)
        show(long.copy(layout = library.layout.copy(sidebarCollapsedPortrait = false)))
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()

        val row = compose.onNodeWithTag(FILTER_ROW_TAG).getBoundsInRoot()
        val button = compose.onNodeWithContentDescription("Układ", substring = true).assertIsDisplayed().getBoundsInRoot()
        assertTrue("the layout button $button within the filter row $row", button.left >= row.left && button.right <= row.right)
    }

    /** Upright and unfolded under two panes (#163), the details are a sheet over the library: the menu stays. */
    @Test
    @Config(qualifiers = "w900dp-h1400dp-xhdpi")
    fun wide_portrait_menu_stays_under_the_sheet() {
        val unfolded = library.copy(layout = library.layout.copy(sidebarCollapsedPortrait = false))
        show(unfolded)
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()

        val row = library.rows[0]
        shown = unfolded.copy(selection = Selection(row, null, library.rows.getOrNull(1)?.selectionId, PositionOf(1u, library.rows.size.toUInt())))
        compose.waitForIdle()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(RAIL_TAG).assertDoesNotExist()
    }

    /** The rail and the menu's labels share the fold's time and never show at once: no crossfade of the same text. */
    @Test
    fun rail_and_menu_labels_never_show_together() {
        assertEquals(1f, menuLabelAlpha(0f), 0f)
        assertEquals(0f, railAlpha(0f), 0f)
        assertEquals(0f, menuLabelAlpha(1f), 0f)
        assertEquals(1f, railAlpha(1f), 0f)
        for (step in 0..100) {
            val time = step / 100f
            assertEquals("at $time", 0f, menuLabelAlpha(time) * railAlpha(time), 0f)
        }
    }

    @Test
    fun large_title_takes_about_15_percent() {
        show(library)

        val area = compose.onNodeWithTag(LARGE_TITLE_TAG).getBoundsInRoot()
        val share = area.height.value / 800f
        assertTrue("the title area is ${area.height} of 800 dp", share in 0.12f..0.18f)
        compose.onNode(hasText("All scores") and hasAnyAncestor(hasTestTag(LARGE_TITLE_TAG))).assertIsDisplayed()
    }

    @Test
    fun filter_row_under_title_on_tablet() {
        show(library)

        val title = compose.onNodeWithTag(LARGE_TITLE_TAG).getBoundsInRoot()
        val filters = compose.onNodeWithTag(FILTER_ROW_TAG).assertIsDisplayed().getBoundsInRoot()
        assertTrue("filters $filters under the title $title", filters.top >= title.bottom)
        // The composer chip opens the composers, as on the phone.
        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.onNode(hasText("Schubert") and hasText("1")).performClick()
        assertEquals(Action.SelectSection("composer:schubert"), actions.last())
    }

    @Test
    fun fold_moves_layers_not_columns() {
        show(library)
        val grid = compose.onNodeWithTag(GRID_TAG)
        for ((button, columnsAfter) in listOf("Hide sidebar" to 6, "Show sidebar" to 5)) {
            val before = columns()
            val from = grid.getBoundsInRoot().left.value
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription(button).performClick()
            val counts = mutableListOf<Int>()
            val lefts = mutableListOf<Float>()
            repeat(FOLD_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                counts += columns()
                lefts += grid.getBoundsInRoot().left.value
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            val rest = grid.getBoundsInRoot().left.value
            // The grid takes its new columns once and keeps them while the layers move.
            assertEquals("columns while folding: $counts", listOf(columnsAfter), counts.dropWhile { it == before }.distinct())
            // The layers move over Medium, 220 ms from the frame the fold starts in: still on the way 208 ms on, at rest
            // 224 ms on.
            val start = lefts.indexOfFirst { abs(it - from) > 0.5f } - 1
            assertTrue("still moving 208 ms on: $lefts", abs(lefts[start + 13] - rest) > 0.01f)
            assertEquals("at rest 224 ms on: $lefts", rest, lefts[start + 14], 0.5f)
            assertTrue("moved through the middle: $lefts", lefts.any { abs(it - rest) > 10f })
        }
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-xhdpi")
    fun phone_on_its_side_gets_the_filter_row_and_long_press() {
        show(library)

        compose.onNodeWithTag(FILTER_ROW_TAG).assertIsDisplayed()
        // A long press selects, so the tiles carry no ⋮.
        compose.onNodeWithContentDescription("More actions for Agnus Dei").assertDoesNotExist()
        compose.onNodeWithContentDescription("Agnus Dei").performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithTag(FILTER_ROW_TAG).assertDoesNotExist()
        compose.onNodeWithContentDescription("Alleluja").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        assertTrue("a tap while selecting opens nothing: $actions", actions.none { it is Action.OpenPdf })
    }

    private companion object {
        /** Frames of 16 ms sampled through a fold. */
        const val FOLD_FRAMES = 20
    }
}
