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
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.PageSpan
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import com.c2yz.notae.core.VersionChoice
import com.c2yz.notae.core.VersionName
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerNotes
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerVersion
import com.c2yz.notae.platform.PageSource
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.FileNotFoundException
import kotlinx.coroutines.CompletableDeferred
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
    private var ink = Color.Unspecified
    private var paper = Color.Unspecified
    private var raised = Color.Unspecified

    /** The notation files opened, in order. */
    private val opened = mutableListOf<Pair<String, FakeLines>>()
    private var notation: (path: String) -> FakeLines? = { null }

    /** What opening the file at a path waits for. */
    private var hold: suspend (path: String) -> Unit = {}

    private var pdf: () -> PageSource = { FakePages(6) }

    /** [viewer] over a six-page PDF. A notation file is [notation]'s, or 40 lines. The theme's colours land in [ink] and [paper]. */
    private fun show(viewer: Viewer, restoration: StateRestorationTester? = null, pdf: () -> PageSource = { FakePages(6) }) {
        shown = viewer
        this.pdf = pdf
        val content = @Composable {
            NotaeTheme(dark = dark) {
                ink = NotaeTheme.colors.foreground
                paper = NotaeTheme.colors.background
                raised = NotaeTheme.colors.dialog
                shown?.let {
                    ViewerScreen(it, { action -> actions += action }, { _, path ->
                        hold(path)
                        if (path.startsWith(".notae/")) {
                            (notation(path) ?: FakeLines(40, if (path.contains("chant")) 4 else 5, drawnWidth(path))).also { lines -> opened += path to lines }
                        } else {
                            this.pdf()
                        }
                    }, layout)
                }
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
        compose.waitForIdle()
    }

    /** As the core gives them: the chant's for version 1 and the modern's for version 2, or the only one for version 1. */
    private fun Viewer.withNotes(chant: String? = CHANT, modern: String? = MODERN) =
        copy(notes = ViewerNotes(listOfNotNull(chant, modern).map { listOf(LineFile(null, it, null, firstPage(it))) }))

    private fun widths(kind: String) = listOf(60u, 120u, 180u, 270u).map { LineFile(it, ".notae/notation/abc/$kind-$it.pdf", null, firstPage(kind) + it * 100_000u) }

    /** The page number of a drawing's first line, as the core gives it. */
    private fun firstPage(kind: String) = if (kind.contains("chant")) 200_000_000u else 400_000_000u

    private fun Viewer.withWidths() = copy(notes = ViewerNotes(listOf(widths("chant"), widths("modern"))))

    /** Points for [mm] millimetres. */
    private fun points(mm: Float) = mm * 72f / 25.4f

    /** A drawing's page as `notae build` makes it: its width and 3.5 mm on each side; 400 points for an old one. */
    private fun drawnWidth(path: String) = Regex("-(\\d+)\\.pdf$").find(path)?.let { points(it.groupValues[1].toFloat() + 7f) } ?: 400f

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
    fun notesToggleShowsWhenTheFileExistsOrThereIsNoNotationAtAll() {
        show(Fixture.viewer().withNotes())
        menu()
        switch.assertIsDisplayed().assertIsOff().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        // This score has no versions: the switch stands alone.
        compose.onNodeWithText("Version").assertDoesNotExist()
        compose.onNodeWithText("Pages").performClick()

        for (none in listOf(null, ViewerNotes(emptyList()))) {
            shown = Fixture.viewer().copy(notes = none)
            compose.waitForIdle()
            menu()
            compose.onNodeWithText("Layout").assertIsDisplayed()
            // Without notation it shows the pages as one column instead.
            switch.assertIsDisplayed().assertIsOff()
            compose.onNodeWithText("Pages").performClick()
        }
        assertEquals(emptyList<String>(), opened.map { it.first })
    }

    @Test
    fun allPagesShowEveryVersionsLinesOneAfterAnother() {
        val split = Fixture.viewer().copy(modernFromPage = 3u)
        show(split.withNotes())
        toggle()
        assertLines()
        for (choice in listOf(VersionChoice.Named("Modern"), VersionChoice.All)) {
            layout = layout.copy(viewerVersion = choice)
            compose.waitForIdle()
        }
        assertEquals("All pages shows both", listOf(CHANT, MODERN, CHANT, MODERN), opened.map { it.first })
        assertEquals("only the files shown stay open", listOf(true, true, false, false), opened.map { it.second.closed })
        compose.onNodeWithContentDescription("Line 2 of 80").assertIsDisplayed()

        // The only one there is stands for the first version alone; the second shows its pages.
        opened.clear()
        shown = split.withNotes(chant = null)
        layout = layout.copy(viewerVersion = VersionChoice.Named("Chant"))
        compose.waitForIdle()
        compose.onNodeWithText("Chant").assertIsDisplayed()
        assertLines()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        compose.onNodeWithText("Modern").assertIsDisplayed()
        assertVersionPdf(4)
        assertEquals(listOf(MODERN), opened.map { it.first })
    }

    /** Page 1 of a version's [count] pages, not the lines. */
    private fun assertVersionPdf(count: Int) {
        compose.onNodeWithContentDescription("Line 2 of 40").assertDoesNotExist()
        compose.onNodeWithContentDescription("Page 1 of $count").assertIsDisplayed()
    }

    private fun versions(vararg names: String) = Fixture.viewer().copy(versions = names.map { ViewerVersion(VersionName.Named(it), listOf(PageSpan(1u, 6u))) })

    @Test
    fun theLibrarysVersionsShowTheChantFirstTheModernSecondAndTheRestTheirPages() {
        show(versions("Chorał", "Współczesny", "Skan").withNotes())
        toggle()
        assertLines()
        for (name in listOf("Współczesny", "Skan")) {
            layout = layout.copy(viewerVersion = VersionChoice.Named(name))
            compose.waitForIdle()
            compose.onNodeWithText(name).assertIsDisplayed()
        }
        assertVersionPdf(6)
        layout = layout.copy(viewerVersion = VersionChoice.All)
        compose.waitForIdle()
        compose.onNodeWithText("All pages").assertIsDisplayed()
        compose.onNodeWithContentDescription("Line 2 of 80").assertIsDisplayed()
        assertEquals(listOf(CHANT, MODERN, CHANT, MODERN), opened.map { it.first })
        assertTrue("only the files shown stay open", opened.dropLast(2).all { it.second.closed })
    }

    /** #132: the scan of a score drawn once shows its pages, also with Native notation on. */
    @Test
    fun aScanShowsItsPagesNotTheDrawingOfAnotherVersion() {
        layout = layout.copy(nativeNotation = true, viewerVersion = VersionChoice.Named("Skan"))
        show(inSet().copy(versions = listOf("Cyfrowa", "Skan").map { ViewerVersion(VersionName.Named(it), listOf(PageSpan(1u, 6u))) }).withNotes(modern = null))
        assertVersionPdf(6)
        assertEquals(emptyList<String>(), opened.map { it.first })
        menu()
        switch.assertDoesNotExist()
        compose.onNodeWithText("Pages").performClick()
        // Drawing on the scan says nothing about the lines.
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Drawing is on the PDF, so it is shown").assertDoesNotExist()
        compose.onNode(drawingDone).assertIsDisplayed()

        layout = layout.copy(viewerVersion = VersionChoice.Named("Cyfrowa"))
        compose.waitForIdle()
        assertEquals("not while drawing", emptyList<String>(), opened.map { it.first })
    }

    private fun segment(text: String) = compose.onNode(hasText(text) and isSelectable())

    @Test
    fun theVersionGroupStaysInTheLineByLineView() {
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        toggle()
        menu()
        compose.onNodeWithText("Version").assertIsDisplayed()
        segment("Chant").assertIsSelected()
        segment("All pages").assertIsNotSelected()
        segment("Modern").assertIsNotSelected().performClick()
        assertEquals(listOf<Action>(Action.SetViewerVersion(VersionChoice.Named("Modern"))), actions)
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        assertEquals(listOf(CHANT, MODERN), opened.map { it.first })
        menu()
        segment("Modern").assertIsSelected()
    }

    @Test
    fun withoutVersionsTheLinesAreTheChantsWithNoChoice() {
        show(Fixture.viewer().withNotes())
        toggle()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        assertLines()
        assertEquals(listOf(CHANT), opened.map { it.first })

        shown = Fixture.viewer().withNotes(chant = null)
        compose.waitForIdle()
        assertLines()
        assertEquals(MODERN, opened.last().first)
        menu()
        switch.assertIsOn()
        compose.onNodeWithText("Version").assertDoesNotExist()
    }

    private val failedCue get() = compose.onNodeWithText("Line by line could not be opened")

    @Test
    fun aFailureOfAFileNoLongerWantedChangesNothing() {
        val missing = CompletableDeferred<Unit>()
        hold = { if (it == CHANT) missing.await() }
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        toggle()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        assertLines()
        missing.completeExceptionally(FileNotFoundException("not found"))
        compose.waitForIdle()
        assertLines()
        failedCue.assertDoesNotExist()
        menu()
        switch.assertIsOn()
    }

    @Test
    fun aFileThatFailsAfterNextSaysNothing() {
        val broken = CompletableDeferred<Unit>()
        hold = { if (it == CHANT) broken.await() }
        show(inSet().copy(hasNext = true))
        toggle()
        compose.onNodeWithContentDescription("Next piece").performClick()
        shown = inSet().copy(row = Fixture.rows[1].copy(itemId = "item-2"))
        compose.waitForIdle()
        broken.completeExceptionally(IllegalStateException("PDF has no readable pages"))
        compose.waitForIdle()
        failedCue.assertDoesNotExist()
        assertPdf(1)
    }

    @Test
    fun aFileThatFailsAfterSwitchingOffSaysNothing() {
        val broken = CompletableDeferred<Unit>()
        hold = { if (it == CHANT) broken.await() }
        show(Fixture.viewer().withNotes())
        repeat(2) { toggle() }
        broken.completeExceptionally(IllegalStateException("PDF has no readable pages"))
        compose.waitForIdle()
        failedCue.assertDoesNotExist()
        assertPdf(1)
    }

    /** The file arrives and the viewer moves on before either is drawn. */
    @Test
    fun aFileOpenedAsTheViewerMovesOnIsClosed() {
        var gate = CompletableDeferred<Unit>()
        hold = { if (it == CHANT) gate.await() }
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        toggle()
        compose.runOnIdle {
            gate.complete(Unit)
            layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        }
        compose.waitForIdle()
        assertEquals(listOf(CHANT to true, MODERN to false), opened.map { it.first to it.second.closed })

        gate = CompletableDeferred()
        hold = { if (it.endsWith("Gloria.pdf")) gate.await() }
        val pdfs = mutableListOf<FakePages>()
        val late = FakePages(6)
        pdf = { late.also { pdfs += it } }
        shown = Fixture.viewer(Fixture.rows[1].copy(relativePath = "Gloria.pdf"))
        compose.waitForIdle()
        compose.runOnIdle {
            gate.complete(Unit)
            shown = Fixture.viewer(Fixture.rows[2])
            pdf = { FakePages(6) }
        }
        compose.waitForIdle()
        assertEquals(1, pdfs.size)
        assertTrue("the PDF is closed too", late.closed)
    }

    /** Draw while the lines open again after a rotation: the lines do not come over the drawing. */
    @Test
    fun drawingWinsOverLinesStillOpeningAfterARotation() {
        val restoration = StateRestorationTester(compose)
        show(inSet(), restoration)
        toggle()
        val gates = listOf(CompletableDeferred<Unit>(), CompletableDeferred())
        hold = { gates[if (it == CHANT) 1 else 0].await() }
        restoration.emulateSavedInstanceStateRestore()
        for (gate in gates) {
            gate.complete(Unit)
            compose.waitForIdle()
            if (gate === gates[0]) compose.onNodeWithContentDescription("Draw").performClick()
        }
        compose.waitForIdle()
        assertPdf(1)
        compose.onNode(drawingDone).assertIsDisplayed()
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

    /** With no page sets and no split, every notation shows the same whole PDF. */
    @Test
    fun anotherNotationInNotesKeepsThePdfPage() {
        show(Fixture.viewer().withNotes())
        repeat(2) { press(Key.PageDown) }
        toggle()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        assertLines()
        toggle()
        assertPdf(3)
    }

    @Test
    fun anotherNotationInNotesKeepsThePdfPageAcrossARotation() {
        val restoration = StateRestorationTester(compose)
        show(Fixture.viewer().withNotes(), restoration)
        repeat(2) { press(Key.PageDown) }
        toggle()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        assertLines()
        restoration.emulateSavedInstanceStateRestore()
        assertLines()
        toggle()
        assertPdf(3)
    }

    @Test
    fun anotherNotationInNotesStartsASplitScoreAgain() {
        show(Fixture.viewer().copy(modernFromPage = 4u).withNotes())
        repeat(2) { press(Key.PageDown) }
        compose.onNodeWithContentDescription("Page 3 of 3").assertIsDisplayed()
        toggle()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        toggle()
        compose.onNodeWithContentDescription("Page 1 of 3").assertIsDisplayed()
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
    fun theBarNamesTheVersionWithoutAPageCount() {
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        compose.onNodeWithText("1 / 2", substring = true).assertIsDisplayed()
        toggle()
        compose.onNodeWithText("Chant").assertIsDisplayed()
        compose.onNodeWithText(" / ", substring = true).assertDoesNotExist()

        // Without versions there is nothing to name.
        shown = Fixture.viewer(Fixture.rows[1]).withNotes()
        compose.waitForIdle()
        toggle()
        assertLines()
        compose.onNodeWithText("Chant").assertDoesNotExist()
    }

    @Test
    fun pageChoicesAreHiddenInNotes() {
        show(Fixture.viewer().copy(modernFromPage = 3u).withNotes())
        toggle()
        menu()
        switch.assertIsOn()
        segment("Modern").assertIsDisplayed()
        for (group in listOf("Layout", "On screen", "Scale", "Pages", "Fit width")) compose.onNodeWithText(group).assertDoesNotExist()
    }

    /**
     * The lines are in the app's colours: the background beside the column, above a line's staff and between two lines,
     * and the text colour on a note. The PDF stays on white.
     */
    @Test
    fun notesAreInTheAppsColours() {
        show(Fixture.viewer().withNotes())
        val page = { compose.onNodeWithContentDescription("Page 1 of 6").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] } }
        for (scheme in listOf(false, true)) {
            dark = scheme
            compose.waitForIdle()
            assertEquals(Color.White, page())
            toggle()
            val top = compose.onNodeWithContentDescription("Line 3 of 40").fetchSemanticsNode().boundsInRoot
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            for (x in listOf(10, top.left.toInt() + 40, pixels.width - 10)) {
                for (y in listOf(-3, -1, 0, 1, 3)) assertColour("dark=$scheme, $x, $y", paper, pixels[x, top.top.toInt() + y])
            }
            // A note of line 3 (index 2): 5 by 4 points from (20, 12), 1800 px for 400 points.
            assertColour("dark=$scheme, a note", ink, pixels[(top.left + 22.5f * 4.5f).toInt(), (top.top + 14f * 4.5f).toInt()])
            toggle()
        }
    }

    /** White background, in the dark theme: black on white across the window, beside the lines too. */
    @Test
    fun notesAreBlackOnWhiteWithTheWhiteBackground() {
        layout = layout.copy(whitePaper = true)
        show(Fixture.viewer().withNotes())
        toggle()
        for (scheme in listOf(true)) {
            dark = scheme
            compose.waitForIdle()
            val top = compose.onNodeWithContentDescription("Line 3 of 40").fetchSemanticsNode().boundsInRoot
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            for (x in listOf(10, top.left.toInt() + 40, pixels.width - 10)) assertColour("dark=$scheme, $x", Color.White, pixels[x, top.top.toInt() + 1])
            assertColour("dark=$scheme, a note", Color.Black, pixels[(top.left + 22.5f * 4.5f).toInt(), (top.top + 14f * 4.5f).toInt()])
        }
        captureScreenRoboImage("src/test/screenshots/viewer-lines-white-tablet-dark.png")
    }

    /**
     * #199: White background is paper-white notes in the dark theme. In the light theme the switch is not offered and a
     * stored White background is ignored: the app's background with the notes in its text colour.
     */
    @Test
    fun theWhiteBackgroundIsOnlyForTheDarkTheme() {
        layout = layout.copy(whitePaper = true)
        show(Fixture.viewer().withNotes())
        toggle()
        val beside = {
            val top = compose.onNodeWithContentDescription("Line 3 of 40").fetchSemanticsNode().boundsInRoot
            compose.onRoot().captureToImage().toPixelMap().let { it[10, top.top.toInt() + 1] }
        }
        assertColour("light: the app's background", paper, beside())
        menu()
        compose.onNodeWithText("White background").assertDoesNotExist()
        dark = true
        compose.waitForIdle()
        compose.onNodeWithText("White background").assertIsDisplayed().assertIsOn()
        dark = false
        compose.waitForIdle()
        compose.onNodeWithText("White background").assertDoesNotExist()
    }

    @Test
    fun theWhiteBackgroundSwitchIsInTheLineViewsMenuAndIsKept() {
        dark = true
        show(Fixture.viewer().withNotes())
        val white = compose.onNodeWithText("White background")
        menu()
        white.assertDoesNotExist()
        switch.performClick()
        compose.waitForIdle()
        menu()
        white.assertIsDisplayed().assertIsOff().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf<Action>(Action.SetWhitePaper(true)), actions)
        layout = layout.copy(whitePaper = true)
        compose.waitForIdle()
        menu()
        white.assertIsOn().performClick()
        assertEquals(Action.SetWhitePaper(false), actions.last())
    }

    private fun assertColour(message: String, expected: Color, actual: Color) {
        for ((e, a) in listOf(expected.red to actual.red, expected.green to actual.green, expected.blue to actual.blue)) {
            assertEquals("$message: $expected, not $actual", e, a, 2f / 255f)
        }
    }

    /**
     * #199: at the default 65 %, lyrics of 11 pt are 16 dp, the app's body text. 1280 dp less 24 dp a side is 196 mm, 300
     * mm at 65 %: the 270 mm lines, 175 mm across, centred, not stretched to the window.
     */
    @Test
    fun theDefaultSizeTakesTheWidestDrawingThatFitsAndCentresIt() {
        show(Fixture.viewer().withWidths())
        toggle()
        assertEquals(listOf(".notae/notation/abc/chant-270.pdf"), opened.map { it.first })
        val line = compose.onNodeWithContentDescription("Line 2 of 40").getUnclippedBoundsInRoot()
        assertEquals("277 mm of page at 65 %", 277f * 0.65f / 0.15875f, line.right.value - line.left.value, 0.5f)
        assertEquals("centred", 1280f - line.right.value, line.left.value, 0.5f)
    }

    /** #199: the View menu's notation size steps the notes about a fifth at a time, through the drawings, and is kept. */
    @Test
    fun theNotationSizeStepsThroughTheDrawingsAndIsKept() {
        show(Fixture.viewer().withWidths())
        menu()
        compose.onNodeWithText("Notation size").assertDoesNotExist()
        switch.performClick()
        compose.waitForIdle()
        menu()
        compose.onNodeWithText("Notation size").assertIsDisplayed()
        compose.onNodeWithText("65%").assertIsDisplayed()
        compose.onNodeWithContentDescription("Larger notation").assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(Action.SetNotationSize(80u), actions.last())
        compose.onNodeWithText("80%").assertIsDisplayed()
        assertEquals("196 mm at 80 % is 245 mm: the 180 mm lines", ".notae/notation/abc/chant-180.pdf", opened.last().first)
        compose.onNodeWithContentDescription("Smaller notation").performClick()
        compose.waitForIdle()
        assertEquals(Action.SetNotationSize(65u), actions.last())
        assertEquals(".notae/notation/abc/chant-270.pdf", opened.last().first)

        // At the ends.
        layout = layout.copy(notationSize = 25u)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Smaller notation").assertIsNotEnabled()
        layout = layout.copy(notationSize = 170u)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Larger notation").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Smaller notation").assertIsEnabled()
    }

    /** #199: on a phone the narrowest drawing at a big size fills the window, so it is not offered bigger. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun noLargerOnceTheLinesFillTheRoom() {
        layout = layout.copy(notationSize = 140u)
        show(Fixture.viewer().withWidths())
        toggle()
        val line = compose.onNodeWithContentDescription("Line 2 of 40").getUnclippedBoundsInRoot()
        assertEquals("the whole chant page, 67 mm, across the window", 360f, line.right.value - line.left.value, 0.5f)
        menu()
        compose.onNodeWithText("85%").assertIsDisplayed()
        compose.onNodeWithContentDescription("Larger notation").assertIsNotEnabled()
    }

    /** #131: a drawing whose lines did not break is not used: the next width that fits is, else the PDF. */
    @Test
    fun aDrawingMuchWiderThanItsWidthIsNotUsed() {
        layout = layout.copy(notationSize = 100u)
        notation = { path -> if (path.endsWith("-180.pdf")) FakeLines(40, width = points(400f)) else null }
        show(Fixture.viewer().withWidths())
        toggle()
        assertEquals(listOf(".notae/notation/abc/chant-180.pdf", ".notae/notation/abc/chant-120.pdf"), opened.map { it.first })
        assertEquals("only the one shown stays open", listOf(true, false), opened.map { it.second.closed })
        assertLines()

        opened.clear()
        notation = { FakeLines(40, width = points(1470f)) }
        shown = Fixture.viewer(Fixture.rows[1]).withWidths()
        compose.waitForIdle()
        toggle()
        assertEquals(listOf(180, 120, 60, 270).map { ".notae/notation/abc/chant-$it.pdf" }, opened.map { it.first })
        assertTrue("none stays open", opened.all { it.second.closed })
        assertPdf(1)
        menu()
        switch.assertDoesNotExist()
    }

    /**
     * #133: a page wider than the lines it was drawn for keeps them where they are drawn, on its left, at the size
     * chosen; a page wider than the window starts at its left edge and the rest is to the right, to be panned to.
     */
    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun aPageWiderThanItsLinesKeepsTheirSize() {
        notation = { path -> if (path.endsWith("-180.pdf")) FakeLines(40, width = points(200f)) else null }
        show(Fixture.viewer().withWidths())
        toggle()
        assertEquals("752 dp of room is 184 mm at 65 %", listOf(".notae/notation/abc/chant-180.pdf"), opened.map { it.first })
        val line = compose.onNodeWithContentDescription("Line 2 of 40").getUnclippedBoundsInRoot()
        assertEquals(0f, line.left.value, 0.5f)
        assertEquals("the 200 mm page at 65 %", 200f * 0.65f / 0.15875f, line.right.value, 1f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun aPhoneTakesTheNarrowestDrawing() {
        show(Fixture.viewer().copy(modernFromPage = 3u).withWidths())
        toggle()
        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        assertEquals(listOf(".notae/notation/abc/chant-60.pdf", ".notae/notation/abc/modern-60.pdf"), opened.map { it.first })
    }

    @Test
    fun pinchingInTakesANarrowerDrawingAtTheSamePlace() {
        layout = layout.copy(notationSize = 100u)
        notation = { path -> FakeLines(if (path.endsWith("-120.pdf")) 80 else 40, width = drawnWidth(path)) }
        show(Fixture.viewer().withWidths())
        toggle()
        press(Key.MoveEnd)
        compose.onRoot().performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(70f, 0f), center + Offset(50f, 0f), center + Offset(70f, 0f))
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        assertEquals(listOf(".notae/notation/abc/chant-180.pdf", ".notae/notation/abc/chant-120.pdf"), opened.map { it.first })
        assertEquals("only the one shown stays open", listOf(true, false), opened.map { it.second.closed })
        compose.onNodeWithContentDescription("Line 79 of 80").assertIsDisplayed()
        val line = compose.onNodeWithContentDescription("Line 79 of 80").getUnclippedBoundsInRoot()
        assertEquals("centred again", 1280f - line.right.value, line.left.value, 0.5f)
        assertTrue("within the side margins: $line", line.left.value >= 24f - 3.5f / 0.15875f * 1.3f)

        // Pinched out again, the wider drawing comes back.
        compose.onRoot().performTouchInput {
            pinch(center - Offset(80f, 0f), center - Offset(20f, 0f), center + Offset(80f, 0f), center + Offset(20f, 0f))
        }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        assertTrue("a wider drawing: ${opened.last().first}", opened.last().first.endsWith("-180.pdf") || opened.last().first.endsWith("-270.pdf"))
    }

    @Test
    fun theSettingOpensScoresLineByLineAndTheSwitchTurnsItOffForOne() {
        layout = layout.copy(nativeNotation = true)
        show(Fixture.viewer().withNotes())
        assertLines()
        toggle()
        assertPdf(1)
        assertEquals("not stored", emptyList<Action>(), actions)

        shown = Fixture.viewer(Fixture.rows[1]).withNotes()
        compose.waitForIdle()
        assertLines()
        // A score without native notation shows its PDF's pages, in one column.
        shown = Fixture.viewer(Fixture.rows[2])
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Page 1 of 6").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Page 1 of 6").assertIsDisplayed()
    }

    private val drawnOn = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(0u, listOf(Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))), emptyList())))

    @Test
    fun handDrawingsOpenThePdfAndSaySo() {
        layout = layout.copy(nativeNotation = true)
        show(inSet().copy(overlay = drawnOn))
        assertPdf(1)
        compose.onNodeWithTag("drawings-0").assertExists()
        // After the piece's cue.
        compose.onNodeWithText("1 of 2 · ${Fixture.rows[0].title}").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2500)
        compose.onNodeWithText("This score has hand drawings, so it opens as the PDF").assertIsDisplayed()
        assertEquals(emptyList<String>(), opened.map { it.first })

        // Drawings all erased are none.
        shown = inSet().copy(row = Fixture.rows[0].copy(itemId = "item-2"), overlay = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(0u, emptyList(), emptyList()))))
        compose.waitForIdle()
        assertLines()
    }

    /** Draw keeps the lines on screen, and what is drawn is kept with its line. */
    @Test
    fun drawInTheLineViewDrawsOnTheLines() {
        show(inSet())
        toggle()
        compose.onNodeWithContentDescription("Draw").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertLines()
        compose.onNode(drawingDone).assertIsDisplayed()
        compose.onNodeWithText("Drawing is on the PDF, so it is shown").assertDoesNotExist()
        compose.onNodeWithTag("page-200000002").performTouchInput { swipe(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.6f, height * 0.6f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("drawings-200000002").assertExists()
        compose.onNode(drawingDone).performClick()
        val saved = actions.filterIsInstance<Action.SaveScoreOverlay>().single().overlay
        assertEquals(200_000_002u, saved.pages.single().page)

        // Saved, they show on the lines, with the bar's Hide drawings.
        shown = inSet().copy(overlay = saved)
        compose.waitForIdle()
        assertLines()
        compose.onNodeWithTag("drawings-200000002").assertExists()
        compose.onNodeWithContentDescription("Hide drawings").performClick()
        compose.onNodeWithTag("drawings-200000002").assertDoesNotExist()
    }

    /** Marks on lines do not send the score to its PDF. */
    @Test
    fun marksOnLinesOpenLineByLine() {
        layout = layout.copy(nativeNotation = true)
        show(inSet().copy(overlay = drawnOn.copy(pages = drawnOn.pages.map { it.copy(page = 200_000_001u) })))
        assertLines()
        compose.onNodeWithTag("drawings-200000001").assertExists()
    }

    /** #137: the cue is a raised card in the app's colours, so it reads on the white page in light and dark. */
    @Test
    fun theDrawCueReadsOnTheWhitePage() {
        // Drawing starts on the PDF while the lines are still opening.
        val opening = CompletableDeferred<Unit>()
        hold = { if (it == CHANT) opening.await() }
        show(inSet())
        for (scheme in listOf(false, true)) {
            dark = scheme
            compose.waitForIdle()
            toggle()
            compose.onNodeWithContentDescription("Draw").performClick()
            compose.waitForIdle()
            val cue = compose.onNodeWithText("Drawing is on the PDF, so it is shown").captureToImage().toPixelMap()
            assertColour("dark=$scheme", raised, cue[cue.width / 2, 2])
            compose.onNode(drawingDone).performClick()
            compose.mainClock.advanceTimeBy(3000)
        }
        opening.complete(Unit)
    }

    @Test
    fun drawingsOnThePdfAreNotOnTheLines() {
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))
        show(inSet().copy(overlay = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(0u, listOf(stroke), emptyList())))))
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithTag("page-0").performTouchInput { swipe(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.6f, height * 0.55f)) }
        compose.waitForIdle()
        toggle()

        assertLines()
        assertEquals(2, actions.filterIsInstance<Action.SaveScoreOverlay>().single().overlay.pages.single().strokes.size)
        compose.onNode(drawingDone).assertDoesNotExist()
        compose.onNodeWithContentDescription("Hide drawings").assertDoesNotExist()
        compose.onNodeWithTag("drawings-0").assertDoesNotExist()

        toggle()
        compose.onNodeWithContentDescription("Draw").assertIsEnabled()
        compose.onNodeWithContentDescription("Hide drawings").assertIsDisplayed()
    }

    @Test
    fun drawingsOnTheLinesAreNotOnThePdf() {
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))
        val onLine = PageOverlay(200_000_000u, listOf(stroke), emptyList())
        show(inSet().copy(overlay = Overlay(Fixture.rows[0].noteKey, listOf(onLine))))
        compose.onNodeWithContentDescription("Draw").assertIsEnabled()
        compose.onNodeWithContentDescription("Hide drawings").assertDoesNotExist()
        toggle()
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
        for (name in listOf("Chant", "Modern")) {
            for (scheme in listOf(false, true)) {
                layout = layout.copy(viewerVersion = VersionChoice.Named(name))
                dark = scheme
                compose.waitForIdle()
                captureScreenRoboImage("src/test/screenshots/viewer-lines-${name.lowercase()}-$window${if (scheme) "-dark" else ""}.png")
            }
        }
        dark = false
        layout = layout.copy(viewerVersion = VersionChoice.Named("Chant"))
        compose.waitForIdle()
        menu()
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-lines-$window.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun lines_phone_screenshots() = capture("phone")

    @Test
    fun lines_tablet_screenshots() = capture("tablet")

    /** The switch under three version choices, in the longest language at a large font. */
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
