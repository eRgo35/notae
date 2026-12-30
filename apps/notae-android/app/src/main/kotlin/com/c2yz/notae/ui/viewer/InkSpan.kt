package com.c2yz.notae.ui.viewer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.platform.PageSource
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How wide a page is drawn to look for its ink: enough for a line of text to show. */
private const val INK_WIDTH_PX = 240

/** Darker than this is ink; lighter is paper. */
private const val PAPER_LUMINANCE = 0.8f

/** The blank kept above and below the ink, as part of the page's height: 3 mm of A4. */
private const val INK_MARGIN = 0.01f

/** Pages taller than this many widths are shown whole: a PDF may claim any size, and the bitmap must fit in memory. */
private const val MOST_ASPECT = 10f

/** A longer PDF keeps its pages whole in a column: finding the ink draws every page before the first one shows. */
internal const val MOST_TRIMMED = 20

private val WHOLE_PAGE = 0f..1f

/** The part of page [index]'s height from its first ink to its last; all of it when it is blank or cannot be drawn. */
internal suspend fun inkSpan(source: PageSource, index: Int): ClosedFloatingPointRange<Float> {
    if (source.pageAspect(index) !in 0f..MOST_ASPECT) return WHOLE_PAGE
    return try {
        val page = source.render(index, INK_WIDTH_PX)
        withContext(Dispatchers.Default) { inkSpan(page) }
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Exception) {
        WHOLE_PAGE
    } catch (_: OutOfMemoryError) {
        WHOLE_PAGE
    }
}

/** This part of page [page]'s height, grown to hold the marks [overlay] has there. */
internal fun ClosedFloatingPointRange<Float>.with(overlay: Overlay?, page: Int): ClosedFloatingPointRange<Float> {
    val marks = overlay?.pages?.firstOrNull { it.page == page.toUInt() } ?: return this
    val ys = marks.strokes.flatMap { it.points.filterIndexed { i, _ -> i % 2 == 1 } } + marks.texts.flatMap { listOf(it.y, it.y + 2 * it.size) }
    if (ys.isEmpty()) return this
    return minOf(start, ys.min() - INK_MARGIN).coerceIn(0f, 1f)..maxOf(endInclusive, ys.max() + INK_MARGIN).coerceIn(0f, 1f)
}

private fun inkSpan(page: ImageBitmap): ClosedFloatingPointRange<Float> {
    val pixels = page.toPixelMap()
    val inked = { y: Int -> (0 until pixels.width).any { x -> pixels[x, y].luminance() < PAPER_LUMINANCE } }
    val first = (0 until pixels.height).firstOrNull(inked) ?: return WHOLE_PAGE
    val last = (pixels.height - 1 downTo first).first(inked)
    return (first.toFloat() / pixels.height - INK_MARGIN).coerceAtLeast(0f)..((last + 1f) / pixels.height + INK_MARGIN).coerceAtMost(1f)
}
