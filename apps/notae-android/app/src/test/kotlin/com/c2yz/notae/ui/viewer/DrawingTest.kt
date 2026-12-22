package com.c2yz.notae.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Done on the drawing toolbar: a ✓, or the word where a wide window has room for it. */
internal val drawingDone = hasText("Done") or hasContentDescription("Done")

/** Drawing in the viewer: the tools, where touches go, and saving on the score or, "In this set only", on the set item. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h1280dp-xhdpi")
class DrawingTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Viewer?>(null)

    private fun show(viewer: Viewer, stylusSeen: Boolean = false) {
        shown = viewer
        compose.setContent {
            NotaeTheme { shown?.let { ViewerScreen(it, { action -> actions += action }, { _, _ -> FakePages(3) }, Fixture.layout.copy(stylusSeen = stylusSeen)) } }
        }
        compose.waitForIdle()
    }

    private fun inSet(overlay: Overlay? = null, setOnly: Boolean = false) =
        Fixture.viewer(Fixture.rows[0].copy(itemId = "item-1"), setId = "palm").copy(overlay = overlay, overlaySetOnly = setOnly)

    /** The marks saved on the score, as the actions carry them. */
    private fun scoreSaves() = actions.filterIsInstance<Action.SaveScoreOverlay>()

    private val drawn = Overlay(
        Fixture.rows[0].noteKey,
        listOf(PageOverlay(0u, listOf(Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))), emptyList())),
    )

    /** The "In this set only" switch, in the ⋮ on this window. */
    private fun setOnly(): SemanticsNodeInteraction {
        if (compose.onAllNodesWithText("In this set only").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription("More options").performClick()
        }
        return compose.onNodeWithText("In this set only")
    }

    /** A line across the middle of page 1. */
    private fun drawLine() {
        compose.onNodeWithTag("page-0").performTouchInput { swipe(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.6f, height * 0.55f)) }
        compose.waitForIdle()
    }

    @Test
    fun draw_available_outside_sets() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Draw").assertIsDisplayed()
        shown = inSet()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Draw").assertIsDisplayed()
    }

    @Test
    fun save_outside_set_dispatches_save_score_overlay() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        compose.onNode(drawingDone).performClick()

        val save = scoreSaves().single()
        assertEquals(Fixture.rows[0].noteKey, save.noteKey)
        assertEquals(1, save.overlay.pages.single().strokes.size)
        assertTrue(actions.none { it is Action.SaveOverlay })
    }

    @Test
    fun in_set_saves_to_score_by_default() {
        show(inSet(drawn))
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        compose.onNode(drawingDone).performClick()

        val save = scoreSaves().single()
        assertEquals(Fixture.rows[0].noteKey, save.noteKey)
        assertEquals("the score's marks and the new line", 2, save.overlay.pages.single().strokes.size)
        assertTrue(actions.none { it is Action.SaveOverlay || it is Action.SetOverlaySetOnly })
    }

    @Test
    fun set_only_switch_on_copies_marks_to_item() {
        show(inSet(drawn))
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        setOnly().assertIsOff().performClick()

        val copy = actions.filterIsInstance<Action.SaveOverlay>().single()
        assertEquals("palm", copy.setId)
        assertEquals("item-1", copy.itemId)
        assertEquals("the marks on screen, the new line too", 2, copy.overlay.pages.single().strokes.size)
        // The core answers: the item's own marks, set-only.
        shown = inSet(copy.overlay, setOnly = true)
        compose.waitForIdle()
        setOnly().assertIsOn()
        drawLine()
        compose.onNode(drawingDone).performClick()

        val saves = actions.filterIsInstance<Action.SaveOverlay>()
        assertEquals("later lines go to the item", 2, saves.size)
        assertEquals(3, saves.last().overlay.pages.single().strokes.size)
        assertEquals("only the line drawn before the switch went on the score: $actions", 1, scoreSaves().size)
    }

    /** Lines not yet saved with Done go where they were drawn before the switch moves the marks (device check #1). */
    @Test
    fun unsaved_lines_are_saved_where_drawn_before_the_switch_moves() {
        show(inSet(drawn))
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        setOnly().assertIsOff().performClick()

        val first = actions.indexOfFirst { it is Action.SaveScoreOverlay }
        assertTrue("the line drawn on the score is saved on the score: $actions", first >= 0)
        assertEquals(2, scoreSaves().single().overlay.pages.single().strokes.size)
        assertTrue("before the item takes its copy", first < actions.indexOfFirst { it is Action.SaveOverlay })

        // The core answers: the item's own marks, set-only. A line drawn there, then the switch off and confirmed.
        shown = inSet(actions.filterIsInstance<Action.SaveOverlay>().single().overlay, setOnly = true)
        compose.waitForIdle()
        drawLine()
        setOnly().assertIsOn().performClick()
        compose.onNodeWithText("Use score marks").performClick()
        compose.waitForIdle()

        val itemSave = actions.indexOfLast { it is Action.SaveOverlay }
        assertEquals("the item's line is saved on the item", 3, (actions[itemSave] as Action.SaveOverlay).overlay.pages.single().strokes.size)
        assertTrue("before its marks are removed: $actions", itemSave < actions.indexOfFirst { it is Action.SetOverlaySetOnly })
        assertEquals("the score keeps the line drawn on it", 1, scoreSaves().size)
    }

    /** A line and Done before the core's answer to the switch: the line is the item's, so it does not go on the score (M3). */
    @Test
    fun a_quick_done_after_set_only_on_saves_to_the_item() {
        show(inSet(drawn))
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        setOnly().assertIsOff().performClick()
        drawLine()
        compose.onNode(drawingDone).performClick()

        assertEquals("only the line drawn before the switch: $actions", 1, scoreSaves().size)
        val saves = actions.filterIsInstance<Action.SaveOverlay>()
        assertEquals(2, saves.size)
        assertEquals("item-1", saves.last().itemId)
    }

    @Test
    fun set_only_switch_off_confirms_then_clears_item() {
        show(inSet(drawn, setOnly = true))
        compose.onNodeWithContentDescription("Draw").performClick()
        setOnly().assertIsOn().performClick()
        compose.onNodeWithText("Use the score's marks here? This set's own marks are removed.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertTrue("nothing on Cancel: $actions", actions.none { it is Action.SetOverlaySetOnly })
        setOnly().assertIsOn()

        setOnly().performClick()
        compose.onNodeWithText("Use score marks").performClick()
        compose.waitForIdle()

        assertEquals(listOf(Action.SetOverlaySetOnly("palm", "item-1", false)), actions.filterIsInstance<Action.SetOverlaySetOnly>())
        // The core answers with the score's marks; drawing goes on over them.
        shown = inSet(null)
        compose.waitForIdle()
        setOnly().assertIsOff()
        compose.onNodeWithTag("drawings-0").assertDoesNotExist()
        drawLine()
        compose.onNode(drawingDone).performClick()
        assertEquals(1, scoreSaves().single().overlay.pages.single().strokes.size)
        assertTrue(actions.none { it is Action.SaveOverlay })
    }

    @Test
    fun switch_hidden_outside_sets() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNode(drawingDone).assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Clear page").assertIsDisplayed()
        compose.onNodeWithText("In this set only").assertDoesNotExist()
    }

    @Test
    fun finger_stroke_is_saved_on_done_before_a_stylus_was_seen() {
        show(inSet())
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        compose.onNode(drawingDone).performClick()

        val save = scoreSaves().single()
        assertEquals(Fixture.rows[0].noteKey, save.noteKey)
        val stroke = save.overlay.pages.single().strokes.single()
        assertEquals(Tool.PEN, stroke.tool)
        assertTrue("x starts near 0.3 of the page: ${stroke.points}", stroke.points[0] in 0.25f..0.35f)
    }

    @Test
    fun finger_moves_the_page_after_a_stylus() {
        show(inSet(), stylusSeen = true)
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        compose.onNode(drawingDone).performClick()

        assertTrue("a finger never draws: $actions", scoreSaves().isEmpty())
    }

    /** On a phone the chosen pen, tapped again, opens its colours (#247). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_phone_opens_the_colors_from_the_chosen_pen() {
        show(inSet())
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithContentDescription("Red").assertDoesNotExist()
        compose.onNodeWithContentDescription("Pen").assertIsSelected().performClick()
        compose.onNodeWithContentDescription("Red").performClick()
        compose.onNodeWithContentDescription("Red").assertDoesNotExist()
        drawLine()
        // Chosen first, then opened: one tap only changes the tool.
        compose.onNodeWithContentDescription("Highlighter").performClick()
        compose.onNodeWithContentDescription("Pink").assertDoesNotExist()
        compose.onNodeWithContentDescription("Highlighter").performClick()
        compose.onNodeWithContentDescription("More colors").performClick()
        compose.onNodeWithContentDescription("Color 22").performClick()
        drawLine()
        compose.onNode(drawingDone).performClick()

        val strokes = scoreSaves().single().overlay.pages.single().strokes
        assertEquals(listOf(0xFFD32F2Fu, 0x6600897Bu), strokes.map { it.color })
        assertEquals(
            listOf(Action.SetDrawColor(Tool.PEN, 0xFFD32F2Fu), Action.SetDrawColor(Tool.HIGHLIGHTER, 0x6600897Bu)),
            actions.filterIsInstance<Action.SetDrawColor>(),
        )
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun a_phone_has_every_button_in_one_row() = assertRow(384.dp, "Pen", "Highlighter", "Eraser", "Text", "Undo", "Redo", "More options", "Done")

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun a_narrow_phone_has_redo_in_the_menu() {
        assertRow(360.dp, "Pen", "Highlighter", "Eraser", "Text", "Undo", "More options", "Done")
        compose.onNodeWithContentDescription("Redo").assertDoesNotExist()
        drawLine()
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Redo").performClick()
        compose.onNode(drawingDone).performClick()
        assertEquals(1, scoreSaves().single().overlay.pages.single().strokes.size)
    }

    private fun assertRow(window: Dp, vararg buttons: String) {
        show(inSet())
        compose.onNodeWithContentDescription("Draw").performClick()
        val lefts = buttons.map {
            val bounds = compose.onNodeWithContentDescription(it).getBoundsInRoot()
            assertTrue("$it: $bounds", bounds.left >= 0.dp && bounds.right <= window && bounds.right - bounds.left >= 47.5.dp)
            bounds.left
        }
        assertEquals("one row, in order", lefts.sorted(), lefts)
    }

    /** A tablet has the chosen pen's colours in the bar, upright too. */
    @Test
    fun a_tablet_has_the_colors_in_the_bar() {
        show(inSet())
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithContentDescription("Black").assertIsSelected()
        compose.onNodeWithContentDescription("Blue").performClick()
        compose.onNodeWithContentDescription("Blue").assertIsSelected()
        val done = compose.onNode(drawingDone).getBoundsInRoot()
        assertTrue("Done fits beside the colours: $done", done.right <= 800.dp && done.right - done.left >= 48.dp)
        drawLine()
        compose.onNodeWithContentDescription("Eraser").performClick()
        compose.onNodeWithContentDescription("Blue").assertDoesNotExist()
        compose.onNode(drawingDone).performClick()
        assertEquals(0xFF1E5FD8u, scoreSaves().single().overlay.pages.single().strokes.single().color)
    }

    @Test
    fun undo_then_done_saves_nothing() {
        show(inSet())
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.onNode(drawingDone).performClick()

        assertTrue(scoreSaves().isEmpty())
    }

    @Test
    fun clear_page_asks_first() {
        show(inSet(drawn))
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Clear page").performClick()
        compose.onNodeWithText("Clear this page's drawings?").assertIsDisplayed()
        compose.onNodeWithText("Clear").performClick()
        compose.onNode(drawingDone).performClick()

        val save = scoreSaves().single()
        assertTrue("the page is cleared", save.overlay.pages.isEmpty())
    }

    @Test
    fun pinch_over_drawings_zooms_in_drawing_mode() {
        show(inSet(drawn))
        compose.onNodeWithContentDescription("Draw").performClick()
        val before = compose.onNodeWithTag("page-0").fetchSemanticsNode().size.width
        compose.onNodeWithTag("page-0").performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(150f, 0f), center + Offset(10f, 0f), center + Offset(150f, 0f))
        }
        compose.waitForIdle()
        val after = compose.onNodeWithTag("page-0").fetchSemanticsNode().size.width
        assertTrue("the page grew: $before → $after", after > before)
        compose.onNode(drawingDone).performClick()
        assertTrue("a pinch draws nothing: $actions", scoreSaves().isEmpty())
    }

    @Test
    fun hidden_drawings_are_not_drawn() {
        show(inSet(drawn))
        compose.onNodeWithTag("drawings-0").assertExists()
        compose.onNodeWithContentDescription("Hide drawings").performClick()
        compose.onNodeWithTag("drawings-0").assertDoesNotExist()
        compose.onNodeWithContentDescription("Show drawings").performClick()
        compose.onNodeWithTag("drawings-0").assertExists()
    }

    @Test
    fun leaving_the_viewer_saves_a_changed_drawing() {
        show(inSet())
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        shown = null
        compose.waitForIdle()

        assertEquals(1, scoreSaves().size)
    }

    @Test
    fun same_score_twice_saves_onto_the_item_drawn_on() {
        show(inSet())
        // Next to a second copy of the same score in the set.
        shown = Fixture.viewer(Fixture.rows[0].copy(itemId = "item-2"), setId = "palm").copy(overlaySetOnly = true)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        shown = null
        compose.waitForIdle()

        assertEquals(listOf("item-2"), actions.filterIsInstance<Action.SaveOverlay>().map { it.itemId })
    }

    @Test
    fun stopping_the_app_saves_the_drawing() {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        shown = inSet(setOnly = true)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                NotaeTheme { shown?.let { ViewerScreen(it, { action -> actions += action }, { _, _ -> FakePages(3) }) } }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Draw").performClick()
        drawLine()
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()

        assertEquals("saved before Android may end the app", 1, actions.filterIsInstance<Action.SaveOverlay>().size)
    }

    /** Sends [events] (built over page 1) to the window as Android's input would. */
    private fun inject(vararg events: (Offset) -> MotionEvent) {
        val bounds = compose.onNodeWithTag("page-0").fetchSemanticsNode().boundsInWindow
        // One event per frame, as Android delivers them: the gesture code resumes between events.
        events.forEach { event ->
            compose.runOnUiThread { view.dispatchTouchEvent(event(bounds.topLeft)) }
            compose.waitForIdle()
        }
    }

    private lateinit var view: android.view.View

    private fun showCapturingView(viewer: Viewer, stylusSeen: Boolean) {
        shown = viewer
        compose.setContent {
            view = LocalView.current
            NotaeTheme { shown?.let { ViewerScreen(it, { action -> actions += action }, { _, _ -> FakePages(3) }, Fixture.layout.copy(stylusSeen = stylusSeen)) } }
        }
        compose.waitForIdle()
    }

    @Test
    fun stylus_stroke_is_saved_on_done() {
        showCapturingView(inSet(), stylusSeen = false)
        compose.onNodeWithContentDescription("Draw").performClick()
        val pen = Pointer(0, MotionEvent.TOOL_TYPE_STYLUS)
        inject(
            { o -> motion(MotionEvent.ACTION_DOWN, o, pen to Offset(100f, 300f)) },
            { o -> motion(MotionEvent.ACTION_MOVE, o, pen to Offset(200f, 320f)) },
            { o -> motion(MotionEvent.ACTION_MOVE, o, pen to Offset(300f, 340f)) },
            { o -> motion(MotionEvent.ACTION_UP, o, pen to Offset(300f, 340f)) },
        )
        compose.onNode(drawingDone).performClick()

        assertTrue("the first pen touch is reported", Action.StylusSeen in actions)
        assertEquals(1, scoreSaves().single().overlay.pages.single().strokes.size)
    }

    @Test
    fun pen_draws_while_a_palm_rests() {
        showCapturingView(inSet(), stylusSeen = true)
        compose.onNodeWithContentDescription("Draw").performClick()
        val palm = Pointer(0, MotionEvent.TOOL_TYPE_FINGER)
        val pen = Pointer(1, MotionEvent.TOOL_TYPE_STYLUS)
        val rest = Offset(500f, 800f)
        inject(
            { o -> motion(MotionEvent.ACTION_DOWN, o, palm to rest) },
            { o -> motion(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), o, palm to rest, pen to Offset(100f, 300f)) },
            { o -> motion(MotionEvent.ACTION_MOVE, o, palm to rest, pen to Offset(200f, 320f)) },
            { o -> motion(MotionEvent.ACTION_MOVE, o, palm to rest, pen to Offset(300f, 340f)) },
            { o -> motion(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), o, palm to rest, pen to Offset(300f, 340f)) },
            { o -> motion(MotionEvent.ACTION_UP, o, palm to rest) },
        )
        compose.onNode(drawingDone).performClick()

        val stroke = scoreSaves().single().overlay.pages.single().strokes.single()
        assertTrue("the pen line, not the palm: ${stroke.points}", stroke.points.chunked(2).all { (_, y) -> y < 0.5f })
    }

    @Test
    fun a_palm_pinching_while_the_pen_draws_moves_nothing() {
        showCapturingView(inSet(), stylusSeen = true)
        compose.onNodeWithContentDescription("Draw").performClick()
        val before = compose.onNodeWithTag("page-0").fetchSemanticsNode().size
        val heel = Pointer(0, MotionEvent.TOOL_TYPE_FINGER)
        val pen = Pointer(1, MotionEvent.TOOL_TYPE_STYLUS)
        val side = Pointer(2, MotionEvent.TOOL_TYPE_FINGER)
        val down = { index: Int -> MotionEvent.ACTION_POINTER_DOWN or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) }
        val up = { index: Int -> MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) }
        inject(
            { o -> motion(MotionEvent.ACTION_DOWN, o, heel to Offset(500f, 800f)) },
            { o -> motion(down(1), o, heel to Offset(500f, 800f), pen to Offset(100f, 300f)) },
            { o -> motion(down(2), o, heel to Offset(500f, 800f), pen to Offset(100f, 300f), side to Offset(600f, 800f)) },
            { o -> motion(MotionEvent.ACTION_MOVE, o, heel to Offset(450f, 800f), pen to Offset(200f, 320f), side to Offset(700f, 800f)) },
            { o -> motion(MotionEvent.ACTION_MOVE, o, heel to Offset(400f, 800f), pen to Offset(300f, 340f), side to Offset(800f, 800f)) },
            { o -> motion(up(2), o, heel to Offset(400f, 800f), pen to Offset(300f, 340f), side to Offset(800f, 800f)) },
            { o -> motion(up(1), o, heel to Offset(400f, 800f), pen to Offset(300f, 340f)) },
            { o -> motion(MotionEvent.ACTION_UP, o, heel to Offset(400f, 800f)) },
        )
        assertEquals(before, compose.onNodeWithTag("page-0").fetchSemanticsNode().size)
    }
}

/** A pointer for [motion]: its id and Android tool type. */
private data class Pointer(val id: Int, val toolType: Int)

private var eventTime = 1_000L

/** A touchscreen MotionEvent; positions are relative to [origin] (the page's top-left in the window). */
private fun motion(action: Int, origin: Offset, vararg pointers: Pair<Pointer, Offset>): MotionEvent {
    eventTime += 16
    val properties = pointers.map { (p, _) -> MotionEvent.PointerProperties().apply { id = p.id; toolType = p.toolType } }.toTypedArray()
    val coords = pointers.map { (_, at) -> MotionEvent.PointerCoords().apply { x = origin.x + at.x; y = origin.y + at.y; pressure = 1f; size = 1f } }.toTypedArray()
    // One source for the whole stream, as a pen-enabled touchscreen reports it.
    val source = InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN
    return MotionEvent.obtain(1_000L, eventTime, action, pointers.size, properties, coords, 0, 0, 1f, 1f, 0, 0, source, 0)
}
