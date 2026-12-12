package com.c2yz.notae.platform

import androidx.compose.ui.graphics.ImageBitmap
import com.c2yz.notae.core.ViewerNotation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A page range of a score maps its own indices onto the source's. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageRangeTest {
    /** Six pages whose aspect is `1 + index`, recording the pages rendered. */
    private class Six : PageSource {
        override val pageCount = 6
        val rendered = mutableListOf<Int>()
        var closed = false

        override fun pageAspect(index: Int): Float = 1f + index

        override fun pageWidthPoints(index: Int): Float = 100f + index

        override suspend fun render(index: Int, widthPx: Int): ImageBitmap {
            rendered += index
            return ImageBitmap(widthPx, 1)
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun chantShowsPagesBeforeSplit() {
        val range = notationRange(Six(), 3, ViewerNotation.CHANT)!!
        assertEquals(2, range.pageCount)
        assertEquals(1, range.pdfIndex(1))
    }

    @Test
    fun modernShowsPagesFromSplit() {
        val range = notationRange(Six(), 3, ViewerNotation.MODERN)!!
        assertEquals(4, range.pageCount)
        assertEquals(2, range.pdfIndex(0))
        assertEquals(3f, range.pageAspect(0), 0f)
        assertEquals(102f, range.pageWidthPoints(0), 0f)
    }

    @Test
    fun allShowsTheWholePdf() {
        val range = notationRange(Six(), 3, ViewerNotation.ALL)!!
        assertEquals(6, range.pageCount)
        assertEquals(0, range.pdfIndex(0))
    }

    @Test
    fun mapsShownIndexToPdfIndex() = runBlocking {
        val source = Six()
        notationRange(source, 3, ViewerNotation.MODERN)!!.render(1, 50)
        assertEquals(listOf(3), source.rendered)
    }

    @Test
    fun closingTheRangeClosesTheSource() {
        val source = Six()
        notationRange(source, 3, ViewerNotation.CHANT)!!.close()
        assertTrue(source.closed)
    }

    @Test
    fun invalidSplitShowsAllPages() {
        val source = Six()
        for (split in listOf(null, 1, 7)) {
            assertNull(notationRange(source, split, ViewerNotation.CHANT))
            assertNull(notationRange(source, split, ViewerNotation.MODERN))
        }
        assertEquals(1, notationRange(source, 6, ViewerNotation.MODERN)!!.pageCount)
        assertNotNull(notationRange(source, 2, ViewerNotation.CHANT))
    }
}
