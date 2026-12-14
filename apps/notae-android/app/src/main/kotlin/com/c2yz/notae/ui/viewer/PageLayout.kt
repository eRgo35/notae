package com.c2yz.notae.ui.viewer

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.ViewerLayout
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.WidthClass
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How the viewer shows a score: [scroll]ed or turned, [twoPages] side by side, at [scale] (never `Auto`). With [lines]
 * the pages are lines of music, read as one sheet; with [fill] too they were drawn for the window's width and fill it,
 * each page [across] times the window's width ([lineFill]).
 */
data class ViewLook(
    val scroll: Boolean,
    val twoPages: Boolean,
    val scale: ViewerScale,
    val lines: Boolean = false,
    val fill: Boolean = false,
    val across: Float = 1f,
    val whitePaper: Boolean = false,
)

/** The line-by-line view of a drawing from before widths, whatever the stored choices. */
val LINES_LOOK = ViewLook(scroll = true, twoPages = false, scale = ViewerScale.FitWidth, lines = true)

/** The line-by-line view of a drawing picked for the window's width ([pickLineFile]): it fills the width. */
val FILLED_LINES_LOOK = LINES_LOOK.copy(fill = true)

/** Millimetres in a dp, which is 1/160 inch. */
private const val MM_PER_DP = 0.15875f

/**
 * The drawing of [files] (one kind's, narrowest first) for a window [windowDp] wide zoomed by [zoom]: the widest whose
 * lines fit the window's millimetres divided by the zoom, or the narrowest when none does. An old single drawing,
 * without a width, is the one there is.
 */
fun pickLineFile(files: List<LineFile>, windowDp: Float, zoom: Float): LineFile? {
    val target = windowDp * MM_PER_DP / zoom
    return files.lastOrNull { file -> file.widthMm?.let { it.toFloat() <= target } == true } ?: files.firstOrNull()
}

/** Millimetres in a PDF point, which is 1/72 inch. */
private const val MM_PER_POINT = 25.4f / 72f

/** What a drawing's page has beside its lines: 3.5 mm on each side. */
private const val LINE_MARGINS_MM = 7f

/** How much wider than its width a drawing's page may be before its lines count as not broken. */
private const val MOST_ACROSS = 1.25f

/**
 * A drawing whose page ([pageWidthPoints] wide) is over a quarter wider than the width it was drawn for: its lines did
 * not break, and shrunk to the window they would be unreadable. An old drawing, without a width, never is.
 */
fun tooWide(file: LineFile, pageWidthPoints: Float): Boolean =
    file.widthMm?.let { pageWidthPoints * MM_PER_POINT > MOST_ACROSS * it.toFloat() } == true

/**
 * How many times the window's width a page of [file] ([pageWidthPoints] wide) is shown, so that its lines and their
 * margins fill the window: a page wider than them keeps the lines on its left, and the rest passes the right edge, to
 * be panned to. Never under 1; 1 for an old drawing.
 */
fun lineFill(file: LineFile?, pageWidthPoints: Float): Float =
    file?.widthMm?.let { maxOf(1f, pageWidthPoints * MM_PER_POINT / (it.toFloat() + LINE_MARGINS_MM)) } ?: 1f

/** Line [line] of [from] lines as the line the same way down [to] lines. */
fun sameFraction(line: Int, from: Int, to: Int): Int =
    if (from <= 0 || to <= 0) 0 else (line.toFloat() * to / from).roundToInt().coerceIn(0, to - 1)

/**
 * The look from the stored choices; each `Auto` is what 0.8.0 did: two pages in a landscape window of EXPANDED width
 * and REGULAR height, else one; on a COMPACT height a scroll at fit width, else turned pages at fit page.
 */
fun resolveLook(
    layout: ViewerLayout,
    pages: ViewerPages,
    scale: ViewerScale,
    landscape: Boolean,
    width: WidthClass,
    height: HeightClass,
): ViewLook {
    val short = height == HeightClass.COMPACT
    return ViewLook(
        scroll = when (layout) {
            ViewerLayout.AUTO -> short
            ViewerLayout.PAGES -> false
            ViewerLayout.SCROLL -> true
        },
        twoPages = when (pages) {
            ViewerPages.AUTO -> landscape && width == WidthClass.EXPANDED && !short
            ViewerPages.ONE -> false
            ViewerPages.TWO -> true
        },
        scale = if (scale == ViewerScale.Auto) (if (short) ViewerScale.FitWidth else ViewerScale.FitPage) else scale,
    )
}

/** The pages shown side by side, in order: pairs 1–2, 3–4, … when [twoPages] (an odd last page alone), else one each. */
fun rowsFor(pageCount: Int, twoPages: Boolean): List<IntRange> {
    val step = if (twoPages) 2 else 1
    return (0 until pageCount step step).map { first -> first..min(first + step - 1, pageCount - 1) }
}

/** The row holding [page]; 0 when none does. */
fun rowOf(page: Int, rows: List<IntRange>): Int = rows.indexOfFirst { page in it }.coerceAtLeast(0)

private const val POINTS_PER_INCH = 72f

/**
 * The size in pixels of a row of pages (height ÷ width [aspects], printed widths [pointWidths]) sharing one height,
 * [gap] apart, at [scale] in [area]; [dpi] is the screen's, for a percentage of the printed size. A row of fewer pages
 * than [capacity] (the lone last page of two on screen) is fitted as if the missing pages were like its last one, so
 * it keeps the scale of the full rows.
 */
fun rowSize(aspects: List<Float>, pointWidths: List<Float>, area: Size, gap: Float, scale: ViewerScale, dpi: Float, capacity: Int = aspects.size): Size {
    if (aspects.isEmpty()) return Size.Zero
    val safe = aspects.map { it.coerceAtLeast(0.01f) }
    val gaps = gap * (safe.size - 1)
    // The row's width per pixel of shared height.
    val widthPerHeight = safe.sumOf { 1.0 / it }.toFloat()
    val full = safe + List((capacity - safe.size).coerceAtLeast(0)) { safe.last() }
    val fitWidthHeight = (area.width - gap * (full.size - 1)).coerceAtLeast(1f) / full.sumOf { 1.0 / it }.toFloat()
    val height = when (scale) {
        ViewerScale.FitWidth -> fitWidthHeight
        ViewerScale.FitHeight -> area.height
        is ViewerScale.Percent -> (pointWidths.firstOrNull() ?: 595f) / POINTS_PER_INCH * dpi * scale.value.toFloat() / 100f * safe[0]
        ViewerScale.FitPage, ViewerScale.Auto -> min(area.height, fitWidthHeight)
    }
    return Size(height * widthPerHeight + gaps, height)
}

/** Each page's box inside a row of [rowSize], left to right from (0, 0), [gap] apart. */
fun pageBoxes(aspects: List<Float>, rowSize: Size, gap: Float): List<Rect> {
    var left = 0f
    return aspects.map { aspect ->
        val width = rowSize.height / aspect.coerceAtLeast(0.01f)
        Rect(left, 0f, left + width, rowSize.height).also { left += width + gap }
    }
}

/** The most bytes one page's bitmap may take. */
const val MAX_RENDER_BYTES = 48 * 1024 * 1024

/**
 * How wide to render a page whose box is [fitWidth] at the chosen scale: twice that when [zoomed], for a sharp pinch, but
 * never wider than twice the area, nor a bitmap (height ÷ width [aspect], four bytes a pixel) over [MAX_RENDER_BYTES].
 * Past that the page is drawn scaled up; Android refuses to draw a bitmap of 100 MB or more.
 */
fun renderWidth(fitWidth: Float, zoomed: Boolean, aspect: Float, areaWidth: Float): Int {
    val budget = sqrt(MAX_RENDER_BYTES / 4f / aspect.coerceAtLeast(0.01f))
    return (fitWidth * if (zoomed) 2f else 1f).coerceAtMost(areaWidth * 2f).coerceAtMost(budget).roundToInt().coerceAtLeast(1)
}
