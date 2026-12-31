package com.c2yz.notae.ui.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerLayout
import com.c2yz.notae.core.ViewerNotes
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.platform.PageSource
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A set read as one column (#252). Piece k of the set has 5 + k lines and k + 1 pages, so a page's name tells its piece. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp-xhdpi")
class SetColumnTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private val sources = mutableListOf<Pair<String, PageSource>>()
    private var set = listOf<Viewer>()
    private var at by mutableStateOf(0)
    private var layout by mutableStateOf(Fixture.layout.copy(nativeNotation = true))
    private var broken: String? = null
    private var ink: ClosedFloatingPointRange<Float>? = null

    private fun piece(k: Int, of: Int, lines: Boolean = true) = Fixture.viewer(Fixture.rows[k - 1].copy(itemId = "item-$k"), setId = "palm").copy(
        hasPrevious = k > 1,
        hasNext = k < of,
        setPosition = PositionOf(k.toUInt(), of.toUInt()),
        notes = if (lines) ViewerNotes(listOf(listOf(LineFile(null, ".notae/notation/$k.pdf", null)))) else null,
    )

    /** The set as the core gives it: the pieces up to two away, and the actions that move in it. */
    private fun show(pieces: List<Viewer>, start: Int = 1, restoration: StateRestorationTester? = null) {
        set = pieces
        at = start - 1
        val content = @Composable {
            NotaeTheme {
                ViewerScreen(
                    set[at],
                    { action ->
                        actions += action
                        when (action) {
                            is Action.ViewerShow -> at = set.indexOfFirst { it.row.itemId == action.itemId }
                            Action.ViewerNext -> at++
                            Action.ViewerPrevious -> at--
                            else -> Unit
                        }
                    },
                    { _, path ->
                        if (path == broken) throw FileNotFoundException("gone")
                        val k = Regex("notation/(\\d)").find(path)?.groupValues?.get(1)?.toInt()
                        val source = if (k != null) FakeLines(5 + k) else FakePages(set.indexOfFirst { it.row.relativePath == path } + 2, ink = ink)
                        source.also { sources += path to it }
                    },
                    layout,
                    near = set.subList((at - 2).coerceAtLeast(0), (at + 3).coerceAtMost(set.size)),
                )
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
    }

    /** Until a page's ink is found, which happens off the main thread. */
    private fun waitFor(page: String) {
        repeat(100) {
            if (exists(page)) return
            Thread.sleep(20)
            settle()
        }
    }

    private fun drag(from: Float, to: Float) {
        compose.onRoot().performTouchInput { swipe(Offset(width * 0.5f, height * from), Offset(width * 0.5f, height * to), 600) }
        settle()
    }

    private fun tapOn() {
        compose.onRoot().performTouchInput { click(Offset(width * 0.95f, height * 0.5f)) }
        settle()
    }

    private fun place(k: Int, of: Int) = compose.onNodeWithContentDescription("$k of $of · ${set[k - 1].row.title}")

    private fun exists(name: String) = compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()

    /** Scrolls on until [name] is composed. */
    private fun dragTo(name: String) {
        repeat(20) { if (!exists(name)) drag(0.7f, 0.4f) }
        assertTrue("$name comes with scrolling", exists(name))
    }

    private val shows get() = actions.filterIsInstance<Action.ViewerShow>().map { it.itemId }

    private fun assertNoSteps() = assertTrue("$actions", actions.none { it == Action.ViewerNext || it == Action.ViewerPrevious })

    @Test
    fun scrollingGoesOnIntoTheNextPieceUnderARuleWithItsPlace() {
        show(List(3) { piece(it + 1, 3) })
        compose.onNodeWithContentDescription("Line 2 of 6").assertIsDisplayed()
        assertTrue("the set's first piece has no rule", !exists("1 of 3 · ${set[0].row.title}"))
        dragTo("Line 2 of 7")
        place(2, 3).assertExists()
        repeat(3) { drag(0.7f, 0.5f) }
        assertEquals(listOf("item-2"), shows)
        assertNoSteps()
        compose.onNodeWithText(set[1].row.title).assertIsDisplayed()
        compose.onNodeWithText("Niedziela Palmowa · 2 of 3").assertIsDisplayed()
    }

    @Test
    fun aTapAtTheEdgeOnlyScrollsOnToTheEndOfTheSet() {
        show(List(3) { piece(it + 1, 3) })
        repeat(20) { if (at < 2) tapOn() }
        assertEquals(listOf("item-2", "item-3"), shows)
        repeat(6) { tapOn() }
        compose.onRoot().performTouchInput { click(Offset(width * 0.95f, height * 0.5f)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("End of the set").assertIsDisplayed()
        assertNoSteps()
        assertEquals(listOf("item-2", "item-3"), shows)
    }

    @Test
    fun onAPhoneOnlyANarrowStripAtEachSideScrolls() {
        show(List(2) { piece(it + 1, 2) })
        compose.onRoot().performTouchInput { click(Offset(width * 0.78f, height * 0.5f)) }
        settle()
        compose.onNodeWithContentDescription("Line 1 of 6").assertIsDisplayed()
        compose.onNodeWithContentDescription("Draw").assertDoesNotExist()
        tapOn()
        assertTrue("the strip scrolls", !exists("Line 1 of 6"))
    }

    @Test
    fun withTheSidesOffATapThereOnlyHidesTheBars() {
        layout = layout.copy(edgeTaps = false)
        show(List(2) { piece(it + 1, 2) })
        tapOn()
        compose.onNodeWithContentDescription("Line 1 of 6").assertIsDisplayed()
        compose.onNodeWithContentDescription("Draw").assertDoesNotExist()
    }

    @Test
    fun aPieceWithoutLinesShowsItsPagesAsWideAsTheScreen() {
        show(listOf(piece(1, 3), piece(2, 3, lines = false), piece(3, 3)))
        dragTo("Page 1 of 3")
        assertEquals(400f, compose.onNodeWithContentDescription("Page 1 of 3").getUnclippedBoundsInRoot().width.value, 1f)
        dragTo("Line 2 of 8")
        assertNoSteps()
    }

    private fun textAmongLines(size: Int): DpRect {
        ink = 0.1f..0.4f
        layout = layout.copy(notationSize = size.toUShort())
        show(listOf(piece(1, 3), piece(2, 3, lines = false), piece(3, 3)).map { it.copy(setHasLines = true) }, start = 2)
        waitFor("Page 1 of 3")
        return compose.onNodeWithContentDescription("Page 1 of 3").getUnclippedBoundsInRoot()
    }

    @Test
    fun amongLinesAPageOfTextFollowsTheirSize() {
        val page = textAmongLines(30)
        // A4 at 30 % and the tenth a phone adds, its larger text made as large as the lyrics.
        assertEquals(1322.8f * 0.3f * 1.1f * 0.9f, page.width.value, 1f)
        assertEquals(200f, (page.left + page.width / 2).value, 1f)
    }

    @Test
    fun aPageOfTextTooLargeForAPhoneLosesItsBlankSidesFirst() {
        val page = textAmongLines(170)
        assertTrue("${page.width} wide", page.width > 600.dp)
        // The ink is a fifth to four fifths of the page.
        assertTrue("$page", (page.left + page.width * 0.2f).value in 7f..14f)
        assertTrue("$page", (page.left + page.width * 0.8f).value in 386f..393f)
    }

    @Test
    fun aPieceOfTextAmongLinesOffersTheirSize() {
        textAmongLines(65)
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        settle()
        compose.onNodeWithText("65%", substring = true).assertExists()
    }

    @Test
    fun amongLinesTheBlankEndsOfAPageAreCutOff() {
        ink = 0.1f..0.4f
        show(listOf(piece(1, 3), piece(2, 3, lines = false), piece(3, 3)))
        dragTo("Page 2 of 3")
        val first = compose.onNodeWithContentDescription("Page 1 of 3").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithContentDescription("Page 2 of 3").getUnclippedBoundsInRoot()
        val height = first.bottom - first.top
        val gap = (second.top + height * 0.1f) - (first.top + height * 0.4f)
        assertTrue("$gap between the pages' notes", gap.value in 0f..40f)
    }

    @Test
    fun aPageDrawnOnIsCutOffPastItsMarks() {
        ink = 0.1f..0.4f
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.9f, 0.9f, 0.9f))
        val drawn = piece(2, 3, lines = false).copy(overlay = Overlay(Fixture.rows[1].noteKey, listOf(PageOverlay(0u, listOf(stroke), emptyList()))))
        show(listOf(piece(1, 3), drawn, piece(3, 3)))
        dragTo("Page 1 of 3")
        repeat(20) { if (!exists("Page 2 of 3")) drag(0.6f, 0.5f) }
        val first = compose.onNodeWithContentDescription("Page 1 of 3").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithContentDescription("Page 2 of 3").getUnclippedBoundsInRoot()
        val height = first.bottom - first.top
        val gap = (second.top + height * 0.1f) - (first.top + height * 0.9f)
        assertTrue("$gap between the mark and the next page's notes", gap.value in 0f..60f)
    }

    @Test
    fun scrolledPagesAreOneColumnToo() {
        layout = Fixture.layout.copy(viewerLayout = ViewerLayout.SCROLL)
        show(List(3) { piece(it + 1, 3, lines = false) })
        compose.onNodeWithContentDescription("Page 1 of 2").assertIsDisplayed()
        dragTo("Page 1 of 3")
        place(2, 3).assertExists()
        assertNoSteps()
    }

    @Test
    fun aSetWithoutAnyLinesIsReadAsOneColumnToo() {
        ink = 0.1f..0.4f
        layout = layout.copy(viewerLayout = ViewerLayout.PAGES, viewerPages = ViewerPages.ONE)
        show(List(3) { piece(it + 1, 3, lines = false) })
        waitFor("Page 1 of 2")
        assertEquals(400f, compose.onNodeWithContentDescription("Page 1 of 2").getUnclippedBoundsInRoot().width.value, 1f)
        dragTo("Page 1 of 3")
        place(2, 3).assertExists()
        assertNoSteps()
    }

    @Test
    fun aPieceWithoutLinesAloneIsAColumnWhichTheSwitchTurnsOff() {
        ink = 0.1f..0.4f
        layout = layout.copy(viewerLayout = ViewerLayout.PAGES, viewerPages = ViewerPages.ONE)
        show(listOf(piece(1, 1, lines = false)))
        waitFor("Page 1 of 2")
        // Both pages at once, one under the other without the blank between them.
        compose.onNodeWithContentDescription("Page 1 of 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 2 of 2").assertIsDisplayed()

        compose.onNodeWithContentDescription("Page layout and size").performClick()
        settle()
        compose.onNodeWithText("Line by line").performClick()
        settle()
        compose.onNodeWithContentDescription("Page 1 of 2").assertIsDisplayed()
        assertTrue(!exists("Page 2 of 2"))
    }

    @Test
    fun turnedPagesStayAPieceEach() {
        layout = Fixture.layout.copy(viewerLayout = ViewerLayout.PAGES, viewerPages = ViewerPages.ONE)
        show(List(3) { piece(it + 1, 3, lines = false) })
        repeat(2) {
            compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
            settle()
        }
        assertEquals(listOf<Action>(Action.ViewerNext), actions)
    }

    @Test
    fun theButtonsScrollToThePiece() {
        show(List(3) { piece(it + 1, 3) })
        compose.onNodeWithContentDescription("Next piece").performClick()
        settle()
        assertEquals(listOf("item-2"), shows)
        place(2, 3).assertIsDisplayed()
        compose.onNodeWithContentDescription("Next piece").performClick()
        settle()
        assertEquals(listOf("item-2", "item-3"), shows)
        compose.onNodeWithContentDescription("Next piece").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous piece").performClick()
        settle()
        assertEquals(listOf("item-2", "item-3", "item-2"), shows)
        assertNoSteps()
    }

    @Test
    fun aPieceOpenedInTheMiddleStartsAtItsTopWithTheOnesBeforeAbove() {
        show(List(5) { piece(it + 1, 5) }, start = 3)
        compose.onNodeWithContentDescription("Line 2 of 8").assertIsDisplayed()
        place(3, 5).assertIsDisplayed()
        assertEquals("nothing moved", emptyList<Action>(), actions)
        repeat(12) { if (at == 2) drag(0.4f, 0.7f) }
        assertEquals(listOf("item-2"), shows)
        // Pieces that come in above as the set goes back leave what is on screen where it was.
        compose.onNodeWithContentDescription("Line 7 of 7").assertIsDisplayed()
    }

    @Test
    fun onlyThePiecesNearStayOpen() {
        show(List(5) { piece(it + 1, 5) })
        compose.onNodeWithContentDescription("Next piece").performClick()
        settle()
        repeat(3) {
            compose.onNodeWithContentDescription("Next piece").performClick()
            settle()
        }
        assertEquals("item-5", shows.last())
        val far = set.take(2).map { it.row.relativePath } + listOf(1, 2).map { ".notae/notation/$it.pdf" }
        fun open(source: PageSource) = if (source is FakeLines) !source.closed else !(source as FakePages).closed
        assertEquals(emptyList<String>(), sources.filter { (path, source) -> path in far && open(source) }.map { it.first })
    }

    @Test
    fun aPieceThatCannotBeOpenedSaysSoAndTheSetGoesOn() {
        val pieces = List(3) { piece(it + 1, 3, lines = it != 1) }
        broken = pieces[1].row.relativePath
        show(pieces)
        dragTo("Line 2 of 8")
        compose.onNodeWithText("gone", substring = true).assertExists()
    }

    @Test
    fun drawingStaysOnItsPiece() {
        layout = Fixture.layout.copy(viewerLayout = ViewerLayout.SCROLL)
        show(List(3) { piece(it + 1, 3, lines = false) }, start = 2)
        compose.onNodeWithContentDescription("Draw").performClick()
        settle()
        compose.onNodeWithContentDescription("Page 1 of 3").assertIsDisplayed()
        repeat(3) {
            compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
            settle()
        }
        assertTrue("the next piece is out of the column", !exists("Page 1 of 4"))
        compose.onNode(drawingDone).performClick()
        settle()
        assertEquals("the piece stays", 1, at)
        compose.onNodeWithContentDescription("Page 3 of 3").assertIsDisplayed()
    }

    @Test
    fun turningTheLinesOffIsForTheWholeSet() {
        layout = layout.copy(viewerLayout = ViewerLayout.SCROLL)
        show(List(3) { piece(it + 1, 3) })
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        settle()
        compose.onNodeWithText("Line by line").performClick()
        settle()
        dragTo("Page 1 of 3")
        assertTrue(!exists("Line 2 of 7"))
    }

    @Test
    fun aRotationKeepsThePlace() {
        val restoration = StateRestorationTester(compose)
        show(List(3) { piece(it + 1, 3) }, restoration = restoration)
        dragTo("Line 5 of 7")
        repeat(2) { drag(0.7f, 0.4f) }
        assertEquals(1, at)
        val before = List(7) { "Line ${it + 1} of 7" }.filter(::exists)
        restoration.emulateSavedInstanceStateRestore()
        settle()
        assertEquals(1, at)
        assertTrue("$before", before.any(::exists))
        assertTrue("not back at its top", !exists("Line 1 of 7") || "Line 1 of 7" in before)
    }
}
