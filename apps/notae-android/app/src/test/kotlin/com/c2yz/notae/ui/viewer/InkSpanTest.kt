package com.c2yz.notae.ui.viewer

import androidx.compose.ui.graphics.ImageBitmap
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
        assertEquals(0.09f, span.start, 0.01f)
        assertEquals(0.41f, span.endInclusive, 0.01f)
    }

    @Test
    fun aPageOfAnAbsurdHeightIsNeverDrawn() = runBlocking {
        val pages = FakePages(1, aspect = 14_400f)
        assertEquals(0f..1f, inkSpan(pages, 0))
        assertTrue(pages.rendered.isEmpty())
    }

    @Test
    fun aPageThatDoesNotFitInMemoryIsShownWhole() = runBlocking {
        val pages = object : PageSource by FakePages(1) {
            override suspend fun render(index: Int, widthPx: Int): ImageBitmap = throw OutOfMemoryError()
        }
        assertEquals(0f..1f, inkSpan(pages, 0))
    }
}
