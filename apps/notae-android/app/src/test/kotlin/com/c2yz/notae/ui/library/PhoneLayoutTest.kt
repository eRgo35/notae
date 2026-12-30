package com.c2yz.notae.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Banner
import com.c2yz.notae.core.Failure
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.ScanSummary
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.SetsSort
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The library and the details on a phone (a 384 × 832 dp window): the bottom bar, the toolbar's ⋮, the composer sheet,
 * the floating button and the details' bottom bar; labels and 48 dp targets as on a tablet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class PhoneLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)
    private var dark by mutableStateOf(false)

    private fun show(snapshot: Snapshot) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = dark) {
                shown?.let { WithBanner(it, { action -> actions += action }) }
            }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    @Test
    fun bottom_bar_selects_sections() {
        show(Fixture.library())

        compose.onNodeWithText("Favorites").assertIsDisplayed().performClick()

        assertEquals(listOf<Action>(Action.SelectSection("favorites")), actions)
    }

    @Test
    fun the_large_title_never_rests_half_folded() {
        show(Fixture.library())
        val grid = compose.onNodeWithTag(GRID_TAG)
        val start = grid.getBoundsInRoot().top
        // A third of the 200 dp title space, slowly, so the drag ends without a fling.
        grid.performTouchInput { swipe(center, center - Offset(0f, 66.dp.toPx()), 1_000) }
        compose.waitForIdle()
        val top = grid.getBoundsInRoot().top
        val folded = start - 199.68.dp
        assertTrue("the grid stopped at $top, between $folded and $start", abs((top - start).value) < 1f || abs((top - folded).value) < 1f)
    }

    /** The short window's height limit is not for a phone in portrait, whose grid grows while the title folds. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_card_keeps_its_full_height_while_the_title_folds() {
        show(Fixture.library().withView(LibraryView.RELAXED))
        val card = { compose.onNodeWithContentDescription("Agnus Dei").fetchSemanticsNode().size }
        val grid = compose.onNodeWithTag(GRID_TAG)
        val start = grid.getBoundsInRoot().top
        val before = card()
        // 1.3 times its width plus 83 dp, at 2 px to the dp.
        assertEquals(before.width * 1.3f + 83 * 2, before.height.toFloat(), 1f)

        grid.performTouchInput { swipe(center, center - Offset(0f, 100.dp.toPx()), 1_000) }
        compose.waitForIdle()

        assertTrue("the title folded", grid.getBoundsInRoot().top < start)
        assertEquals(before, card())
    }

    /** In a set the scrollbar ends above the floating button, so its thumb never goes under it. */
    @Test
    fun the_set_scrollbar_clears_the_floating_button() {
        val rows = List(60) { Fixture.row(it, "Title $it").copy(number = "${it + 1}", itemId = "item-$it") }
        show(Fixture.palmSunday().copy(rows = rows, setEntries = rows.map { SetEntry.Piece(it) }))
        compose.onNodeWithTag(GRID_TAG).performTouchInput { swipe(center, center - Offset(0f, 300.dp.toPx()), 1_000) }
        val thumb = compose.onNodeWithContentDescription("Scroll position")
        thumb.performTouchInput { down(center) }
        repeat(10) { thumb.performTouchInput { moveBy(Offset(0f, 100.dp.toPx())) } }
        compose.waitForIdle()

        val button = compose.onNodeWithContentDescription("Add").getBoundsInRoot().top
        val end = thumb.getBoundsInRoot().bottom
        assertTrue("the thumb ends at $end, the button starts at $button", end <= button)
    }

    @Test
    fun bottom_bar_keeps_all_scores_selected_for_a_composer() {
        show(Fixture.library().copy(sectionKey = "composer:bach", composerFilter = "Bach"))

        compose.onNode(hasText("All") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertIsSelected()
    }

    @Test
    fun menu_has_no_scan_or_view_items() {
        show(Fixture.library().withView(LibraryView.GRID))
        compose.onNodeWithTag(GRID_TAG).assertIsDisplayed()

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Scan library").assertDoesNotExist()
        compose.onNodeWithText("Switch to list view").assertDoesNotExist()
        compose.onNodeWithText("Switch to grid view").assertDoesNotExist()
        compose.onNodeWithText("Settings").performClick()

        assertEquals(listOf<Action>(Action.OpenSettings), actions)
    }

    /** Mid-fold the subtitle stays under the title as it moves, so text never draws over text. */
    @Test
    fun the_subtitle_never_crosses_the_title_while_it_folds() {
        show(Fixture.library())
        val grid = compose.onNodeWithTag(GRID_TAG)
        grid.performTouchInput { down(center) }
        repeat(12) {
            grid.performTouchInput { moveBy(Offset(0f, -15.dp.toPx())) }
            compose.waitForIdle()
            val title = compose.onNodeWithText("All scores").getBoundsInRoot()
            val caption = compose.onNodeWithText("20 scores", substring = true, useUnmergedTree = true).getBoundsInRoot()
            assertTrue("step $it: the subtitle $caption is under the title $title", caption.top >= title.bottom - 1.dp)
        }
        grid.performTouchInput { up() }
    }

    /** A two-line name keeps its two lines into the toolbar instead of snapping to one at the end. */
    @Test
    fun a_two_line_title_keeps_its_lines_while_it_folds() {
        val name = "Uroczystość Zesłania Ducha Świętego wieczór"
        show(Fixture.palmSunday().copy(title = SectionTitle.Set(name)).withView(LibraryView.LIST))
        fun lines(): Int {
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(name).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            return layout.first().lineCount
        }
        assertEquals(2, lines())
        compose.onNodeWithTag(GRID_TAG).performTouchInput { swipe(center, center - Offset(0f, 400.dp.toPx()), 1_000) }
        compose.waitForIdle()
        assertEquals(2, lines())
    }

    /** One title node: in the large-title space at the top, in the toolbar row once the list has scrolled. */
    @Test
    fun title_moves_into_toolbar() {
        show(Fixture.library())
        val title = { compose.onAllNodesWithText("All scores").also { it.assertCountEquals(1) }.onLast().getBoundsInRoot() }
        val search = { compose.onNodeWithContentDescription("Search").getBoundsInRoot() }
        assertTrue("above the toolbar at the top: ${title()}, ${search()}", title().bottom <= search().top)

        val grid = compose.onNodeWithTag(GRID_TAG)
        // Halfway, slowly: whatever it rests at, there is still one title.
        grid.performTouchInput { swipe(center, center - Offset(0f, 90.dp.toPx()), 1_000) }
        compose.waitForIdle()
        title()
        grid.performTouchInput { swipe(center, center - Offset(0f, 320.dp.toPx()), 1_000) }
        compose.waitForIdle()

        val folded = title()
        val bar = search()
        val middle = (folded.top + folded.bottom) / 2
        assertTrue("in the toolbar row: $folded, $bar", middle > bar.top && middle < bar.bottom)
        assertTrue("before the toolbar's buttons", folded.right <= bar.left)
    }

    @Test
    fun filter_row_shows_section_composer_sort_layout() {
        show(Fixture.sectioned())
        compose.onNodeWithContentDescription("Choose section, All sections").assertIsDisplayed()
        compose.onNodeWithContentDescription("Choose composer, All composers").assertIsDisplayed()
        // The layout and the sort live in ⋮ (#186, #207), not in the filter row.
        compose.onNodeWithContentDescription("Sort by", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Layout", substring = true).assertDoesNotExist()

        shown = Fixture.sectioned().copy(librarySection = 1u, layout = Fixture.layout.copy(scoreSort = ScoreSort.TITLE, libraryView = LibraryView.LIST))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Choose section, Boże Narodzenie").assertIsDisplayed()
        compose.onNodeWithContentDescription("Sort by", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Layout", substring = true).assertDoesNotExist()

        shown = Fixture.library()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Choose section", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Choose composer", substring = true).assertIsDisplayed()
    }

    /** ⋮ › View opens the View menu of Compact, Normal and Relaxed, the current one ticked (#186, #207), as on a tablet. */
    @Test
    fun view_in_the_menu_chooses_compact_normal_or_relaxed() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Normal").assertDoesNotExist()
        compose.onNodeWithText("View").performClick()
        compose.onNode(hasText("Normal") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Relaxed").performClick()
        compose.onNodeWithText("Compact").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("View").performClick()
        compose.onNodeWithText("Compact").performClick()

        assertEquals(listOf(Action.SetLibraryView(LibraryView.RELAXED), Action.SetLibraryView(LibraryView.LIST)), actions)
    }

    /** The score tabs' ⋮ (#186, #207): Select, View, Sort (not on Recent), Settings; plain labels, no Export sets. */
    @Test
    fun score_tabs_menu_has_select_view_sort_and_settings() {
        show(Fixture.library().withView(LibraryView.RELAXED))
        for (key in listOf("all", "composer:bach", "recent", "favorites")) {
            shown = Fixture.library().withView(LibraryView.RELAXED).copy(sectionKey = key)
            compose.waitForIdle()
            compose.onNodeWithContentDescription("More options").performClick()
            for (item in listOf("Select", "View", "Settings")) compose.onNodeWithText(item).assertIsDisplayed()
            if (key == "recent") compose.onNodeWithText("Sort").assertDoesNotExist() else compose.onNodeWithText("Sort").assertIsDisplayed()
            compose.onNodeWithText("Relaxed").assertDoesNotExist()
            compose.onNodeWithText("Export sets").assertDoesNotExist()
            compose.onNodeWithText("Settings").performClick()
        }

        assertEquals(List(4) { Action.OpenSettings }, actions)
    }

    /** The Sets ⋮ (#186, #207): View, Sort, Export sets, Settings; the sets' order only there, no chip for it. */
    @Test
    fun sets_menu_has_view_sort_export_and_settings() {
        show(Fixture.sets())

        compose.onNodeWithContentDescription("Sort by", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").performClick()
        for (item in listOf("View", "Sort", "Export sets", "Settings")) compose.onNodeWithText(item).assertIsDisplayed()
        // Sets have no selection mode of their own yet.
        compose.onNodeWithText("Select").assertDoesNotExist()
        compose.onNodeWithText("Export sets").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Sort").performClick()
        compose.onNode(hasText("Last edited") and isSelected()).assertIsDisplayed()
        compose.onNodeWithText("Date").performClick()

        assertEquals(listOf(Action.ExportSets, Action.SetSetsSort(SetsSort.DATE)), actions)
    }

    /** The open set's ⋮ also holds Edit set and Delete set (#228), as the set card's sheet does. */
    @Test
    fun a_set_menu_has_edit_and_delete() {
        show(Fixture.palmSunday())
        compose.onNodeWithContentDescription("Set options").performClick()
        compose.onNodeWithText("Edit set").assertIsDisplayed()
        compose.onNodeWithText("Delete set").performClick()
        assertEquals(listOf<Action>(Action.DeleteSet("palm")), actions)
    }

    /** A set has its own order: no filters there, nor on Recent and Favorites. */
    @Test
    fun filters_on_the_lists_of_scores_not_in_a_set() {
        show(Fixture.library().copy(sectionKey = "composer:bach", composerFilter = "Bach"))
        compose.onNodeWithContentDescription("Choose composer, Bach").assertIsDisplayed()
        shown = Fixture.library().copy(sectionKey = "recent")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Choose composer, All composers").assertIsDisplayed()
        shown = Fixture.palmSunday()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Choose composer", substring = true).assertDoesNotExist()
    }

    @Test
    fun composer_sheet_filters_the_library() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.onNode(hasText("All composers") and radio).assertIsSelected()
        compose.onNode(hasText("Palestrina") and radio).performClick()

        assertEquals(listOf<Action>(Action.SelectComposerFilter("Palestrina")), actions)
        compose.onNodeWithText("Composers").assertDoesNotExist()
    }

    @Test
    fun floating_button_makes_a_set_or_adds_to_one() {
        show(Fixture.sets())
        compose.onNodeWithContentDescription("New set").performClick()

        shown = Fixture.palmSunday()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Add").performClick()
        // Share is in the set's ⋮; a long press drags a tile (SetGridDragTest).
        compose.onNodeWithContentDescription("Set options").performClick()
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText("Share set with notes").performClick()
        compose.onNodeWithContentDescription("Back to sets").performClick()

        assertEquals(
            listOf(Action.NewSet, Action.OpenAddPicker, Action.ShareSet("palm", true, false), Action.SelectSection("sets")),
            actions,
        )
    }

    /** On a short phone the last set's card, scrolled to the end, rests above the floating button, not under it. */
    @Test
    @Config(qualifiers = "w384dp-h500dp-xhdpi")
    fun the_last_set_clears_the_floating_button() {
        show(Fixture.sets())
        compose.onNode(hasScrollAction()).performScrollToIndex(2)
        // Under the sort chip the grid is shorter: the rest of the way to the end.
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()

        val card = compose.onNodeWithContentDescription(Fixture.FRIDAY_NAME).getBoundsInRoot()
        val button = compose.onNodeWithContentDescription("New set").getBoundsInRoot()
        assertTrue("the card ends at ${card.bottom}, the button starts at ${button.top}", card.bottom <= button.top)
    }

    /** Inside an open set, the last item scrolled to the end rests above the floating Add button. */
    @Test
    @Config(qualifiers = "w384dp-h500dp-xhdpi")
    fun the_last_grid_item_of_a_set_clears_the_floating_button() = lastItemClearsButton(LibraryView.GRID)

    @Test
    @Config(qualifiers = "w384dp-h500dp-xhdpi")
    fun the_last_list_item_of_a_set_clears_the_floating_button() = lastItemClearsButton(LibraryView.LIST)

    private fun lastItemClearsButton(view: LibraryView) {
        val snapshot = Fixture.palmSunday().withView(view)
        show(snapshot)
        compose.onNode(hasScrollAction()).performScrollToIndex(snapshot.setEntries.size - 1)
        // That stops with the item's top in view; a tall card needs the rest of the way to the end.
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()

        val last = compose.onAllNodes(hasContentDescription("Alleluja", substring = true)).onLast().getBoundsInRoot()
        val button = compose.onNodeWithContentDescription("Add").getBoundsInRoot()
        assertTrue("$view: the item ends at ${last.bottom}, the button starts at ${button.top}", last.bottom <= button.top)
    }

    @Test
    fun empty_sets_and_an_empty_set_leave_the_action_to_the_floating_button() {
        show(Fixture.sets().copy(setCards = emptyList()))
        compose.onNodeWithText("No sets yet").assertIsDisplayed()
        compose.onAllNodesWithText("New set").assertCountEquals(0)
        compose.onNodeWithContentDescription("New set").assertIsDisplayed()

        shown = Fixture.library().copy(sectionKey = "set:0123", rows = emptyList(), setEntries = emptyList())
        compose.waitForIdle()
        compose.onNodeWithText("This set is empty").assertIsDisplayed()
        compose.onNodeWithText("Add pieces").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun set_menu_sort_by_number_dispatches_sort_set() {
        show(Fixture.palmSunday())

        compose.onNodeWithContentDescription("Set options").performClick()
        compose.onNodeWithText("Sort by title").assertExists()
        compose.onNodeWithText("Edit set").assertExists()
        compose.onNodeWithText("Share").assertExists()
        compose.onNodeWithText("Sort by number").performClick()

        // It asks first, as the set's hand-made order is replaced: Cancel keeps it.
        compose.onNodeWithText("Replace this set's order?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Replace this set's order?").assertDoesNotExist()
        assertEquals(emptyList<Action>(), actions)

        compose.onNodeWithContentDescription("Set options").performClick()
        compose.onNodeWithText("Sort by title").performClick()
        compose.onNodeWithText("Sort").performClick()
        assertEquals(listOf<Action>(Action.SortSet("palm", ScoreSort.TITLE)), actions)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_set_tile_marks_the_score_just_opened() {
        show(Fixture.justOpened())

        compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").assertExists()
        compose.onNodeWithContentDescription("1. Ave Maria, Just opened").assertDoesNotExist()
    }

    // Screenshots (app/src/test/screenshots) of the phone layouts.

    private fun shot(name: String, snapshot: Snapshot, dark: Boolean, popup: Boolean = false, before: () -> Unit = {}) {
        this.dark = dark
        shown = snapshot
        compose.setContent {
            NotaeTheme(dark = this.dark) {
                shown?.let { WithBanner(it, { action -> actions += action }) }
            }
        }
        before()
        compose.waitForIdle()
        val file = "src/test/screenshots/phone-$name-${if (dark) "dark" else "light"}.png"
        if (popup) captureScreenRoboImage(file) else compose.onRoot().captureRoboImage(file)
    }

    /** The phone's ⋮ (#207), as on a tablet, and its Sort menu. */
    private val openMenu = { compose.onNodeWithContentDescription("More options").performClick(); Unit }

    @Test fun shot_menu_light() = shot("library-menu", Fixture.library(), dark = false, popup = true, before = openMenu)

    @Test fun shot_menu_dark() = shot("library-menu", Fixture.library(), dark = true, popup = true, before = openMenu)

    @Test
    fun shot_menu_sort_light() = shot("library-menu-sort", Fixture.library(), dark = false, popup = true) {
        openMenu()
        compose.onNodeWithText("Sort").performClick()
    }

    private fun Snapshot.withView(view: LibraryView) = copy(layout = layout.copy(libraryView = view))

    /** Selection mode (#142): Agnus Dei and Ave Maria (a favorite) picked by a long press and a tap. */
    private fun selecting(view: LibraryView = LibraryView.GRID): Pair<Snapshot, () -> Unit> =
        Fixture.library().withView(view).copy(setCards = Fixture.setCards) to {
            compose.onNodeWithContentDescription("Agnus Dei").performTouchInput { longClick() }
            compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()
        }

    @Test fun shot_selection_light() = selecting().let { (snapshot, pick) -> shot("selection", snapshot, dark = false, before = pick) }

    @Test fun shot_selection_dark() = selecting().let { (snapshot, pick) -> shot("selection", snapshot, dark = true, before = pick) }

    @Test fun shot_selection_list_light() = selecting(LibraryView.LIST).let { (snapshot, pick) -> shot("selection-list", snapshot, dark = false, before = pick) }

    @Test
    @Config(qualifiers = "pl-w384dp-h832dp-xhdpi")
    fun shot_selection_pl_light() = shot("selection-pl", selecting().first, dark = false) {
        compose.onNodeWithContentDescription("Agnus Dei").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Ave Maria, ulubiony").performClick()
    }

    @Test fun shot_library_grid_light() = shot("library-grid", Fixture.library().withView(LibraryView.GRID), dark = false)

    @Test fun shot_library_grid_dark() = shot("library-grid", Fixture.library().withView(LibraryView.GRID), dark = true)

    @Test fun shot_library_relaxed_light() = shot("library-relaxed", Fixture.library().withView(LibraryView.RELAXED), dark = false)

    @Test fun shot_library_list_light() = shot("library-list", Fixture.library().withView(LibraryView.LIST), dark = false)

    /** The narrowest phone in Polish with large text and a section name longer than its line and the bubble. */
    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun shot_sections_polish_large_text_light() = shot("sections-pl-fs13", longSections, dark = false)

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun shot_sections_bubble_polish_large_text_light() = shot("sections-bubble-pl-fs13", longSections, dark = false) {
        compose.onNodeWithTag(LIST_TAG).performTouchInput { swipe(center, center - Offset(0f, 60.dp.toPx()), 1_000) }
        val thumb = compose.onNodeWithContentDescription("Pozycja przewijania")
        thumb.performTouchInput { down(center) }
        repeat(10) { thumb.performTouchInput { moveBy(Offset(0f, 5.dp.toPx())) } }
    }

    /** Polish, large text, a long section and a composer chosen: the chips scroll in one row instead of wrapping. */
    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun shot_filters_polish_large_text_light() = shot(
        "filters-pl-fs13",
        longSections.copy(sectionKey = "composer:palestrina", composerFilter = "Palestrina", librarySection = 1u).withView(LibraryView.GRID),
        dark = false,
    ) {
        val row = compose.onNodeWithTag(FILTER_ROW_TAG).getBoundsInRoot()
        assertTrue("one row of chips: $row", row.bottom - row.top <= 56.dp)
    }

    /** The chips scroll in their row, and a long section is capped. */
    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun the_chip_row_scrolls_whole_and_caps_a_long_section() {
        show(longSections.copy(sectionKey = "composer:palestrina", composerFilter = "Palestrina", librarySection = 1u))

        val inRow = hasAnyAncestor(hasScrollAction() and hasAnyAncestor(hasTestTag(FILTER_ROW_TAG)))
        compose.onNode(hasContentDescription("Wybierz dział", substring = true) and inRow).assertExists()
        val chip = compose.onNodeWithContentDescription("Wybierz dział", substring = true).getBoundsInRoot()
        assertTrue("the section chip is capped: ${chip.right - chip.left}", chip.right - chip.left <= 240.dp)
    }

    private val longSections = Fixture.sectioned("Okres Adwentu i Niepokalane Poczęcie", "Okres Narodzenia Pańskiego i Objawienie").withView(LibraryView.LIST)

    @Test fun shot_sets_light() = shot("sets", Fixture.sets(), dark = false)

    @Test fun shot_set_list_light() = shot("set-list", Fixture.justOpened().withView(LibraryView.LIST), dark = false)

    @Test fun shot_set_share_light() = shareShot(dark = false)

    @Test fun shot_set_share_dark() = shareShot(dark = true)

    /** The open set's Share menu, captured with its own window. */
    private fun shareShot(dark: Boolean) {
        this.dark = dark
        shown = Fixture.palmSunday()
        compose.setContent { NotaeTheme(dark = this.dark) { shown?.let { WithBanner(it, { action -> actions += action }) } } }
        compose.onNodeWithContentDescription("Set options").performClick()
        compose.onNodeWithText("Share").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/phone-set-share-${if (dark) "dark" else "light"}.png")
    }

    // The banner on the narrowest phone, where its buttons go under the text.

    private val failedBanner = Banner(StatusMessage.Failed(Failure.EnumerationFailed("detail")), busy = false, failed = true, fraction = null, cancelEnabled = false, acknowledgeEnabled = true)
    private val noChanges = Fixture.done.copy(message = StatusMessage.Finished(ScanSummary(0u, 0u, 0u, 0u, 0u, 0u, false, 0u)))

    /** Columns of the grid: the distinct places of the shown cards (cards out of view have empty bounds). */
    private fun gridColumnCount(): Int = compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(GRID_TAG)))
        .fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0f }.map { it.left }.distinct().size

    /** A phone at a small screen zoom (#97): two readable columns with the banner above the grid, and without it. */
    @Test
    @Config(qualifiers = "w500dp-h1080dp-xxhdpi")
    fun small_zoom_phone_keeps_two_columns_with_the_banner() {
        show(Fixture.library().withView(LibraryView.GRID).copy(banner = noChanges))
        assertEquals(2, gridColumnCount())
        shown = Fixture.library().withView(LibraryView.GRID)
        compose.waitForIdle()
        assertEquals(2, gridColumnCount())
    }

    @Test
    @Config(qualifiers = "w508dp-h1130dp-xxhdpi")
    fun w508_phone_keeps_two_columns_with_the_banner() {
        show(Fixture.library().withView(LibraryView.GRID).copy(banner = noChanges))
        assertEquals(2, gridColumnCount())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_banner_failed_light() = shot("banner-failed", Fixture.library().copy(banner = failedBanner), dark = false)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun shot_banner_failed_large_text_light() = shot("banner-failed-fs2", Fixture.library().copy(banner = failedBanner), dark = false)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 2f)
    fun shot_banner_done_large_text_light() = shot("banner-done-fs2", Fixture.library().copy(banner = noChanges), dark = false)
}
