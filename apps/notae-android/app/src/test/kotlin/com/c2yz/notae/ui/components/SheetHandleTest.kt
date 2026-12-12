package com.c2yz.notae.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.theme.Tokens
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A bottom sheet's drag handle stands out from the sheet by at least 3:1 (WCAG's bar for a graphic), light and dark. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h600dp-xhdpi")
class SheetHandleTest {
    @get:Rule
    val compose = createComposeRule()

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun handleOnSheet(dark: Boolean) {
        val scheme = if (dark) Tokens.dark else Tokens.light
        compose.setContent {
            NotaeTheme(dark = dark) { Box(Modifier.testTag("sheet").fillMaxWidth().height(40.dp).background(scheme.dialog)) { SheetHandle() } }
        }
        val image = compose.onNodeWithTag("sheet").captureToImage().toPixelMap()
        val handle = image[image.width / 2, 4]
        val ratio = contrast(handle, scheme.dialog)
        assertTrue("handle on the sheet is $ratio:1", ratio >= 3f)
    }

    @Test fun the_handle_is_visible_in_light() = handleOnSheet(dark = false)

    @Test fun the_handle_is_visible_in_dark() = handleOnSheet(dark = true)
}
