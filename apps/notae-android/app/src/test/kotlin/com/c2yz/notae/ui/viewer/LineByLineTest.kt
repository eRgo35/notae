package com.c2yz.notae.ui.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerNotation
import com.c2yz.notae.core.ViewerNotes
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.platform.PageSource
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val CHANT = ".notae/notation/abc/chant.pdf"
private const val MODERN = ".notae/notation/abc/modern.pdf"

/** The line-by-line view: its switch, its file and what it changes around it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class LineByLineTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Viewer?>(null)
    private var layout by mutableStateOf(Fixture.layout.copy(viewerPages = ViewerPages.ONE))
    private var dark by mutableStateOf(false)

    /** The notation files opened, in order. */
    private val opened = mutableListOf<Pair<String, FakeLines>>()
    private var notation: () -> PageSource? = { null }

    /** [viewer] over a six-page PDF. A notation file is [notation]'s, or 40 lines. */
    private fun show(viewer: Viewer, restoration: StateRestorationTester? = null, pdf: () -> PageSource = { FakePages(6) }) {
        shown = viewer
        val content = @Composable {
            NotaeTheme(dark = dark) {
                shown?.let {
                    ViewerScreen(it, { action -> actions += action }, { _, path ->
                        if (path.startsWith(".notae/")) {
                            notation() ?: FakeLines(40, if (path == CHANT) 4 else 5).also { lines -> opened += path to lines }
                        } else {
                            pdf()
                        }
                    }, layout)
                }
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.waitForIdle()
    }

    private fun Viewer.withNotes(chant: String? = CHANT, modern: String? = MODERN) = copy(notes = ViewerNotes(chant, modern))

    private fun inSet() = Fixture.viewer(Fixture.rows[0].copy(itemId = "item-1"), setId = "palm").withNotes()

    private val switch get() = compose.onNodeWithText("Line by line")

    private fun menu(name: String = "Page layout and size") {
        compose.onNodeWithContentDescription(name).performClick()
        compose.waitForIdle()
    }

    private fun toggle() {
        menu()
        switch.performClick()
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertLines() = compose.onNodeWithContentDescription("Line 2 of 40").assertIsDisplayed()

    private fun assertPdf(page: Int) {
        compose.onNodeWithContentDescription("Line 2 of 40").assertDoesNotExist()
        compose.onNodeWithContentDescription("Page $page of 6").assertIsDisplayed()
        compose.onNodeWithText("$page / 6", substring = true).assertIsDisplayed()
    }

    @Test
    fun notesToggleShowsOnlyWhenTheFileExists() {
        show(Fixture.viewer().withNotes())
        menu()
        switch.assertIsDisplayed().assertIsOff().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        // This score has no page sets: the switch stands alone.
        compose.onNodeWithText("Notation").assertDoesNotExist()
        compose.onNodeWithText("Pages").performClick()

        for (none in listOf(null, ViewerNotes(null, null))) {
            shown = Fixture.viewer().copy(notes = none)
            compose.waitForIdle()
            menu()
            compose.onNodeWithText("Layout").assertIsDisplayed()
            switch.assertDoesNotExist()
            compose.onNodeWithText("Pages").performClick()
        }
        assertEquals(emptyList<String>(), opened.map { it.first })
    }

    @Test
    fun notesFollowTheNotationChoice() {
        val split = Fixture.viewer().copy(modernFromPage = 3u)
        show(split.withNotes())
        toggle()
        assertLines()
        for (choice in listOf(ViewerNotation.MODERN, ViewerNotation.ALL)) {
            layout = layout.copy(viewerNotation = choice)
            compose.waitForIdle()
        }
        assertEquals("All pages shows the chant", listOf(CHANT, MODERN, CHANT), opened.map { it.first })
        assertEquals("only the file shown stays open", listOf(true, true, false), opened.map { it.second.closed })

        // The only one there is.
        opened.clear()
        shown = split.withNotes(chant = null)
        layout = layout.copy(viewerNotation = ViewerNotation.CHANT)
        compose.waitForIdle()
        compose.onNodeWithText("Modern").assertIsDisplayed()
        shown = split.withNotes(modern = null)
        layout = layout.copy(viewerNotation = ViewerNotation.MODERN)
        compose.waitForIdle()
        compose.onNodeWithText("Chant").assertIsDisplayed()
        assertEquals(MODERN, opened.first().first)
        assertEquals(CHANT, opened.last().first)
    }

    @Test
    fun aScoreWithNoNotationChoiceShowsTheChant() {
        // The choice was made in another score, and this one has no way to change it.
        layout = layout.copy(viewerNotation = ViewerNotation.MODERN)
        show(Fixture.viewer().withNotes())
        toggle()
        assertEquals(listOf(CHANT), opened.map { it.first })
    }

    @Test
    fun theNotationFileIsOpenOnlyWhileTheViewIsOn() {
        show(Fixture.viewer().withNotes())
        assertEquals(0, opened.size)
        toggle()
        assertEquals(1, opened.size)
        assertEquals(false, opened[0].second.closed)
        toggle()
        assertTrue(opened[0].second.closed)
        toggle()
        shown = null
        compose.waitForIdle()
        assertTrue("closed with the viewer", opened[1].second.closed)
    }

    @Test
    fun aMissingNotationFileFallsBackToThePdf() {
        show(inSet())
        press(Key.PageDown)
        for (failure in listOf(FileNotFoundException("not found"), IllegalStateException("PDF has no readable pages"))) {
            notation = { throw failure }
            toggle()
            assertPdf(2)
            compose.onNodeWithText("Line by line could not be opened").assertIsDisplayed()
            compose.onNodeWithText(failure.message!!, substring = true).assertDoesNotExist()
            menu()
            switch.assertIsOff()
            compose.onNodeWithText("Pages").performClick()
            compose.mainClock.advanceTimeBy(3000)
        }
    }

    @Test
    fun aBrokenPdfKeepsItsOwnError() {
        show(Fixture.viewer().withNotes()) { throw FileNotFoundException("Ave Maria.pdf is gone") }
        menu()
        switch.assertDoesNotExist()
        compose.onNodeWithText("Ave Maria.pdf is gone", substring = true).assertExists()
    }

    @Test
    fun leavingNotesKeepsThePdfPage() {
        show(Fixture.viewer().withNotes())
        repeat(2) { press(Key.PageDown) }
        assertPdf(3)
        toggle()
        repeat(2) { press(Key.PageDown) }
        toggle()
        assertPdf(3)
    }

    @Test
    fun theViewIsKeptAcrossARotation() {
        val restoration = StateRestorationTester(compose)
        show(Fixture.viewer().withNotes(), restoration)
        repeat(2) { press(Key.PageDown) }
        toggle()
        press(Key.PageDown)
        compose.onNodeWithContentDescription("Line 8 of 40").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription("Line 8 of 40").assertIsDisplayed()
        toggle()
        assertPdf(3)
    }

    @Test
    fun theBarNamesTheNotationWithoutAPageCount() {
        show(Fixture.viewer().withNotes())
        compose.onNodeWithText("1 / 6").assertIsDisplayed()
        toggle()
        compose.onNodeWithText("Chant").assertIsDisplayed()
        compose.onNodeWithText(" / ", substring = true).assertDoesNotExist()
    }

    @Test
    fun pageChoicesAreHiddenInNotes() {
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        toggle()
        menu()
        switch.assertIsOn()
        compose.onNode(hasText("Modern") and isSelectable()).assertIsDisplayed()
        for (group in listOf("Layout", "On screen", "Scale", "Pages", "Fit width")) compose.onNodeWithText(group).assertDoesNotExist()
    }

    /** Pixels of the sheet: beside the column, above a line's staff and between two lines. */
    @Test
    fun notesFollowThePageColours() {
        show(Fixture.viewer().withNotes())
        val page = { compose.onNodeWithContentDescription("Page 1 of 6").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] } }
        for (scheme in listOf(false, true)) {
            dark = scheme
            compose.waitForIdle()
            val paper = page()
            assertEquals(Color.White, paper)
            toggle()
            val top = compose.onNodeWithContentDescription("Line 3 of 40").fetchSemanticsNode().boundsInRoot
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            for (x in listOf(10, top.left.toInt() + 40, pixels.width - 10)) {
                for (y in listOf(-3, -1, 0, 1, 3)) assertEquals("dark=$scheme, $x, $y", paper, pixels[x, top.top.toInt() + y])
            }
            toggle()
        }
    }

    @Test
    fun drawingToolsAreOffInNotes() {
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))
        show(inSet().copy(overlay = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(0u, listOf(stroke), emptyList())))))
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithTag("page-0").performTouchInput { swipe(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.6f, height * 0.55f)) }
        compose.waitForIdle()
        toggle()

        assertLines()
        assertEquals(2, actions.filterIsInstance<Action.SaveOverlay>().single().overlay.pages.single().strokes.size)
        compose.onNodeWithText("Done").assertDoesNotExist()
        compose.onNodeWithContentDescription("Draw").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Hide drawings").assertDoesNotExist()
        compose.onNodeWithTag("drawings-0").assertDoesNotExist()

        toggle()
        compose.onNodeWithContentDescription("Draw").assertIsEnabled()
        compose.onNodeWithContentDescription("Hide drawings").assertIsDisplayed()
    }

    @Test
    fun previousAndNextPieceWorkInNotes() {
        val second = Fixture.rows[1].copy(itemId = "item-2")
        show(inSet().copy(hasNext = true, hasPrevious = true))
        toggle()
        compose.onNodeWithContentDescription("Next piece").performClick()
        compose.onNodeWithContentDescription("Previous piece").performClick()
        assertEquals(listOf<Action>(Action.ViewerNext, Action.ViewerPrevious), actions)
        // The next piece starts with its PDF, and so does the same score again in the set.
        for (row in listOf(second, Fixture.rows[0].copy(itemId = "item-3"))) {
            shown = inSet().copy(row = row, hasNext = true, hasPrevious = true)
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Line 2 of 40").assertDoesNotExist()
            toggle()
            assertLines()
        }
    }

    @Test
    fun turningPastTheLinesOpensTheNeighbouringPiece() {
        show(inSet().copy(hasNext = true, hasPrevious = true))
        toggle()
        press(Key.PageUp)
        assertEquals(listOf<Action>(Action.ViewerPrevious), actions)
        shown = inSet().copy(row = Fixture.rows[1].copy(itemId = "item-0"), hasNext = true)
        compose.waitForIdle()
        assertPdf(6)

        notation = { FakeLines(3) }
        toggle()
        repeat(2) { press(Key.PageDown) }
        assertEquals("the end comes first", 1, actions.size)
        press(Key.PageDown)
        assertEquals(Action.ViewerNext, actions.last())
    }

    private fun capture(window: String) {
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        toggle()
        for (choice in listOf(ViewerNotation.CHANT, ViewerNotation.MODERN)) {
            for (scheme in listOf(false, true)) {
                layout = layout.copy(viewerNotation = choice)
                dark = scheme
                compose.waitForIdle()
                captureScreenRoboImage("src/test/screenshots/viewer-lines-${choice.name.lowercase()}-$window${if (scheme) "-dark" else ""}.png")
            }
        }
        dark = false
        layout = layout.copy(viewerNotation = ViewerNotation.CHANT)
        compose.waitForIdle()
        menu()
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-lines-$window.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun lines_phone_screenshots() = capture("phone")

    @Test
    fun lines_tablet_screenshots() = capture("tablet")

    /** The switch under three notations, in the longest language at a large font. */
    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun lines_menu_phone_polish_screenshot() {
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        menu("Układ i rozmiar stron")
        compose.onNodeWithText("Widok nut").assertIsDisplayed().assertIsOff()
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-lines-phone-pl-fs13.png")
        dark = true
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-lines-phone-pl-fs13-dark.png")
    }
}
