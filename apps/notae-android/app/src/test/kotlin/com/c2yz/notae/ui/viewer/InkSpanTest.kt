package com.c2yz.notae.ui.viewer

import androidx.compose.ui.graphics.ImageBitmap
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import com.c2yz.notae.platform.PageSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InkSpanTest {
    @Test
    fun aPageIsCutToItsInk() = runBlocking {
        val span = inkSpan(FakePages(1, ink = 0.1f..0.4f), 0)
        assertEquals(0.09f, span.down.start, 0.01f)
        assertEquals(0.41f, span.down.endInclusive, 0.01f)
        assertEquals(0.2f, span.across.start, 0.01f)
        assertEquals(0.8f, span.across.endInclusive, 0.01f)
    }

    @Test
    fun aPageOfAnAbsurdHeightIsNeverDrawn() = runBlocking {
        val pages = FakePages(1, aspect = 14_400f)
        assertEquals(InkSpan(0f..1f, 0f..1f), inkSpan(pages, 0))
        assertTrue(pages.rendered.isEmpty())
    }

    @Test
    fun aPageThatDoesNotFitInMemoryIsShownWhole() = runBlocking {
        val pages = object : PageSource by FakePages(1) {
            override suspend fun render(index: Int, widthPx: Int): ImageBitmap = throw OutOfMemoryError()
        }
        assertEquals(InkSpan(0f..1f, 0f..1f), inkSpan(pages, 0))
    }

    @Test
    fun marksWidenIt() {
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.3f, 0.9f, 0.6f))
        val span = InkSpan(0.1f..0.4f, 0.2f..0.8f).with(Overlay("key", listOf(PageOverlay(0u, listOf(stroke), emptyList()))), 0)
        assertEquals(0.6f, span.down.endInclusive, 0.02f)
        assertEquals(0.1f, span.across.start, 0.02f)
        assertEquals(0.9f, span.across.endInclusive, 0.02f)
    }
}
