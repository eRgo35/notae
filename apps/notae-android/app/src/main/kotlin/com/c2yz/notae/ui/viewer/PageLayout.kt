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
 * the pages are lines of music, read as one sheet; with [lineDp] too they were drawn for a width, and each page is
 * that many dp wide ([linePageDp]), centred, and a window narrower than it cuts up to [blankDp] off each side. Whole
 * pages at fit width are [lineDp] wide too, when it is set ([sizedPageDp]).
 */
data class ViewLook(
    val scroll: Boolean,
    val twoPages: Boolean,
    val scale: ViewerScale,
    val lines: Boolean = false,
    val lineDp: Float = 0f,
    val blankDp: Float = 0f,
    val whitePaper: Boolean = false,
)

/** The line-by-line view of a drawing from before widths, whatever the stored choices. */
val LINES_LOOK = ViewLook(scroll = true, twoPages = false, scale = ViewerScale.FitWidth, lines = true)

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

/** How much wider than its width a drawing's page may be before its lines count as not broken. */
private const val MOST_ACROSS = 1.25f

/**
 * A drawing whose page ([pageWidthPoints] wide) is over a quarter wider than the width it was drawn for: its lines did
 * not break, and shrunk to the window they would be unreadable. An old drawing, without a width, never is.
 */
fun tooWide(file: LineFile, pageWidthPoints: Float): Boolean =
    file.widthMm?.let { pageWidthPoints * MM_PER_POINT > MOST_ACROSS * it.toFloat() } == true

/** One UI's side margin: lines of music never come nearer the window's edges. */
const val LINE_MARGIN_DP = 24f

/** The side margin in a COMPACT window (under 600 dp), a phone held upright, where more of the line fits instead. */
const val COMPACT_LINE_MARGIN_DP = 8f

/**
 * The notation sizes the View menu steps through, in percent of the printed size, each about a fifth bigger. The core
 * starts at 65 %: LilyPond's 11 pt lyrics then come out at 16 dp, the app's body text.
 */
val NOTATION_SIZES = listOf(25, 30, 37, 45, 55, 65, 80, 95, 115, 140, 170)

/** The notation size, in percent, until the core gives one: as the core's own default. */
const val DEFAULT_NOTATION_SIZE = 65

/**
 * The room for lines of music in a window [windowDp] wide: its width less [LINE_MARGIN_DP] on each side, or
 * [COMPACT_LINE_MARGIN_DP] under 600 dp.
 */
fun lineRoomDp(windowDp: Float): Float =
    (windowDp - 2 * (if (windowDp < 600f) COMPACT_LINE_MARGIN_DP else LINE_MARGIN_DP)).coerceAtLeast(1f)

/** The blank a drawing's page has on each side of its lines, in millimetres (`notae build --notation`). */
private const val PAGE_BLANK_MM = 3.5f

/** How much over the size chosen a phone may show the notes to fill its width; less than a step, so each step differs. */
private const val MOST_FILL = 1.1f

/** Chant's lines may reach into the blank beside them, so its pages are never cut there. */
private fun chant(file: LineFile): Boolean = file.path.substringAfterLast('/').startsWith("chant")

/**
 * The scale (1 for the printed size) a drawing [file] is shown at for the notation size [zoom] in a window [windowDp]
 * wide: the size, or less, so that its lines fit [lineRoomDp] (chant: its whole page fits the window). Under 600 dp the
 * notes grow up to [MOST_FILL] to fill the room (#217). Null for an old drawing, without a width.
 */
fun lineScale(file: LineFile, windowDp: Float, zoom: Float): Float? {
    val width = file.widthMm?.toFloat() ?: return null
    if (chant(file)) return min(zoom, windowDp * MM_PER_DP / (width + 2 * PAGE_BLANK_MM))
    return min(if (windowDp < 600f) zoom * MOST_FILL else zoom, lineRoomDp(windowDp) * MM_PER_DP / width)
}

/**
 * How wide, in dp, a page of [file] ([pageWidthPoints] wide, its lines and their margins) is shown at its [lineScale].
 * It is centred, so a window wider than the lines leaves the rest beside them. Null for an old drawing.
 */
fun linePageDp(file: LineFile, pageWidthPoints: Float, windowDp: Float, zoom: Float): Float? =
    lineScale(file, windowDp, zoom)?.let { pageWidthPoints * MM_PER_POINT * it / MM_PER_DP }

/** How much of each side of that page, in dp, is blank and may be cut off by a narrower window; none for chant. */
fun lineBlankDp(file: LineFile, windowDp: Float, zoom: Float): Float =
    if (chant(file)) 0f else lineScale(file, windowDp, zoom)?.let { PAGE_BLANK_MM * it / MM_PER_DP } ?: 0f

/** What makes a page of words alone, set larger, look as large as the lyrics under notes: small letters of 6.5 pt and 5.8 pt. */
private const val TEXT_SCALE = 0.9f

/**
 * How wide, in dp, a whole page [pageWidthPoints] wide is shown among lines of music at the notation size [zoom], so that
 * its notes, or its words when it has [textAlone], are as large as theirs: no wider than lets its ink, [ink] of its width,
 * fit [lineRoomDp], or the page fit the window [windowDp] wide.
 */
fun sizedPageDp(pageWidthPoints: Float, ink: ClosedFloatingPointRange<Float>, textAlone: Boolean, windowDp: Float, zoom: Float): Float {
    val size = zoom * (if (windowDp < 600f) MOST_FILL else 1f) * (if (textAlone) TEXT_SCALE else 1f)
    val most = maxOf(windowDp, lineRoomDp(windowDp) / (ink.endInclusive - ink.start).coerceAtLeast(0.01f))
    return min(pageWidthPoints * MM_PER_POINT * size / MM_PER_DP, most)
}

/**
 * The part of the width of a page [pageDp] wide that a window [windowDp] wide shows: all of it, or its middle, moved as
 * far as it takes to show [ink] and, where there is room, a margin beside it.
 */
fun shownAcross(pageDp: Float, ink: ClosedFloatingPointRange<Float>, windowDp: Float): ClosedFloatingPointRange<Float> {
    if (pageDp <= windowDp) return 0f..1f
    // The window's width comes in whole dp, rounded down: up to one more reaches its edges.
    val share = ((windowDp + 1f) / pageDp).coerceAtMost(1f)
    val margin = ((share - (ink.endInclusive - ink.start)) / 2).coerceIn(0f, COMPACT_LINE_MARGIN_DP / pageDp)
    val start = ((1f - share) / 2).coerceAtLeast(ink.endInclusive + margin - share).coerceAtMost(ink.start - margin).coerceIn(0f, 1f - share)
    return start..start + share
}

/** The notation size a step [larger] or smaller than [percent], from [NOTATION_SIZES]; null past the end. */
fun notationStep(percent: Int, larger: Boolean): Int? =
    if (larger) NOTATION_SIZES.firstOrNull { it > percent } else NOTATION_SIZES.lastOrNull { it < percent }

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
