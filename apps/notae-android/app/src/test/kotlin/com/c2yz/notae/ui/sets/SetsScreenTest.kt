package com.c2yz.notae.ui.sets

import android.text.InputType
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.AddPicker
import com.c2yz.notae.core.AddToSetSheet
import com.c2yz.notae.core.CoreListener
import com.c2yz.notae.core.DeleteSetConfirmation
import com.c2yz.notae.core.DocumentContent
import com.c2yz.notae.core.DocumentEntry
import com.c2yz.notae.core.Effect
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.NotaeCore
import com.c2yz.notae.core.PickerRow
import com.c2yz.notae.core.PlatformLibrary
import com.c2yz.notae.core.RemoveItemConfirmation
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SetChoice
import com.c2yz.notae.core.SetDialog
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.SetFieldError
import com.c2yz.notae.core.SetsSort
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.core.testCore
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.platform.formatIsoDate
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.editorInfo
import com.c2yz.notae.ui.library.FAVORITE_BADGE_TAG
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GLIDE_FRAMES
import com.c2yz.notae.ui.library.JUST_OPENED_ICON_TAG
import com.c2yz.notae.ui.library.LibraryScreen
import com.c2yz.notae.ui.library.PAGE_TAG
import com.c2yz.notae.ui.library.REORDER_TAG
import com.c2yz.notae.ui.library.near
import com.c2yz.notae.ui.theme.NotaeTheme
import java.nio.file.Files
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Sets list, the set view, the set dialogs, the add-to-set sheet and the add picker. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class SetsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)
    private val zone: TimeZone = TimeZone.getDefault()
    private lateinit var view: View

    @After
    fun restoreZone() = TimeZone.setDefault(zone)

    @Test
    // The device's font at 1.3 is wider than the test's, so this checks at 2.0.
    @Config(qualifiers = "pl-w914dp-h411dp-xhdpi", fontScale = 2f)
    fun the_sets_list_shows_its_edit_time_whole() {
        val sets = Fixture.sets()
        show(sets.copy(setCards = Fixture.stackCards(listOf(null, null, null)), layout = sets.layout.copy(libraryView = LibraryView.LIST)))

        for (label in listOf("Edytowano wczoraj", "Edytowano 18 gru 2026")) {
            val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onAllNodesWithText(label, useUnmergedTree = true)[0].fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            val text = layout.first()
            assertTrue("$label is cut off", text.multiParagraph.intrinsics.maxIntrinsicWidth <= text.size.width)
        }
    }

    /** The library screen with the set overlays over it, as the shell draws them. */
    private fun show(snapshot: Snapshot, onAction: (Action) -> Unit = { actions += it }) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            view = LocalView.current
            NotaeTheme {
                shown?.let {
                    Box {
                        LibraryScreen(it, onAction)
                        SetOverlays(it, onAction)
                    }
                }
            }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private fun dialog(set: SetDialog) = Fixture.sets().copy(setDialog = set)

    @Test
    fun new_set_requires_name() {
        val dir = Files.createTempDirectory("notae-sets").toFile()
        val core = testCore(dir.path, Scores(emptyList()), NoListener)
        try {
            core.dispatch(Action.NewSet)
            show(Fixture.sets().copy(setDialog = core.snapshot().setDialog)) { action ->
                actions += action
                core.dispatch(action)
                shown = Fixture.sets().copy(setDialog = core.snapshot().setDialog)
            }

            // The "(optional)" labels say what is required; no caption repeats it.
            compose.onNodeWithText("Only the name is required. You add pieces after saving.").assertDoesNotExist()
            compose.onNodeWithText("Save set").performClick()

            assertEquals(listOf<Action>(Action.SaveSetDialog("", null, null)), actions)
            compose.onNodeWithText("Name is required").assertIsDisplayed()
            // Still open: the header's New set and the dialog's title both read "New set".
            compose.onNodeWithText("Save set").assertIsDisplayed()

            compose.onNodeWithContentDescription("Set name").performTextInput("Mass")
            compose.onNodeWithText("Save set").performClick()

            assertEquals(Action.SaveSetDialog("Mass", null, null), actions.last())
            compose.onNodeWithText("Save set").assertDoesNotExist()
        } finally {
            core.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun the_set_name_starts_its_words_and_the_description_its_sentences_in_capitals() {
        show(dialog(SetDialog(null, "", null, null, null)))

        // The name takes the focus as the dialog opens.
        val name = compose.editorInfo(view).inputType
        assertEquals(InputType.TYPE_TEXT_FLAG_CAP_WORDS, name and CAPS)
        compose.onNodeWithContentDescription("Occasion, time, cantor…").performClick()
        assertEquals(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, compose.editorInfo(view).inputType and CAPS)
    }

    @Test
    fun the_set_dialog_titles_are_headings() {
        show(dialog(SetDialog(null, "", null, null, null)))
        compose.onNode(hasText("New set") and isHeading).assertExists()

        shown = dialog(SetDialog("palm", "Niedziela Palmowa", null, null, null))
        compose.onNode(hasText("Edit set") and isHeading).assertExists()

        shown = Fixture.sets().copy(deleteSet = DeleteSetConfirmation("Pusty zestaw"))
        compose.onNode(hasText("Delete “Pusty zestaw”?") and isHeading).assertExists()

        shown = Fixture.sets().copy(removeItem = RemoveItemConfirmation("item1", "Barka"))
        compose.onNode(hasText("Remove “Barka”?") and isHeading).assertExists()
    }

    @Test
    fun invalid_date_error_shows_as_in_0_3_0() {
        show(dialog(SetDialog(null, "Mass", "2026-02-30", null, SetFieldError.INVALID_DATE)))

        compose.onNodeWithText("Use a real date as YYYY-MM-DD").assertIsDisplayed()
    }

    @Test
    fun date_picker_returns_iso_and_shows_locale_format() {
        // West of UTC: the picker's UTC-midnight millis read in this zone would be the day before.
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        val locale = Locale.getDefault()
        show(dialog(SetDialog("palm", "Niedziela Palmowa", "2026-03-29", "Msza 10:00, kantor: Anna", null)))

        compose.onNodeWithText("Edit set").assertIsDisplayed()
        // The sets behind show the same date, so the field is found by its label.
        compose.onNodeWithContentDescription("Date (optional)").assertTextEquals(formatIsoDate("2026-03-29", locale)).performClick()
        // The picker's day cells read "Sunday, March 29, 2026"; the set's own day is the one selected.
        compose.onNode(hasText("March 29, 2026", substring = true) and isSelectable()).assertIsSelected()
        compose.onNode(hasText("March 15, 2026", substring = true) and isSelectable()).performClick()
        compose.onNodeWithText("OK").performClick()

        compose.onNodeWithContentDescription("Date (optional)").assertTextEquals(formatIsoDate("2026-03-15", locale))
        compose.onNodeWithText("Save set").performClick()
        assertEquals(Action.SaveSetDialog("Niedziela Palmowa", "2026-03-15", "Msza 10:00, kantor: Anna"), actions.last())

        compose.onNodeWithContentDescription("Clear date").performClick()
        compose.onNodeWithText("Save set").performClick()
        assertEquals(Action.SaveSetDialog("Niedziela Palmowa", null, "Msza 10:00, kantor: Anna"), actions.last())
    }

    @Test
    fun delete_names_the_set() {
        show(Fixture.sets())

        compose.onNodeWithContentDescription("More actions for Pusty zestaw").performClick()
        compose.onNodeWithText("Edit set").assertIsDisplayed()
        compose.assertAllClickablesLabelled()
        compose.onNodeWithText("Delete set").performClick()
        assertEquals(listOf<Action>(Action.DeleteSet("empty")), actions)
        compose.onNodeWithText("Delete set").assertDoesNotExist()

        shown = Fixture.sets().copy(deleteSet = DeleteSetConfirmation("Pusty zestaw"))
        compose.waitForIdle()
        compose.onNodeWithText("Delete “Pusty zestaw”?").assertIsDisplayed()
        compose.onNodeWithText("The set is removed. Its pieces stay in your library.").assertIsDisplayed()
        compose.assertAllClickablesLabelled()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Cancel").performClick()

        assertEquals(listOf(Action.DeleteSet("empty"), Action.ConfirmDeleteSet, Action.CancelDeleteSet), actions)
    }

    @Test
    fun add_to_set_sheet_checks_member_sets() {
        val ave = Fixture.rows.first { it.title == "Ave Maria" }
        show(Fixture.library().copy(addToSet = AddToSetSheet(ave.noteKey, ave.title, choices)))

        compose.onNode(hasText("Add to set") and isHeading).assertIsDisplayed()
        compose.onNodeWithText("Niedziela Palmowa").assertIsOn()
        compose.onNodeWithText("Pusty zestaw").assertIsOff()
        compose.onNodeWithText(Fixture.FRIDAY_NAME).assertIsOff()
        compose.onNodeWithText("Pusty zestaw").performClick()
        compose.onNodeWithText("New set").performClick()

        assertEquals(listOf(Action.ToggleSetMembership("empty", ave.noteKey), Action.AddToSetNewSet), actions)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_new_picker_search_shows_its_first_result() {
        fun row(n: Int) = PickerRow(noteKey = "key-$n", title = "Piece $n", number = "$n", composer = null, thumbnail = null, inSet = false, added = false)
        val all = (1..40).map(::row)
        fun picker(query: String, rows: List<PickerRow>) = Fixture.palmSunday().copy(addPicker = AddPicker(query, rows, 0u))
        show(picker("", all))
        compose.onNodeWithTag(PICKER_LIST_TAG).performScrollToIndex(20)
        compose.onNodeWithText("Piece 21").assertIsDisplayed()

        // The row that was on top is still among the results, so the list would stay at it.
        shown = picker("p", all.filterIndexed { index, _ -> index % 2 == 0 })
        compose.waitForIdle()
        compose.onNodeWithText("Piece 1").assertIsDisplayed()

        // Adding a piece is not a new search: the list stays.
        compose.onNodeWithTag(PICKER_LIST_TAG).performScrollToIndex(10)
        shown = picker("p", all.filterIndexed { index, _ -> index % 2 == 0 }.map { if (it.noteKey == "key-21") it.copy(added = true) else it })
        compose.waitForIdle()
        compose.onNodeWithText("Piece 21").assertIsDisplayed()
    }

    @Test
    fun picker_untoggle_removes_only_session_item() {
        val dir = Files.createTempDirectory("notae-picker").toFile()
        val core = testCore(dir.path, Scores(listOf("Ave Maria", "Barka")), NoListener)
        try {
            core.libraryRootPicked("Scores", "tree")
            core.await { it.screen == Screen.Library }
            core.dispatch(Action.Rescan)
            val library = core.await { it.banner.message is StatusMessage.Finished && it.rows.size == 2 }
            val ave = library.rows.first { it.title == "Ave Maria" }
            core.dispatch(Action.NewSet)
            core.dispatch(Action.SaveSetDialog("Mass", null, null))
            val setId = core.snapshot().sectionKey.removePrefix("set:")
            // Ave Maria is in the set before the picker opens.
            core.dispatch(Action.AddToSet(ave.noteKey))
            core.dispatch(Action.ToggleSetMembership(setId, ave.noteKey))
            core.dispatch(Action.CloseAddToSet)
            val original = core.snapshot().rows.single().itemId
            core.dispatch(Action.OpenAddPicker)
            show(core.snapshot()) { action ->
                actions += action
                core.dispatch(action)
                shown = core.snapshot()
            }

            compose.onNodeWithText("already in this set").assertIsDisplayed()
            compose.onNodeWithContentDescription("Add Ave Maria to set").performClick()
            assertEquals(2, core.snapshot().rows.size)
            compose.onNodeWithText("1 added at the end of the set").assertIsDisplayed()
            compose.onNodeWithContentDescription("Remove Ave Maria from set").performClick()

            assertEquals(listOf(Action.ToggleAddPickerPiece(ave.noteKey), Action.ToggleAddPickerPiece(ave.noteKey)), actions)
            assertEquals(listOf(original), core.snapshot().rows.map { it.itemId })
            compose.onNodeWithText("added at the end of the set", substring = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("Add Ave Maria to set").assertIsDisplayed()
        } finally {
            core.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun the_picker_note_starts_its_sentences_in_capitals() {
        show(Fixture.palmSunday().copy(addPicker = AddPicker("", emptyList(), 0u)))

        compose.onNodeWithText("Text note").performClick()
        compose.waitForIdle()

        assertEquals(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, compose.editorInfo(view).inputType and CAPS)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun the_picker_header_stays_put_between_its_tabs_on_a_phone() {
        show(Fixture.palmSunday().copy(addPicker = AddPicker("", emptyList(), 0u)))

        val pieces = compose.onNodeWithText("Pieces").fetchSemanticsNode().positionInRoot
        val note = compose.onNodeWithText("Text note").fetchSemanticsNode().positionInRoot
        compose.onNodeWithText("Text note").performClick()
        compose.waitForIdle()

        assertEquals(pieces, compose.onNodeWithText("Pieces").fetchSemanticsNode().positionInRoot)
        assertEquals(note, compose.onNodeWithText("Text note").fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun picker_search_and_done_dispatch() {
        val picker = AddPicker("", listOf(PickerRow("key-1", "Alleluja", null, null, false, false, null)), 0u)
        show(Fixture.palmSunday().copy(addPicker = picker))

        compose.onNodeWithText("Pieces").assertIsDisplayed()
        compose.onNodeWithContentDescription("Search titles, composers, tags or lyrics").performTextInput("ave")
        compose.onNodeWithText("Done").performClick()

        assertEquals(listOf(Action.AddPickerSearch("ave"), Action.CloseAddPicker), actions)

        shown = Fixture.palmSunday().copy(addPicker = picker.copy(query = "zzz", rows = emptyList()))
        compose.waitForIdle()
        compose.onNodeWithText("No scores here").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun new_set_fab_sits_above_the_bar_inside_margins() {
        show(Fixture.sets())

        val fab = compose.onNodeWithContentDescription("New set").getBoundsInRoot()
        val window = compose.onRoot().getBoundsInRoot()
        val bar = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).getBoundsInRoot()
        val pane = compose.onNodeWithTag(SETS_TAG).getBoundsInRoot()
        assertEquals(56f, (fab.right - fab.left).value, 0.5f)
        assertEquals(56f, (fab.bottom - fab.top).value, 0.5f)
        // Inside the cards' pane, 12 dp in from its end and its foot: never across the pane's edge, and above the bar.
        assertEquals(pane.right.value - 12f, fab.right.value, 0.5f)
        assertEquals(pane.bottom.value - 12f, fab.bottom.value, 0.5f)
        assertTrue("$fab in $pane", fab.left >= pane.left && fab.top >= pane.top)
        assertTrue("$fab above the bar at ${bar.top}", fab.bottom < bar.top)
        assertTrue("$fab inside $window", fab.right < window.right)
        compose.onNodeWithContentDescription("New set").performClick()
        assertEquals(listOf<Action>(Action.NewSet), actions)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun add_fab_sits_inside_the_set_views_margins() {
        show(Fixture.palmSunday())

        val fab = compose.onNodeWithContentDescription("Add").getBoundsInRoot()
        val rows = compose.onNodeWithTag(REORDER_TAG).getBoundsInRoot()
        assertEquals(56f, (fab.right - fab.left).value, 0.5f)
        assertEquals(rows.right.value - 12f, fab.right.value, 0.5f)
        assertEquals(rows.bottom.value - 12f, fab.bottom.value, 0.5f)
    }

    /** The sets' order is in ⋮ › Sort (#206, #207): no chip for it beside the title or under it. */
    @Test
    fun sets_sort_is_in_the_menu() {
        show(Fixture.sets())

        compose.onNodeWithContentDescription("Sort by", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Sort").performClick()
        compose.onNodeWithText("Name").performClick()

        assertEquals(listOf<Action>(Action.SetSetsSort(SetsSort.NAME)), actions)
    }

    @Test
    fun sets_list_opens_and_creates_sets() {
        show(Fixture.sets())

        compose.onNodeWithText("3 sets").assertIsDisplayed()
        compose.onNodeWithText("No date").assertIsDisplayed()
        compose.onNodeWithText(formatIsoDate("2026-03-29", Locale.getDefault())).assertIsDisplayed()
        compose.onNodeWithContentDescription("Niedziela Palmowa").performClick()
        compose.onNodeWithText("New set").performClick()

        shown = Fixture.sets().copy(layout = Fixture.sets().layout.copy(libraryView = LibraryView.LIST))
        compose.waitForIdle()
        compose.onNodeWithText("No date").assertIsDisplayed()
        compose.onNodeWithContentDescription("More actions for Niedziela Palmowa").performClick()
        compose.onNodeWithText("Edit set").performClick()

        assertEquals(listOf(Action.OpenSet("palm"), Action.NewSet, Action.EditSet("palm")), actions)
    }

    /** #227: a set's date and counts read as the open set's header does: pieces and notes apart, each only when present. */
    @Test
    fun set_rows_count_pieces_and_notes_as_the_set_header_does() {
        show(Fixture.stackSets(listOf("a", "b", "c")).let { it.copy(layout = it.layout.copy(libraryView = LibraryView.LIST)) })

        val date = { iso: String -> formatIsoDate(iso, Locale.getDefault()) }
        compose.onNodeWithText("${date("2026-03-29")} · 8 pieces · 1 note").assertIsDisplayed()
        compose.onNodeWithText("${date("2026-06-20")} · 1 piece").assertIsDisplayed()
        compose.onNodeWithText("No date · 2 notes").assertIsDisplayed()
        compose.onNodeWithText("No date").assertIsDisplayed()
        compose.onAllNodesWithText("items", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi")
    fun set_rows_count_pieces_and_notes_in_polish() {
        show(Fixture.stackSets(listOf("a", "b", "c")).let { it.copy(layout = it.layout.copy(libraryView = LibraryView.LIST)) })

        compose.onNodeWithText("${formatIsoDate("2026-03-29", Locale.getDefault())} · 8 utworów · 1 notatka").assertIsDisplayed()
        compose.onNodeWithText("Bez daty · 2 notatki").assertIsDisplayed()
    }

    private fun libraryRoot() = compose.onNode(androidx.compose.ui.test.isRoot() and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasContentDescription("More actions for Pusty zestaw")))

    private val setSheet = androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.PaneTitle, "Set actions dialog")

    /** #226: on a tablet a set's ⋮ drops a menu down at it, as a score's does; Share still leads to its choice. */
    @Test
    fun a_sets_more_button_opens_a_menu_on_a_tablet() {
        show(Fixture.sets())

        compose.onNodeWithContentDescription("More actions for Niedziela Palmowa").performClick()
        compose.onNode(setSheet).assertDoesNotExist()
        compose.onNodeWithText("Edit set").assertIsDisplayed()
        compose.onNodeWithText("Delete set").assertIsDisplayed()
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText("Share set with notes").assertIsDisplayed()
        compose.onNodeWithText("Share set with notes").performClick()
        compose.onNodeWithText("Delete set").assertDoesNotExist()

        assertEquals(listOf<Action>(Action.ShareSet("palm", true, false)), actions)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun a_sets_more_button_opens_the_sheet_on_a_phone() {
        show(Fixture.sets())

        compose.onNodeWithContentDescription("More actions for Niedziela Palmowa").performClick()
        compose.onNode(setSheet).assertExists()
        compose.onNodeWithText("Edit set").assertIsDisplayed()
    }

    /** Relaxed set cards draw their first three pages in the set's order, with no number on them (#210). */
    @Test
    fun relaxed_sets_show_the_first_pages_of_their_first_three_pieces_unnumbered() {
        val sets = Fixture.sets()
        show(sets.copy(setCards = Fixture.stackCards(listOf(null, null, null)), layout = sets.layout.copy(libraryView = LibraryView.RELAXED)))

        // Palm Sunday's three pages, the wedding's one, Advent's two; notes only and the empty set draw none.
        compose.onAllNodesWithTag(PAGE_TAG, useUnmergedTree = true).assertCountEquals(6)
        val numbered = SemanticsMatcher("a page number") { SemanticsProperties.TestTag in it.config && it.config[SemanticsProperties.TestTag].startsWith("set-page-number") }
        compose.onAllNodes(numbered, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Mar 29, 2026 · 8 pieces · 1 note", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun relaxed_sets_take_one_column_on_a_phone_and_two_on_a_tablet() {
        var width by mutableStateOf(384.dp)
        compose.setContent {
            NotaeTheme {
                SetsPane(Fixture.stackCards(listOf(null, null, null)), list = false, {}, {}, Modifier.width(width).height(2400.dp), relaxed = true)
            }
        }
        // A phone, a tablet's pane upright and on its side, and a wide window.
        for ((pane, columns) in listOf(384 to 1, 520 to 2, 1000 to 2, 1180 to 3)) {
            width = pane.dp
            compose.waitForIdle()
            val lefts = listOf("Niedziela Palmowa", "Ślub Anny i Piotra", "Roraty", "Rekolekcje - teksty")
                .map { compose.onNodeWithContentDescription(it).getBoundsInRoot().left }
            assertEquals("columns at $pane dp: $lefts", columns, lefts.distinct().size)
        }
    }

    @Test
    fun cardKeepsPaperAspect() {
        var width by mutableStateOf(360.dp)
        compose.setContent {
            NotaeTheme {
                SetsPane(Fixture.stackCards(listOf(null, null, null)), list = false, {}, {}, Modifier.width(width).height(1600.dp))
            }
        }
        // Phone, rail, portrait and landscape tablet panes, and the widths between their column breaks.
        for (pane in listOf(360, 420, 520, 612, 720, 800, 1000, 1180)) {
            width = pane.dp
            compose.waitForIdle()
            val page = compose.onAllNodesWithTag(STACK_FRONT_TAG, useUnmergedTree = true)[0].getBoundsInRoot()
            assertEquals("page aspect at $pane dp", 1.41f, (page.bottom - page.top) / (page.right - page.left), 0.02f)
        }
    }

    @Test
    fun gliding_sets_snap_to_their_places_when_the_columns_change() {
        var width by mutableStateOf(720.dp)
        var cards by mutableStateOf(Fixture.stackCards(listOf(null, null, null)))
        compose.setContent {
            NotaeTheme { SetsPane(cards, list = false, {}, {}, Modifier.width(width).height(1600.dp)) }
        }
        val fourth = compose.onNodeWithContentDescription("More actions for Rekolekcje - teksty", useUnmergedTree = true)
        val before = fourth.getBoundsInRoot()
        // A set deleted sets the others gliding; the window then widens while they are on their way.
        compose.mainClock.autoAdvance = false
        cards = cards.drop(1)
        repeat(GLIDE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val gliding = fourth.getBoundsInRoot()
        assertTrue("the set is on its way: $before, $gliding", !near(gliding, before))
        width = 1180.dp
        val pane = compose.onRoot(useUnmergedTree = true).onChildAt(0)
        repeat(FRAMES) {
            if (pane.getBoundsInRoot().right > 1000.dp) return@repeat
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val frames = List(FRAMES) {
            fourth.getBoundsInRoot().also {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val after = fourth.getBoundsInRoot()
        assertTrue("the set is in its place from the new columns on: $gliding, $frames, $after", frames.all { near(it, after) })
    }

    @Test
    fun sets_snap_to_their_places_when_the_columns_change() {
        var width by mutableStateOf(720.dp)
        compose.setContent {
            NotaeTheme { SetsPane(Fixture.stackCards(listOf(null, null, null)), list = false, {}, {}, Modifier.width(width).height(1600.dp)) }
        }
        // The fourth set moves from the second row to the first as the pane widens from three columns to five.
        val fourth = compose.onNodeWithContentDescription("More actions for Rekolekcje - teksty", useUnmergedTree = true)
        val narrow = fourth.getBoundsInRoot()
        compose.mainClock.autoAdvance = false
        width = 1180.dp
        // Frame by frame from when the pane takes its new width.
        val pane = compose.onRoot(useUnmergedTree = true).onChildAt(0)
        repeat(FRAMES) {
            if (pane.getBoundsInRoot().right > 1000.dp) return@repeat
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val frames = List(FRAMES) {
            fourth.getBoundsInRoot().also {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val wide = fourth.getBoundsInRoot()
        assertTrue("the columns change: $narrow, $wide", wide.top < narrow.top - 50.dp)
        // For the frame the grid takes its new width the card is still where it was; from the next it is in its new place.
        assertTrue("the set is in its place from the frame after the new columns: $narrow, $frames, $wide", frames.drop(1).all { near(it, wide) })
    }

    @Test
    fun set_header_shows_subtitle_notes_and_actions() {
        show(Fixture.palmSunday())

        compose.onNodeWithText("${formatIsoDate("2026-03-29", Locale.getDefault())} · 8 pieces · 1 note").assertIsDisplayed()
        compose.onNodeWithText("Msza 10:00, kantor: Anna").assertIsDisplayed()
        compose.onNodeWithText("New set").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to sets").performClick()
        compose.onNodeWithText("Add").performClick()

        assertEquals(listOf(Action.SelectSection("sets"), Action.OpenAddPicker), actions)
    }

    @Test
    fun start_opens_first_piece() {
        show(Fixture.palmSunday())

        compose.onNodeWithText("Start").performClick()

        val first = Fixture.palmRows.first()
        assertEquals(listOf<Action>(Action.OpenPdf(first.relativePath, first.noteKey, "item-1")), actions)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun new_set_button_clears_the_last_set_at_large_text() {
        val cards = (1..12).map { Fixture.setCards[1].copy(id = "set-$it", name = "Zestaw $it") }
        show(Fixture.sets().copy(setCards = cards, layout = Fixture.sets().layout.copy(libraryView = LibraryView.LIST)))

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(cards.lastIndex)

        // Scrolled to the end, the last set stops above the extended button, which grows with the text.
        val button = compose.onNode(hasText("New set") and hasClickAction()).getBoundsInRoot()
        val last = compose.onNodeWithContentDescription("Zestaw 12").getBoundsInRoot()
        assertTrue("the last set ${last.bottom} clears the button ${button.top}", last.bottom + 16.dp <= button.top)
    }

    /**
     * At large text the narrow two-column grid beside an open set keeps two lines for every name, with the date and
     * edit time under them, and a row's cards line up at the same height.
     */
    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun narrow_set_grid_at_large_text_fits_two_name_lines() {
        // On two panes the sets show beside the open set (T4).
        compose.setContent { NotaeTheme { NotaeNavDisplay(Fixture.palmSunday().copy(setCards = Fixture.setCards), onAction = { actions += it }, onBack = {}) } }

        val first = compose.onNodeWithContentDescription(Fixture.setCards[0].name).getBoundsInRoot()
        val second = compose.onNodeWithContentDescription(Fixture.setCards[1].name).getBoundsInRoot()
        assertEquals("one row", first.top.value, second.top.value, 1f)
        assertEquals("one height", (first.bottom - first.top).value, (second.bottom - second.top).value, 1f)
        val width = first.right - first.left
        val text = (first.bottom - first.top) - width * 0.85f
        // Two 16 sp name lines, 14 sp and 13 sp lines (about 1.17 times their size each) at 1.3, plus 22 dp of padding.
        val needed = ((16 * 2 + 14 + 13) * 1.17f * 1.3f + 22).dp
        assertTrue("text room $text holds $needed", text >= needed)
    }

    @Test
    fun new_set_extended_button_in_list_pane() {
        show(Fixture.sets())

        // T4: an extended New set button at the foot of the sets' pane, at its end, labelled; not in the header.
        val pane = compose.onNodeWithTag(SETS_TAG).getBoundsInRoot()
        val button = compose.onNode(hasText("New set") and hasClickAction()).getBoundsInRoot()
        assertTrue("inside the pane", button.left >= pane.left && button.right <= pane.right && button.bottom <= pane.bottom)
        assertTrue("at its bottom end", pane.right - button.right < 40.dp && pane.bottom - button.bottom < 40.dp)
        compose.onAllNodesWithText("New set").assertCountEquals(1)
        compose.onNode(hasText("New set") and hasClickAction()).performClick()

        assertEquals(listOf<Action>(Action.NewSet), actions)
    }

    @Test
    fun include_drawings_shows_only_when_the_set_has_drawings() {
        show(Fixture.palmSunday())
        compose.onNodeWithContentDescription("Share").performClick()
        compose.onNodeWithText("Share set").assertIsDisplayed()
        compose.onNodeWithText("Include drawings").assertDoesNotExist()
        compose.onNodeWithText("Share set").performClick()

        shown = Fixture.palmSunday().copy(setCards = Fixture.setCards.map { if (it.id == "palm") it.copy(hasDrawings = true) else it })
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Share").performClick()
        compose.onNodeWithText("Include drawings").assertIsDisplayed().assertIsOff().performClick()
        compose.onNodeWithText("Include drawings").assertIsOn()
        compose.onNodeWithText("Share set with notes").performClick()

        assertEquals(listOf(Action.ShareSet("palm", false, false), Action.ShareSet("palm", true, true)), actions)
    }

    @Test
    fun shareMenuFromToolbarAndSheet() {
        show(Fixture.palmSunday())

        compose.onNodeWithContentDescription("Share").performClick()
        compose.onNodeWithText("Share set").assertIsDisplayed()
        compose.onNodeWithText("Share set with notes").performClick()
        compose.onNodeWithText("Share set with notes").assertDoesNotExist()
        compose.onNodeWithContentDescription("Share").performClick()
        compose.onNodeWithText("Share set").performClick()

        shown = Fixture.sets()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("More actions for Pusty zestaw").performClick()
        compose.onNodeWithText("Share").performClick()
        compose.onNodeWithText("Share set with notes").assertIsDisplayed()
        compose.onNodeWithText("Share set").performClick()
        // The choice closes the menu and the sheet.
        compose.onNodeWithText("Delete set").assertDoesNotExist()

        assertEquals(listOf(Action.ShareSet("palm", true, false), Action.ShareSet("palm", false, false), Action.ShareSet("empty", false, false)), actions)
    }

    @Test
    fun empty_set_says_so() {
        show(Fixture.palmSunday().copy(sectionKey = "set:empty", rows = emptyList(), setEntries = emptyList(), setNotes = null))

        compose.onNodeWithText("This set is empty").assertIsDisplayed()
        compose.onNodeWithText("Pieces you add to this set appear here.").assertIsDisplayed()
    }

    @Test
    fun set_view_keys_work_without_a_click_and_after_dialogs_close() {
        show(Fixture.palmSunday())

        // Nothing clicked first: Ctrl K and Escape work as soon as the set shows.
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf(Action.OpenSearch, Action.SelectSection("sets")), actions)

        // The picker takes focus; once it closes, the keys are back on the screen.
        shown = Fixture.palmSunday().copy(addPicker = AddPicker("", emptyList(), 0u))
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(Action.CloseAddPicker, actions.last())
        shown = Fixture.palmSunday()
        compose.waitForIdle()
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        assertEquals(Action.OpenSearch, actions.last())

        // The same after the add-to-set sheet.
        val ave = Fixture.palmRows.first()
        shown = Fixture.palmSunday().copy(addToSet = AddToSetSheet(ave.noteKey, ave.title, choices))
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(Action.CloseAddToSet, actions.last())
        shown = Fixture.palmSunday()
        compose.waitForIdle()
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        assertEquals(Action.OpenSearch, actions.last())
    }

    @Test
    fun sets_list_keys_return_after_the_set_dialog_and_menu_close() {
        show(Fixture.sets().copy(setDialog = SetDialog(null, "", null, null, null)))

        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf<Action>(Action.CancelSetDialog), actions)
        shown = Fixture.sets()
        compose.waitForIdle()
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        assertEquals(Action.OpenSearch, actions.last())

        compose.onNodeWithContentDescription("More actions for Pusty zestaw").performClick()
        libraryRoot().performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithText("Delete set").assertDoesNotExist()
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        assertEquals(listOf(Action.CancelSetDialog, Action.OpenSearch, Action.OpenSearch), actions)
    }

    private val choices = listOf(
        SetChoice("palm", "Niedziela Palmowa", "2026-03-29", 9u, 8u, 1u, true, listOf(null, null, null)),
        SetChoice("empty", "Pusty zestaw", null, 0u, 0u, 0u, false, emptyList()),
        SetChoice("friday", Fixture.FRIDAY_NAME, "2026-04-03", 0u, 0u, 0u, false, emptyList()),
    )

    @Test
    fun remove_confirmation_shows_and_confirms() {
        show(Fixture.sets().copy(removeItem = RemoveItemConfirmation("item1", "Barka")))

        compose.onNodeWithText("Remove “Barka”?").assertIsDisplayed()
        compose.onNodeWithText("Its drawings in this set are deleted too.").assertIsDisplayed()
        compose.assertAllClickablesLabelled()
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }

        assertEquals(listOf(Action.ConfirmRemoveSetItem, Action.CancelRemoveSetItem, Action.CancelRemoveSetItem), actions)
    }

    @Test
    fun escape_closes_the_delete_confirmation_without_a_click() {
        show(Fixture.sets().copy(deleteSet = DeleteSetConfirmation("Pusty zestaw")))

        compose.onRoot().performKeyInput { pressKey(Key.Escape) }

        assertEquals(listOf<Action>(Action.CancelDeleteSet), actions)
    }

    @Test
    fun escape_closes_the_set_menu_without_a_click_in_it() {
        show(Fixture.sets())
        compose.onNodeWithContentDescription("More actions for Pusty zestaw").performClick()
        compose.onNodeWithText("Delete set").assertIsDisplayed()

        // The menu is a popup of its own: the keys go to the library under it.
        libraryRoot().performKeyInput { pressKey(Key.Escape) }

        compose.onNodeWithText("Delete set").assertDoesNotExist()
    }

    @Test
    fun just_opened_chip_is_announced() {
        val palm = Fixture.justOpened()
        show(palm)
        // TalkBack reads the chip with the item's name; the item before it says nothing more.
        compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").assertIsDisplayed()
        compose.onNodeWithContentDescription("1. Ave Maria, Favorite").assertIsDisplayed()

        shown = palm.copy(layout = palm.layout.copy(libraryView = LibraryView.LIST))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").assertIsDisplayed()
    }

    /** A card has no room for the chip or its words, so a clock under the title marks it, before the composer (#234). */
    @Test
    @Config(qualifiers = "w673dp-h900dp-xhdpi")
    fun just_opened_card_has_a_clock_under_its_title() {
        val palm = Fixture.justOpened()
        val rows = palm.rows.map { if (it.justOpened) it.copy(composer = "Schubert") else it }
        show(palm.copy(rows = rows, setEntries = rows.map { SetEntry.Piece(it) }))
        compose.waitForIdle()

        val card = compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").getUnclippedBoundsInRoot()
        val line = compose.onNodeWithTag(JUST_OPENED_ICON_TAG, useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$line in the lower half of $card", line.top > (card.top + card.bottom) / 2)
    }

    /** The set's item opened last keeps its chip but is not blue while no details show; blue is the shown score's only (#232). */
    @Test
    fun just_opened_row_is_not_painted_selected() {
        show(Fixture.justOpened().let { it.copy(layout = it.layout.copy(libraryView = LibraryView.LIST)) })
        compose.waitForIdle()

        val opened = compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").captureToImage().toPixelMap()
        val plain = compose.onNodeWithContentDescription("1. Ave Maria, Favorite").captureToImage().toPixelMap()

        // Beside the number badge a row's fill shows at its top edge: the opened row's is the plain row's.
        assertEquals(plain[opened.width / 2, 4], opened[opened.width / 2, 4])
    }

    /** On a phone, and beside the sets on a tablet, the set is the draggable list; its Just opened row is not blue either (#232). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun just_opened_row_in_the_draggable_list_is_not_painted_selected() {
        show(Fixture.justOpened())
        compose.waitForIdle()

        val opened = compose.onNodeWithContentDescription("2. Kyrie eleison, Just opened").captureToImage().toPixelMap()
        val plain = compose.onNodeWithContentDescription("1. Ave Maria, Favorite").captureToImage().toPixelMap()

        assertEquals(plain[opened.width / 2, 2], opened[opened.width / 2, 2])
    }

    /** On a phone the chip would cut the title short, so the row has the clock under it (#234). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun just_opened_row_on_a_phone_has_the_clock() {
        show(Fixture.justOpened())
        compose.waitForIdle()

        compose.onNodeWithTag(JUST_OPENED_ICON_TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Just opened", useUnmergedTree = true).assertDoesNotExist()
    }

    /** The draggable list stars a favorite, and TalkBack says it, as the grid and the plain list do (#235). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun draggable_list_stars_a_favorite() {
        show(Fixture.palmSunday())
        compose.waitForIdle()

        compose.onNodeWithContentDescription("1. Ave Maria, Favorite").assertIsDisplayed()
        compose.onAllNodesWithTag(FAVORITE_BADGE_TAG, useUnmergedTree = true)[0].assertIsDisplayed()
        compose.onNodeWithContentDescription("2. Kyrie eleison").assertIsDisplayed()
    }

    /** On a phone's two-line cards a one-line name has its date right under it, and the cards stay level (#236). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_short_set_name_has_its_date_right_under_it() {
        val sets = Fixture.sets()
        show(sets.copy(setCards = sets.setCards.map { if (it.name == "Pusty zestaw") it.copy(name = "Roraty") else it }))
        compose.waitForIdle()

        // The two cards of the first row: a name of two lines, then one of one line.
        val long = compose.onNodeWithText("Mar 29, 2026", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val short = compose.onNodeWithText("No date", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("$short a line above $long", long.top - short.top > 12.dp)
    }

    /** The draggable list marks a piece's set note after its title as the grid and the plain list do (#230). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun draggable_list_marks_a_set_note() {
        show(Fixture.palmWithSetNote())
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Has a set note", useUnmergedTree = true).assertIsDisplayed()
    }
}

/** Polls the core, whose scan runs on its own threads. */
private const val CAPS = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

internal fun NotaeCore.await(done: (Snapshot) -> Boolean): Snapshot {
    val deadline = System.nanoTime() + 30_000_000_000L
    while (true) {
        val latest = snapshot()
        if (done(latest)) return latest
        check(System.nanoTime() < deadline) { "timed out; last snapshot: $latest" }
        Thread.sleep(20)
    }
}

/** A library folder of one-line PDFs named after [titles]; it has no text layer and no thumbnails. */
internal class Scores(private val titles: List<String>) : PlatformLibrary {
    override fun checkRoot(handle: String) = Unit

    override fun enumerate(handle: String): List<DocumentEntry> = titles.map { title ->
        DocumentEntry("$title.pdf", "$title.pdf", 100u, null)
    }

    override fun hash(handle: String, path: String): DocumentContent {
        val title = path.removeSuffix(".pdf")
        // A distinct 64-hex key per title, in plain Kotlin: the core calls this on its own thread, where Robolectric's
        // native crypto behind MessageDigest sometimes aborts the test process (JniConstants: class not found).
        val hex = title.toByteArray().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.padEnd(64, '0').take(64)
        return DocumentContent.Sha256(hex)
    }

    override fun readFile(handle: String, path: String): ByteArray? = null

    override fun extractTextLayer(handle: String, path: String): String? = null

    override fun renderThumbnail(handle: String, path: String, outPng: String): Boolean = false
}

internal object NoListener : CoreListener {
    override fun onSnapshot(snapshot: Snapshot) = Unit

    override fun onEffect(effect: Effect) = Unit
}

/** Frames to watch a grid take new columns over. */
private const val FRAMES = 4
