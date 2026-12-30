package com.c2yz.notae.ui.viewer

import androidx.compose.ui.graphics.ImageBitmap
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.ViewerNotes
import com.c2yz.notae.platform.PageSource

/** The first page number of the lines of native notation (the core's `FIRST_LINE_PAGE`); a PDF's pages are all before it. */
private const val FIRST_LINE_PAGE = 200_000_000u

/** The page numbers one drawing's lines may take (the core's `LINES_PER_DRAWING`). */
private const val LINES_PER_DRAWING = 100_000u

private val PageOverlay.drawn: Boolean get() = strokes.isNotEmpty() || texts.isNotEmpty()

/** Marks on the PDF's pages. */
internal val Overlay.onPages: Boolean get() = pages.any { it.page < FIRST_LINE_PAGE && it.drawn }

/** Marks on lines of native notation. */
internal val Overlay.onLines: Boolean get() = pages.any { it.page >= FIRST_LINE_PAGE && it.drawn }

/** Marks on lines of the drawing [file]. */
private fun Overlay.isOn(file: LineFile): Boolean = pages.any { it.page >= file.firstPage && it.page - file.firstPage < LINES_PER_DRAWING && it.drawn }

/** The drawings line by line shows for [version]: that one's, or every version's for null (All pages), less those [without]. */
internal fun ViewerNotes?.drawingsOf(version: Int?, without: Set<String>): List<List<LineFile>> {
    val all = this?.byVersion.orEmpty()
    return (if (version == null) all else listOfNotNull(all.getOrNull(version)))
        .map { files -> files.filterNot { it.path in without } }
        .filter { it.isNotEmpty() }
}

/**
 * The drawing to show of each of [drawings] ([pickLineFile]). Marks are on the lines of one width, so a score with [marks]
 * on lines stays at the width they were made on, on every screen.
 */
internal fun pickLines(drawings: List<List<LineFile>>, roomDp: Float, zoom: Float, marks: Overlay?): List<LineFile> {
    val marked = marks?.let { drawings.flatten().lastOrNull(it::isOn) }?.widthMm
    return drawings.mapNotNull { files ->
        files.lastOrNull { marks?.isOn(it) == true } ?: files.firstOrNull { marked != null && it.widthMm == marked } ?: pickLineFile(files, roomDp, zoom)
    }
}

/** How many lines up or down a mark may go from the one it started on. */
private const val REACH = 6

/** A line near another: the page number of its marks, its top below the other's and its height, both in line widths. */
internal class NearLine(val page: Int, val top: Float, val aspect: Float)

/** The lines of [files], open as [sources], one drawing after another as one strip; closing it closes them. */
internal class LineSheet(val files: List<LineFile>, private val sources: List<PageSource>) : PageSource {
    override val pageCount: Int = sources.sumOf { it.pageCount }

    private fun <T> at(index: Int, get: (drawing: Int, line: Int) -> T): T {
        var line = index
        sources.forEachIndexed { drawing, source ->
            if (line < source.pageCount) return get(drawing, line)
            line -= source.pageCount
        }
        throw IndexOutOfBoundsException("line $index of $pageCount")
    }

    override fun pageAspect(index: Int): Float = at(index) { drawing, line -> sources[drawing].pageAspect(line) }

    override fun pageWidthPoints(index: Int): Float = at(index) { drawing, line -> sources[drawing].pageWidthPoints(line) }

    override suspend fun render(index: Int, widthPx: Int): ImageBitmap {
        val (source, line) = at(index) { drawing, line -> sources[drawing] to line }
        return source.render(line, widthPx)
    }

    override fun close() = sources.forEach { it.close() }

    /** The page number marks on line [index] are kept under. */
    fun markPage(index: Int): Int = at(index) { drawing, line -> files[drawing].firstPage.toInt() + line }

    /** The index of the line whose marks are kept under [page]; null for none of these. */
    fun lineOf(page: Int): Int? {
        var before = 0
        files.forEachIndexed { drawing, file ->
            val line = page - file.firstPage.toInt()
            if (line in 0 until sources[drawing].pageCount) return before + line
            before += sources[drawing].pageCount
        }
        return null
    }

    /** The line whose marks are kept under [page] and those near it, whose marks may reach it. */
    fun near(page: Int): List<NearLine> {
        val at = lineOf(page) ?: return emptyList()
        val first = (at - REACH).coerceAtLeast(0)
        var top = -(first until at).sumOf { pageAspect(it).toDouble() }.toFloat()
        return (first..(at + REACH).coerceAtMost(pageCount - 1)).map { index ->
            val aspect = pageAspect(index)
            NearLine(markPage(index), top, aspect).also { top += aspect }
        }
    }

    /** The drawings whose lines did not break ([tooWide]). */
    fun tooWide(): List<LineFile> = files.filterIndexed { at, file -> sources[at].let { it.pageCount > 0 && tooWide(file, it.pageWidthPoints(0)) } }

    /** The bar maps of the drawings, [read] by path, as one of the whole strip; null when none has one. */
    suspend fun bars(read: suspend (String) -> BarMap?): BarMap? {
        val maps = files.map { file -> file.bars?.let { read(it) } }
        return if (maps.all { it == null }) null else joinBarMaps(maps.mapIndexed { at, map -> map to sources[at].pageCount })
    }

    companion object {
        /** Opens [files] with [open]; when one cannot be, those before it are closed. */
        suspend fun open(files: List<LineFile>, open: suspend (String) -> PageSource): LineSheet {
            val opened = mutableListOf<PageSource>()
            try {
                files.forEach { opened += open(it.path) }
            } catch (failure: Exception) {
                opened.forEach { it.close() }
                throw failure
            }
            return LineSheet(files, opened)
        }
    }
}
