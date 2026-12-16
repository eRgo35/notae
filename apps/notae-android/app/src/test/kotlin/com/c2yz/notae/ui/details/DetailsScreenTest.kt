package com.c2yz.notae.ui.details

import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import com.c2yz.notae.nav.NotaeNavDisplay
import androidx.compose.ui.unit.Density
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Origin
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.Row
import com.c2yz.notae.core.RowStatus
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.Subtitle
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.platform.PageSource
import androidx.compose.ui.graphics.ImageBitmap
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The details screen: neighbours and "X of Y" as the core sends them, its actions, labels and 48 dp targets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class DetailsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)

    private fun show(snapshot: Snapshot) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme { shown?.let { DetailsScreen(it, { action -> actions += action }) } }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    /** The set A, B, A: each copy is its own row, selected by its item id. */
    private val setRows: List<Row> = listOf(
        piece(Fixture.rows.first { it.title == "Ave Maria" }, "item-a1", 1u),
        piece(Fixture.rows.first { it.title == "Kyrie eleison" }, "item-b", 2u),
        piece(Fixture.rows.first { it.title == "Ave Maria" }, "item-a2", 3u),
    )

    private fun piece(row: Row, itemId: String, position: UInt) = row.copy(selectionId = itemId, itemId = itemId, position = position)

    private fun inSet(index: Int): Snapshot = Fixture.library().copy(
        sectionKey = "set:palm-sunday",
        title = SectionTitle.Set("Niedziela Palmowa"),
        subtitle = Subtitle.Set(date = "2026-03-29", pieces = 3u, notes = 0u),
        rows = setRows,
        selection = Selection(
            row = setRows[index],
            previous = setRows.getOrNull(index - 1)?.selectionId,
            next = setRows.getOrNull(index + 1)?.selectionId,
            position = PositionOf((index + 1).toUInt(), setRows.size.toUInt()),
        ),
    )

    @Test
    fun a_score_picked_without_a_position_fades_instead_of_sliding() {
        assertEquals(0, stepDirection(null, 3u))
        assertEquals(0, stepDirection(2u, null))
        assertEquals(1, stepDirection(1u, 2u))
        assertEquals(-1, stepDirection(2u, 1u))
    }

    @Test
    fun second_copy_keeps_position() {
        show(inSet(2))

        compose.onNodeWithText("3 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous score").performClick()
        compose.onNodeWithText("Open score").performClick()

        val aveMaria = setRows[2]
        assertEquals(
            listOf(
                Action.SelectScore("item-b"),
                Action.OpenPdf(aveMaria.relativePath, aveMaria.noteKey, "item-a2"),
            ),
            actions,
        )

        // The first copy of the same score is its own step, at its own place.
        shown = inSet(0)
        compose.waitForIdle()
        compose.onNodeWithText("1 of 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next score").performClick()
        assertEquals(Action.SelectScore("item-b"), actions.last())
    }

    @Test
    fun next_disabled_on_last() {
        show(inSet(2))

        compose.onNodeWithContentDescription("Next score").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous score").assertIsEnabled()
        compose.onNodeWithContentDescription("Next score").performClick()
        assertEquals(emptyList<Action>(), actions)

        shown = inSet(0)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Previous score").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next score").assertIsEnabled()
    }

    @Test
    fun a_search_result_has_no_neighbours_and_no_position() {
        val row = Fixture.rows.first { it.title == "Agnus Dei" }
        show(Fixture.library().copy(selection = Selection(row, previous = null, next = null, position = null)))

        compose.onNodeWithContentDescription("Previous score").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next score").assertIsNotEnabled()
        compose.onNodeWithText(" of ", substring = true).assertDoesNotExist()
    }

    @Test
    fun header_and_headline_dispatch_their_actions() {
        val snapshot = aveMariaDetails()
        val row = snapshot.selection!!.row
        show(snapshot)

        compose.onNodeWithContentDescription("Remove from favorites").performClick()
        compose.onNodeWithText("Edit details").performClick()
        compose.onNodeWithText("Add to set…").performClick()
        compose.onNodeWithContentDescription("Back to library").performClick()

        assertEquals(
            listOf(Action.ToggleFavorite(row.noteKey), Action.EditMetadata(row.noteKey), Action.AddToSet(row.noteKey), Action.ClearSelection),
            actions,
        )

        shown = snapshot.copy(selection = snapshot.selection!!.copy(row = row.copy(favorite = false)))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Add to favorites").assertIsDisplayed()
    }

    @Test
    fun the_star_answers_with_a_toggle_haptic() {
        val snapshot = aveMariaDetails()
        val felt = mutableListOf<HapticFeedbackType>()
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }
        shown = snapshot
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                NotaeTheme { shown?.let { DetailsScreen(it, { action -> actions += action }) } }
            }
        }

        compose.onNodeWithContentDescription("Remove from favorites").performClick()
        val row = snapshot.selection!!.row
        shown = snapshot.copy(selection = snapshot.selection!!.copy(row = row.copy(favorite = false)))
        compose.onNodeWithContentDescription("Add to favorites").performClick()

        assertEquals(listOf(HapticFeedbackType.ToggleOff, HapticFeedbackType.ToggleOn), felt)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun a_portrait_tablet_stacks_the_page_above_the_title() {
        show(aveMariaDetails())
        val title = compose.onAllNodesWithText("Ave Maria")[0].getBoundsInRoot()
        val open = compose.onNodeWithText("Open score").getBoundsInRoot()
        val add = compose.onNodeWithText("Add to set…").getBoundsInRoot()
        // Stacked: the headline sits under the page, its buttons centred with it (Open score, Edit details and Add to
        // set… in one row), not in a column to the right of the page.
        assertTrue("the title starts at ${title.top}", title.top > 400.dp)
        assertEquals(open.top.value, add.top.value, 0.5f)
        assertEquals(400f, (open.left + add.right).value / 2, 48f)
    }

    @Test
    fun info_card_shows_origins_status_and_dashes() {
        show(aveMariaDetails())

        compose.onNodeWithText("No. 12").assertIsDisplayed()
        compose.onNodeWithText("Ave Maria.pdf").assertIsDisplayed()
        // A ready score says nothing about its state.
        compose.onNodeWithText("Ready").assertDoesNotExist()
        compose.onAllNodesWithText("Edited").assertCountEquals(2)
        compose.onNodeWithText("—").assertIsDisplayed()
        compose.onNodeWithContentDescription("Score 3 of 20").assertExists()
    }

    @Test
    @Config(qualifiers = "pl-w800dp-h1280dp-xhdpi", fontScale = 2f)
    fun the_tablet_headline_buttons_wrap_whole_in_polish_at_large_text() {
        show(aveMariaDetails())

        // Open score, Edit details and Add to set… do not fit one line at 2×: they wrap as whole pills.
        for (text in listOf("Otwórz nuty", "Edytuj szczegóły", "Dodaj do zestawu…")) {
            val node = compose.onNodeWithText(text, useUnmergedTree = true)
            node.assertExists()
            val layout = mutableListOf<TextLayoutResult>()
            node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            assertFalse("$text is cut short", layout.first().isLineEllipsized(0))
        }
    }

    /** Every text on the screen has its whole height, and each of [labels] is one line: nothing in the info card is cut. */
    private fun assertNothingCut(labels: List<String>) {
        compose.waitForIdle()
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        for (node in nodes.fetchSemanticsNodes()) {
            val layout = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
            val result = layout.firstOrNull() ?: continue
            val text = result.layoutInput.text.text
            val whole = result.getLineBottom(result.lineCount - 1)
            assertTrue("$text is cut: ${node.size.height} of $whole px", node.size.height >= whole - density)
            if (text in labels) assertEquals("$text breaks", 1, result.lineCount)
        }
    }

    private fun importedDetails(title: String, path: String, inSet: Boolean = false): Snapshot {
        val snapshot = if (inSet) inSet(1) else aveMariaDetails()
        val row = snapshot.selection!!.row.copy(
            title = title,
            composer = "Wolfgang Amadeus Mozart i Jan Sebastian Bach",
            relativePath = path,
            titleOrigin = Origin.PC_IMPORTED,
            composerOrigin = Origin.PC_IMPORTED,
        )
        return snapshot.copy(selection = snapshot.selection!!.copy(row = row))
    }

    private val longPath = "Msze/Msza I (Lux et origo) na uroczystość Zmartwychwstania Pańskiego z towarzyszeniem chóru i organów.pdf"
    private val longTitle = "Msza I (Lux et origo) na uroczystość Zmartwychwstania Pańskiego z towarzyszeniem chóru i organów"
    private val polishLabels = listOf("Tytuł", "Kompozytor", "Tagi", "Plik")

    @Test
    @Config(qualifiers = "pl-w900dp-h560dp-xhdpi")
    fun the_info_card_is_whole_in_polish_when_the_buttons_take_two_rows() {
        show(importedDetails("Msza I (Lux et origo)", "603 - Msza I (Lux et origo).pdf"))
        val add = compose.onNodeWithText("Dodaj do zestawu…").getBoundsInRoot()
        assertTrue("the buttons take two rows", add.top > compose.onNodeWithText("Otwórz nuty").getBoundsInRoot().bottom)
        assertNothingCut(polishLabels)
    }

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi", fontScale = 1.3f)
    fun the_info_card_is_whole_in_polish_at_large_text() {
        show(importedDetails(longTitle, longPath))
        assertNothingCut(polishLabels)
        compose.onRoot().captureRoboImage("src/test/screenshots/details-tablet-landscape-pl-fs13.png")
    }

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi", fontScale = 2f)
    fun the_info_card_is_whole_in_polish_at_double_text_inside_a_set() {
        show(importedDetails(longTitle, longPath, inSet = true))
        assertNothingCut(polishLabels)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi", fontScale = 2f)
    fun the_info_card_is_whole_in_english_at_double_text() {
        show(importedDetails(longTitle, longPath))
        assertNothingCut(listOf("Title", "Composer", "Tags", "File"))
    }

    @Test
    fun the_file_row_says_what_happened_in_plain_words() {
        val snapshot = aveMariaDetails()
        val row = snapshot.selection!!.row
        val said = mapOf(
            RowStatus.DISCOVERED to "Not read yet",
            RowStatus.INDEXING to "Reading the PDF…",
            RowStatus.UNREADABLE to "Notae could not read this file",
            RowStatus.STALE to "The PDF changed since the last scan. Scan the library to update it.",
            RowStatus.ID_CONFLICT to "Another PDF has the same number",
            RowStatus.IMPORT_MISMATCH to "This PDF no longer matches its imported details. Scan the library to update it.",
        )
        show(snapshot)
        for ((status, text) in said) {
            shown = snapshot.copy(selection = snapshot.selection!!.copy(row = row.copy(status = status)))
            compose.waitForIdle()
            compose.onNodeWithText(text).assertExists()
        }
        for (word in listOf("Discovered", "Indexing", "Stale", "Inaccessible", "Number conflict", "Import mismatch")) compose.onNodeWithText(word).assertDoesNotExist()
    }

    @Test
    fun the_score_title_is_a_heading() {
        show(aveMariaDetails())

        compose.onNode(hasText("Ave Maria") and isHeading()).assertExists()
    }

    @Test
    fun arrow_keys_step_without_a_click() {
        show(inSet(1))

        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }

        assertEquals(listOf<Action>(Action.SelectScore("item-a2"), Action.SelectScore("item-a1")), actions)
    }

    @Test
    fun left_on_the_first_does_nothing() {
        show(inSet(0))

        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }

        assertEquals(emptyList<Action>(), actions)
        // The screen does hold the keys: Right still steps.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(listOf<Action>(Action.SelectScore("item-b")), actions)
    }

    @Test
    fun escape_goes_back_without_a_click() {
        show(inSet(1))

        compose.onRoot().performKeyInput { pressKey(Key.Escape) }

        assertEquals(listOf<Action>(Action.ClearSelection), actions)
    }

    @Test
    fun ctrl_k_on_details_opens_search() {
        show(inSet(1))

        // Nothing clicked first, as in 0.3.0's root shortcut scope.
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }

        assertEquals(listOf<Action>(Action.OpenSearch), actions)
    }

    /** [snapshot] with a score note long enough that the details' body scrolls beside the page. */
    private fun tall(snapshot: Snapshot): Snapshot =
        snapshot.copy(selection = snapshot.selection!!.copy(row = snapshot.selection!!.row.copy(scoreNote = List(40) { "Line ${it + 1}" }.joinToString("\n"))))

    @Test
    fun a_step_keeps_the_screen_and_its_scroll() {
        // The pane beside the set (#160), with a long note, so the body scrolls.
        var snapshot by mutableStateOf(tall(inSet(0)))
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = {}, onBack = {}) } }
        compose.onNodeWithTag(DETAILS_BODY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()
        val scrolled = scrollOffset()
        assertTrue("the body scrolled", scrolled > 0f)

        snapshot = tall(inSet(1))
        compose.waitForIdle()

        compose.onNodeWithText("2 of 3").assertIsDisplayed()
        // Kyrie has no composer line, so its body is shorter and the kept offset is clamped to the new end; a new
        // entry would start at 0.
        val range = compose.onNodeWithTag(DETAILS_BODY_TAG).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(minOf(scrolled, range.maxValue()), range.value(), 0.5f)
    }

    @Test
    fun the_details_keep_drawing_while_back_slides_them_away() {
        var snapshot by mutableStateOf(inSet(0))
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = {}, onBack = {}) } }
        compose.onNodeWithText("1 of 3").assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        snapshot = inSet(0).copy(selection = null)
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(64)

        // Mid-pop the leaving screen still shows the score it was showing, not an empty frame.
        compose.onNodeWithText("1 of 3").assertExists()
    }

    @Test
    fun showsScoreNoteThenSetNote() {
        val snapshot = inSet(1).let { it.copy(selection = it.selection!!.copy(row = it.selection!!.row.copy(scoreNote = "Wolniej", setNote = "Kantor zaczyna"))) }
        show(snapshot)

        val score = compose.onNodeWithText("Score note").fetchSemanticsNode().boundsInRoot
        val set = compose.onNodeWithText("Note for Niedziela Palmowa").fetchSemanticsNode().boundsInRoot
        assertTrue("the score note comes first", score.bottom <= set.top)
        compose.onNodeWithText("Wolniej").assertExists()
        compose.onNodeWithText("Kantor zaczyna").assertExists()
    }

    @Test
    fun outsideASetShowsOnlyTheScoreNote() {
        show(aveMariaDetails())

        compose.onNodeWithText("Score note").assertExists()
        compose.onNodeWithText("Add score note").assertExists()
        compose.onNodeWithText("Note for", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Add set note").assertDoesNotExist()
    }

    @Test
    fun editScoreNoteDispatchesSave() {
        val snapshot = aveMariaDetails()
        val row = snapshot.selection!!.row
        show(snapshot)

        compose.onNodeWithText("Add score note").performScrollTo().performClick()
        compose.assertAllClickablesLabelled()
        compose.onNodeWithContentDescription("Note").performTextInput("Fermata dłużej")
        compose.onNodeWithText("Save note").performClick()
        compose.onNodeWithText("Save note").assertDoesNotExist()

        shown = snapshot.copy(selection = snapshot.selection!!.copy(row = row.copy(scoreNote = "Fermata dłużej")))
        compose.waitForIdle()
        compose.onNodeWithText("Fermata dłużej").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Note").assertTextEquals("Fermata dłużej").performTextReplacement("")
        compose.onNodeWithText("Save note").performClick()

        assertEquals(listOf(Action.SaveScoreNote(row.noteKey, "Fermata dłużej"), Action.SaveScoreNote(row.noteKey, "")), actions)
    }

    @Test
    fun setNoteEditorDispatchesSaveAndEscapeCancels() {
        show(inSet(1))

        compose.onNodeWithText("Add set note").performScrollTo().performClick()
        compose.onNodeWithText("Save note").assertExists()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        compose.onNodeWithText("Save note").assertDoesNotExist()

        compose.onNodeWithText("Add set note").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Note").performTextInput("Kantor zaczyna")
        compose.onNodeWithText("Save note").performClick()

        // Escape closed the editor, not the details.
        assertEquals(listOf<Action>(Action.SaveSetNote("item-b", "Kantor zaczyna")), actions)
    }

    @Test
    fun blankTextClearsAScoreNoteOrASetNote() {
        // D7: Save stays enabled with blank or whitespace-only text, and saving it clears the note.
        val set = inSet(1)
        val row = set.selection!!.row.copy(scoreNote = "Fermata dłużej", setNote = "Kantor zaczyna")
        show(set.copy(selection = set.selection!!.copy(row = row)))

        compose.onNodeWithText("Fermata dłużej").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Note").performTextReplacement("   ")
        compose.onNodeWithText("Save note").assertIsEnabled().performClick()
        compose.onNodeWithText("Kantor zaczyna").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Note").performTextReplacement("")
        compose.onNodeWithText("Save note").assertIsEnabled().performClick()

        assertEquals(listOf(Action.SaveScoreNote(row.noteKey, "   "), Action.SaveSetNote("item-b", "")), actions)
    }

    @Test
    fun theNoteFieldShowsFourLinesAndGrows() {
        show(aveMariaDetails())
        compose.onNodeWithText("Add score note").performScrollTo().performClick()

        val field = compose.onNodeWithContentDescription("Note")
        val empty = field.getBoundsInRoot().let { it.bottom - it.top }
        assertTrue("four lines of 16 sp text and the padding: $empty", empty >= 100.dp)
        field.performTextInput("1\n2\n3\n4\n5\n6")
        val longer = field.getBoundsInRoot().let { it.bottom - it.top }
        assertTrue("grows past four lines: $empty -> $longer", longer > empty + 30.dp)
    }

    private fun scrollOffset(): Float =
        compose.onNodeWithTag(DETAILS_BODY_TAG).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun aveMariaDetails(): Snapshot {
        val library = Fixture.library()
        val row = library.rows.first { it.title == "Ave Maria" }.copy(
            number = "12",
            titleOrigin = Origin.MANUAL,
            composerOrigin = Origin.MANUAL,
        )
        return library.copy(selection = Selection(row, previous = "key-1", next = "key-3", position = PositionOf(3u, 20u)))
    }

    // Screenshots (app/src/test/screenshots), named after their docs/compose-parity references. Landscape goes
    // through the shell, so it shows the details beside the library or the set (R37); portrait shows them alone.

    private fun shot(state: String, snapshot: Snapshot, landscape: Boolean, dark: Boolean) {
        RuntimeEnvironment.setQualifiers(if (landscape) "+w1280dp-h800dp-xhdpi" else "+w800dp-h1280dp-xhdpi")
        shown = snapshot
        compose.setContent {
            NotaeTheme(dark = dark) {
                shown?.let {
                    if (landscape) NotaeNavDisplay(it, onAction = {}, onBack = {}) else DetailsScreen(it, { action -> actions += action })
                }
            }
        }
        compose.waitForIdle()
        val orientation = if (landscape) "landscape" else "portrait"
        compose.onRoot().captureRoboImage("src/test/screenshots/$state-$orientation-${if (dark) "dark" else "light"}.png")
    }

    /** Ave Maria in All scores, as in details-library: edited title and composer, a favorite, no number. */
    private val library: Snapshot
        get() = aveMariaDetails().let { it.copy(selection = it.selection!!.copy(row = it.selection!!.row.copy(number = null))) }

    /** Kyrie eleison, the second piece of "Niedziela Palmowa", as in details-in-set, with a score note and a set note. */
    private val inSet: Snapshot
        get() {
            // A score without a composer has no composer origin, as the core reports it.
            val kyrie = Fixture.palmRows[1].copy(
                composerOrigin = Origin.UNSET,
                scoreNote = "Tonacja F, wolno",
                setNote = Fixture.KYRIE_SET_NOTE,
            )
            return Fixture.palmWithSetNote().copy(
                selection = Selection(kyrie, previous = "item-1", next = "item-3", position = PositionOf(2u, 9u)),
            )
        }

    @Test fun shot_library_landscape_light() = shot("details-library", library, landscape = true, dark = false)

    @Test fun shot_library_landscape_dark() = shot("details-library", library, landscape = true, dark = true)

    @Test fun shot_library_portrait_light() = shot("details-library", library, landscape = false, dark = false)

    @Test fun shot_library_portrait_dark() = shot("details-library", library, landscape = false, dark = true)

    @Test fun shot_in_set_landscape_light() = shot("details-in-set", inSet, landscape = true, dark = false)

    @Test fun shot_in_set_landscape_dark() = shot("details-in-set", inSet, landscape = true, dark = true)

    @Test fun shot_in_set_portrait_light() = shot("details-in-set", inSet, landscape = false, dark = false)

    @Test fun shot_in_set_portrait_dark() = shot("details-in-set", inSet, landscape = false, dark = true)

    /** The details open a score's pages once it has shown a moment (so stepping past it opens nothing). */
    private fun waitForPages() {
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
    }

    /** A score of [count] A4 pages, each rendered blank. */
    private class FakePages(override val pageCount: Int) : PageSource {
        override fun pageAspect(index: Int) = 1.414f

        override fun pageWidthPoints(index: Int) = 595f

        override suspend fun render(index: Int, widthPx: Int) = ImageBitmap(widthPx, (widthPx * 1.414f).toInt())

        override fun close() = Unit
    }

    @Test
    fun pane_pages_through_first_pages() {
        shown = aveMariaDetails()
        compose.setContent {
            NotaeTheme { shown?.let { DetailsScreen(it, { action -> actions += action }, besideList = true, pages = { FakePages(2) }) } }
        }
        compose.waitForIdle()
        waitForPages()

        compose.onNodeWithText("Page 1 of 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous page").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Page 2 of 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next page").assertIsNotEnabled()
        // Paging is the pane's own: it asks the core for nothing.
        assertEquals(emptyList<Action>(), actions)
    }

    /** Pages that open but fail to render. */
    private class BrokenPages : PageSource {
        override val pageCount = 2

        override fun pageAspect(index: Int) = 1.414f

        override fun pageWidthPoints(index: Int) = 595f

        override suspend fun render(index: Int, widthPx: Int): ImageBitmap = throw java.io.IOException("broken page")

        override fun close() = Unit
    }

    @Test
    fun pane_says_when_a_page_fails() {
        shown = aveMariaDetails()
        compose.setContent {
            NotaeTheme { shown?.let { DetailsScreen(it, { action -> actions += action }, besideList = true, pages = { BrokenPages() }) } }
        }
        compose.waitForIdle()
        waitForPages()

        compose.onNodeWithContentDescription("Next page").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Page 2 of 2").assertIsDisplayed()
        compose.onNodeWithText("Couldn't show this page").assertIsDisplayed()
    }

    @Test
    fun stepping_opens_each_score_once_and_skips_those_passed() {
        val opened = mutableListOf<String>()
        shown = inSet(0)
        compose.setContent {
            NotaeTheme {
                shown?.let {
                    DetailsScreen(it, { action -> actions += action }, besideList = true, pages = { path ->
                        opened += path
                        FakePages(2)
                    })
                }
            }
        }
        compose.waitForIdle()
        waitForPages()
        assertEquals(listOf(setRows[0].relativePath), opened)

        // The set's other copy of the same score (A, B, A): both bodies slide at once, and the PDF is not opened again.
        shown = inSet(2)
        compose.waitForIdle()
        waitForPages()
        assertEquals(listOf(setRows[0].relativePath), opened)

        // Previous held down: the second score (B) shows for a moment on the way back, and is never opened; the first,
        // shown again, is opened again.
        compose.mainClock.autoAdvance = false
        shown = inSet(1)
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        shown = inSet(0)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        waitForPages()

        assertEquals(List(2) { setRows[0].relativePath }, opened)
        compose.onNodeWithText("Page 1 of 2").assertIsDisplayed()
    }

    @Test
    fun pane_shows_info_beside_cover() {
        shown = aveMariaDetails()
        compose.setContent { NotaeTheme { shown?.let { NotaeNavDisplay(it, onAction = {}, onBack = {}) } } }
        compose.waitForIdle()

        val cover = compose.onNodeWithTag(DETAILS_COVER_TAG).getBoundsInRoot()
        val title = compose.onNode(hasText("Ave Maria") and isHeading()).getBoundsInRoot()
        assertTrue("the title sits after the cover: $cover, $title", title.left >= cover.right)
        assertTrue("and beside it, not below: $cover, $title", title.top < cover.bottom)
    }
}
