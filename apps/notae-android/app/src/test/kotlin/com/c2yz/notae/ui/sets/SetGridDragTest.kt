package com.c2yz.notae.ui.sets

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.library.LARGE_TITLE_TAG
import com.c2yz.notae.ui.library.LibraryScreen
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #263: a set's tiles are held and dragged to their new places in the grid itself; there is no separate reorder list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h1280dp-xhdpi")
@OptIn(ExperimentalComposeUiApi::class)
class SetGridDragTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf(pieces(8))
    private var inputMode: InputModeManager? = null

    private fun entry(name: String) = SetEntry.Piece(Fixture.palmRows[0].copy(selectionId = name, itemId = name, title = name, favorite = false, missing = false))

    /** A set of these entries, numbered as the core numbers them. */
    private fun set(entries: List<SetEntry>): Snapshot {
        val numbered = entries.mapIndexed { index, entry ->
            when (entry) {
                is SetEntry.Piece -> SetEntry.Piece(entry.row.copy(position = (index + 1).toUInt()))
                is SetEntry.Note -> entry.copy(position = (index + 1).toUInt())
            }
        }
        return Fixture.palmSunday().copy(rows = numbered.filterIsInstance<SetEntry.Piece>().map { it.row }, setEntries = numbered)
    }

    private fun pieces(count: Int) = set(List(count) { entry("P${it + 1}") })

    /** What the core answers to [Action.MoveSetItemTo]. */
    private fun moved(from: Int, to: Int): Snapshot = set(shown.setEntries.toMutableList().apply { add(to, removeAt(from)) })

    private fun show(snapshot: Snapshot = shown, onAction: (Action) -> Unit = { actions += it }) {
        shown = snapshot
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NotaeTheme { LibraryScreen(shown, onAction) }
        }
    }

    private fun named(title: String) = SemanticsMatcher("named $title") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.endsWith(". $title") } == true
    }

    private fun tile(title: String): Rect = compose.onNode(named(title)).fetchSemanticsNode().boundsInRoot

    private fun hold(at: Offset) {
        compose.onRoot().performTouchInput { down(at) }
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
    }

    private fun dragTo(from: Offset, to: Offset, steps: Int = 10) {
        for (step in 1..steps) {
            compose.onRoot().performTouchInput { moveTo(from + (to - from) * (step / steps.toFloat())) }
            compose.waitForIdle()
        }
    }

    private fun lift() {
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun holdAndDrag(from: Rect, to: Rect) {
        hold(from.center)
        dragTo(from.center, to.center)
    }

    @Test
    fun a_held_tile_moves_to_the_place_it_is_dropped_on() {
        show()
        holdAndDrag(tile("P1"), tile("P6"))
        lift()

        assertEquals(listOf<Action>(Action.MoveSetItemTo("P1", 5u)), actions)
    }

    @Test
    fun a_held_tile_moves_back_to_an_earlier_place() {
        show()
        holdAndDrag(tile("P6"), tile("P2"))
        lift()

        assertEquals(listOf<Action>(Action.MoveSetItemTo("P6", 1u)), actions)
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun a_phone_drags_its_tiles_too() {
        show()
        holdAndDrag(tile("P1"), tile("P2"))
        lift()

        assertEquals(listOf<Action>(Action.MoveSetItemTo("P1", 1u)), actions)
    }

    /** Two moves in one frame, the first tile taken to the next row: the grid must not scroll after it. */
    @Test
    @Config(qualifiers = "w384dp-h1200dp-xhdpi")
    fun the_first_tile_leaves_the_first_row_without_scrolling_the_grid() {
        show()
        val places = List(4) { tile("P${it + 1}") }
        hold(places[1].center)
        compose.onRoot().performTouchInput {
            moveTo(places[1].center + (places[2].center - places[1].center) / 2f)
            moveTo(places[2].center)
        }
        compose.waitForIdle()

        assertEquals(places[0], tile("P1"))
        assertEquals(places[1], tile("P3"))
        lift()
        holdAndDrag(places[0], places[2])
        assertEquals(places[0], tile("P3"))
    }

    @Test
    fun the_others_make_room_and_nothing_moves_when_the_order_arrives() {
        show()
        val places = List(8) { tile("P${it + 1}") }
        holdAndDrag(places[0], places[2])
        // The two it passed stand one place earlier, with the numbers of their new places.
        assertEquals(places[0], tile("P2"))
        assertEquals(places[1], tile("P3"))
        assertEquals(places[3], tile("P4"))
        compose.onNodeWithContentDescription("1. P2").assertExists()
        lift()
        // Dropped, before the core answers.
        assertEquals(places[2], tile("P1"))
        assertEquals(places[0], tile("P2"))

        compose.mainClock.autoAdvance = false
        shown = moved(0, 2)
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            assertEquals(places[2], tile("P1"))
            assertEquals(places[0], tile("P2"))
            assertEquals(places[1], tile("P3"))
        }
    }

    @Test
    fun a_move_the_core_does_not_make_goes_back() {
        show()
        val places = List(8) { tile("P${it + 1}") }
        holdAndDrag(places[0], places[2])
        lift()
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()

        assertEquals(places[0], tile("P1"))
    }

    @Test
    fun a_held_tile_follows_the_finger() {
        show()
        val from = tile("P1")
        hold(from.center)
        dragTo(from.center, from.center + Offset(60f, 90f))

        val now = tile("P1")
        assertEquals(from.center.x + 60f, now.center.x, 1.5f)
        assertEquals(from.center.y + 90f, now.center.y, 1.5f)
        lift()
        assertEquals("dropped by its own place, it goes back there", from, tile("P1"))
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    fun a_tile_held_and_let_go_does_not_open_its_score() {
        show()
        hold(tile("P1").center)
        lift()

        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    fun a_drag_does_not_fold_the_title() {
        show(pieces(40))
        val title = compose.onNodeWithTag(LARGE_TITLE_TAG).fetchSemanticsNode().size.height
        holdAndDrag(tile("P9"), tile("P1"))
        assertEquals(title, compose.onNodeWithTag(LARGE_TITLE_TAG).fetchSemanticsNode().size.height)
        lift()
        assertEquals(listOf<Action>(Action.MoveSetItemTo("P9", 0u)), actions)
        // The tile that took the first place is in view, not scrolled off over the top.
        assertTrue(tile("P9").top >= compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun a_swipe_scrolls_and_moves_nothing() {
        show(pieces(40))
        val from = tile("P9").center
        compose.onRoot().performTouchInput { down(from) }
        dragTo(from, from - Offset(0f, 700f))
        lift()

        assertEquals(emptyList<Action>(), actions)
        assertTrue(compose.onAllNodes(named("P1")).fetchSemanticsNodes().none { it.boundsInRoot.height > 0f })
    }

    @Test
    fun a_tile_held_at_the_edge_scrolls_a_long_set() {
        show(pieces(40))
        val grid = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInRoot
        val from = tile("P2").center
        hold(from)
        compose.mainClock.autoAdvance = false
        dragTo(from, Offset(from.x, grid.bottom - 4f))
        repeat(1200) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
        assertTrue("the held tile stays in view", tile("P2").let { it.top >= grid.top && it.bottom <= grid.bottom + 1f && it.height > 0f })
        compose.mainClock.autoAdvance = true
        lift()

        val to = (actions.single() as Action.MoveSetItemTo).index.toInt()
        assertTrue("dropped at $to, not in the last row", to >= 36)
    }

    @Test
    fun a_text_note_drags_as_a_piece_does() {
        show(set(listOf(entry("P1"), SetEntry.Note(2u, "note-1", "Homilia"), entry("P2"), entry("P3"))))
        val note = compose.onNode(hasContentDescription("Homilia", substring = true) and !hasContentDescription("More", substring = true)).fetchSemanticsNode().boundsInRoot
        holdAndDrag(note, tile("P3"))
        lift()

        assertEquals(listOf<Action>(Action.MoveSetItemTo("note-1", 3u)), actions)
    }

    @Test
    fun a_screen_reader_moves_a_tile_by_one_place() {
        show(pieces(3))
        fun moves(title: String) = compose.onNode(named(title)).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Move P1 down"), moves("P1").map { it.label })
        assertEquals(listOf("Move P2 up", "Move P2 down"), moves("P2").map { it.label })
        assertEquals(listOf("Move P3 up"), moves("P3").map { it.label })
        compose.runOnIdle { moves("P2").first().action() }

        assertEquals(listOf<Action>(Action.MoveSetItem("P2", -1)), actions)
    }

    @Test
    fun ctrl_and_an_arrow_move_the_focused_tile() {
        show(pieces(3))
        compose.runOnIdle { inputMode?.requestInputMode(InputMode.Keyboard) }
        compose.onNode(named("P2")).requestFocus()
        compose.onNode(named("P2")).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionRight) } }
        compose.onNode(named("P2")).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionLeft) } }

        assertEquals(listOf<Action>(Action.MoveSetItem("P2", 1), Action.MoveSetItem("P2", -1)), actions)
    }

    @Test
    fun a_set_has_no_reorder_mode() {
        show()
        compose.onNodeWithText("Reorder").assertDoesNotExist()
        compose.onNodeWithContentDescription("Reorder").assertDoesNotExist()
    }

    @Test
    fun outside_a_set_a_long_press_still_selects() {
        show(Fixture.library())
        compose.onNodeWithTag(GRID_TAG).assertExists()
        hold(compose.onNode(hasContentDescription("Kyrie eleison", substring = true)).fetchSemanticsNode().boundsInRoot.center)
        lift()

        compose.onNodeWithText("1 selected").assertExists()
    }
}
