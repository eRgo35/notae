package com.c2yz.notae.ui.library

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Selection mode on a phone (#142): a long press selects the score and shows the selection's top bar and action bar;
 * taps then toggle, All selects every visible score, Back or leaving the section ends it, and the bar's actions go to
 * the core for the selected scores. The phone's tiles have no ⋮; a long press on a set opens its actions sheet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class SelectionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()
    private var snapshot by mutableStateOf(Fixture.library().copy(setCards = Fixture.setCards))

    private fun show(start: Snapshot = snapshot) {
        snapshot = start
        compose.setContent { NotaeTheme { LibraryScreen(snapshot, { actions += it }) } }
    }

    private fun longPress(label: String) = compose.onNodeWithContentDescription(label).performTouchInput { longClick() }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun long_press_enters_selection_and_shows_count() {
        show()

        longPress("Agnus Dei")

        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Agnus Dei").assertIsSelected()
        compose.onNodeWithContentDescription("Alleluja").assertIsNotSelected()
        assertTrue("a long press opens nothing: $actions", actions.isEmpty())
    }

    @Test
    fun tap_in_selection_toggles() {
        show()
        longPress("Agnus Dei")

        compose.onNodeWithContentDescription("Alleluja").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Alleluja").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        // Deselecting the last one leaves the mode.
        compose.onNodeWithContentDescription("Agnus Dei").performClick()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
        assertTrue("taps while selecting open nothing: $actions", actions.isEmpty())
    }

    @Test
    fun select_all_selects_visible_scores() {
        show()
        longPress("Agnus Dei")

        compose.onNodeWithTag(SELECT_ALL_TAG).performClick()
        compose.onNodeWithText("${Fixture.rows.size} selected").assertIsDisplayed()
        // All again clears the selection, which ends the mode.
        compose.onNodeWithTag(SELECT_ALL_TAG).performClick()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    @Test
    fun back_leaves_selection_first() {
        show()
        longPress("Agnus Dei")

        back()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Favorites").assertIsDisplayed()
        assertTrue("Back stays in the screen: $actions", actions.isEmpty())
    }

    @Test
    fun changing_section_clears_selection() {
        show()
        longPress("Agnus Dei")
        compose.onNodeWithText("1 selected").assertIsDisplayed()

        snapshot = snapshot.copy(sectionKey = "favorites", title = SectionTitle.Favorites)
        compose.waitForIdle()
        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
        snapshot = snapshot.copy(sectionKey = "all", title = SectionTitle.All)
        compose.waitForIdle()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    @Test
    fun favorite_with_mixed_selection_favorites_the_rest() {
        show()
        longPress("Agnus Dei")
        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()

        compose.onNodeWithText("Favorite").performClick()

        assertEquals(listOf<Action>(Action.ToggleFavorite("key-0")), actions)
        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    @Test
    fun favorite_with_only_favorites_removes_them() {
        show()
        longPress("Ave Maria, Favorite")

        compose.onNodeWithText("Unfavorite").performClick()

        assertEquals(listOf<Action>(Action.ToggleFavorite("key-2")), actions)
    }

    @Test
    fun details_enabled_only_for_one() {
        show()
        longPress("Agnus Dei")
        compose.onNodeWithText("Details").assertIsEnabled()
        compose.onNodeWithContentDescription("Alleluja").performClick()
        compose.onNodeWithText("Details").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Alleluja").performClick()

        compose.onNodeWithText("Details").performClick()

        assertEquals(listOf<Action>(Action.SelectScore("key-0")), actions)
    }

    @Test
    fun add_to_set_dispatches_add_scores_to_set() {
        show()
        longPress("Agnus Dei")
        compose.onNodeWithContentDescription("Alleluja").performClick()

        compose.onNodeWithText("Add to set").performClick()
        compose.onNodeWithText("Niedziela Palmowa").performClick()

        assertEquals(listOf<Action>(Action.AddScoresToSet("palm", listOf("key-0", "key-1"))), actions)
        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    @Test
    fun add_to_set_ends_with_the_selection_and_keeps_its_count_while_closing() {
        show()
        longPress("Agnus Dei")
        compose.onNodeWithText("Add to set").performClick()
        compose.onNodeWithText("Niedziela Palmowa").assertIsDisplayed()

        // The picked score leaves the library (a sync), so the selection ends under the sheet.
        snapshot = snapshot.copy(rows = snapshot.rows.filter { it.title != "Agnus Dei" })
        compose.waitForIdle()
        compose.onNodeWithText("Niedziela Palmowa").assertDoesNotExist()

        // The next selection starts without the sheet.
        longPress("Alleluja")
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Niedziela Palmowa").assertDoesNotExist()

        // Picking a set ends the selection; the closing sheet still says how many it added.
        compose.onNodeWithText("Add to set").performClick()
        compose.onNodeWithText("Niedziela Palmowa").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Niedziela Palmowa").performClick()
        compose.mainClock.advanceTimeBy(48)
        compose.onNode(hasText("Add to set") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("0 selected", useUnmergedTree = true).assertCountEquals(0)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun the_selection_count_is_announced() {
        show()
        longPress("Agnus Dei")

        val title = compose.onNodeWithText("1 selected").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, title.config[SemanticsProperties.LiveRegion])
    }

    @Test
    fun share_dispatches_share_scores() {
        show()
        longPress("Alleluja")
        compose.onNodeWithContentDescription("Agnus Dei").performClick()

        compose.onNodeWithText("Share").performClick()

        // In the library's order, not the order they were picked in.
        assertEquals(listOf<Action>(Action.ShareScores(listOf("key-0", "key-1"))), actions)
    }

    @Test
    fun selection_controls_are_labelled_and_large_enough() {
        show()
        longPress("Agnus Dei")

        compose.onNodeWithText("Favorites").assertDoesNotExist()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(Density(compose.activity))
    }

    @Test
    fun phone_tiles_have_no_more_button() {
        show()
        compose.onAllNodesWithContentDescription("More actions for Agnus Dei").assertCountEquals(0)

        snapshot = snapshot.copy(layout = snapshot.layout.copy(libraryView = LibraryView.LIST))
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Agnus Dei").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("More actions for Agnus Dei").assertCountEquals(0)
    }

    @Test
    fun long_press_on_a_set_opens_its_actions() {
        show(Fixture.sets())

        longPress("Niedziela Palmowa")

        compose.onNodeWithText("Edit set").assertIsDisplayed()
        assertTrue("the set does not open: $actions", actions.isEmpty())
    }

    /** [snapshot] with the score at [index] shown in the details pane, as the core sends it. */
    private fun showing(index: Int, from: Snapshot = snapshot): Snapshot {
        val rows = from.rows
        return from.copy(selection = Selection(rows[index], rows.getOrNull(index - 1)?.selectionId, rows.getOrNull(index + 1)?.selectionId, PositionOf((index + 1).toUInt(), rows.size.toUInt())))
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
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun tablet_long_press_selects_and_folds_menu() {
        show()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()
        // As on the phone, a long press picks, so the tiles carry no ⋮.
        compose.onAllNodesWithContentDescription("More actions for", substring = true).assertCountEquals(0)
        // TalkBack offers the long press as "Select", as on the phone.
        val tile = compose.onNodeWithContentDescription("Agnus Dei").fetchSemanticsNode()
        assertEquals("Select", tile.config[SemanticsActions.OnLongClick].label)

        longPress("Agnus Dei")

        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithTag(SELECT_ALL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()
        assertEquals(6, columns())
        // The check circles take the tiles' corner; the bar beside the rail holds the actions.
        compose.onAllNodesWithContentDescription("More actions", substring = true).assertCountEquals(0)
        listOf("Favorite", "Add to set", "Share", "Details").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        // A tap picks rather than showing the score or opening it.
        compose.onNodeWithContentDescription("Alleluja").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        assertTrue("a long press and a tap while picking show nothing: $actions", actions.isEmpty())

        back()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertIsDisplayed()
        assertEquals(5, columns())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun tablet_details_with_one_opens_pane() {
        // The core: a score selected shows in the pane; ClearSelection closes it.
        snapshot = showing(1)
        compose.setContent {
            NotaeTheme {
                LibraryScreen(snapshot, {
                    actions += it
                    when (it) {
                        is Action.SelectScore -> snapshot = showing(snapshot.rows.indexOfFirst { row -> row.selectionId == it.selectionId })
                        Action.ClearSelection -> snapshot = snapshot.copy(selection = null)
                        else -> Unit
                    }
                })
            }
        }

        // Starting to pick closes the pane, so the rail and six columns have the room.
        longPress("Agnus Dei")
        assertEquals(listOf<Action>(Action.ClearSelection), actions)
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        assertEquals(6, columns())

        compose.onNodeWithText("Details").performClick()

        assertEquals(listOf(Action.ClearSelection, Action.SelectScore("key-0")), actions)
        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
        assertEquals("key-0", snapshot.selection?.row?.selectionId)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun selection_survives_rotation() {
        // The window turns from landscape (two panes, side menu) to portrait (800 dp: the rail, details as a sheet).
        var portrait by mutableStateOf(false)
        val restore = StateRestorationTester(compose)
        restore.setContent {
            val window = LocalConfiguration.current
            val turned = remember(window, portrait) {
                Configuration(window).apply { if (portrait) { screenWidthDp = 800; screenHeightDp = 1280 } }
            }
            CompositionLocalProvider(LocalConfiguration provides turned) { NotaeTheme { LibraryScreen(snapshot, { actions += it }) } }
        }
        longPress("Agnus Dei")
        compose.onNodeWithContentDescription("Alleluja").performClick()
        assertEquals(6, columns())

        portrait = true
        restore.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Agnus Dei").assertIsSelected()
        compose.onNodeWithContentDescription("Alleluja").assertIsSelected()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()
        assertEquals(4, columns())
        // Details with one picked still shows it (in the sheet below 960 dp) and ends the selection.
        compose.onNodeWithContentDescription("Alleluja").performClick()
        compose.onNodeWithText("Details").performClick()
        assertEquals(listOf<Action>(Action.SelectScore("key-0")), actions)
        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun back_leaves_selection_before_pane() {
        // The pane stays open here (this core never closes it), so Back meets both: the selection goes first.
        var backs = 0
        snapshot = showing(1)
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = { actions += it }, onBack = { backs++ }) } }
        compose.onNodeWithText("Open score").assertIsDisplayed()
        longPress("Agnus Dei")
        compose.onNodeWithText("1 selected").assertIsDisplayed()

        back()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
        assertEquals("Back ends the selection, not the pane", 0, backs)
        back()
        assertEquals(1, backs)
    }

    @Test
    fun share_is_held_back_above_the_limit_and_says_why() {
        var shared = 0
        var canShare by mutableStateOf(false)
        compose.setContent {
            NotaeTheme {
                SelectionActions(
                    allFavorite = false,
                    canAddToSet = true,
                    single = false,
                    canShare = canShare,
                    onFavorite = {},
                    onAddToSet = {},
                    onShare = { shared++ },
                    onDetails = {},
                )
            }
        }

        compose.onNodeWithText("Share").performClick()
        assertEquals("too many picks share nothing", 0, shared)
        assertEquals(
            "You can share up to $SHARE_MAX scores at a time",
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),
        )

        canShare = true
        compose.onNodeWithText("Share").performClick()
        assertEquals(1, shared)
    }

    /** Polish at large text on a phone: "Dodaj do zestawu" takes its two lines whole, not "Dodaj do z…" (device check #9). */
    @Test
    @Config(qualifiers = "pl-w411dp-h915dp-xhdpi", fontScale = 1.3f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun polish_bar_labels_are_whole_in_large_text() {
        compose.setContent {
            NotaeTheme {
                SelectionActions(false, canAddToSet = true, single = true, canShare = true, onFavorite = {}, onAddToSet = {}, onShare = {}, onDetails = {})
            }
        }
        for (label in listOf("Ulubione", "Dodaj do zestawu", "Udostępnij", "Szczegóły")) {
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            val text = layout.first()
            assertFalse("$label is cut short", (0 until text.lineCount).any { text.isLineEllipsized(it) } || text.didOverflowHeight)
        }
    }

    /**
     * ⋮ › Select (#186) opens the selection mode with nothing picked: "0 selected", All unticked, a check circle on every
     * tile and the actions disabled until a pick. Putting the last pick back keeps the mode; Back leaves it.
     */
    @Test
    fun select_in_the_menu_starts_with_nothing_picked() {
        show()

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Select").performClick()

        compose.onNodeWithText("0 selected").assertIsDisplayed()
        compose.onNodeWithTag(SELECT_ALL_TAG).assertIsDisplayed().assertIsOff()
        assertTrue(compose.onAllNodesWithTag(CHECK_CIRCLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        for (label in listOf("Favorite", "Add to set", "Share", "Details")) compose.onNodeWithText(label).assertIsNotEnabled()
        compose.onNodeWithContentDescription("Agnus Dei").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Favorite").assertIsEnabled()
        compose.onNodeWithContentDescription("Agnus Dei").performClick()
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        // All, then All again, picks every score and then none, still selecting.
        compose.onNodeWithTag(SELECT_ALL_TAG).performClick()
        compose.onNodeWithText("${Fixture.rows.size} selected").assertIsDisplayed()
        compose.onNodeWithTag(SELECT_ALL_TAG).performClick()
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        assertTrue("picking opens nothing: $actions", actions.isEmpty())

        back()

        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    /** On a tablet Select is in the header's ⋮ beside Search, with Layout. */
    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun tablet_select_in_the_header_menu() {
        show()

        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("Select").performClick()

        compose.onNodeWithText("0 selected").assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithText("Details").assertIsNotEnabled()
    }

    /** Select's mode with nothing picked survives a turn of the window, as the picks do. */
    @Test
    fun an_empty_selection_mode_is_saved() {
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        val state = SelectionState().apply { start() }
        val saved = with(SelectionState.Saver) { scope.save(state) } ?: error("nothing saved")
        val restored = SelectionState.Saver.restore(saved) ?: error("nothing restored")

        assertTrue(restored.selecting)
        assertEquals(emptySet<String>(), restored.ids)
        restored.clear()
        assertFalse(restored.selecting)
    }

    /** A few thousand picks would push the activity's saved state past its limit: past the cap, none are saved (M5). */
    @Test
    fun a_huge_selection_is_not_saved() {
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        fun saved(count: Int) = with(SelectionState.Saver) { scope.save(SelectionState(List(count) { "key-$it" }.toSet())) } as List<*>? ?: emptyList<Any>()

        assertEquals(SAVED_PICKS_MAX, saved(SAVED_PICKS_MAX).count { it is String })
        assertEquals(0, saved(SAVED_PICKS_MAX + 1).count { it is String })
    }
}
