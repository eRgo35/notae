package com.c2yz.notae.nav

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.withKeyDown
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.metadata
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.MetadataDraft
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.Row
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.details.DETAILS_BODY_TAG
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.c2yz.notae.core.LibraryView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Library (or a set) and Details as one list-detail scene on a wide, tall window (R37: at least 840 × 480 dp), and Details alone
 * below that. The core stands in as the snapshot: each test changes it as the core would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ListDetailSceneTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()
    private var backs = 0
    private var snapshot by mutableStateOf(Fixture.library())

    private fun show(first: Snapshot, onBack: () -> Unit = { backs++ }) {
        snapshot = first
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = { actions += it }, onBack = onBack) } }
        compose.waitForIdle()
    }

    /** The score at [index] of All scores, with its neighbours and place as the core sends them. */
    private fun selecting(index: Int, from: Snapshot = Fixture.library()): Snapshot {
        val rows = from.rows
        return from.copy(
            selection = Selection(
                row = rows[index],
                previous = rows.getOrNull(index - 1)?.selectionId,
                next = rows.getOrNull(index + 1)?.selectionId,
                position = PositionOf((index + 1).toUInt(), rows.size.toUInt()),
            ),
        )
    }

    /** [snapshot] with a score note long enough that the details' body scrolls beside the page. */
    private fun tall(snapshot: Snapshot): Snapshot =
        snapshot.copy(selection = snapshot.selection!!.copy(row = snapshot.selection!!.row.copy(scoreNote = List(40) { "Line ${it + 1}" }.joinToString("\n"))))

    private val sheet = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Score details")

    private val rows: List<Row> = Fixture.rows
    private val libraryTitle = hasText("All scores") and isHeading()
    private val ave = rows.indexOfFirst { it.title == "Ave Maria" }

    /** Inside a set, where a tablet's tiles keep their ⋮ (outside one a long press picks): Kyrie eleison, item 2. */
    private val palm = Fixture.palmSunday()
    private val kyrie = 1

    @Test
    fun the_keyboard_keeps_both_panes() {
        WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
        show(selecting(ave))

        // A 400 dp keyboard leaves the shell 400 dp of height; the window is still a tall tablet, so the panes stay.
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                compose.activity.window.decorView,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 800)).build(),
            )
        }
        compose.waitForIdle()

        compose.onNode(libraryTitle).assertIsDisplayed()
        compose.onNodeWithText("Open score").assertIsDisplayed()
    }

    @Test
    fun wide_window_shows_library_and_details_side_by_side() {
        show(selecting(ave))

        // The library keeps its header and scores; the details sit to their right.
        compose.onNode(libraryTitle).assertIsDisplayed()
        compose.onNodeWithTag(GRID_TAG).assertIsDisplayed()
        compose.onNodeWithText("Open score").assertIsDisplayed()
        val grid = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithContentDescription("Back to library").fetchSemanticsNode().boundsInRoot
        assertTrue("details right of the library: $grid, $back", back.left >= grid.right)
        // The shown score looks selected in the library, as 0.3.0's list did.
        compose.onNodeWithContentDescription("Ave Maria, Favorite").assertIsSelected()
        compose.onNodeWithContentDescription(rows[ave + 1].title).assert(!isSelected())
        // The banner shows once, in the library pane.
        snapshot = snapshot.copy(banner = Fixture.running)
        compose.waitForIdle()
        compose.onAllNodesWithText("Scanning library…").assertCountEquals(1)

        // The details hold the keys with nothing clicked: Right, Left, Ctrl K and Escape.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(
            listOf(
                Action.SelectScore(rows[ave + 1].selectionId),
                Action.SelectScore(rows[ave - 1].selectionId),
                Action.OpenSearch,
                Action.ClearSelection,
            ),
            actions,
        )
    }

    @Test
    fun a_set_pairs_with_its_details_too() {
        val palm = Fixture.palmSunday()
        show(selecting(1, palm))

        compose.onNodeWithText("Niedziela Palmowa").assertIsDisplayed()
        compose.onNodeWithText("2 of 9").assertIsDisplayed()
        compose.onNodeWithContentDescription("2. Kyrie eleison").assertIsSelected()
        // Escape closes the details first, not the set (the core's back order).
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf<Action>(Action.ClearSelection), actions)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun portrait_details_take_the_keys_when_they_open() {
        // The outgoing library stays composed during the transition; it must not take focus from the details.
        show(Fixture.library())
        snapshot = selecting(ave)
        compose.waitForIdle()

        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }

        assertEquals(listOf<Action>(Action.SelectScore(rows[ave + 1].selectionId)), actions)
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun short_wide_window_shows_details_as_a_sheet() {
        // #163: a short window has no two panes; the details are a sheet over the library.
        show(selecting(ave))

        compose.onNode(sheet).assertExists()
        compose.onNodeWithTag(DETAILS_BODY_TAG).assertDoesNotExist()
        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun narrow_window_shows_details_as_a_sheet() {
        // #163: under two panes (a portrait tablet) the details are a sheet over the library, not a screen.
        show(selecting(ave))

        compose.onNode(sheet).assertExists()
        compose.onNodeWithText("Open score").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    fun a_new_snapshot_reaches_the_shown_screen() {
        // Navigation 3 remembers the entries until the back stack changes; a star toggled on the same details must
        // still show.
        show(selecting(ave))
        compose.onNodeWithContentDescription("Remove from favorites").assertIsDisplayed()

        snapshot = snapshot.copy(selection = snapshot.selection!!.copy(row = rows[ave].copy(favorite = false)))
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Add to favorites").assertIsDisplayed()
    }

    @Test
    fun choosing_another_score_updates_the_detail_pane_in_place() {
        show(tall(selecting(ave)))
        compose.onNodeWithTag(DETAILS_BODY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()
        val scrolled = detailsScroll()
        assertTrue("the details body scrolled", scrolled > 0f)

        // The core answers SelectScore (from the ⋮ sheet, a key or Next) with the next selection.
        snapshot = tall(selecting(ave + 1))
        compose.waitForIdle()

        compose.onNodeWithText("${ave + 2} of ${rows.size}").assertIsDisplayed()
        compose.onNodeWithContentDescription(rows[ave + 1].title).assertIsSelected()
        compose.onNodeWithContentDescription("Ave Maria, Favorite").assert(!isSelected())
        // The same pane, updated: a new entry would start at the top.
        val range = compose.onNodeWithTag(DETAILS_BODY_TAG).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(minOf(scrolled, range.maxValue()), range.value(), 0.5f)
        compose.onNode(libraryTitle).assertIsDisplayed()
    }

    @Test
    fun back_in_two_panes_clears_selection_and_keeps_library() {
        // The core's back() with details open clears the selection. Whole pages (Relaxed), as the tablet's grid was before
        // Normal cropped them there too: the scroll this compares is the grid's estimate, which the card height sets.
        val library = Fixture.library()
        show(selecting(ave, library.copy(layout = library.layout.copy(libraryView = LibraryView.RELAXED)))) {
            backs++
            snapshot = snapshot.copy(selection = null)
        }
        compose.onNodeWithTag(GRID_TAG).performScrollToIndex(12)
        compose.waitForIdle()
        compose.onNode(libraryTitle).assertIsDisplayed()
        val scrolled = gridScroll()
        assertTrue("the grid scrolled", scrolled > 0f)
        val first = firstVisibleScore()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertEquals(1, backs)
        assertEquals(emptyList<Action>(), actions)
        compose.onNodeWithText("Open score").assertDoesNotExist()
        compose.onNode(libraryTitle).assertIsDisplayed()
        // The grid keeps its place rather than going back to the top: the score that led it beside the pane is still in
        // view. Its columns change from two to five, so the raw scroll is not the same.
        assertTrue("the grid stays scrolled", gridScroll() > 0f)
        assertScoreInView(first)
        // The library holds the keys again: Ctrl K opens search with nothing clicked.
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        assertEquals(listOf<Action>(Action.OpenSearch), actions)
    }

    @Test
    fun keys_step_again_after_an_overlay_closes_beside_the_library() {
        val next = Action.SelectScore(palm.rows[kyrie + 1].selectionId)
        show(selecting(kyrie, palm))

        // The metadata editor opens over both panes and closes again.
        val editing = snapshot
        snapshot = editing.copy(metadataEditor = MetadataDraft(rows[ave].noteKey, "", "Ave Maria", "Schubert", emptyList(), null))
        compose.waitForIdle()
        snapshot = editing
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(listOf<Action>(next), actions)

        // The library's own ⋮ menu (a set's: elsewhere a long press picks instead) opens at the ⋮ in its pane, and
        // Escape closes it.
        compose.onNodeWithContentDescription("More actions for Kyrie eleison").performClick()
        compose.onNode(isPopup()).assertExists()
        libraryRoot().performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(listOf<Action>(next, next), actions)
    }

    @Test
    fun ctrl_k_from_the_details_shows_search_on_top_and_back_returns_to_them() {
        show(selecting(ave))
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        assertEquals(listOf<Action>(Action.OpenSearch), actions)

        // The core keeps the selection under Search (ruling R45): Search is shown on top and takes the keys.
        snapshot = snapshot.copy(screen = Screen.Search)
        compose.waitForIdle()
        compose.onNodeWithText("Search your library").assertIsDisplayed()
        compose.onNodeWithText("Open score").assertDoesNotExist()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf(Action.OpenSearch, Action.CloseSearch), actions)

        // Back goes to the core, which closes Search and keeps the selection: the details show again with the keys.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, backs)
        snapshot = snapshot.copy(screen = Screen.Library)
        compose.waitForIdle()
        compose.onNodeWithText("Open score").assertIsDisplayed()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(Action.SelectScore(rows[ave + 1].selectionId), actions.last())
    }

    @Test
    fun escape_closes_the_sheet_beside_the_details_not_the_details() {
        show(selecting(kyrie, palm))
        enterTouchMode()

        compose.onNodeWithContentDescription("More actions for Kyrie eleison").performClick()
        // The menu's Edit details, beside the details' own.
        compose.onAllNodesWithText("Edit details").assertCountEquals(2)
        libraryRoot().performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()

        compose.onAllNodesWithText("Edit details").assertCountEquals(1)
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    fun a_keyboard_opened_sheet_beside_the_details_focuses_its_first_action() {
        // Opened with Enter, as with a keyboard, so the window is not in touch mode: the library takes focus when the
        // sheet opens (for Escape in touch mode), and the sheet's first action must still win it.
        show(selecting(kyrie, palm))
        setTouchMode(false)
        compose.onNodeWithContentDescription("More actions for Kyrie eleison").requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertFalse(compose.activity.window.decorView.isInTouchMode)
        // The details have an Open score button too, in the right pane; the sheet sits over the library on the left.
        val openScore = compose.onAllNodesWithText("Open score")
        val sheetAction = (0..1).map { openScore[it] }.minBy { it.fetchSemanticsNode().boundsInRoot.left }
        sheetAction.assertIsFocused()
    }

    /**
     * The library's window, not the ⋮ menu's popup over it. A device sends Escape to the popup, whose window turns it
     * into Back and closes; Compose's test input reaches only Compose, so Escape goes to the library, which closes the
     * menu as it closes a sheet.
     */
    private fun libraryRoot() = compose.onNode(isRoot() and hasAnyDescendant(hasContentDescription("More actions for Kyrie eleison")))

    /** A tablet is in touch mode, where the sheet's actions cannot take the focus. */
    private fun enterTouchMode() = setTouchMode(true)

    /**
     * Sets touch mode on the window's ViewRootImpl, as a touch ([on]) or a key press does on a device: Robolectric does
     * not follow the input Compose's test rule injects.
     */
    private fun setTouchMode(on: Boolean) {
        compose.runOnIdle {
            val root = View::class.java.getMethod("getViewRootImpl").invoke(compose.activity.window.decorView)
            val ensure = root.javaClass.getDeclaredMethod("ensureTouchModeLocally", Boolean::class.javaPrimitiveType)
            ensure.isAccessible = true
            ensure.invoke(root, on)
            assertEquals(on, compose.activity.window.decorView.isInTouchMode)
            // Touch mode is the display's on a device: a window opened later (the ⋮ menu's popup) starts in it too.
            val global = Class.forName("org.robolectric.shadows.ShadowWindowManagerGlobal").getDeclaredMethod("setInTouchMode", Boolean::class.javaPrimitiveType)
            global.isAccessible = true
            global.invoke(null, on)
        }
    }

    private fun detailsScroll(): Float =
        compose.onNodeWithTag(DETAILS_BODY_TAG).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** The cards in the score grid, without their ⋮. */
    private fun gridCards() =
        compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(GRID_TAG)) and !hasContentDescription("More actions", substring = true))
            .fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.ContentDescription) != null }

    /** The first score wholly in the grid's view: the top row's first card. */
    private fun firstVisibleScore(): String {
        val grid = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInRoot
        return gridCards()
            .filter { it.boundsInRoot.top >= grid.top - 0.5f && it.boundsInRoot.bottom <= grid.bottom + 0.5f }
            .minWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
            .config[SemanticsProperties.ContentDescription].first()
    }

    /** The card of [score] lies within the grid's view. */
    private fun assertScoreInView(score: String) {
        val grid = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInRoot
        val card = gridCards().firstOrNull { it.config[SemanticsProperties.ContentDescription].first() == score }
        assertTrue("$score is composed in the grid", card != null)
        val bounds = card!!.boundsInRoot
        assertTrue("$score at $bounds is in the grid's view $grid", bounds.bottom > grid.top + 0.5f && bounds.top < grid.bottom - 0.5f)
    }

    private fun gridScroll(): Float =
        compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** A scene of [keys], the last one on top, for the transition rule. */
    private fun scene(vararg keys: NavKey): Scene<NavKey> = object : Scene<NavKey> {
        override val key: Any = keys.last()
        override val entries: List<NavEntry<NavKey>> = listOf(entry(keys.last()))
        override val previousEntries: List<NavEntry<NavKey>> = keys.dropLast(1).map { entry(it) }
        override val content: @androidx.compose.runtime.Composable () -> Unit = {}
    }

    private fun entry(key: NavKey) = NavEntry(key, metadata = metadata { if (key is Route.Library) put(SectionKey, key.section) }) {}

    private val order = listOf("all", "favorites", "sets", "recent", "composer:Bach")

    @Test
    fun lateralSlidesInSectionOrder() {
        assertEquals(Lateral.Forward, lateral(scene(Route.Library("all")), scene(Route.Library("sets")), order))
        assertEquals(Lateral.Backward, lateral(scene(Route.Library("recent")), scene(Route.Library("favorites")), order))
    }

    @Test
    fun setupAndLoadingFade() {
        assertEquals(Lateral.Fade, lateral(scene(Route.Setup), scene(Route.Library("all")), order))
        assertEquals(Lateral.Fade, lateral(scene(Route.Loading), scene(Route.Library("sets")), order))
    }

    @Test
    fun deeperIsNotLateral() {
        val sets = scene(Route.Library("sets"))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Set("s1")), order))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Details("d1")), order))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Search), order))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Settings), order))
    }

    @Test
    fun unknownSectionSlidesFromTheEnd() {
        assertEquals(Lateral.Forward, lateral(scene(Route.Library("all")), scene(Route.Library("composer:Unknown")), order))
        assertEquals(Lateral.Backward, lateral(scene(Route.Library("composer:Unknown")), scene(Route.Library("all")), order))
    }
}
