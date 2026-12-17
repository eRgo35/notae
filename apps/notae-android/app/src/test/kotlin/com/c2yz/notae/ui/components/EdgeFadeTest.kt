package com.c2yz.notae.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [scrollWithEndFade] (#219): a 48 dp fade at the end while more lies beyond it, and a 48 dp fade at the start once the
 * row is scrolled away from its start.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h600dp-mdpi")
class EdgeFadeTest {
    @get:Rule
    val compose = createComposeRule()

    /** A 200 dp row of a 1000 dp black strip over white; mdpi, so a dp is a pixel. */
    private fun show() {
        compose.setContent {
            Box(Modifier.testTag("frame").width(200.dp).background(Color.White)) {
                Row(Modifier.testTag("row").scrollWithEndFade()) {
                    Box(Modifier.size(1000.dp, 20.dp).background(Color.Black))
                }
            }
        }
    }

    private fun scrollBy(px: Float) {
        compose.onNodeWithTag("row").performSemanticsAction(SemanticsActions.ScrollBy) { it(px, 0f) }
        compose.waitForIdle()
    }

    /** The strip's red channel [dp] from the row's start: 0 black, 1 white (fully faded). */
    private fun lightness(dp: Int): Float = compose.onNodeWithTag("frame").captureToImage().toPixelMap()[dp, 10].red

    private fun assertBlack(dp: Int) = assertTrue("$dp dp in is faded: ${lightness(dp)}", lightness(dp) < 0.02f)

    private fun assertFaded(dp: Int) = assertTrue("$dp dp in is not faded: ${lightness(dp)}", lightness(dp) > 0.1f)

    @Test
    fun at_the_start_only_the_last_48dp_fade() {
        show()
        assertBlack(10)
        assertBlack(200 - 56)
        assertFaded(200 - 36)
    }

    @Test
    fun scrolled_both_ends_fade_48dp() {
        show()
        scrollBy(300f)
        assertFaded(36)
        assertBlack(56)
        assertBlack(200 - 56)
        assertFaded(200 - 36)
    }

    @Test
    fun at_the_end_only_the_first_48dp_fade() {
        show()
        scrollBy(2000f)
        assertFaded(36)
        assertBlack(56)
        assertBlack(200 - 10)
    }
}
