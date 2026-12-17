package com.c2yz.notae.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A notation file's lines as one sheet, on a landscape tablet. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class LinesAreaTest {
    @get:Rule
    val compose = createComposeRule()

    private var line by mutableIntStateOf(0)
    private val beyond = mutableListOf<Int>()
    private val zoom = PageZoom()

    private fun show(source: FakeLines, look: ViewLook = LINES_LOOK) {
        compose.setContent {
            NotaeTheme {
                PageArea(source, look, line, { line = it }, {}, Modifier.fillMaxSize(), zoom, { beyond += it }) { index ->
                    Box(Modifier.fillMaxSize().testTag("l-$index"))
                }
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(index: Int) = compose.onNodeWithTag("l-$index").getUnclippedBoundsInRoot()

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun linesStackWithoutGapsInACentredColumn() {
        show(FakeLines(40))
        for (index in 0..5) {
            val at = bounds(index)
            assertEquals("line $index, left", 190f, at.left.value, 0.5f)
            assertEquals("line $index, right", 1090f, at.right.value, 0.5f)
            assertEquals("line $index follows the one before", bounds(index + 1).top.value, at.bottom.value, 0.01f)
        }
        compose.onNodeWithContentDescription("Line 2 of 40").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun onAPhoneTheLinesFillTheWidth() {
        show(FakeLines(40))
        assertEquals(0f, bounds(1).left.value, 0.01f)
        assertEquals(360f, bounds(1).right.value, 0.01f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun aPageWiderThanThePhoneIsCentredCutOnlyInItsBlank() {
        show(FakeLines(40), LINES_LOOK.copy(lineDp = 376f, blankDp = 15f))
        assertEquals(-8f, bounds(1).left.value, 0.5f)
        assertEquals(368f, bounds(1).right.value, 0.5f)
        // Nothing to pan to: the notes stay where they are.
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(-8f, bounds(1).left.value, 0.5f)
    }

    @Test
    fun onlyVisibleLinesAreRendered() {
        val lines = FakeLines(400)
        show(lines)
        // A line is 135 dp tall here, so about six fit.
        assertTrue("the first lines are drawn: ${lines.rendered.keys}", lines.rendered.keys.containsAll((0..5).toList()))
        assertTrue("only lines near the window are: ${lines.rendered.keys}", lines.rendered.keys.max() < 12)
        assertEquals("at the width shown", setOf(1800), lines.rendered.values.toSet())
    }

    @Test
    fun turnsScrollByMostOfAWindow() {
        show(FakeLines(40))
        val start = bounds(5).top
        press(Key.PageDown)
        val moved = start - bounds(5).top
        assertTrue("scrolled $moved of 800 dp", moved > 600.dp && moved < 760.dp)
        compose.onRoot().performTouchInput { click(Offset(width * 0.05f, centerY)) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        assertEquals("back by as much", start.value, bounds(5).top.value, 1f)
        assertEquals(emptyList<Int>(), beyond)
    }

    @Test
    fun aQuickSecondTurnAddsToTheFirst() {
        show(FakeLines(40))
        press(Key.PageDown)
        val one = bounds(5).top
        press(Key.PageUp)
        val start = bounds(5).top
        compose.mainClock.autoAdvance = false
        repeat(2) {
            compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
            compose.mainClock.advanceTimeBy(64)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        press(Key.PageUp)
        assertEquals("two windows down and one back", one.value, bounds(5).top.value, 2f)
        assertTrue(one < start)
    }

    @Test
    fun turnsPastTheEndsGoBeyond() {
        show(FakeLines(8))
        press(Key.PageUp)
        assertEquals(listOf(-1), beyond)
        repeat(2) { press(Key.PageDown) }
        assertEquals("the end of the piece is reached first", listOf(-1), beyond)
        assertEquals(800f, bounds(7).bottom.value, 1f)
        press(Key.PageDown)
        assertEquals(listOf(-1, 1), beyond)
    }

    @Test
    fun aPinchedTallLineKeepsWithinTheBitmapLimit() {
        val lines = FakeLines(2)
        show(lines)
        compose.onRoot().performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(80f, 0f), center + Offset(10f, 0f), center + Offset(80f, 0f))
        }
        compose.waitForIdle()
        assertTrue("zoomed: ${zoom.factor}", zoom.factor > 1f)
        val width = lines.rendered.getValue(1)
        assertTrue("rendered sharper: $width", width > 1800)
        // The width is rounded, so the size may be a hair over.
        assertEquals("at the limit: $width", MAX_RENDER_BYTES.toFloat(), width * (width * 544f / 400f) * 4f, MAX_RENDER_BYTES / 1000f)
    }

    @Test
    fun upAndDownScrollASmallStep() {
        show(FakeLines(40))
        val start = bounds(5).top
        press(Key.DirectionDown)
        assertEquals(40f, (start - bounds(5).top).value, 1f)
        press(Key.DirectionUp)
        assertEquals(start.value, bounds(5).top.value, 1f)
        assertEquals(emptyList<Int>(), beyond)
    }

    @Test
    fun spaceScrollsAWindowLikePageDown() {
        show(FakeLines(40))
        val start = bounds(5).top
        press(Key.Spacebar)
        val moved = start - bounds(5).top
        assertTrue("scrolled $moved of 800 dp", moved > 600.dp && moved < 800.dp)
        compose.onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Spacebar) } }
        compose.waitForIdle()
        assertEquals(start.value, bounds(5).top.value, 1f)
        press(Key.DirectionRight)
        assertEquals("right turns as Page Down", moved.value, (start - bounds(5).top).value, 1f)
    }

    @Test
    fun homeAndEndGoToTheEnds() {
        show(FakeLines(40))
        press(Key.MoveEnd)
        assertEquals(800f, bounds(39).bottom.value, 1f)
        press(Key.MoveHome)
        assertEquals(0f, bounds(0).top.value, 1f)
        assertEquals(emptyList<Int>(), beyond)
    }
}
