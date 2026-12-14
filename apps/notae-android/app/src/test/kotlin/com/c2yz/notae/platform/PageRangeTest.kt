package com.c2yz.notae.platform

import androidx.compose.ui.graphics.ImageBitmap
import com.c2yz.notae.core.PageSpan
import com.c2yz.notae.core.VersionChoice
import com.c2yz.notae.core.VersionName
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerVersion
import com.c2yz.notae.ui.library.Fixture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A score's versions, which one shows, and a page range mapping its own indices onto the source's. */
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

    private fun span(from: Int, to: Int) = PageSpan(from.toUInt(), to.toUInt())

    private fun named(name: String, vararg spans: PageSpan) = ViewerVersion(VersionName.Named(name), spans.toList())

    /** A score with [versions], and a split they win over. */
    private fun versions(vararg versions: ViewerVersion) = split(2).copy(versions = versions.toList())

    /** Each version's name and 0-based PDF pages, of a six-page PDF. */
    private fun Viewer.inSix() = scoreVersions(this, 6).map { it.name to it.pages }

    private fun PageRange.pdfPages() = List(pageCount) { pdfIndex(it) }

    @Test
    fun aSplitMakesChantThenModern() {
        assertEquals(listOf(VersionName.Chant to listOf(0, 1), VersionName.Modern to listOf(2, 3, 4, 5)), split(3).inSix())
        assertEquals(listOf(VersionName.Chant to listOf(0, 1, 2, 3, 4), VersionName.Modern to listOf(5)), split(6).inSix())
        assertEquals(listOf(0), scoreVersions(split(2), 6).first().pages)
    }

    @Test
    fun anInvalidSplitMakesNoVersions() {
        for (from in listOf(null, 0, 1, 7)) assertEquals("from $from", emptyList<Any>(), split(from).inSix())
    }

    @Test
    fun theScoresVersionsWinOverTheSplit() {
        val viewer = versions(named("Cyfrowa", span(1, 2)), named("Skan", span(3, 4)), named("Trzecia", span(6, 6)))
        assertEquals(
            listOf(VersionName.Named("Cyfrowa") to listOf(0, 1), VersionName.Named("Skan") to listOf(2, 3), VersionName.Named("Trzecia") to listOf(5)),
            viewer.inSix(),
        )
    }

    @Test
    fun oneVersionIsNoChoice() {
        assertEquals(emptyList<Any>(), versions(named("Cyfrowa", span(1, 6))).inSix())
    }

    @Test
    fun pagesShowInTheOrderOfTheRangesWithRepeats() {
        val viewer = versions(named("A", span(5, 6), span(1, 1), span(5, 5)), named("B", span(2, 3), span(5, 6)))
        assertEquals(listOf(listOf(4, 5, 0, 4), listOf(1, 2, 4, 5)), scoreVersions(viewer, 6).map { it.pages })
    }

    @Test
    fun aVersionPastTheEndMakesNoVersions() {
        val valid = span(1, 2)
        for (past in listOf(listOf(span(3, 7)), listOf(span(1, 1), PageSpan(7u, UInt.MAX_VALUE)))) {
            assertEquals("first $past", emptyList<Any>(), versions(named("A", *past.toTypedArray()), named("B", valid)).inSix())
            assertEquals("last $past", emptyList<Any>(), versions(named("A", valid), named("B", valid), named("C", *past.toTypedArray())).inSix())
        }
    }

    @Test
    fun aVersionOverTheLimitMakesNoVersions() {
        // Each range is within the PDF; only their number is too large.
        for (long in listOf(List(10_001) { span(1, 1) }, List(1_000_000) { span(1, 6) })) {
            val viewer = versions(named("A", span(1, 2)), named("B", *long.toTypedArray()))
            assertEquals("${long.size} ranges", emptyList<Any>(), viewer.inSix())
        }
    }

    @Test
    fun aVersionAtTheLimitShows() {
        val longest = List(2_000) { span(2, 6) }.toTypedArray()
        assertEquals(listOf(10_000, 10_000), scoreVersions(versions(named("A", *longest), named("B", *longest)), 6).map { it.pages.size })
    }

    @Test
    fun nothingChosenShowsTheFirstVersion() {
        assertEquals(0, shownVersion(listOf("Cyfrowa", "Skan"), null))
    }

    @Test
    fun aChosenNameShowsItsVersion() {
        assertEquals(1, shownVersion(listOf("Cyfrowa", "Skan"), VersionChoice.Named("Skan")))
        assertEquals("the first of that name", 1, shownVersion(listOf("A", "B", "B"), VersionChoice.Named("B")))
    }

    @Test
    fun aNameTheScoreLacksShowsTheFirstVersion() {
        assertEquals(0, shownVersion(listOf("Chorał", "Współczesny"), VersionChoice.Named("Skan")))
        assertEquals("names match exactly", 0, shownVersion(listOf("Cyfrowa", "Skan"), VersionChoice.Named("skan")))
    }

    @Test
    fun allPagesShowsNoVersion() {
        assertNull(shownVersion(listOf("Cyfrowa", "Skan"), VersionChoice.All))
    }

    @Test
    fun mapsShownIndexToPdfIndex() = runBlocking {
        val source = Six()
        val range = PageRange(source, scoreVersions(split(3), 6)[1].pages)
        assertEquals(4, range.pageCount)
        assertEquals(2, range.pdfIndex(0))
        assertEquals(3f, range.pageAspect(0), 0f)
        assertEquals(102f, range.pageWidthPoints(0), 0f)
        range.render(1, 50)
        assertEquals(listOf(3), source.rendered)
        assertEquals(listOf(0, 1, 2, 3), PageRange(source, listOf(0, 1, 2, 3)).pdfPages())
    }

    @Test
    fun closingTheRangeClosesTheSource() {
        val source = Six()
        PageRange(source, listOf(0, 1)).close()
        assertTrue(source.closed)
    }
}
