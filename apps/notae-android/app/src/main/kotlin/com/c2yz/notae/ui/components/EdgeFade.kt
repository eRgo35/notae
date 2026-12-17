package com.c2yz.notae.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * A row of chips that scrolls sideways and fades out over its last 48 dp while more chips lie beyond the end, and over
 * its first 48 dp once scrolled away from the start (#219), so a long row (Polish labels on a phone) reads as one that
 * scrolls rather than one cut off.
 */
@Composable
fun Modifier.scrollWithEndFade(): Modifier {
    val state = rememberScrollState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = 48.dp.toPx()
            // The left edge fades while there is more to the left: the start in LTR, the end in RTL.
            val left = if (rtl) state.canScrollForward else state.canScrollBackward
            val right = if (rtl) state.canScrollBackward else state.canScrollForward
            if (left) {
                drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), 0f, fade), blendMode = BlendMode.DstOut)
            }
            if (right) {
                val from = size.width - fade
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), from, size.width), blendMode = BlendMode.DstOut)
            }
        }
        .horizontalScroll(state)
}
