package com.c2yz.notae.ui.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerBarNote
import com.c2yz.notae.core.ViewerNotes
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

private const val LINES = ".notae/notation/abc/modern.pdf"
private const val BARS = ".notae/notation/abc/modern.bars.json"

/** Notes on bars in Line by line: the Note button, a long press, the markers and the list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class BarNotesTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Viewer?>(null)
    private var dark by mutableStateOf(false)
    private val layout = Fixture.layout.copy(nativeNotation = true)

    // 40 lines (FakeLines): a heading, then lines k = 1..38 holding bars 2k-1 and 2k, then the words.
    private val barMap = "{\"lines\":[[]," +
        (1..38).joinToString(",") { k -> "[{\"bar\":${2 * k - 1},\"from\":0.05,\"to\":0.5},{\"bar\":${2 * k},\"from\":0.5,\"to\":0.95}]" } +
        ",[]]}"

    /** The bar map file's text by path; a path it lacks is not there. */
    private var files: Map<String, String> = mapOf(BARS to barMap)
    private val read = mutableListOf<String>()

    private val noteKey get() = Fixture.viewer().row.noteKey

    // 2025-12-17, noon UTC.
    private val modified = 1765972800000L

    private fun viewer(bars: String? = BARS, notes: List<ViewerBarNote> = emptyList()) =
        Fixture.viewer().copy(notes = ViewerNotes(listOf(listOf(LineFile(null, LINES, bars)))), barNotes = notes)

    private fun show(viewer: Viewer) {
        shown = viewer
        val content = @Composable {
            NotaeTheme(dark = dark) {
                shown?.let {
                    ViewerScreen(
                        it,
                        { action -> actions += action },
                        { _, path -> if (path.startsWith(".notae/")) FakeLines(40, 5) else FakePages(6) },
                        layout,
                    ) { _, path ->
                        read += path
                        files[path] ?: throw FileNotFoundException(path)
                    }
                }
            }
        }
        compose.setContent(content)
        compose.waitForIdle()
    }

    private val noteButton get() = compose.onNodeWithContentDescription("Note")

    private fun line(number: Int) = compose.onNodeWithContentDescription("Line $number of 40")

    private fun assertNoBarTools() {
        line(2).assertIsDisplayed()
        noteButton.assertDoesNotExist()
        compose.onNodeWithText("Notes · 0").assertDoesNotExist()
    }

    @Test
    fun withABarMapTheButtonsShow() {
        show(viewer())
        noteButton.assertIsDisplayed()
        compose.onNodeWithText("Notes · 0").assertIsDisplayed()
    }

    @Test
    fun anOldDrawingHasNoMapToRead() {
        show(viewer(bars = null))
        assertNoBarTools()
        assertTrue(read.isEmpty())
    }

    @Test
    fun aMissingBarMapIsNone() {
        files = emptyMap()
        show(viewer())
        assertNoBarTools()
        assertEquals(listOf(BARS), read)
    }

    @Test
    fun aBadBarMapIsNone() {
        files = mapOf(BARS to "not a bar map")
        show(viewer())
        assertNoBarTools()
    }

    @Test
    fun thePdfPagesHaveNoBarTools() {
        show(viewer())
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Line by line").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 1 of 6").assertIsDisplayed()
        noteButton.assertDoesNotExist()
        compose.onNodeWithText("Notes · 0").assertDoesNotExist()
    }

    @Test
    fun theNoteButtonThenATapOnABarWritesItsNote() {
        show(viewer())
        noteButton.performClick()
        compose.waitForIdle()
        line(2).performTouchInput { click(Offset(width * 0.75f, height / 2f)) }
        compose.waitForIdle()
        compose.onNodeWithText("Bar 2").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("Breathe here")
        compose.onNodeWithText("Save note").performClick()
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.SaveBarNote(noteKey, 2u, "Breathe here")), actions)
        compose.onNodeWithText("Bar 2").assertDoesNotExist()

        // One tap only: the next one is the page's again.
        line(2).performTouchInput { click(Offset(width * 0.75f, height / 2f)) }
        compose.waitForIdle()
        compose.onNodeWithText("Bar 2").assertDoesNotExist()
    }

    @Test
    fun aLongPressOnABarOpensItsNote() {
        show(viewer(notes = listOf(ViewerBarNote(3u, "Slower", modified))))
        line(3).performTouchInput { longClick(Offset(width * 0.25f, height / 2f)) }
        compose.waitForIdle()
        compose.onNodeWithText("Bar 3").assertIsDisplayed()
        compose.onNodeWithText("Slower").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bar 3").assertDoesNotExist()
        assertTrue(actions.isEmpty())
    }

    @Test
    fun aMarkerShowsTheNoteWithEditAndDelete() {
        show(viewer(notes = listOf(ViewerBarNote(3u, "Slower", modified), ViewerBarNote(4u, "Louder", modified))))
        compose.onNodeWithContentDescription("Note 2 on bar 4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Note 1 on bar 3").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bar 3").assertIsDisplayed()
        compose.onNodeWithText("Slower").assertIsDisplayed()
        compose.onNodeWithText("Dec 17, 2025").assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.DeleteBarNote(noteKey, 3u)), actions)

        compose.onNodeWithContentDescription("Note 1 on bar 3").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("Much slower")
        compose.onNodeWithText("Save note").performClick()
        compose.waitForIdle()
        assertEquals(Action.SaveBarNote(noteKey, 3u, "Much slower"), actions.last())
    }

    @Test
    fun theListBesideTheLinesGoesToABar() {
        show(viewer(notes = listOf(ViewerBarNote(3u, "Slower", modified), ViewerBarNote(70u, "Rit.", modified))))
        compose.onNodeWithText("Notes · 2").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close notes").assertIsDisplayed()
        compose.onNodeWithText("Bar 3").assertIsDisplayed()
        compose.onNodeWithText("Bar 70").performClick()
        compose.waitForIdle()
        line(36).assertIsDisplayed()
        compose.onNodeWithText("Bar 70").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun onAPhoneTheListIsASheetThatClosesOnAPick() {
        show(viewer(notes = listOf(ViewerBarNote(70u, "Rit.", modified))))
        noteButton.assertIsDisplayed()
        compose.onNodeWithText("Notes · 1").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close notes").assertDoesNotExist()
        compose.onNodeWithText("Bar 70").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bar 70").assertDoesNotExist()
        line(36).assertIsDisplayed()
    }

    /** Lets ripples and sheets settle, so a capture does not catch them part way. */
    private fun settle() {
        compose.mainClock.advanceTimeBy(2000)
        compose.waitForIdle()
    }

    private fun capture(window: String) {
        show(viewer(notes = listOf(ViewerBarNote(2u, "Breathe here", modified), ViewerBarNote(3u, "Slower", modified))))
        for (scheme in listOf(false, true)) {
            dark = scheme
            compose.waitForIdle()
            val suffix = if (scheme) "-dark" else ""
            captureScreenRoboImage("src/test/screenshots/viewer-bar-notes-$window$suffix.png")
            compose.onNodeWithContentDescription("Note 2 on bar 3").performClick()
            settle()
            captureScreenRoboImage("src/test/screenshots/viewer-bar-note-popup-$window$suffix.png")
            compose.onNodeWithText("Edit").performClick()
            settle()
            captureScreenRoboImage("src/test/screenshots/viewer-bar-note-sheet-$window$suffix.png")
            compose.onNodeWithText("Cancel").performClick()
            compose.onNodeWithText("Notes · 2").performClick()
            settle()
            captureScreenRoboImage("src/test/screenshots/viewer-bar-notes-list-$window$suffix.png")
            if (window == "tablet") compose.onNodeWithContentDescription("Close notes").performClick()
            else compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun bar_notes_phone_screenshots() = capture("phone")

    @Test
    fun bar_notes_tablet_screenshots() = capture("tablet")
}
