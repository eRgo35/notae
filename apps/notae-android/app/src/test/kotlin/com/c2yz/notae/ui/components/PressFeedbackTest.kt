package com.c2yz.notae.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.SetDialog
import com.c2yz.notae.ui.library.ComposerChip
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.sets.SetOverlays
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.theme.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The custom pressables fill while a finger is down on them, as the sidebar's rows do. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class PressFeedbackTest {
    @get:Rule
    val compose = createComposeRule()

    private var density = Density(1f)

    /** The colour [x] dp in from the node's start, halfway down, before and while it is pressed. */
    private fun SemanticsNodeInteraction.fillAt(x: Dp): Pair<Color, Color> {
        fun pixel(): Color {
            val image = captureToImage().toPixelMap()
            return image[with(density) { x.roundToPx() }, image.height / 2]
        }
        val idle = pixel()
        performTouchInput { down(center) }
        // Inside a scrolling column a press shows after a short delay.
        compose.mainClock.advanceTimeBy(500)
        val pressed = pixel()
        performTouchInput { up() }
        return idle to pressed
    }

    @Test
    fun a_chip_fills_with_the_field_colour_while_pressed() {
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = false) { Box(Modifier.background(Tokens.light.background)) { Chip("Titles", selected = false, onClick = {}) } }
        }

        val (idle, pressed) = compose.onNodeWithText("Titles").fillAt(8.dp)
        assertEquals(Tokens.light.card, idle)
        assertEquals(Tokens.light.field, pressed)
    }

    @Test
    fun a_selected_chip_changes_its_fill_while_pressed_in_light() {
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = false) { Box(Modifier.background(Tokens.light.background)) { Chip("Titles", selected = true, onClick = {}) } }
        }

        val (idle, pressed) = compose.onNodeWithText("Titles").fillAt(8.dp)
        assertEquals(Tokens.light.accent, idle)
        assertNotEquals(idle, pressed)
    }

    @Test
    fun a_selected_chip_changes_its_fill_while_pressed_in_dark() {
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = true) { Box(Modifier.background(Tokens.dark.background)) { Chip("Titles", selected = true, onClick = {}) } }
        }

        val (idle, pressed) = compose.onNodeWithText("Titles").fillAt(8.dp)
        assertEquals(Tokens.dark.accent, idle)
        assertNotEquals(idle, pressed)
    }

    @Test
    fun an_unselected_chip_stands_out_on_a_light_dialog() = checkChipOnDialog(dark = false)

    @Test
    fun an_unselected_chip_stands_out_on_a_dark_dialog() = checkChipOnDialog(dark = true)

    private fun checkChipOnDialog(dark: Boolean) {
        val dialog = (if (dark) Tokens.dark else Tokens.light).dialog
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = dark) { Box(Modifier.background(dialog)) { Chip("Note", selected = false, onClick = {}, onDialog = true) } }
        }

        val (idle, pressed) = compose.onNodeWithText("Note").fillAt(8.dp)
        val (low, high) = listOf(idle.luminance(), dialog.luminance()).sorted()
        assertTrue("the chip has a visible shape", (high + 0.05f) / (low + 0.05f) >= 1.15f)
        assertNotEquals(idle, pressed)
    }

    @Test
    fun the_composer_chip_fills_with_the_field_colour_while_pressed() {
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = false) { Box(Modifier.background(Tokens.light.background)) { ComposerChip("Bach", onClick = {}) } }
        }

        val (idle, pressed) = compose.onNodeWithContentDescription("Choose composer, Bach").fillAt(8.dp)
        assertEquals(Tokens.light.card, idle)
        assertEquals(Tokens.light.field, pressed)
    }

    @Test
    fun the_set_date_field_darkens_while_pressed() {
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = false) { SetOverlays(Fixture.sets().copy(setDialog = SetDialog(null, "", null, null, null)), {}) }
        }

        val (idle, pressed) = compose.onNodeWithContentDescription("Date (optional)").fillAt(8.dp)
        assertEquals(Tokens.light.field, idle)
        assertNotEquals(idle, pressed)
    }
}
