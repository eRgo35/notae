package com.c2yz.notae.ui.sets

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.core.testCore
import com.c2yz.notae.nav.LocalInDetailPane
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.library.LibraryScreen
import com.c2yz.notae.ui.library.REORDER_TAG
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
import java.nio.file.Files

/** Reorder mode inside a set: the list with handles, up, down and remove, and Done (favorites spec §5.4). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
@OptIn(ExperimentalComposeUiApi::class)
class ReorderTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)
    private var density = Density(1f)
    private var inputMode: InputModeManager? = null

    private fun show(snapshot: Snapshot, onAction: (Action) -> Unit = { actions += it }) {
        shown = snapshot
        compose.setContent {
            density = LocalDensity.current
            inputMode = LocalInputModeManager.current
            NotaeTheme { shown?.let { LibraryScreen(it, onAction) } }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private val reordering = Fixture.palmSunday().copy(reordering = true)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun reorder_titles_get_room_at_360dp() {
        show(reordering)

        // Without the arrows the title takes about half the row, not the ~9 characters three buttons left it.
        val title = compose.onNodeWithText("Kyrie eleison", useUnmergedTree = true).fetchSemanticsNode()
        // The title sits in a content-wide row with its note mark; the room is the column that holds it.
        val box = title.layoutInfo.parentInfo?.parentInfo?.width ?: title.size.width
        val list = compose.onNodeWithTag(REORDER_TAG).fetchSemanticsNode().size.width
        assertTrue("title room $box of $list px", box >= list * 0.45f)
        val layouts = mutableListOf<TextLayoutResult>()
        title.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        // Ellipsized, not overflowing: a rounding of a fraction of a pixel sets didOverflowWidth on text that fits.
        assertFalse("Kyrie eleison is cut off", layouts.single().isLineEllipsized(0))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun phone_hint_does_not_mention_the_arrows() {
        show(reordering)

        // A phone has no arrows beside the rows, so the hint names only dragging.
        compose.onNodeWithText("Drag a row to change the order").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun reorder_moves_via_accessibility_actions_at_360dp() {
        show(reordering)

        val row = compose.onNodeWithContentDescription("2. Kyrie eleison")
        val up = row.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Move Kyrie eleison up" }
        compose.runOnIdle { up.action() }

        assertEquals(listOf<Action>(Action.MoveSetItem("item-2", -1)), actions)
    }

    @Test
    // Tall enough that two rows down is still inside the list, which scrolls past its edge.
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun phone_set_view_reorders_by_long_press_drag() {
        show(Fixture.palmSunday())
        val row = with(density) { 80.dp.toPx() }
        val kyrie = compose.onNodeWithContentDescription("2. Kyrie eleison")

        kyrie.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row))
        }
        assertEquals(emptyList<Action>(), actions)
        kyrie.performTouchInput { up() }

        // Two rows down, and the long press neither opened the score nor started a selection.
        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-2", 3u)), actions)
        compose.onNodeWithText("1 selected").assertDoesNotExist()
    }

    @Test
    fun tablet_set_reorders_by_long_press_drag() {
        // T4: beside the list of sets, the set's rows move by press and drag in place, without entering reorder mode.
        shown = Fixture.palmSunday()
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme { CompositionLocalProvider(LocalInDetailPane provides true) { shown?.let { LibraryScreen(it, { action -> actions += action }) } } }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
        val row = with(density) { 80.dp.toPx() }
        val kyrie = compose.onNodeWithContentDescription("2. Kyrie eleison")

        kyrie.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row))
        }
        assertEquals(emptyList<Action>(), actions)
        kyrie.performTouchInput { up() }

        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-2", 3u)), actions)
    }

    /** Fourteen pieces on a phone, more than it shows at once; the core's answer to a drop arrives at once. */
    private fun showLongSet() {
        fun snapshot(rows: List<com.c2yz.notae.core.Row>): Snapshot {
            val numbered = rows.mapIndexed { index, row -> row.copy(position = (index + 1).toUInt()) }
            return Fixture.palmSunday().copy(rows = numbered, setEntries = numbered.map { SetEntry.Piece(it) })
        }
        var rows = (1..14).map { Fixture.palmRows[1].copy(title = "Piece $it", selectionId = "item-$it", itemId = "item-$it") }
        show(snapshot(rows)) { action ->
            actions += action
            if (action is Action.MoveSetItemTo) {
                val moving = rows.first { it.itemId == action.itemId }
                rows = (rows - moving).toMutableList().apply { add(action.index.toInt(), moving) }
                shown = snapshot(rows)
            }
        }
    }

    private fun topOf(title: String) = compose.onNodeWithContentDescription("Drag to reorder $title").getBoundsInRoot().top.value

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_drop_in_a_scrolled_long_set_leaves_the_list_where_it_was() {
        showLongSet()
        compose.onNodeWithTag(REORDER_TAG).performScrollToIndex(5)
        val row = with(density) { 80.dp.toPx() }
        val (six, seven, eight) = listOf(topOf("Piece 6"), topOf("Piece 7"), topOf("Piece 8"))

        compose.onNodeWithContentDescription("Drag to reorder Piece 6").performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row))
            up()
        }
        compose.waitForIdle()

        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-6", 7u)), actions)
        assertEquals(listOf(six, seven, eight), listOf(topOf("Piece 7"), topOf("Piece 8"), topOf("Piece 6")))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_row_held_past_the_edge_scrolls_a_long_set_to_its_end_and_back() {
        showLongSet()
        val row = with(density) { 80.dp.toPx() }
        val handle = compose.onNodeWithContentDescription("Drag to reorder Piece 1")

        handle.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 5))
        }
        compose.waitForIdle()
        // The list scrolled to its end under the finger, and the row is still in the hand.
        compose.onNodeWithContentDescription("Drag to reorder Piece 14").assertExists()
        assertEquals(emptyList<Action>(), actions)
        handle.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-1", 13u)), actions)
        assertEquals(80f, topOf("Piece 1") - topOf("Piece 14"), 1f)

        handle.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, -row))
            moveBy(Offset(0f, -row * 7))
        }
        compose.waitForIdle()
        handle.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(Action.MoveSetItemTo("item-1", 0u), actions.last())
        assertEquals(80f, topOf("Piece 2") - topOf("Piece 1"), 1f)
    }

    /** Picks Piece 3 up and holds it so its bottom is [past] rows below the list's; returns the topmost piece after [millis]. */
    private fun holdPastTheEnd(past: Float, millis: Long): Int {
        showLongSet()
        val row = with(density) { 80.dp.toPx() }
        // The list ends 8 dp above its box.
        val list = compose.onNodeWithTag(REORDER_TAG).fetchSemanticsNode().boundsInRoot.deflate(with(density) { 8.dp.toPx() })
        val handle = compose.onNodeWithContentDescription("Drag to reorder Piece 3")
        val bottom = handle.fetchSemanticsNode().boundsInRoot.center.y + row / 2
        compose.mainClock.autoAdvance = false
        handle.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, list.bottom - bottom))
            moveBy(Offset(0f, row * past))
        }
        compose.mainClock.advanceTimeBy(millis)
        return (1..14).first { it != 3 && compose.onAllNodesWithContentDescription("Drag to reorder Piece $it").fetchSemanticsNodes().any { node -> node.boundsInRoot.bottom > list.top } }
    }

    /** #253: a piece put on the last place on screen sent the whole list to its end. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_held_on_the_last_place_on_screen_does_not_scroll_the_list() {
        assertEquals(1, holdPastTheEnd(past = 0.35f, millis = 2_000))
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_held_past_the_edge_scrolls_slowly_enough_to_stop_at_a_place() {
        val top = holdPastTheEnd(past = 0.8f, millis = 1_000)
        assertTrue("Piece $top is on top after a second", top in 2..5)
    }

    /** #253: with the finger well past the list the row in the hand went out of view. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_held_far_past_the_edge_stays_in_view_at_it() {
        holdPastTheEnd(past = 3f, millis = 500)
        val list = compose.onNodeWithTag(REORDER_TAG).fetchSemanticsNode().boundsInRoot
        val held = compose.onNodeWithContentDescription("Drag to reorder Piece 3").fetchSemanticsNode().boundsInRoot
        assertEquals("the whole row shows", with(density) { 80.dp.toPx() }, held.height, 1f)
        assertTrue("$held in $list", held.bottom <= list.bottom)
    }

    /** At every frame of a long scroll down to the end and back up to the top. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_held_row_stays_at_the_edge_all_the_way() {
        holdPastTheEnd(past = 1f, millis = 100)
        val row = with(density) { 80.dp.toPx() }
        val handle = compose.onNodeWithContentDescription("Drag to reorder Piece 3")
        fun heights() = List(200) {
            compose.mainClock.advanceTimeByFrame()
            handle.fetchSemanticsNode().boundsInRoot.height
        }
        val down = heights()
        compose.onNodeWithContentDescription("Drag to reorder Piece 14").assertExists()
        handle.performTouchInput { moveBy(Offset(0f, -row * 14)) }
        val up = heights()
        compose.onNodeWithContentDescription("Drag to reorder Piece 1").assertExists()
        assertEquals(row, down.min(), 1f)
        assertEquals(row, up.min(), 1f)
    }

    /**
     * Scrolls the long set so that a piece shows only a third of itself at the list's foot (or head, [atHead]), picks it
     * up there, moves the finger one pixel the way of that edge and holds it for two seconds; returns how far the list
     * scrolled meanwhile, in pixels.
     */
    private fun holdARowCutOffAtTheEdge(atHead: Boolean): Float {
        showLongSet()
        val row = with(density) { 80.dp.toPx() }
        val node = compose.onNodeWithTag(REORDER_TAG)
        fun scrollBy(pixels: Float) = node.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, pixels) }
        fun topOfPiece5() = compose.onNodeWithContentDescription("Drag to reorder Piece 5").fetchSemanticsNode().positionInRoot.y
        // Folds the large title and scrolls the list a couple of rows on.
        scrollBy(row * 5)
        // The list ends 8 dp inside its box.
        val list = node.fetchSemanticsNode().boundsInRoot.deflate(with(density) { 8.dp.toPx() })
        // The first row at or under the place that shows a third of it, brought up to that place.
        val place = if (atHead) list.top - row * 2 / 3 else list.bottom - row / 3
        val under = topOfPiece5() - place
        scrollBy(under - kotlin.math.floor(under / row) * row)
        val before = topOfPiece5()
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput {
            down(Offset(list.center.x, if (atHead) list.top + row / 6 else list.bottom - row / 6))
            advanceEventTime(1_000)
            moveBy(Offset(0f, if (atHead) -1f else 1f))
        }
        compose.mainClock.advanceTimeBy(2_000)
        val scrolled = before - topOfPiece5()
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        return scrolled
    }

    /** #253 again: a piece picked up where the list's foot cuts it off sent the list to its end under a still finger. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_picked_up_cut_off_at_the_foot_does_not_scroll_the_list() {
        assertEquals(0f, holdARowCutOffAtTheEdge(atHead = false), 1f)
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_picked_up_cut_off_at_the_head_does_not_scroll_the_list() {
        assertEquals(0f, holdARowCutOffAtTheEdge(atHead = true), 1f)
        assertEquals(emptyList<Action>(), actions)
    }

    /** A drop right after the row passed others: the order arrives while they still make room, and cut their glide to a jump. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_still_making_room_when_the_order_arrives_glides_on() {
        showLongSet()
        val row = with(density) { 80.dp.toPx() }
        val start = topOf("Piece 3")
        compose.mainClock.autoAdvance = false
        val handle = compose.onNodeWithContentDescription("Drag to reorder Piece 2")
        handle.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, row * 2))
        }
        // Piece 3 has only begun to move up when the row is let go, and the core answers at once.
        compose.mainClock.advanceTimeByFrame()
        handle.performTouchInput { up() }
        var last = topOf("Piece 3")
        val steps = List(30) {
            compose.mainClock.advanceTimeByFrame()
            val now = topOf("Piece 3")
            (last - now).also { last = now }
        }
        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-2", 3u)), actions)
        assertEquals(start - 80f, last, 1f)
        assertTrue("Piece 3 moves up frame by frame, not in a jump: $steps", steps.all { it in -0.5f..30f })
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun a_row_the_drop_moves_off_the_top_does_not_linger_there() {
        showLongSet()
        val row = with(density) { 80.dp.toPx() }
        val handle = compose.onNodeWithContentDescription("Drag to reorder Piece 1")
        handle.performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 5))
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        handle.performTouchInput { up() }
        repeat(4) { compose.mainClock.advanceTimeByFrame() }

        // The new order is in while the dropped row still glides: Piece 9 went up out of view and is not held at the edge.
        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-1", 13u)), actions)
        compose.onNodeWithContentDescription("Drag to reorder Piece 10").assertExists()
        compose.onNodeWithContentDescription("Drag to reorder Piece 9").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_swipe_from_the_handle_scrolls_the_set_and_moves_nothing() {
        showLongSet()
        val row = with(density) { 80.dp.toPx() }

        compose.onNodeWithContentDescription("Drag to reorder Piece 4").performTouchInput {
            down(center)
            moveBy(Offset(0f, -row))
            moveBy(Offset(0f, -row))
            up()
        }
        compose.waitForIdle()

        assertEquals(emptyList<Action>(), actions)
        // Scrolled: the first piece is out of view.
        compose.onNodeWithContentDescription("Drag to reorder Piece 1").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun phone_set_has_no_reorder_mode_button() {
        show(Fixture.palmSunday())

        compose.onNodeWithTag(REORDER_TAG).assertExists()
        compose.onNodeWithContentDescription("Reorder").assertDoesNotExist()
        compose.onNodeWithText("Reorder").assertDoesNotExist()
        // A tap still opens the score, and its ⋮ the score's sheet with Remove from set.
        compose.onNodeWithContentDescription("2. Kyrie eleison").performClick()
        assertEquals(Action.OpenPdf::class, actions.single()::class)
        compose.onNodeWithContentDescription("More actions for Kyrie eleison").performClick()
        compose.onNodeWithText("Remove from set").assertExists()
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
    fun phone_set_row_marks_the_score_just_opened() {
        show(Fixture.justOpened())

        compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").assertExists()
        compose.onNodeWithContentDescription("1. Ave Maria, Just opened").assertDoesNotExist()
    }

    @Test
    fun up_disabled_on_first_row() {
        show(reordering)

        // Ave Maria is item 1 and item 4.
        compose.onAllNodesWithContentDescription("Move Ave Maria up")[0].assertIsNotEnabled()
        compose.onAllNodesWithContentDescription("Move Ave Maria down")[0].assertIsEnabled()
        compose.onAllNodesWithContentDescription("Move Ave Maria up")[1].assertIsEnabled()
        compose.onNodeWithContentDescription("Drag to reorder Kyrie eleison").assertExists()
        compose.onNodeWithContentDescription("Remove Kyrie eleison from set").performClick()

        // Alleluja is item 5 and the last, item 9.
        compose.onNodeWithTag(REORDER_TAG).performScrollToIndex(8)
        compose.onAllNodesWithContentDescription("Move Alleluja down")[1].assertIsNotEnabled()
        compose.onAllNodesWithContentDescription("Move Alleluja up")[1].assertIsEnabled()
        assertEquals(listOf<Action>(Action.RemoveSetItem("item-2")), actions)
    }

    @Test
    fun move_down_then_up_restores_order() {
        val dir = Files.createTempDirectory("notae-reorder").toFile()
        val core = testCore(dir.path, Scores(listOf("Ave Maria", "Barka", "Credo")), NoListener)
        try {
            core.libraryRootPicked("Scores", "tree")
            core.await { it.screen == Screen.Library }
            core.dispatch(Action.Rescan)
            val library = core.await { it.banner.message is StatusMessage.Finished && it.rows.size == 3 }
            core.dispatch(Action.NewSet)
            core.dispatch(Action.SaveSetDialog("Mass", null, null))
            core.dispatch(Action.OpenAddPicker)
            library.rows.forEach { core.dispatch(Action.ToggleAddPickerPiece(it.noteKey)) }
            core.dispatch(Action.CloseAddPicker)
            core.dispatch(Action.ReorderStarted)
            val titles = { core.snapshot().rows.map { it.title } }
            assertEquals(listOf("Ave Maria", "Barka", "Credo"), titles())
            show(core.snapshot()) { action ->
                actions += action
                core.dispatch(action)
                shown = core.snapshot()
            }

            compose.onNodeWithContentDescription("Move Ave Maria down").performClick()
            assertEquals(listOf("Barka", "Ave Maria", "Credo"), titles())
            compose.onNodeWithContentDescription("Move Ave Maria up").performClick()

            assertEquals(listOf("Ave Maria", "Barka", "Credo"), titles())
            val ave = core.snapshot().rows.first().itemId!!
            assertEquals(listOf<Action>(Action.MoveSetItem(ave, 1), Action.MoveSetItem(ave, -1)), actions)
            compose.onNodeWithContentDescription("Move Ave Maria up").assertIsNotEnabled()
        } finally {
            core.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun done_restores_grid_layout() {
        show(Fixture.palmSunday())
        compose.onNodeWithTag(GRID_TAG).assertExists()
        compose.onNodeWithText("Reorder").performClick()
        assertEquals(listOf<Action>(Action.ReorderStarted), actions)

        // The grid choice stays saved; reorder mode shows the list over it.
        shown = reordering
        compose.waitForIdle()
        compose.onNodeWithTag(REORDER_TAG).assertExists()
        compose.onNodeWithTag(GRID_TAG).assertDoesNotExist()
        compose.onNodeWithText("Drag a row, or use the arrows, to change the order").assertExists()
        compose.onNodeWithText("Reorder").assertDoesNotExist()
        compose.onNodeWithText("Done").performClick()
        assertEquals(listOf(Action.ReorderStarted, Action.ReorderFinished), actions)

        shown = Fixture.palmSunday()
        compose.waitForIdle()
        compose.onNodeWithTag(GRID_TAG).assertExists()
        compose.onNodeWithTag(REORDER_TAG).assertDoesNotExist()
    }

    @Test
    fun drag_to_index_dispatches_move_to() {
        show(reordering)
        val row = with(density) { 80.dp.toPx() }
        val handle = compose.onAllNodesWithContentDescription("Drag to reorder Ave Maria")[0]

        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, row))
            // Two rows and a quarter past the touch slop: the drop rounds to two rows whatever the slop.
            moveBy(Offset(0f, row * 1.5f))
        }
        // Nothing is sent while the row moves.
        assertEquals(emptyList<Action>(), actions)
        handle.performTouchInput { up() }

        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-1", 2u)), actions)
    }

    @Test
    fun a_dropped_row_stays_where_it_was_dropped_until_the_order_arrives() {
        show(reordering)
        val row = with(density) { 80.dp.toPx() }
        // Kyrie eleison is item 2, and the only row by that name (Ave Maria is two, which a raised row reorders).
        val handle = { compose.onNodeWithContentDescription("Drag to reorder Kyrie eleison") }
        val start = handle().getBoundsInRoot().top.value * density.density

        handle().performTouchInput {
            down(center)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 1.4f))
            up()
        }
        compose.waitForIdle()
        // The core has not answered yet: the row stays near where the finger left it, not back in its old place.
        val dropped = handle().getBoundsInRoot().top.value * density.density
        assertTrue("dropped at $dropped, started at $start", dropped - start > row * 1.5f)
        // And it settles on the slot it will take, so the new order changes nothing on screen.
        assertEquals(start + row * 2, dropped, 2f)

        // The new order arrives: the row sits in its new place, without the drag's offset on top.
        val moved = reordering.setEntries.toMutableList().apply { add(3, removeAt(1)) }.mapIndexed { index, entry ->
            when (entry) {
                is SetEntry.Piece -> SetEntry.Piece(entry.row.copy(position = (index + 1).toUInt()))
                is SetEntry.Note -> entry.copy(position = (index + 1).toUInt())
            }
        }
        shown = reordering.copy(rows = moved.filterIsInstance<SetEntry.Piece>().map { it.row }, setEntries = moved)
        compose.waitForIdle()
        val settled = handle().getBoundsInRoot().top.value * density.density
        assertEquals(start + row * 2, settled, 2f)
    }

    @Test
    fun the_rows_a_dragged_row_passes_make_room_and_stay_put_when_the_order_arrives() {
        show(reordering)
        val row = with(density) { 80.dp.toPx() }
        val top = { title: String -> compose.onNodeWithContentDescription("Drag to reorder $title").getBoundsInRoot().top.value * density.density }
        // Kyrie eleison (item 2) goes two rows down: Magnificat and the second Ave Maria make room, Sanctus stays.
        val kyrie = top("Kyrie eleison")
        val magnificat = top("Magnificat")
        val sanctus = top("Sanctus")

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Drag to reorder Kyrie eleison").performTouchInput {
            down(center)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 1.4f))
        }
        // A few frames in, Magnificat is on its way up, neither still nor there yet.
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val partway = top("Magnificat")
        assertTrue("Magnificat glides up: $magnificat -> $partway", partway < magnificat - 2f && partway > magnificat - row + 2f)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        // One row up, the slot it leaves is where Kyrie will land; the rows past the target stay.
        assertEquals(magnificat - row, top("Magnificat"), 2f)
        assertEquals(sanctus, top("Sanctus"), 1f)
        assertEquals(emptyList<Action>(), actions)

        compose.onNodeWithContentDescription("Drag to reorder Kyrie eleison").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.MoveSetItemTo("item-2", 3u)), actions)
        assertEquals(magnificat - row, top("Magnificat"), 2f)
        assertEquals(kyrie + row * 2, top("Kyrie eleison"), 2f)

        // The new order arrives: frame by frame, no row moves again.
        val moved = reordering.setEntries.toMutableList().apply { add(3, removeAt(1)) }.mapIndexed { index, entry ->
            when (entry) {
                is SetEntry.Piece -> SetEntry.Piece(entry.row.copy(position = (index + 1).toUInt()))
                is SetEntry.Note -> entry.copy(position = (index + 1).toUInt())
            }
        }
        shown = reordering.copy(rows = moved.filterIsInstance<SetEntry.Piece>().map { it.row }, setEntries = moved)
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            assertEquals("Magnificat at frame $it", magnificat - row, top("Magnificat"), 2f)
            assertEquals("Kyrie eleison at frame $it", kyrie + row * 2, top("Kyrie eleison"), 2f)
            assertEquals("Sanctus at frame $it", sanctus, top("Sanctus"), 1f)
        }
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun an_order_arriving_while_the_dropped_row_glides_does_not_cut_the_glide_short() {
        show(reordering)
        val row = with(density) { 80.dp.toPx() }
        val top = { title: String -> compose.onNodeWithContentDescription("Drag to reorder $title").getBoundsInRoot().top.value * density.density }
        val kyrie = top("Kyrie eleison")

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Drag to reorder Kyrie eleison").performTouchInput {
            down(center)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 1.4f))
            up()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        // The core answers a frame after the drop, with the row still a good part of a row from its slot.
        val moved = reordering.setEntries.toMutableList().apply { add(3, removeAt(1)) }.mapIndexed { index, entry ->
            when (entry) {
                is SetEntry.Piece -> SetEntry.Piece(entry.row.copy(position = (index + 1).toUInt()))
                is SetEntry.Note -> entry.copy(position = (index + 1).toUInt())
            }
        }
        shown = reordering.copy(rows = moved.filterIsInstance<SetEntry.Piece>().map { it.row }, setEntries = moved)
        var last = top("Kyrie eleison")
        repeat(15) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val now = top("Kyrie eleison")
            assertTrue("frame $it: $last -> $now, a jump", kotlin.math.abs(now - last) < row * 0.15f)
            last = now
        }
        assertEquals(kyrie + row * 2, last, 2f)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun a_thumbnail_arriving_after_a_drop_keeps_the_row_in_place() {
        show(reordering)
        val row = with(density) { 80.dp.toPx() }
        val handle = { compose.onNodeWithContentDescription("Drag to reorder Kyrie eleison") }
        val start = handle().getBoundsInRoot().top.value * density.density
        handle().performTouchInput {
            down(center)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 1.4f))
            up()
        }
        compose.waitForIdle()

        // A page decoded meanwhile changes a row but not the order: the dropped row still waits for the new order.
        val decoded = reordering.setEntries.map { entry ->
            if (entry is SetEntry.Piece) SetEntry.Piece(entry.row.copy(thumbnail = "decoded.png")) else entry
        }
        shown = reordering.copy(rows = decoded.filterIsInstance<SetEntry.Piece>().map { it.row }, setEntries = decoded)
        compose.waitForIdle()
        assertEquals(start + row * 2, handle().getBoundsInRoot().top.value * density.density, 2f)
    }

    @Test
    fun reorder_keys_work_without_a_click() {
        show(reordering)

        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        // Escape leaves reorder mode, not the set.
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf(Action.OpenSearch, Action.ReorderFinished), actions)

        // Tab walks the screen to Kyrie's down arrow, and Enter presses it.
        tabTo("Move Kyrie eleison down")
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertEquals(Action.MoveSetItem("item-2", 1), actions.last())
    }

    @Test
    fun keyboard_move_to_the_end_keeps_focus_in_the_row() {
        showLive()

        tabTo("Move Kyrie eleison down")
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("Ave Maria", "Magnificat", "Kyrie eleison"), shown?.rows?.map { it.title })
        // Down is now disabled; its row's up arrow takes the focus.
        assertFocused("Move Kyrie eleison up")
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(Action.ReorderFinished, actions.last())
    }

    @Test
    fun keyboard_remove_moves_focus_to_a_neighbour() {
        showLive()

        tabTo("Remove Kyrie eleison from set")
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertFocused("Remove Magnificat from set")
        // The last row's removal falls back to the row above.
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertFocused("Remove Ave Maria from set")
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(Action.ReorderFinished, actions.last())
        // An empty set leaves the keys on the screen.
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertEquals(emptyList<String>(), shown?.rows?.map { it.title })
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf(Action.ReorderFinished, Action.ReorderFinished), actions.filter { it == Action.ReorderFinished })
    }

    /** Three pieces of Niedziela Palmowa (or [start]), with moves and removals applied as the core would. */
    private fun showLive(start: List<SetEntry> = Fixture.palmRows.take(3).map { SetEntry.Piece(it) }) {
        var entries = start
        fun snapshot(): Snapshot {
            val numbered = entries.mapIndexed { index, entry ->
                val position = (index + 1).toUInt()
                when (entry) {
                    is SetEntry.Piece -> SetEntry.Piece(entry.row.copy(position = position))
                    is SetEntry.Note -> entry.copy(position = position)
                }
            }
            return reordering.copy(rows = numbered.filterIsInstance<SetEntry.Piece>().map { it.row }, setEntries = numbered)
        }
        fun SetEntry.id() = when (this) {
            is SetEntry.Piece -> row.itemId
            is SetEntry.Note -> itemId
        }
        show(snapshot()) { action ->
            actions += action
            when (action) {
                is Action.MoveSetItem -> {
                    val from = entries.indexOfFirst { it.id() == action.itemId }
                    val moved = entries.toMutableList()
                    moved.add((from + action.delta).coerceIn(0, entries.lastIndex), moved.removeAt(from))
                    entries = moved
                }
                is Action.RemoveSetItem -> entries = entries.filter { it.id() != action.itemId }
                else -> Unit
            }
            shown = snapshot()
        }
    }

    @Test
    fun reorder_list_moves_and_removes_notes() {
        show(Fixture.palmWithNotes().copy(reordering = true))

        // The psalm is item 3, between Kyrie and Magnificat.
        compose.onNodeWithContentDescription("Drag to reorder ${Fixture.PSALM_NAME}").assertExists()
        compose.onNodeWithContentDescription("Move ${Fixture.PSALM_NAME} up").performClick()
        compose.onNodeWithContentDescription("Move ${Fixture.PSALM_NAME} down").performClick()
        compose.onNodeWithContentDescription("Remove ${Fixture.PSALM_NAME} from set").performClick()
        // Ave Maria dragged two rows down lands in the psalm's place, index 2 among all items.
        val row = with(density) { 80.dp.toPx() }
        compose.onAllNodesWithContentDescription("Drag to reorder Ave Maria")[0].performTouchInput {
            down(center)
            moveBy(Offset(0f, row))
            moveBy(Offset(0f, row * 1.5f))
            up()
        }

        assertEquals(
            listOf(
                Action.MoveSetItem("note-1", -1),
                Action.MoveSetItem("note-1", 1),
                Action.RemoveSetItem("note-1"),
                Action.MoveSetItemTo("item-1", 2u),
            ),
            actions,
        )
    }

    @Test
    fun keyboard_move_of_a_note_keeps_focus_in_the_row() {
        val (ave, kyrie) = Fixture.palmRows.take(2)
        showLive(listOf(SetEntry.Piece(ave), SetEntry.Note(2u, "note-2", Fixture.HOMILY), SetEntry.Piece(kyrie)))

        tabTo("Move ${Fixture.HOMILY} down")
        compose.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertEquals(Action.MoveSetItem("note-2", 1), actions.last())
        assertFocused("Move ${Fixture.HOMILY} up")
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(Action.ReorderFinished, actions.last())
    }

    /** Presses Tab until the control named [label] has the focus, with the keyboard input mode a hardware keyboard sets. */
    private fun tabTo(label: String) {
        // A hardware keyboard takes Android out of touch mode; Robolectric's key input does not, so ask for it here.
        compose.runOnIdle { inputMode?.requestInputMode(InputMode.Keyboard) }
        var tabs = 0
        while (compose.onAllNodes(hasContentDescription(label) and isFocused()).fetchSemanticsNodes().isEmpty()) {
            check(tabs++ < 60) { "Tab never reached $label" }
            compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        }
    }

    private fun assertFocused(label: String) {
        compose.waitForIdle()
        val focused = compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.ContentDescription) }
        assertEquals(listOf(listOf(label)), focused)
    }
}

