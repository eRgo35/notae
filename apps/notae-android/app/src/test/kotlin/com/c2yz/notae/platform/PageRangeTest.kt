package com.c2yz.notae.platform

import androidx.compose.ui.graphics.ImageBitmap
import com.c2yz.notae.core.PageSpan
import com.c2yz.notae.core.ViewerNotation
import com.c2yz.notae.ui.library.Fixture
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

    private fun split(modernFrom: Int?) = Fixture.viewer().copy(modernFromPage = modernFrom?.toUInt())

    /** A score with the given page sets, and a split they win over. */
    private fun sets(chant: List<PageSpan>, modern: List<PageSpan>) = split(2).copy(chantPages = chant, modernPages = modern)

    private fun span(from: Int, to: Int) = PageSpan(from.toUInt(), to.toUInt())

    private fun PageRange.pdfPages() = List(pageCount) { pdfIndex(it) }

    @Test
    fun chantShowsPagesBeforeSplit() {
        val range = notationPages(Six(), split(3), ViewerNotation.CHANT)!!
        assertEquals(2, range.pageCount)
        assertEquals(1, range.pdfIndex(1))
    }

    @Test
    fun modernShowsPagesFromSplit() {
        val range = notationPages(Six(), split(3), ViewerNotation.MODERN)!!
        assertEquals(4, range.pageCount)
        assertEquals(2, range.pdfIndex(0))
        assertEquals(3f, range.pageAspect(0), 0f)
        assertEquals(102f, range.pageWidthPoints(0), 0f)
    }

    @Test
    fun allShowsTheWholePdf() {
        val range = notationPages(Six(), split(3), ViewerNotation.ALL)!!
        assertEquals(6, range.pageCount)
        assertEquals(0, range.pdfIndex(0))
    }

    @Test
    fun mapsShownIndexToPdfIndex() = runBlocking {
        val source = Six()
        notationPages(source, split(3), ViewerNotation.MODERN)!!.render(1, 50)
        assertEquals(listOf(3), source.rendered)
    }

    @Test
    fun closingTheRangeClosesTheSource() {
        val source = Six()
        notationPages(source, split(3), ViewerNotation.CHANT)!!.close()
        assertTrue(source.closed)
    }

    @Test
    fun invalidSplitShowsAllPages() {
        val source = Six()
        for (from in listOf(null, 1, 7)) {
            assertNull(notationPages(source, split(from), ViewerNotation.CHANT))
            assertNull(notationPages(source, split(from), ViewerNotation.MODERN))
        }
        assertEquals(1, notationPages(source, split(6), ViewerNotation.MODERN)!!.pageCount)
        assertNotNull(notationPages(source, split(2), ViewerNotation.CHANT))
    }

    @Test
    fun overlappingSetsShowSharedPagesInBoth() = runBlocking {
        val source = Six()
        val viewer = sets(listOf(span(1, 2), span(5, 5)), listOf(span(2, 3), span(5, 6)))
        assertEquals(listOf(0, 1, 4), notationPages(source, viewer, ViewerNotation.CHANT)!!.pdfPages())
        val modern = notationPages(source, viewer, ViewerNotation.MODERN)!!
        assertEquals(listOf(1, 2, 4, 5), modern.pdfPages())
        assertEquals(5f, modern.pageAspect(2), 0f)
        assertEquals(104f, modern.pageWidthPoints(2), 0f)
        modern.render(2, 50)
        assertEquals(listOf(4), source.rendered)
    }

    @Test
    fun pagesShowInTheOrderOfTheRanges() {
        val viewer = sets(listOf(span(5, 6), span(1, 1), span(5, 5)), listOf(span(1, 6)))
        assertEquals(listOf(4, 5, 0, 4), notationPages(Six(), viewer, ViewerNotation.CHANT)!!.pdfPages())
    }

    @Test
    fun allPagesShowsThePdf() {
        val viewer = sets(listOf(span(3, 3)), listOf(span(5, 5))).copy(modernFromPage = null)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), notationPages(Six(), viewer, ViewerNotation.ALL)!!.pdfPages())
    }

    @Test
    fun pageSetPastTheEndShowsAllPages() {
        val valid = listOf(span(1, 2))
        for (past in listOf(listOf(span(3, 7)), listOf(span(1, 1), PageSpan(7u, UInt.MAX_VALUE)))) {
            for (notation in ViewerNotation.entries) {
                assertNull("chant $past", notationPages(Six(), sets(past, valid), notation))
                assertNull("modern $past", notationPages(Six(), sets(valid, past), notation))
            }
        }
    }

    @Test
    fun aPageSetOverTheLimitShowsAllPages() {
        val valid = listOf(span(1, 2))
        // Each range is within the PDF; only their number is too large.
        for (long in listOf(List(10_001) { span(1, 1) }, List(1_000_000) { span(1, 6) })) {
            for (notation in ViewerNotation.entries) {
                assertNull("chant of ${long.size} ranges", notationPages(Six(), sets(long, valid), notation))
                assertNull("modern of ${long.size} ranges", notationPages(Six(), sets(valid, long), notation))
            }
        }
    }

    @Test
    fun aPageSetAtTheLimitShows() {
        val longest = List(2_000) { span(2, 6) }
        val viewer = sets(longest, longest)
        assertEquals(10_000, notationPages(Six(), viewer, ViewerNotation.CHANT)!!.pageCount)
        assertEquals(10_000, notationPages(Six(), viewer, ViewerNotation.MODERN)!!.pageCount)
    }
}
