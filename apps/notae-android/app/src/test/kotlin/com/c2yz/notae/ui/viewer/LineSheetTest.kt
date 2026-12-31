package com.c2yz.notae.ui.viewer

import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import com.c2yz.notae.core.ViewerNotes
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several drawings as one strip of lines, and marks kept with their lines. */
class LineSheetTest {
    private val chant = listOf(60u, 165u).map { LineFile(it, "chant-$it.pdf", null, 200_000_000u + it * 100_000u) }
    private val modern = listOf(60u, 165u).map { LineFile(it, "modern-$it.pdf", null, 400_000_000u + it * 100_000u) }
    private val notes = ViewerNotes(listOf(chant, modern))
    private val sheet = LineSheet(listOf(chant[1], modern[1]), listOf(FakeLines(3), FakeLines(4)))
    private val across = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.5f, 0.9f, 0.5f))

    private fun marks(vararg pages: UInt) = Overlay("key", pages.map { PageOverlay(it, listOf(across), emptyList()) })

    @Test
    fun allPagesAreEveryVersionsDrawings() {
        assertEquals(listOf(chant, modern), notes.drawingsOf(null, emptySet()))
        assertEquals(listOf(modern), notes.drawingsOf(1, emptySet()))
        assertEquals("a version without one", emptyList<Any>(), notes.drawingsOf(2, emptySet()))
        assertEquals("one that did not break", listOf(chant, modern.take(1)), notes.drawingsOf(null, setOf("modern-165.pdf")))
    }

    @Test
    fun theLinesFollowOneAnotherAndKeepTheirOwnMarks() {
        assertEquals(7, sheet.pageCount)
        assertEquals(listOf(216_500_000, 216_500_002, 416_500_000, 416_500_003), listOf(0, 2, 3, 6).map(sheet::markPage))
        assertEquals(listOf(0, 2, 3, 6), listOf(216_500_000, 216_500_002, 416_500_000, 416_500_003).map(sheet::lineOf))
        assertNull("a page of the PDF", sheet.lineOf(0))
        assertNull("past the last line", sheet.lineOf(216_500_003))
    }

    @Test
    fun marksKeepTheWidthTheyWereMadeOn() {
        val drawings = notes.drawingsOf(null, emptySet())
        assertEquals(listOf(chant[0], modern[0]), pickLines(drawings, 360f, 1f, null))
        assertEquals("the other drawing follows", listOf(chant[1], modern[1]), pickLines(drawings, 360f, 1f, marks(216_500_001u)))
        assertEquals("marks on the PDF change nothing", listOf(chant[0], modern[0]), pickLines(drawings, 360f, 1f, marks(0u)))
    }

    @Test
    fun aFileThatDoesNotOpenClosesTheOnesBefore() {
        val first = FakeLines(3)
        val failed = runCatching { runBlocking { LineSheet.open(listOf(chant[0], modern[0])) { if (it == "chant-60.pdf") first else throw FileNotFoundException(it) } } }
        assertTrue(failed.isFailure)
        assertTrue(first.closed)
    }

    @Test
    fun theBarMapsAreJoined() {
        val map = BarMap(List(4) { listOf(BarSpan(it + 1, 0f, 1f)) })
        val withBars = LineSheet(listOf(chant[1], modern[1].copy(bars = "bars")), listOf(FakeLines(3), FakeLines(4)))
        val joined = runBlocking { withBars.bars { map } }
        assertEquals(3, joined?.placeOf(1)?.line)
        assertNull(joined?.barAt(0, 0.5f))
        assertNull(runBlocking { sheet.bars { map } })
    }

    @Test
    fun theEraserReachesAMarkFromTheLineBelowIt() {
        val session = DrawSession(null, "key").apply { lines = sheet }
        // A stroke from the second line down into the one under it: both are 60 high.
        session.begin(sheet.markPage(4), 0.5f, 0.5f)
        session.extend(0.5f, 1.5f)
        session.end()
        assertEquals(416_500_001u, session.overlay().pages.single().page)
        session.tool = DrawTool.ERASER
        session.begin(sheet.markPage(5), 0.8f, 0.3f)
        session.end()
        assertEquals("beside it", 1, session.overlay().pages.size)
        session.begin(sheet.markPage(5), 0.5f, 0.3f)
        session.end()
        assertTrue(session.overlay().pages.isEmpty())
    }

    @Test
    fun clearingTheLinesKeepsThePagesMarks() {
        val session = DrawSession(marks(0u, 216_500_001u, 206_000_000u), "key")
        session.clearLines(sheet)
        assertEquals(listOf(0u, 206_000_000u), session.overlay().pages.map { it.page })
        session.undo()
        assertEquals(3, session.overlay().pages.size)
    }

    @Test
    fun aTrimmedPageGrowsToItsMarks() {
        val span = InkSpan(0.2f..0.4f, 0f..1f).with(marks(0u), 0).down
        assertEquals(0.2f, span.start, 0.001f)
        assertEquals(0.51f, span.endInclusive, 0.001f)
        assertEquals(0.2f..0.4f, InkSpan(0.2f..0.4f, 0f..1f).with(marks(0u), 1).down)
    }
}
