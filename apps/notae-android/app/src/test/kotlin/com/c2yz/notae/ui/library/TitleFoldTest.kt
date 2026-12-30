package com.c2yz.notae.ui.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #262: as the scores scroll up, every part of the header goes evenly from its place at rest to its place in the bar,
 * under a finger that moves evenly; nothing speeds up, passes its place or turns back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TitleFoldTest {
    @get:Rule
    val compose = createComposeRule()

    private fun topOf(matcher: SemanticsMatcher): Float =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().first().layoutInfo.coordinates.boundsInRoot().top

    private fun assertFoldsEvenly() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.palmSunday(), {}) } }
        val parts = mapOf(
            "grid" to hasTestTag(GRID_TAG),
            "Back" to hasContentDescription("Back to sets"),
            "Search" to hasContentDescription("Search"),
            "title" to (hasText("Niedziela Palmowa") and isHeading()),
        )
        val finger = compose.onNodeWithTag(GRID_TAG).fetchSemanticsNode().boundsInRoot.topLeft + Offset(200f, 600f)
        compose.onRoot().performTouchInput { down(finger) }
        // One reading of every part a step, past the touch slop and until the grid stands still: the title is in the bar.
        val readings = mutableListOf(parts.mapValues { topOf(it.value) })
        for (step in 1..60) {
            compose.onRoot().performTouchInput { moveTo(finger - Offset(0f, step * STEP)) }
            compose.waitForIdle()
            val now = parts.mapValues { topOf(it.value) }
            if (now["grid"] == readings.last()["grid"]) {
                if (readings.size > 1) break else continue
            }
            readings += now
        }
        // The first and the last step are cut short, by the slop and by the bar.
        val whole = readings.drop(1).dropLast(1)
        assertTrue("only ${whole.size} whole steps", whole.size >= 8)
        for (part in parts.keys) {
            val moves = whole.zipWithNext { a, b -> a.getValue(part) - b.getValue(part) }
            val even = if (part == "grid") STEP else moves.average().toFloat()
            moves.forEach { assertEquals("$part moves unevenly: $moves", even, it, 1.01f) }
            // The last, short step ends the way the others went.
            val last = readings[readings.lastIndex - 1].getValue(part) - readings.last().getValue(part)
            assertTrue("$part turns back by $last at the end", last >= 0f)
        }
        compose.onRoot().performTouchInput { up() }
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun tablet_portrait() = assertFoldsEvenly()

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun tablet_landscape() = assertFoldsEvenly()

    @Test
    @Config(qualifiers = "w411dp-h914dp-xhdpi")
    fun phone_portrait() = assertFoldsEvenly()
}

private const val STEP = 11f
