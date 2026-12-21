package com.c2yz.notae.ui.library

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.runtime.CompositionLocalProvider
import com.c2yz.notae.core.Action
import com.c2yz.notae.nav.LocalInDetailPane
import com.c2yz.notae.core.Banner
import com.c2yz.notae.core.ComposerEntry
import com.c2yz.notae.core.Failure
import com.c2yz.notae.core.LibraryLayout
import com.c2yz.notae.core.LibrarySection
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.PdfOpenError
import com.c2yz.notae.core.Row
import com.c2yz.notae.core.ScanSummary
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.SetsSort
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.core.Subtitle
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.components.SCROLL_BUBBLE_TAG
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The library screen: the Action each control sends, what a crafted snapshot shows, labels and 48 dp targets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class LibraryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)

    private fun show(snapshot: Snapshot) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme {
                shown?.let { LibraryScreen(it, { action -> actions += action }) }
            }
        }
        checkTargets(density)
    }

    private fun checkTargets(density: Density) {
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    @Test
    fun gliding_scores_snap_to_their_places_when_the_columns_change() {
        var width by mutableStateOf(720.dp)
        var rows by mutableStateOf(Fixture.rows)
        compose.setContent {
            NotaeTheme { ScoreGrid(rows.map { SetEntry.Piece(it) }, {}, {}, {}, Modifier.width(width).height(1600.dp)) }
        }
        val fourth = compose.onNodeWithContentDescription("More actions for ${Fixture.rows[3].title}", useUnmergedTree = true)
        val before = fourth.getBoundsInRoot()
        // A score taken out sets the others gliding, as a search narrowing the scores does; the details then open a
        // pane beside the grid, or close it, while they are on their way.
        compose.mainClock.autoAdvance = false
        rows = Fixture.rows.drop(1)
        repeat(GLIDE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val gliding = fourth.getBoundsInRoot()
        assertTrue("the score is on its way: $before, $gliding", !near(gliding, before))
        width = 1000.dp
        val grid = compose.onNodeWithTag(GRID_TAG)
        repeat(SNAP_FRAMES) {
            if (grid.getBoundsInRoot().right == 1000.dp) return@repeat
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val frames = List(SNAP_FRAMES) {
            fourth.getBoundsInRoot().also {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val after = fourth.getBoundsInRoot()
        assertTrue("the score is in its place from the new columns on: $gliding, $frames, $after", frames.all { near(it, after) })
    }

    @Test
    fun scores_snap_to_their_places_when_the_columns_change() {
        var width by mutableStateOf(720.dp)
        var rows by mutableStateOf(Fixture.rows)
        compose.setContent {
            NotaeTheme { ScoreGrid(rows.map { SetEntry.Piece(it) }, {}, {}, {}, Modifier.width(width).height(1600.dp)) }
        }
        // The fourth score moves between the second row and the first as the grid goes between three columns and five,
        // as when the details pane closes and opens beside it.
        val fourth = compose.onNodeWithContentDescription("More actions for ${Fixture.rows[3].title}", useUnmergedTree = true)
        val grid = compose.onNodeWithTag(GRID_TAG)
        for (next in listOf(1000.dp, 720.dp)) {
            val before = fourth.getBoundsInRoot()
            compose.mainClock.autoAdvance = false
            width = next
            // Frame by frame from when the grid takes its new width.
            repeat(SNAP_FRAMES) {
                if (grid.getBoundsInRoot().right == next) return@repeat
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            val frames = List(SNAP_FRAMES) {
                fourth.getBoundsInRoot().also {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                }
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            val after = fourth.getBoundsInRoot()
            assertTrue("the columns change at $next dp: $before, $after", abs(after.top.value - before.top.value) > 50f)
            // For the frame the grid takes its new width the card is still where it was; from the next it is in its new place.
            assertTrue("the score is in its place from the frame after at $next dp: $before, $frames, $after", frames.drop(1).all { near(it, after) })
        }

        // A score taken out of the grid still lets the others glide into its place.
        val before = fourth.getBoundsInRoot()
        compose.mainClock.autoAdvance = false
        rows = Fixture.rows.drop(1)
        val frames = List(SNAP_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            fourth.getBoundsInRoot()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val after = fourth.getBoundsInRoot()
        assertTrue("the score moves: $before, $after", !near(before, after))
        assertTrue("the score glides: $before, $frames, $after", frames.any { !near(it, before) && !near(it, after) })
    }

    @Test
    fun grid_and_list_follow_library_view() {
        show(Fixture.library().withView(LibraryView.GRID))

        compose.onNodeWithTag(GRID_TAG).assertIsDisplayed()
        compose.onNodeWithTag(LIST_TAG).assertDoesNotExist()
        // ⋮ › View (#207) opens the View menu of all three layouts, as Settings offers them, the current one ticked.
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("View").performClick()
        compose.onNode(hasText("Normal") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Relaxed").performClick()
        assertEquals(listOf<Action>(Action.SetLibraryView(LibraryView.RELAXED)), actions)
        compose.onNodeWithText("Compact").assertDoesNotExist()

        shown = Fixture.library().withView(LibraryView.LIST)
        compose.waitForIdle()

        compose.onNodeWithTag(LIST_TAG).assertIsDisplayed()
        compose.onNodeWithTag(GRID_TAG).assertDoesNotExist()
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        // The menu's own items hold no values.
        compose.onNodeWithText("Compact").assertDoesNotExist()
        compose.onNodeWithText("View").performClick()
        compose.onNode(hasText("Compact") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Normal").performClick()
        assertEquals(LibraryView.GRID, (actions.last() as Action.SetLibraryView).view)
        compose.assertAllClickablesLabelled()
    }

    /**
     * The header's ⋮ beside Search (#186, #207): Select, View and Sort on the score tabs (no Sort on Recent, which keeps
     * the order of opening), View, Sort and Export sets on Sets, View in an open set; plain labels, no values; Settings
     * stays in the side menu. No layout or sort button of its own in the header or the filter row.
     */
    @Test
    fun the_header_menu_holds_select_view_and_sort() {
        show(Fixture.library())
        for (key in listOf("all", "composer:bach", "recent", "favorites")) {
            shown = Fixture.library().copy(sectionKey = key)
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Layout", substring = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("Sort by", substring = true).assertDoesNotExist()
            compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
            for (item in listOf("Select", "View")) compose.onNodeWithText(item).assertIsDisplayed()
            if (key == "recent") compose.onNodeWithText("Sort").assertDoesNotExist() else compose.onNodeWithText("Sort").assertIsDisplayed()
            compose.onNodeWithText("Normal").assertDoesNotExist()
            compose.onNodeWithText("Export sets").assertDoesNotExist()
            compose.onAllNodesWithText("Settings").assertCountEquals(1)
            compose.onNodeWithText("Select").performClick()
            compose.onNodeWithText("0 selected").assertIsDisplayed()
        }

        shown = Fixture.sets()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Layout", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Sort by", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("View").assertIsDisplayed()
        compose.onNodeWithText("Sort").assertIsDisplayed()
        compose.onNodeWithText("Select").assertDoesNotExist()
        compose.onNodeWithText("Export sets").performClick()
        assertEquals(listOf<Action>(Action.ExportSets), actions)

        shown = Fixture.palmSunday()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Layout", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("View").assertIsDisplayed()
        compose.onNodeWithText("Sort").assertDoesNotExist()
    }

    /**
     * An open set always has a ⋮ (#228), on its own and beside the list of sets: what did not fit (Share), a divider, the
     * library's View on its own only, then Edit set and Delete set, which act as the set card's sheet does.
     */
    @Test
    fun an_open_set_keeps_edit_and_delete_in_its_menu() {
        shown = Fixture.palmSunday()
        compose.setContent {
            NotaeTheme {
                shown?.let { LibraryScreen(it, { action -> actions += action }) }
            }
        }
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("View").assertIsDisplayed()
        compose.onNodeWithText("Edit set").assertIsDisplayed()
        compose.onNodeWithText("Delete set").assertIsDisplayed()
        compose.onNodeWithText("Edit set").performClick()
        assertEquals(listOf<Action>(Action.EditSet("palm")), actions)
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("Delete set").performClick()
        assertEquals(Action.DeleteSet("palm"), actions.last())
    }

    @Test
    fun a_set_beside_the_list_has_edit_and_delete_but_not_view() {
        shown = Fixture.palmSunday()
        compose.setContent {
            NotaeTheme {
                CompositionLocalProvider(LocalInDetailPane provides true) {
                    shown?.let { LibraryScreen(it, { action -> actions += action }) }
                }
            }
        }
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("Edit set").assertIsDisplayed()
        compose.onNodeWithText("Delete set").assertIsDisplayed()
        compose.onNodeWithText("View").assertDoesNotExist()
    }

    /** ⋮ › Sort (#207): the scores' sorts on All and Favorites, the sets' on Sets, the current one ticked; a choice closes it. */
    @Test
    fun sort_in_the_menu_offers_the_sorts_of_the_view() {
        show(Fixture.library().copy(sectionKey = "favorites"))
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("Sort").performClick()
        compose.onNode(hasText("Number") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Title").performClick()
        compose.onNodeWithText("Number").assertDoesNotExist()

        shown = Fixture.sets()
        compose.waitForIdle()
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        compose.onNodeWithText("Sort").performClick()
        compose.onNode(hasText("Last edited") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Date").assertIsDisplayed()
        compose.onNodeWithText("Name").performClick()

        assertEquals(listOf(Action.SetScoreSort(ScoreSort.TITLE), Action.SetSetsSort(SetsSort.NAME)), actions)
    }

    /** The ⋮ as Samsung Notes draws it (#207): about 220 dp wide, its right edge 10 dp from the window's, 52 dp rows. */
    @Test
    fun the_menu_stands_10_dp_from_the_windows_edge() {
        show(Fixture.library())
        compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
        val window = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode()
        val menu = compose.onNodeWithTag(LIBRARY_MENU_TAG).fetchSemanticsNode()
        val density = compose.density.density
        val right = (window.positionOnScreen.x + window.size.width - menu.positionOnScreen.x - menu.size.width) / density
        assertEquals(10f, right, 1f)
        assertEquals(220f, menu.size.width / density, 1f)
        val row = compose.onNodeWithText("View").fetchSemanticsNode()
        assertEquals(52f, row.size.height / density, 1f)
    }

    @Test
    fun normal_crops_the_pages_on_a_tablet_too() {
        fun firstCardHeight(view: LibraryView): Float {
            shown = Fixture.library().withView(view)
            compose.waitForIdle()
            val card = compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(GRID_TAG)))[0].getBoundsInRoot()
            return (card.bottom - card.top).value
        }
        show(Fixture.library().withView(LibraryView.RELAXED))
        val relaxed = firstCardHeight(LibraryView.RELAXED)
        val normal = firstCardHeight(LibraryView.GRID)
        assertTrue("Normal $normal is shorter than Relaxed $relaxed", normal < relaxed * 0.8f)
    }

    @Test
    fun selection_bar_offers_favorite_add_to_set_and_details() {
        // Outside a set a tablet's tiles have no ⋮: a long press picks the score and the bar holds its actions (Edit
        // details is in the details pane).
        val library = Fixture.library().copy(setCards = Fixture.setCards)
        val aveMaria = library.rows.first { it.title == "Ave Maria" }
        val agnus = library.rows.first { it.title == "Agnus Dei" }
        show(library)
        compose.onAllNodesWithContentDescription("More actions", substring = true).assertCountEquals(0)

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performTouchInput { longClick() }
        compose.onNodeWithText("Unfavorite").assertIsDisplayed()
        compose.assertAllClickablesLabelled()
        compose.onNodeWithText("Add to set").performClick()
        compose.onNodeWithText("Niedziela Palmowa").performClick()
        assertEquals(listOf<Action>(Action.AddScoresToSet("palm", listOf(aveMaria.noteKey))), actions)

        compose.onNodeWithContentDescription("Agnus Dei").performTouchInput { longClick() }
        compose.onNodeWithText("Favorite").performClick()
        assertEquals(Action.ToggleFavorite(agnus.noteKey), actions.last())

        compose.onNodeWithContentDescription("Agnus Dei").performTouchInput { longClick() }
        compose.onNodeWithText("Details").performClick()
        assertEquals(Action.SelectScore(agnus.selectionId), actions.last())
        compose.onAllNodesWithText("selected", substring = true).assertCountEquals(0)
    }

    @Test
    fun tablet_score_menu_drops_down_at_its_button() {
        // Inside a set, where a tablet's tiles keep their ⋮ (a long press there reorders).
        show(Fixture.palmSunday())

        compose.onNodeWithContentDescription("More actions for Kyrie eleison").performClick()

        // A menu anchored at the ⋮, not the bottom sheet, with the sheet's actions in the sheet's order.
        compose.onNode(isPopup()).assertExists()
        val items = compose.onAllNodes(hasClickAction() and hasAnyAncestor(isPopup())).fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString() }
        assertEquals(listOf("Open score", "Add to favorites", "Add to set…", "Score details", "Edit details", "Add set note", "Remove from set"), items)
        compose.onNodeWithText("Score details").performClick()

        assertEquals(Action.SelectScore("item-2"), actions.last())
        compose.onNode(isPopup()).assertDoesNotExist()
    }

    @Test
    fun hidden_scrollbar_lets_the_top_row_menu_open() {
        // The idle scrollbar's track sits over the ⋮ of the first list row; hidden, it must not take the tap. Inside a
        // set, where a tablet's rows keep their ⋮.
        show(Fixture.palmSunday().withView(LibraryView.LIST))

        compose.onAllNodesWithContentDescription("More actions for Ave Maria")[0].performClick()

        compose.onNodeWithText("Open score").assertIsDisplayed()
    }

    /** 200 scores numbered from 1, the last twenty without a number. */
    private val numbered = List(200) { Fixture.row(it, "Title $it").copy(number = if (it < 180) "${it + 1}" else null) }
        .let { Fixture.library().copy(rows = it) }

    private val thumb get() = compose.onNodeWithContentDescription("Scroll position")

    /** Wakes the scrollbar with a short slow scroll that stops between two rows, then drags its thumb by [distance], still down. */
    private fun dragThumb(tag: String, distance: Dp) {
        compose.onNodeWithTag(tag).performTouchInput { swipe(center, center - Offset(0f, 60.dp.toPx()), 1_000) }
        compose.onNodeWithTag(SCROLL_BUBBLE_TAG).assertDoesNotExist()
        thumb.performTouchInput { down(center) }
        repeat(10) { thumb.performTouchInput { moveBy(Offset(0f, distance.toPx() / 10)) } }
        compose.waitForIdle()
    }

    private fun thumbLabel() = thumb.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun bubbleFollowsTheDrag(view: LibraryView, tag: String) {
        show(numbered.withView(view))
        dragThumb(tag, 200.dp)

        val bubble = compose.onNodeWithTag(SCROLL_BUBBLE_TAG)
        bubble.assertIsDisplayed()
        val first = bubble.getBoundsInRoot()
        val label = thumbLabel()!!.toInt()
        assertTrue("a round number from the middle: $label", label % 10 == 0 && label in 30..150)
        assertTrue("beside the thumb: $first, ${thumb.getBoundsInRoot()}", first.right <= thumb.getBoundsInRoot().left)

        repeat(10) { thumb.performTouchInput { moveBy(Offset(0f, 10.dp.toPx())) } }
        compose.waitForIdle()
        assertTrue("the bubble moves down", bubble.getBoundsInRoot().top > first.top)
        assertTrue("the label grows", thumbLabel()!!.toInt() > label)

        // To the end, where the scores have no number: the last number above them, 180.
        repeat(10) { thumb.performTouchInput { moveBy(Offset(0f, 100.dp.toPx())) } }
        compose.waitForIdle()
        bubble.assertIsDisplayed()
        assertEquals("180", thumbLabel())

        thumb.performTouchInput { up() }
        compose.waitForIdle()
        bubble.assertDoesNotExist()
        // TalkBack still reads where the list stands.
        assertEquals("180", thumbLabel())
    }

    @Test
    fun dragging_the_grid_thumb_shows_the_top_rows_number() = bubbleFollowsTheDrag(LibraryView.GRID, GRID_TAG)

    @Test
    fun dragging_the_list_thumb_shows_the_top_rows_number() = bubbleFollowsTheDrag(LibraryView.LIST, LIST_TAG)

    /** At large text the bubble is taller than the thumb: at either end it stops with the thumb at the track's edge. */
    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun the_bubble_stays_within_the_track() {
        show(numbered.withView(LibraryView.LIST))
        dragThumb(LIST_TAG, (-100).dp)
        val bubble = compose.onNodeWithTag(SCROLL_BUBBLE_TAG)
        assertTrue(bubble.getBoundsInRoot().height > thumb.getBoundsInRoot().height)
        assertEquals(thumb.getBoundsInRoot().top.value, bubble.getBoundsInRoot().top.value, 0.5f)

        repeat(10) { thumb.performTouchInput { moveBy(Offset(0f, 100.dp.toPx())) } }
        compose.waitForIdle()
        assertEquals(thumb.getBoundsInRoot().bottom.value, bubble.getBoundsInRoot().bottom.value, 0.5f)
    }

    @Test
    fun a_cancelled_drag_hides_the_bubble() {
        show(numbered.withView(LibraryView.LIST))
        dragThumb(LIST_TAG, 200.dp)
        compose.onNodeWithTag(SCROLL_BUBBLE_TAG).assertIsDisplayed()

        thumb.performTouchInput { cancel() }
        compose.waitForIdle()
        compose.onNodeWithTag(SCROLL_BUBBLE_TAG).assertDoesNotExist()
    }

    @Test
    fun scores_without_numbers_show_no_bubble() {
        show(Fixture.library().withView(LibraryView.LIST))
        dragThumb(LIST_TAG, 100.dp)

        compose.onNodeWithTag(SCROLL_BUBBLE_TAG).assertDoesNotExist()
        assertEquals(null, thumbLabel())
    }

    private fun numbered(vararg numbers: Int?) =
        numbers.mapIndexed { index, number -> Fixture.row(index, "Title $number").copy(number = number?.toString()) }

    private val christmas = LibraryLayout(scrollbarStep = 10u, sections = listOf(LibrarySection(100u, 199u, "Adwent"), LibrarySection(300u, 399u, "Boże Narodzenie")))

    /** Three Advent scores, two for Christmas, one between the sections and one without a number. */
    private val sectioned = Fixture.library().copy(rows = numbered(101, 102, 103, 250, 310, 311, null), libraryLayout = christmas, filterSections = listOf(0u, 1u))

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun heading(name: String) = compose.onNode(hasText(name) and isHeading)

    private fun headingCount(name: String) = compose.onAllNodes(hasText(name) and isHeading).fetchSemanticsNodes().size

    private fun scroll(tag: String, text: String) = compose.onNodeWithTag(tag).performScrollToNode(hasText(text) and isHeading)

    @Test
    fun headingsSplitTheGridAndTheList() {
        show(sectioned)
        for ((view, tag) in listOf(LibraryView.GRID to GRID_TAG, LibraryView.LIST to LIST_TAG)) {
            shown = sectioned.withView(view)
            compose.waitForIdle()
            scroll(tag, "Adwent")
            val area = compose.onNodeWithTag(tag).getBoundsInRoot()
            val advent = heading("Adwent").getBoundsInRoot()
            assertTrue("$view: across the whole width: $advent in $area", advent.width > area.width * 0.9f)
            val score = compose.onNodeWithContentDescription("Title 101").getBoundsInRoot()
            assertTrue("$view: above its scores: $advent, $score", advent.bottom <= score.top)
            scroll(tag, "Boże Narodzenie")
            heading("Boże Narodzenie").assertIsDisplayed()
            scroll(tag, "Other")
            heading("Other").assertIsDisplayed()
        }
    }

    @Test
    fun aVeryLongSectionNameTakesTwoLines() {
        val name = "Okres Narodzenia Pańskiego ".repeat(20).trim()
        show(sectioned.copy(libraryLayout = christmas.copy(sections = listOf(LibrarySection(100u, 199u, name))), filterSections = listOf(0u)))
        val layout = mutableListOf<TextLayoutResult>()
        heading(name).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        assertEquals(2, layout.single().lineCount)
        assertTrue("ends in an ellipsis", layout.single().isLineEllipsized(1))
    }

    /** All scores and a composer's are sorted by number; Recent and Favorites, newest first, and a set are not. */
    @Test
    fun noHeadingsInSearchSetsOrWithoutALayout() {
        show(sectioned)
        for (key in listOf("all", "composer:bach")) {
            shown = sectioned.copy(sectionKey = key)
            compose.waitForIdle()
            assertEquals(key, 1, headingCount("Adwent"))
        }
        val set = sectioned.copy(sectionKey = "set:palm", setEntries = sectioned.rows.map { SetEntry.Piece(it) })
        val without = listOf(
            sectioned.copy(sectionKey = "recent"),
            sectioned.copy(sectionKey = "favorites"),
            set,
            sectioned.copy(libraryLayout = null),
            sectioned.copy(libraryLayout = christmas.copy(sections = emptyList()), filterSections = emptyList()),
            sectioned.copy(rows = numbered(1, 2, null)),
        )
        for (snapshot in without + without.map { it.withView(LibraryView.LIST) }) {
            shown = snapshot
            compose.waitForIdle()
            assertEquals(snapshot.sectionKey, 0, headingCount("Adwent") + headingCount("Other"))
        }
        shown = null
        compose.waitForIdle()
    }

    /** A library at its top stays there when a package brings sections: the first heading is not left above the window. */
    @Test
    fun theFirstHeadingShowsWhenTheSectionsArrive() {
        show(sectioned.copy(libraryLayout = null))
        for (view in listOf(LibraryView.GRID, LibraryView.LIST)) {
            shown = sectioned.copy(libraryLayout = null).withView(view)
            compose.waitForIdle()
            shown = sectioned.withView(view)
            compose.waitForIdle()
            heading("Adwent").assertIsDisplayed()
        }
    }

    private val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun choosing_a_section_dispatches_select_library_section() {
        show(sectioned)

        compose.onNodeWithContentDescription("Choose section, All sections").performClick()
        compose.onNode(hasText("All sections") and radio).assertIsSelected()
        compose.onNode(hasText("Boże Narodzenie") and radio).performClick()
        shown = sectioned.copy(librarySection = 1u)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Choose section, Boże Narodzenie").performClick()
        compose.onNode(hasText("All sections") and radio).performClick()

        assertEquals(listOf(Action.SelectLibrarySection(1u), Action.SelectLibrarySection(null)), actions)
    }

    /** A wider window has the phone's filter row: the chosen section shows on its chip, which changes it; no sort chip. */
    @Test
    @Config(qualifiers = "w914dp-h411dp-xhdpi")
    fun a_wide_window_shows_the_chosen_section_in_the_filter_row() {
        show(sectioned.copy(librarySection = 1u, layout = sectioned.layout.copy(scoreSort = ScoreSort.TITLE)))

        compose.onNodeWithContentDescription("Choose section, Boże Narodzenie").assertIsDisplayed().performClick()
        compose.onNodeWithText("All sections").performClick()
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Sort by", substring = true) and hasAnyAncestor(hasTestTag(FILTER_ROW_TAG))).assertDoesNotExist()

        assertEquals(listOf<Action>(Action.SelectLibrarySection(null)), actions)
    }

    /** Sorted by title, or narrowed to one section, the rows no longer follow the sections: no headings over them. */
    @Test
    fun noHeadingsWithTitleSortOrAChosenSection() {
        show(sectioned)
        assertEquals(1, headingCount("Adwent"))
        val byTitle = sectioned.copy(layout = sectioned.layout.copy(scoreSort = ScoreSort.TITLE))
        for (snapshot in listOf(byTitle, sectioned.copy(librarySection = 0u))) {
            for (view in listOf(LibraryView.GRID, LibraryView.LIST)) {
                shown = snapshot.withView(view)
                compose.waitForIdle()
                assertEquals(0, headingCount("Adwent") + headingCount("Boże Narodzenie") + headingCount("Other"))
            }
        }
    }

    /** Recent (#205): the sections and composers it has, no sort; the composer narrows it without leaving it. */
    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun recent_offers_only_its_sections_and_composers_and_no_sort() {
        show(
            sectioned.copy(
                sectionKey = "recent",
                title = SectionTitle.Recent,
                filterSections = listOf(1u),
                filterComposers = listOf(ComposerEntry("composer:bach", "Bach", 1u)),
            ),
        )

        compose.onNode(hasContentDescription("Sort by", substring = true) and hasAnyAncestor(hasTestTag(FILTER_ROW_TAG))).assertDoesNotExist()
        compose.onNodeWithContentDescription("Choose section, All sections").performClick()
        compose.onNode(hasText("Adwent") and radio).assertDoesNotExist()
        compose.onNode(hasText("Boże Narodzenie") and radio).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.onNode(hasText("Palestrina") and radio).assertDoesNotExist()
        compose.onNode(hasText("Bach") and radio).performClick()

        assertEquals(listOf(Action.SelectLibrarySection(1u), Action.SelectComposerFilter("Bach")), actions)
    }

    /** Favorites (#205) have the filter row of All scores, the chosen composer on its chip. */
    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun favorites_show_the_filter_row() {
        show(sectioned.copy(sectionKey = "favorites", title = SectionTitle.Favorites, composerFilter = "Bach"))

        compose.onNodeWithContentDescription("Choose section, All sections").assertIsDisplayed()
        compose.onNodeWithContentDescription("Choose composer, Bach").performClick()
        compose.onNode(hasText("All composers") and radio).performClick()

        assertEquals(listOf<Action>(Action.SelectComposerFilter(null)), actions)
    }

    /** A section chosen and nothing left: say so, and offer every section again. */
    @Test
    fun anEmptiedSectionOffersAllSections() {
        show(sectioned.copy(librarySection = 0u, sectionKey = "composer:bach", composerFilter = "Bach", rows = emptyList()))

        compose.onNodeWithText("No scores in this section").assertIsDisplayed()
        compose.onNodeWithText("Show all sections").performClick()

        assertEquals(listOf<Action>(Action.SelectLibrarySection(null)), actions)
    }

    /** Sixty scores of five sections; the list then has 65 items. */
    private val sixty = Fixture.library().copy(
        rows = numbered(*Array(60) { (it / 12 + 1) * 100 + it % 12 }),
        libraryLayout = LibraryLayout(1u, List(5) { LibrarySection((it * 100 + 100).toUInt(), (it * 100 + 199).toUInt(), "Dział ${it + 1}") }),
    )

    /** A link update can bring the first scores of a section above the others. */
    @Test
    fun aNewFirstSectionShowsAtTheTopAndMovesNoScrolledList() {
        show(sixty)
        for ((view, tag) in listOf(LibraryView.GRID to GRID_TAG, LibraryView.LIST to LIST_TAG)) {
            val before = sixty.copy(rows = sixty.rows.drop(12)).withView(view)
            shown = null
            compose.waitForIdle()
            shown = before
            compose.waitForIdle()
            heading("Dział 2").assertIsDisplayed()
            shown = sixty.withView(view)
            compose.waitForIdle()
            heading("Dział 1").assertIsDisplayed()

            shown = before
            compose.waitForIdle()
            compose.onNodeWithTag(tag).performScrollToIndex(13)
            compose.waitForIdle()
            val top = heading("Dział 3").getBoundsInRoot().top
            shown = sixty.withView(view)
            compose.waitForIdle()
            assertEquals("$view", top.value, heading("Dział 3").getBoundsInRoot().top.value, 0.5f)
        }
    }

    @Test
    fun scrollbarTargetsCountHeadings() {
        show(sixty.withView(LibraryView.LIST))
        dragThumb(LIST_TAG, 1000.dp)

        // The thumb's end is the list's end: the last of 65 items, not the 60th.
        compose.onNodeWithContentDescription("Title 511").assertIsDisplayed()
        thumb.performTouchInput { up() }

        // A heading at the top stands for its first score.
        compose.onNodeWithTag(LIST_TAG).performScrollToIndex(2 * 13)
        compose.waitForIdle()
        assertEquals("Dział 3 · 300", thumbLabel())
    }

    @Test
    fun withoutHeadingsTheBubbleShowsOnlyTheNumberInTheLibrarysStep() {
        val rows = List(60) { Fixture.row(it, "Title $it").copy(number = "149") }
        show(Fixture.library().copy(sectionKey = "recent", rows = rows, libraryLayout = christmas.copy(scrollbarStep = 25u)).withView(LibraryView.LIST))
        dragThumb(LIST_TAG, 100.dp)
        assertEquals("125", thumbLabel())
    }

    /** A long section name gives way to its number, and the bubble stays in the window. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun aLongSectionNameKeepsTheBubbleInTheWindow() {
        val long = sixty.libraryLayout!!.let { layout -> layout.copy(sections = layout.sections.map { it.copy(name = LONG_SECTION) }) }
        show(sixty.copy(libraryLayout = long).withView(LibraryView.LIST))
        dragThumb(LIST_TAG, 100.dp)
        val bubble = compose.onNodeWithTag(SCROLL_BUBBLE_TAG).getUnclippedBoundsInRoot()
        val list = compose.onNodeWithTag(LIST_TAG).getBoundsInRoot()
        assertTrue("$bubble in $list", bubble.left >= list.left && bubble.right <= thumb.getBoundsInRoot().left)
        // It takes the room there is for the name.
        assertTrue("$bubble in $list", bubble.width > list.width / 2)
    }

    @Test
    fun favorite_badge_shows() {
        val rows = Fixture.library().rows.filter { it.title in setOf("Agnus Dei", "Alleluja", "Ave Maria") }
        val small = Fixture.library().copy(rows = rows)
        show(small.withView(LibraryView.GRID))
        compose.onAllNodesWithTag(FAVORITE_BADGE_TAG, useUnmergedTree = true).assertCountEquals(1)

        shown = small.withView(LibraryView.LIST)
        compose.waitForIdle()
        compose.onAllNodesWithTag(FAVORITE_BADGE_TAG, useUnmergedTree = true).assertCountEquals(1)

        shown = small.copy(rows = rows.map { it.copy(favorite = false) })
        compose.waitForIdle()
        compose.onAllNodesWithTag(FAVORITE_BADGE_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun banner_cancel_dispatches_cancel() {
        show(Fixture.library().copy(banner = Fixture.running, rescanEnabled = false))

        compose.onNodeWithText("Scanning library…").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf<Action>(Action.CancelRescan), actions)

        shown = Fixture.library().copy(banner = Fixture.done)
        compose.waitForIdle()
        compose.onNodeWithText("Finished: 20 added").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithText("Dismiss").performClick()
        assertEquals(Action.AcknowledgeOperation, actions.last())
    }

    @Test
    fun header_and_sidebar_dispatch_their_actions() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Hide sidebar").performClick()
        compose.onNodeWithText("Favorites").performClick()
        // The composer filter over the scores opens the composers; the sheet's row, not Ave Maria's card.
        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.onNode(hasText("Schubert") and hasText("1")).performClick()
        compose.onNodeWithText("Settings").performClick()

        assertEquals(
            listOf(
                Action.OpenSearch,
                Action.SetSidebarCollapsed(portrait = false, collapsed = true),
                Action.SelectSection("favorites"),
                Action.SelectComposerFilter("Schubert"),
                Action.OpenSettings,
            ),
            actions,
        )
    }

    @Test
    fun with_the_side_panel_hidden_the_rail_keeps_the_sections_and_settings() {
        val library = Fixture.library()
        show(library.copy(layout = library.layout.copy(sidebarCollapsedLandscape = true)))

        compose.onNodeWithTag(RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        // The composers stay behind the filter, not beside the sections.
        compose.onNode(hasText("Bach") and hasAnyAncestor(hasTestTag(RAIL_TAG))).assertDoesNotExist()
        compose.onNodeWithContentDescription("Choose composer, All composers").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()

        assertEquals(listOf<Action>(Action.OpenSettings), actions)
    }

    @Test
    fun tapping_a_card_shows_its_details() {
        // #163: on a tablet a tap shows the score in the details; a double tap opens it (ListDetailTest).
        val library = Fixture.library()
        val agnus = library.rows.first()
        show(library)

        compose.onNodeWithContentDescription("Agnus Dei").performClick()

        assertEquals(listOf<Action>(Action.SelectScore(agnus.selectionId)), actions)
    }

    @Test
    fun empty_all_offers_a_scan() {
        show(Fixture.library().copy(rows = emptyList()))

        compose.onNodeWithText("A little space for your scores").assertIsDisplayed()
        compose.onNodeWithText("Scan your library folder to add the PDFs it contains.").assertIsDisplayed()
        compose.onNodeWithText("Scan library").performClick()

        assertEquals(listOf<Action>(Action.Rescan), actions)
    }

    @Test
    fun empty_all_says_a_running_scan_is_looking_instead_of_asking_for_one() {
        val library = Fixture.library()
        show(library.copy(rows = emptyList(), banner = library.banner.copy(busy = true)))

        compose.onNodeWithText("Looking for your scores").assertIsDisplayed()
        compose.onNodeWithText("A little space for your scores").assertDoesNotExist()
        compose.onAllNodesWithText("Scan library").assertCountEquals(0)
    }

    @Test
    fun the_scanning_card_fades_out_without_asking_for_a_scan() {
        val library = Fixture.library()
        show(library.copy(rows = emptyList(), banner = Fixture.running, rescanEnabled = false))
        compose.onNodeWithText("Looking for your scores").assertIsDisplayed()

        // The scan finishes with scores: frame by frame, the card fading out over them keeps saying it is looking.
        compose.mainClock.autoAdvance = false
        shown = library.copy(banner = Fixture.done)
        var fading = 0
        repeat(FADE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onAllNodesWithText("Scan library").assertCountEquals(0)
            compose.onAllNodesWithText("A little space for your scores").assertCountEquals(0)
            if (compose.onAllNodesWithText("Looking for your scores").fetchSemanticsNodes().isNotEmpty()) fading++
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("the card fades out over a few frames: $fading", fading > 1)
        compose.onNodeWithText("Looking for your scores").assertDoesNotExist()
        compose.onNodeWithTag(GRID_TAG).assertIsDisplayed()
    }

    @Test
    fun empty_sets_offer_a_new_set() {
        show(Fixture.sets().copy(setCards = emptyList()))

        compose.onNodeWithText("No sets yet").assertIsDisplayed()
        // The header's New set and the empty card's: the card's is the last.
        compose.onAllNodesWithText("New set").onLast().performClick()

        assertEquals(listOf<Action>(Action.NewSet), actions)
    }

    @Test
    fun an_empty_set_offers_to_add_pieces() {
        show(Fixture.library().copy(sectionKey = "set:0123", rows = emptyList(), setEntries = emptyList()))

        compose.onNodeWithText("This set is empty").assertIsDisplayed()
        compose.onNodeWithText("Add pieces").performClick()

        assertEquals(listOf<Action>(Action.OpenAddPicker), actions)
    }

    @Test
    fun a_missing_piece_offers_its_set_note_and_removal() {
        val piece = Fixture.library().rows.first()
            .copy(number = "999", itemId = "item-8", position = 8u, missing = true, selectionId = "item-8", setNote = "Bring the copy")
        show(Fixture.library().copy(sectionKey = "set:0123", rows = listOf(piece), setEntries = listOf(SetEntry.Piece(piece))))

        // The sender's number stays on a placeholder.
        compose.onNodeWithText("No. 999 · Missing from library").assertIsDisplayed()
        compose.onNodeWithContentDescription("More actions for Agnus Dei").performClick()
        compose.onNodeWithText("Open score").assertDoesNotExist()
        compose.onNodeWithText("Edit set note").performClick()
        compose.onNodeWithContentDescription("Note").assertTextEquals("Bring the copy").performTextReplacement("Copy at the desk")
        compose.onNodeWithText("Save note").performClick()
        compose.onNodeWithContentDescription("More actions for Agnus Dei").performClick()
        compose.onNodeWithText("Remove from set").performClick()

        assertEquals(listOf(Action.SaveSetNote("item-8", "Copy at the desk"), Action.RemoveSetItem("item-8")), actions)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 2f)
    fun a_list_row_grows_with_large_text() {
        val row = Fixture.row(0, "Ave Maria", "Schubert").copy(number = "12", tags = listOf("Advent", "Marian"))
        compose.setContent { NotaeTheme { ScoreRow(row, {}, {}, Modifier.testTag("row")) } }

        val bounds = compose.onNodeWithTag("row").getBoundsInRoot()
        for (text in listOf("12 · Schubert", "Advent, Marian")) {
            val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            val line = node.getBoundsInRoot()
            assertTrue("$text sits inside the row: $line, $bounds", line.top >= bounds.top && line.bottom <= bounds.bottom)
            val layout = mutableListOf<TextLayoutResult>()
            node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            assertTrue("$text is not clipped", !layout.single().didOverflowHeight)
        }
    }

    @Test
    fun a_title_only_row_has_no_blank_subtitle_line() {
        val titleOnly = Fixture.row(0, "Agnus Dei")
        var card by mutableStateOf(false)
        compose.setContent {
            NotaeTheme {
                if (card) ScoreCard(titleOnly, {}, {}, Modifier.width(200.dp).height(300.dp)) else ScoreRow(titleOnly, {}, {})
            }
        }
        // The title clears its own semantics, so any text node with text is the subtitle.
        val texts = { compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes() }
        val shown = { texts().map { it.config[SemanticsProperties.Text].joinToString() }.filter { it.isNotEmpty() } }
        assertEquals(emptyList<String>(), shown())
        // A grid card leaves it out too; its hidden, empty two-line spacer keeps the page as tall as its neighbours'.
        card = true
        compose.waitForIdle()
        assertEquals(emptyList<String>(), shown())
    }

    /** A list row marks its set note after the title as a grid card does, even where a long title is cut short (#230). */
    @Test
    fun a_list_row_shows_the_set_note_mark_after_a_long_title() {
        val long = Fixture.row(0, "Ciebie Boga wysławiamy w uroczystość Zmartwychwstania Pańskiego", "Bach").copy(setNote = "Kantor")
        compose.setContent {
            NotaeTheme { ScoreList(listOf(SetEntry.Piece(long)), {}, {}, {}, Modifier.width(360.dp).height(400.dp)) }
        }

        compose.onNodeWithContentDescription("Has a set note", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun grid_titles_take_two_lines_at_normal_text() {
        val long = Fixture.row(0, "Ciebie Boga wysławiamy w uroczystość", "Bach").copy(setNote = "Kantor")
        val short = Fixture.row(1, "Barka", "Schubert")
        compose.setContent {
            NotaeTheme { ScoreGrid(listOf(SetEntry.Piece(long), SetEntry.Piece(short)), {}, {}, {}, Modifier.width(720.dp).height(1600.dp)) }
        }

        val glyph = compose.onNodeWithContentDescription("Has a set note", useUnmergedTree = true).getBoundsInRoot()
        val bach = compose.onNodeWithText("Bach", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("the title wraps: $glyph, $bach", bach.top - glyph.bottom > (bach.bottom - bach.top) / 2)
    }

    /** The grid's text allowance holds the title's second line, so the page is as tall as it was beside a one-line title (#94). */
    @Test
    fun a_grid_card_grows_by_its_titles_second_line() {
        val long = Fixture.row(0, "Ciebie Boga wysławiamy w uroczystość", "Bach").copy(setNote = "Kantor")
        compose.setContent {
            NotaeTheme { ScoreGrid(listOf(SetEntry.Piece(long)), {}, {}, {}, Modifier.width(720.dp).height(1600.dp)) }
        }

        val card = compose.onNodeWithContentDescription(long.title).getBoundsInRoot()
        val glyph = compose.onNodeWithContentDescription("Has a set note", useUnmergedTree = true).getBoundsInRoot()
        val bach = compose.onNodeWithText("Bach", useUnmergedTree = true).getBoundsInRoot()
        // The glyph centres on the two title lines and the subtitle sits 2 dp under them, which leaves one line.
        val line = bach.top - 2.dp - (glyph.top + glyph.bottom) / 2
        // 0.14.0's card: 1.3 times its width plus 64 dp, with a one-line title.
        assertEquals((card.width * 1.3f + 64.dp + line).value, card.height.value, 1f)
    }

    @Test
    fun a_title_only_grid_card_stays_level_with_its_neighbour() {
        val titleOnly = Fixture.row(0, "Agnus Dei").copy(setNote = "Kantor")
        val full = Fixture.row(1, "Barka", "Schubert").copy(setNote = "Kantor")
        compose.setContent {
            NotaeTheme { ScoreGrid(listOf(SetEntry.Piece(titleOnly), SetEntry.Piece(full)), {}, {}, {}, Modifier.width(720.dp).height(1600.dp)) }
        }

        val glyphs = compose.onAllNodesWithContentDescription("Has a set note", useUnmergedTree = true)
        assertEquals(glyphs[0].getBoundsInRoot().top.value, glyphs[1].getBoundsInRoot().top.value, 0.5f)
    }

    @Test
    fun a_favorite_is_announced() {
        val favorite = Fixture.row(0, "Ave Maria", "Schubert", favorite = true)
        var card by mutableStateOf(false)
        compose.setContent {
            NotaeTheme { if (card) ScoreCard(favorite, {}, {}, Modifier.width(200.dp).height(300.dp)) else ScoreRow(favorite, {}, {}) }
        }
        compose.onNodeWithContentDescription("Ave Maria, Favorite").assertIsDisplayed()
        card = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Ave Maria, Favorite").assertIsDisplayed()
    }

    @Test
    fun empty_states_show_their_section_icon() {
        assertEquals(com.c2yz.notae.R.drawable.ic_star, emptyStateIcon("favorites", scanning = false))
        assertEquals(com.c2yz.notae.R.drawable.ic_schedule, emptyStateIcon("recent", scanning = false))
        assertEquals(com.c2yz.notae.R.drawable.ic_library, emptyStateIcon("all", scanning = false))
        assertEquals(com.c2yz.notae.R.drawable.ic_folder, emptyStateIcon("sets", scanning = false))
        assertEquals(com.c2yz.notae.R.drawable.ic_scan, emptyStateIcon("all", scanning = true))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun grid_titles_take_two_lines_at_large_text() {
        val long = Fixture.row(0, "Ciebie Boga wysławiamy w uroczystość", "Bach").copy(setNote = "Kantor")
        val short = Fixture.row(1, "Barka", "Schubert")
        compose.setContent {
            NotaeTheme { ScoreGrid(listOf(SetEntry.Piece(long), SetEntry.Piece(short)), {}, {}, {}, Modifier.width(720.dp).height(1600.dp)) }
        }

        // The title clears its own semantics, but the set-note glyph centres on it: two lines put it more than half a
        // line above the subtitle, one only a few dp.
        val glyph = compose.onNodeWithContentDescription("Has a set note", useUnmergedTree = true).getBoundsInRoot()
        val bach = compose.onNodeWithText("Bach", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("the title wraps: $glyph, $bach", bach.top - glyph.bottom > (bach.bottom - bach.top) / 2)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun a_short_grid_title_keeps_its_composer_under_it_at_large_text() {
        val long = Fixture.row(0, "Ciebie Boga wysławiamy w uroczystość", "Bach").copy(setNote = "Kantor")
        val short = Fixture.row(1, "Barka", "Schubert").copy(setNote = "Kantor")
        compose.setContent {
            NotaeTheme { ScoreGrid(listOf(SetEntry.Piece(long), SetEntry.Piece(short)), {}, {}, {}, Modifier.width(720.dp).height(1600.dp)) }
        }

        // Each set-note glyph centres on its title: the long one on its two lines, the short one on its single line.
        val glyphs = compose.onAllNodesWithContentDescription("Has a set note", useUnmergedTree = true)
        val longGlyph = glyphs[0].getBoundsInRoot()
        val shortGlyph = glyphs[1].getBoundsInRoot()
        val bach = compose.onNodeWithText("Bach", useUnmergedTree = true).getBoundsInRoot()
        val schubert = compose.onNodeWithText("Schubert", useUnmergedTree = true).getBoundsInRoot()
        val longCentre = (longGlyph.top + longGlyph.bottom) / 2
        val shortCentre = (shortGlyph.top + shortGlyph.bottom) / 2
        // The subtitle sits 2 dp under its title, so the long title's line height follows from its glyph and subtitle.
        val line = bach.top - 2.dp - longCentre
        // No blank line between the short title and its composer.
        assertTrue("the composer is under the title: $shortGlyph, $schubert", schubert.top - shortCentre < line)
        // Both titles start at the same height, so the pages above them stay level.
        assertEquals((longCentre - line).value, (shortCentre - line / 2).value, 1f)
    }

    @Test
    fun banner_text_follows_the_0_3_0_wording() {
        // Indexing uses the singular only for one PDF, as 0.3.0's text does.
        show(Fixture.library().copy(banner = Fixture.running.copy(message = StatusMessage.Indexing(1u))))
        compose.onNodeWithText("Indexing 1 PDF…").assertIsDisplayed()
        shown = Fixture.library().copy(banner = Fixture.running.copy(message = StatusMessage.Indexing(20u)))
        compose.waitForIdle()
        compose.onNodeWithText("Indexing 20 PDFs…").assertIsDisplayed()
        shown = Fixture.library().copy(banner = Fixture.done.copy(message = StatusMessage.Finished(ScanSummary(0u, 0u, 0u, 0u, 0u, 0u, false, 0u))))
        compose.waitForIdle()
        compose.onNodeWithText("Finished: No changes").assertIsDisplayed()
        shown = Fixture.library().copy(banner = Fixture.done.copy(message = StatusMessage.Finished(ScanSummary(0u, 0u, 0u, 0u, 0u, 0u, true, 0u))))
        compose.waitForIdle()
        compose.onNodeWithText("Finished: No changes\nThe library's .notae file could not be read; scanned without it.").assertIsDisplayed()
    }

    // Screenshots (app/src/test/screenshots), named after their docs/compose-parity references.

    private fun shot(state: String, snapshot: Snapshot, landscape: Boolean, dark: Boolean, popup: Boolean = false, before: () -> Unit = {}) {
        RuntimeEnvironment.setQualifiers(if (landscape) "+w1280dp-h800dp-xhdpi" else "+w800dp-h1280dp-xhdpi")
        shown = snapshot
        compose.setContent {
            NotaeTheme(dark = dark) { shown?.let { LibraryScreen(it, { action -> actions += action }) } }
        }
        before()
        compose.waitForIdle()
        val orientation = if (landscape) "landscape" else "portrait"
        val file = "src/test/screenshots/$state-$orientation-${if (dark) "dark" else "light"}.png"
        if (popup) captureScreenRoboImage(file) else compose.onRoot().captureRoboImage(file)
    }

    /** The section [key] showing [rows], its composer chip offering only their composers, as the core's does. */
    private fun section(key: String, title: SectionTitle, rows: List<Row>) = Fixture.library().let { library ->
        library.copy(
            sectionKey = key,
            title = title,
            subtitle = Subtitle.Scores(rows.size.toUInt()),
            rows = rows,
            filterComposers = library.filterComposers.filter { entry -> rows.any { it.composer == entry.name } },
        )
    }

    private fun titled(vararg titles: String) = titles.map { title -> Fixture.rows.first { it.title == title } }

    private val all = Fixture.library()
    private val allList = all.withView(LibraryView.LIST)
    private val collapsed = all.copy(layout = all.layout.copy(sidebarCollapsedLandscape = true))
    private val composer = section("composer:schubert", SectionTitle.Composer("Schubert"), titled("Ave Maria")).copy(composerFilter = "Schubert")
    private val favorites = section("favorites", SectionTitle.Favorites, titled("Te Deum laudamus", "Magnificat", "Ave Maria"))
    private val recent = section("recent", SectionTitle.Recent, titled("Alleluja", "Ave Maria"))
    private val emptySets = Fixture.library().copy(sectionKey = "sets", title = SectionTitle.Sets, subtitle = Subtitle.Sets(0u), rows = emptyList(), setCards = emptyList())
    private val failed = all.copy(
        banner = Banner(
            StatusMessage.Failed(
                Failure.EnumerationFailed(
                    "cannot list SAF children of document primary:Documents/NotaeRef: Null pointer in ContentResolver.query children cursor",
                ),
            ),
            busy = false,
            failed = true,
            fraction = null,
            cancelEnabled = false,
            acknowledgeEnabled = true,
        ),
        rescanEnabled = false,
    )
    private val done = all.copy(banner = Fixture.done.copy(message = StatusMessage.Finished(ScanSummary(0u, 0u, 0u, 0u, 0u, 0u, false, 0u))), rescanEnabled = false)
    private val problems = all.copy(banner = Fixture.done.copy(message = StatusMessage.Finished(ScanSummary(20u, 0u, 0u, 0u, 0u, 0u, false, 3u))), rescanEnabled = false)
    private val running = all.copy(banner = Fixture.running, rescanEnabled = false)
    private val pdfError = all.copy(pdfOpenError = PdfOpenError.NoCompatibleViewer)
    private val openSheet = { compose.onNodeWithContentDescription("More actions for Kyrie eleison").performClick(); Unit }

    /** The library's ⋮ as Samsung Notes draws it (#207), and its View menu. */
    private val openMenu = { compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick(); Unit }
    private val openView = {
        openMenu()
        compose.onNodeWithText("View").performClick()
        Unit
    }

    @Test fun shot_menu_light() = shot("library-menu", all, landscape = true, dark = false, popup = true, before = openMenu)

    @Test fun shot_menu_dark() = shot("library-menu", all, landscape = true, dark = true, popup = true, before = openMenu)

    @Test fun shot_menu_view_light() = shot("library-menu-view", all, landscape = true, dark = false, popup = true, before = openView)

    @Test fun shot_menu_view_dark() = shot("library-menu-view", all, landscape = true, dark = true, popup = true, before = openView)

    /** T3: three scores picked, the side menu folded to the rail, the actions at the foot beside it. */
    private val pickThree = {
        compose.onNodeWithContentDescription("Agnus Dei").performTouchInput { longClick() }
        listOf("Alleluja", "Ave Maria, Favorite").forEach { compose.onNodeWithContentDescription(it).performClick() }
    }

    @Test fun shot_selection_landscape_light() = shot("library-selection", all, landscape = true, dark = false, before = pickThree)

    @Test fun shot_selection_landscape_dark() = shot("library-selection", all, landscape = true, dark = true, before = pickThree)

    @Test fun shot_selection_portrait_light() = shot("library-selection", all, landscape = false, dark = false, before = pickThree)

    @Test fun shot_all_grid_landscape_light() = shot("library-all-grid", all, landscape = true, dark = false)

    @Test fun shot_all_grid_landscape_dark() = shot("library-all-grid", all, landscape = true, dark = true)

    @Test fun shot_all_grid_portrait_light() = shot("library-all-grid", all, landscape = false, dark = false)

    @Test fun shot_all_grid_portrait_dark() = shot("library-all-grid", all, landscape = false, dark = true)

    @Test fun shot_scroll_bubble_light() = shot("library-scroll-bubble", numbered, landscape = true, dark = false) { dragThumb(GRID_TAG, 200.dp) }

    @Test fun shot_scroll_bubble_dark() = shot("library-scroll-bubble", numbered, landscape = true, dark = true) { dragThumb(GRID_TAG, 200.dp) }

    @Test fun shot_sections_grid_light() = shot("library-sections-grid", Fixture.sectioned(), landscape = true, dark = false)

    @Test fun shot_sections_grid_dark() = shot("library-sections-grid", Fixture.sectioned(), landscape = true, dark = true)

    @Test fun shot_sections_list_light() = shot("library-sections-list", Fixture.sectioned().withView(LibraryView.LIST), landscape = true, dark = false)

    @Test fun shot_sections_bubble_light() = shot("library-sections-bubble", Fixture.sectioned(), landscape = true, dark = false) { dragThumb(GRID_TAG, 200.dp) }

    @Test fun shot_banner_problems_light() = shot("banner-problems", problems, landscape = true, dark = false)

    @Test fun shot_all_list_landscape_light() = shot("library-all-list", allList, landscape = true, dark = false)

    @Test fun shot_all_list_landscape_dark() = shot("library-all-list", allList, landscape = true, dark = true)

    @Test fun shot_all_list_portrait_light() = shot("library-all-list", allList, landscape = false, dark = false)

    @Test fun shot_all_list_portrait_dark() = shot("library-all-list", allList, landscape = false, dark = true)

    @Test fun shot_sidebar_collapsed_light() = shot("library-all-sidebar-collapsed", collapsed, landscape = true, dark = false)

    @Test fun shot_sidebar_collapsed_dark() = shot("library-all-sidebar-collapsed", collapsed, landscape = true, dark = true)

    @Test fun shot_composer_light() = shot("library-composer", composer, landscape = true, dark = false)

    @Test fun shot_composer_dark() = shot("library-composer", composer, landscape = true, dark = true)

    @Test fun shot_favorites_grid_light() = shot("library-favorites-grid", favorites, landscape = true, dark = false)

    @Test fun shot_favorites_grid_dark() = shot("library-favorites-grid", favorites, landscape = true, dark = true)

    @Test fun shot_favorites_list_light() = shot("library-favorites-list", favorites.withView(LibraryView.LIST), landscape = true, dark = false)

    @Test fun shot_favorites_list_dark() = shot("library-favorites-list", favorites.withView(LibraryView.LIST), landscape = true, dark = true)

    @Test fun shot_recent_grid_light() = shot("library-recent-grid", recent, landscape = true, dark = false)

    @Test fun shot_recent_grid_dark() = shot("library-recent-grid", recent, landscape = true, dark = true)

    @Test fun shot_recent_list_light() = shot("library-recent-list", recent.withView(LibraryView.LIST), landscape = true, dark = false)

    @Test fun shot_recent_list_dark() = shot("library-recent-list", recent.withView(LibraryView.LIST), landscape = true, dark = true)

    @Test fun shot_empty_all_light() = shot("library-empty-all", section("all", SectionTitle.All, emptyList()), landscape = true, dark = false)

    @Test fun shot_empty_all_dark() = shot("library-empty-all", section("all", SectionTitle.All, emptyList()), landscape = true, dark = true)

    @Test fun shot_empty_recent_light() = shot("library-empty-recent", section("recent", SectionTitle.Recent, emptyList()), landscape = true, dark = false)

    @Test fun shot_empty_recent_dark() = shot("library-empty-recent", section("recent", SectionTitle.Recent, emptyList()), landscape = true, dark = true)

    @Test fun shot_empty_favorites_light() = shot("library-empty-favorites", section("favorites", SectionTitle.Favorites, emptyList()), landscape = true, dark = false)

    @Test fun shot_empty_favorites_dark() = shot("library-empty-favorites", section("favorites", SectionTitle.Favorites, emptyList()), landscape = true, dark = true)

    @Test fun shot_empty_sets_light() = shot("library-empty-sets", emptySets, landscape = true, dark = false)

    @Test fun shot_empty_sets_dark() = shot("library-empty-sets", emptySets, landscape = true, dark = true)

    @Test fun shot_score_menu_light() = shot("sheet-score-menu", Fixture.palmSunday(), landscape = true, dark = false, before = openSheet)

    @Test fun shot_score_menu_dark() = shot("sheet-score-menu", Fixture.palmSunday(), landscape = true, dark = true, before = openSheet)

    @Test fun shot_banner_running_light() = shot("banner-running", running, landscape = true, dark = false)

    @Test fun shot_banner_running_dark() = shot("banner-running", running, landscape = true, dark = true)

    @Test fun shot_banner_done_light() = shot("banner-done", done, landscape = true, dark = false)

    @Test fun shot_banner_done_dark() = shot("banner-done", done, landscape = true, dark = true)

    @Test fun shot_banner_failed_light() = shot("banner-failed", failed, landscape = true, dark = false)

    @Test fun shot_banner_failed_dark() = shot("banner-failed", failed, landscape = true, dark = true)

    @Test fun shot_pdf_launch_error_light() = shot("pdf-launch-error", pdfError, landscape = true, dark = false)

    @Test fun shot_pdf_launch_error_dark() = shot("pdf-launch-error", pdfError, landscape = true, dark = true)

    private fun Snapshot.withView(view: LibraryView) = copy(layout = layout.copy(libraryView = view))
}

private const val LONG_SECTION = "Okres Wielkiego Postu i Triduum Paschalne"

/** Frames to watch a grid take new columns over. */
private const val SNAP_FRAMES = 4

/** Frames past a short (120 ms) fade. */
private const val FADE_FRAMES = 12

/** Frames into a glide: well on the way, far from done. */
internal const val GLIDE_FRAMES = 6

/** The same place, give or take a pixel's rounding. */
internal fun near(a: DpRect, b: DpRect): Boolean =
    abs(a.left.value - b.left.value) <= 1f && abs(a.top.value - b.top.value) <= 1f
