package com.c2yz.notae.ui.sets

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Edited
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.SetCard
import com.c2yz.notae.ui.library.Fixture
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

/** The Sets section: its cards move by hold and drag, and the archived ones stand under their own heading. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h1280dp-xhdpi")
@OptIn(ExperimentalComposeUiApi::class)
class SetCardsDragTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf(Fixture.sets())

    private fun card(name: String, archived: Boolean = false) =
        SetCard(name, name, null, 0u, 0u, 0u, Edited.Today, emptyList(), hasDrawings = false, archived = archived)

    private val five = listOf(card("A"), card("B"), card("C"), card("X", archived = true), card("Y", archived = true))

    private fun show(cards: List<SetCard> = five, view: LibraryView = LibraryView.GRID, collapsed: Boolean = false) {
        val base = Fixture.sets()
        shown = base.copy(setCards = cards, layout = base.layout.copy(libraryView = view, setsArchiveCollapsed = collapsed))
        compose.setContent { NotaeTheme { LibraryScreen(shown, { actions += it }) } }
    }

    private fun place(name: String): Rect = compose.onNode(hasContentDescription(name) and hasClickAction()).fetchSemanticsNode().boundsInRoot

    private fun drag(from: Rect, to: Rect) {
        compose.onRoot().performTouchInput { down(from.center) }
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        for (step in 1..10) {
            compose.onRoot().performTouchInput { moveTo(from.center + (to.center - from.center) * (step / 10f)) }
            compose.waitForIdle()
        }
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
    }

    @Test
    fun a_held_card_moves_to_the_place_it_is_dropped_on_in_every_layout() {
        show()
        for (view in listOf(LibraryView.GRID, LibraryView.RELAXED, LibraryView.LIST)) {
            shown = shown.copy(layout = shown.layout.copy(libraryView = view))
            compose.waitForIdle()
            actions.clear()

            drag(place("A"), place("C"))

            assertEquals("$view", listOf<Action>(Action.MoveSetTo("A", 2u)), actions.toList())
            // The core's answer: the drop has settled before the next layout.
            compose.mainClock.advanceTimeBy(3_000)
            compose.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    fun a_phone_drags_its_cards_too() {
        show()
        drag(place("B"), place("A"))
        assertEquals(listOf<Action>(Action.MoveSetTo("B", 0u)), actions)
    }

    @Test
    fun an_archived_card_moves_only_among_the_archived() {
        show()
        drag(place("Y"), place("A"))
        assertEquals(listOf<Action>(Action.MoveSetTo("Y", 0u)), actions)
    }

    @Test
    fun a_card_let_go_where_it_was_opens_its_actions() {
        show()
        drag(place("A"), place("A"))
        compose.onNodeWithText("Edit set").assertIsDisplayed()
        assertTrue("$actions", actions.isEmpty())
    }

    @Test
    fun the_archive_stands_under_its_heading_and_folds() {
        show()
        assertTrue(compose.onNodeWithText("Archive").fetchSemanticsNode().boundsInRoot.top >= place("C").bottom)
        assertTrue(place("X").top >= compose.onNodeWithText("Archive").fetchSemanticsNode().boundsInRoot.bottom)

        compose.onNodeWithText("Archive").performClick()
        assertEquals(listOf<Action>(Action.SetSetsArchiveCollapsed(true)), actions)

        shown = shown.copy(layout = shown.layout.copy(setsArchiveCollapsed = true))
        compose.waitForIdle()
        compose.onNodeWithText("Archive").assertIsDisplayed()
        compose.onNodeWithContentDescription("X").assertDoesNotExist()
    }

    @Test
    fun without_archived_sets_there_is_no_heading() {
        show(five.take(3))
        compose.onNodeWithText("Archive").assertDoesNotExist()
    }

    @Test
    fun a_cards_menu_archives_it_and_brings_it_back() {
        show()
        compose.onNodeWithContentDescription("More actions for A").performClick()
        compose.onNode(hasText("Archive") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithContentDescription("More actions for X").performClick()
        compose.onNodeWithText("Unarchive").performClick()
        assertEquals(listOf<Action>(Action.ArchiveSet("A", true), Action.ArchiveSet("X", false)), actions)
    }

    @Test
    fun an_open_sets_add_floats_in_the_corner() {
        val open = Fixture.palmSunday()
        compose.setContent { NotaeTheme { LibraryScreen(open, { actions += it }) } }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val add = compose.onNodeWithText("Add").fetchSemanticsNode().boundsInRoot
        assertTrue("$add in $root", add.center.x > root.width * 0.75f && add.center.y > root.height * 0.75f)
        compose.onNodeWithText("Add").performClick()
        assertEquals(listOf<Action>(Action.OpenAddPicker), actions)
    }

    @Test
    fun the_cross_ends_selecting() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.library(), { actions += it }) } }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Select").performClick()
        compose.onNodeWithContentDescription("Cancel selection").performClick()
        compose.onNodeWithContentDescription("Cancel selection").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").assertIsDisplayed()
    }

    @Test
    fun a_second_menu_slides_in_as_the_first_leaves() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.library(), { actions += it }) } }
        compose.onNodeWithContentDescription("More options").performClick()
        val rest = compose.onNodeWithText("Sort").fetchSemanticsNode().boundsInRoot.left
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Sort").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(48)
        val entering = compose.onNodeWithText("Number").fetchSemanticsNode().boundsInRoot.left
        compose.onNodeWithText("Select").assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = compose.onNodeWithText("Number").fetchSemanticsNode().boundsInRoot.left
        assertTrue("from the end: $entering, then $settled (items at $rest)", entering > settled)
        compose.onNodeWithText("Select").assertDoesNotExist()
    }
}
