package com.c2yz.notae.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.theme.Tokens
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A dialog's card is the theme's `dialog` colour and its scrim the theme's `scrim`: in dark, lighter than the cards behind. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h600dp-xhdpi")
class ModalSurfaceColourTest {
    @get:Rule
    val compose = createComposeRule()

    private fun pixels(dark: Boolean): Pair<Int, Int> {
        compose.setContent {
            NotaeTheme(dark = dark) {
                Box(Modifier.fillMaxSize().background(NotaeTheme.colors.background)) {
                    NotaeDialog("Dialog") { Box(Modifier.testTag("body").fillMaxWidth().height(200.dp)) }
                }
            }
        }
        compose.waitForIdle()
        val card = compose.onNodeWithTag("body").captureToImage().let { it.toPixelMap()[it.width / 2, it.height / 2] }
        val root = compose.onRoot().captureToImage().toPixelMap()[2, 2]
        return card.toArgb() to root.toArgb()
    }

    @Test
    fun in_dark_the_dialog_card_is_the_elevated_colour_over_a_stronger_scrim() {
        val (card, scrimmed) = pixels(dark = true)
        assertEquals(Tokens.dark.dialog.toArgb(), card)
        assertEquals(Tokens.dark.scrim.compositeOver(Tokens.dark.background).toArgb(), scrimmed)
    }

    @Test
    fun in_light_the_dialog_card_is_unchanged() {
        val (card, scrimmed) = pixels(dark = false)
        assertEquals(Color.White.toArgb(), card)
        assertEquals(Color.Black.copy(alpha = 0.4f).compositeOver(Tokens.light.background).toArgb(), scrimmed)
    }
}
