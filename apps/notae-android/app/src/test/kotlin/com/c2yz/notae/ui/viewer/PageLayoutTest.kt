package com.c2yz.notae.ui.viewer

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.ViewerLayout
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.ui.components.HeightClass.COMPACT
import com.c2yz.notae.ui.components.HeightClass.REGULAR
import com.c2yz.notae.ui.components.WidthClass.EXPANDED
import com.c2yz.notae.ui.components.WidthClass.MEDIUM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the viewer resolves its look and sizes a row of pages. */
class PageLayoutTest {
    private val auto = Triple(ViewerLayout.AUTO, ViewerPages.AUTO, ViewerScale.Auto)

    @Test
    fun auto_matches_today() {
        val (l, p, s) = auto
        assertEquals(ViewLook(false, true, ViewerScale.FitPage), resolveLook(l, p, s, true, EXPANDED, REGULAR))
        assertEquals(ViewLook(false, false, ViewerScale.FitPage), resolveLook(l, p, s, false, MEDIUM, REGULAR))
        assertEquals(ViewLook(false, false, ViewerScale.FitPage), resolveLook(l, p, s, false, EXPANDED, REGULAR))
        assertEquals(ViewLook(true, false, ViewerScale.FitWidth), resolveLook(l, p, s, true, MEDIUM, COMPACT))
        assertEquals(ViewLook(true, false, ViewerScale.FitWidth), resolveLook(l, p, s, true, EXPANDED, COMPACT))
    }

    @Test
    fun chosen_values_win_over_auto() {
        assertEquals(
            ViewLook(true, true, ViewerScale.FitHeight),
            resolveLook(ViewerLayout.SCROLL, ViewerPages.TWO, ViewerScale.FitHeight, false, MEDIUM, REGULAR),
        )
        assertEquals(
            ViewLook(false, false, ViewerScale.Percent(150u)),
            resolveLook(ViewerLayout.PAGES, ViewerPages.ONE, ViewerScale.Percent(150u), true, EXPANDED, COMPACT),
        )
    }

    @Test
    fun rows_pair_pages_odd_last_alone_in_scroll() {
        assertEquals(listOf(0..1, 2..3, 4..4), rowsFor(5, twoPages = true))
        assertEquals(listOf(0..0, 1..1, 2..2), rowsFor(3, twoPages = false))
        assertEquals(emptyList<IntRange>(), rowsFor(0, twoPages = true))
    }

    @Test
    fun the_row_holding_a_page_survives_a_change() {
        assertEquals(1, rowOf(3, rowsFor(5, true)))
        assertEquals(3, rowOf(3, rowsFor(5, false)))
        assertEquals(0, rowOf(9, emptyList()))
    }

    private fun size(pages: Int, scale: ViewerScale, area: Size = Size(1000f, 800f), dpi: Float = 320f) =
        rowSize(List(pages) { 1.414f }, List(pages) { 595f }, area, 10f, scale, dpi)

    private fun assertSize(expected: Size, actual: Size) {
        assertEquals(expected.width, actual.width, 0.5f)
        assertEquals(expected.height, actual.height, 0.5f)
    }

    @Test
    fun fit_page_fits_both_sides() {
        assertSize(Size(565.8f, 800f), size(1, ViewerScale.FitPage))
        // Two A4 side by side in a narrow area: the width limits them.
        assertSize(Size(600f, (295f * 1.414f)), size(2, ViewerScale.FitPage, Size(600f, 800f)))
    }

    @Test
    fun fit_width_fills_the_width() = assertSize(Size(1000f, 1414f), size(1, ViewerScale.FitWidth))

    @Test
    fun fit_height_fills_the_height() = assertSize(Size(2 * 565.8f + 10f, 800f), size(2, ViewerScale.FitHeight))

    @Test
    fun hundred_percent_is_printed_size() {
        assertEquals(2644.4f, size(1, ViewerScale.Percent(100u)).width, 0.5f)
        assertEquals(1322.2f, size(1, ViewerScale.Percent(50u)).width, 0.5f)
        assertEquals(2 * 1322.2f + 10f, size(2, ViewerScale.Percent(50u)).width, 0.5f)
    }

    @Test
    fun boxes_sit_side_by_side_with_the_gap() {
        val boxes = pageBoxes(listOf(1.414f, 1.414f), Size(2 * 565.8f + 10f, 800f), 10f)
        assertEquals(2, boxes.size)
        assertEquals(Rect(0f, 0f, 565.8f, 800f).right, boxes[0].right, 0.5f)
        assertEquals(575.8f, boxes[1].left, 0.5f)
        assertEquals(800f, boxes[1].bottom, 0.5f)
    }

    @Test
    fun a_lone_last_page_keeps_the_scale_of_the_pairs() {
        val pair = size(2, ViewerScale.FitWidth)
        val lone = rowSize(listOf(1.414f), listOf(595f), Size(1000f, 800f), 10f, ViewerScale.FitWidth, 320f, capacity = 2)
        assertEquals(pair.height, lone.height, 0.5f)
        assertEquals((pair.width - 10f) / 2f, lone.width, 0.5f)
    }

    @Test
    fun a_render_stays_under_the_bitmap_budget() {
        // 200 % of an A4 page on an 11" tablet: 4529 px wide would be a 116 MB bitmap.
        val width = renderWidth(4529f, zoomed = false, aspect = 1.414f, areaWidth = 2560f)
        assertTrue(width * (width * 1.414f) * 4f <= MAX_RENDER_BYTES)
        // A zoomed page renders twice as sharp while that fits.
        assertEquals(1600, renderWidth(800f, zoomed = true, aspect = 1.414f, areaWidth = 2560f))
        assertEquals(800, renderWidth(800f, zoomed = false, aspect = 1.414f, areaWidth = 2560f))
    }

    @Test
    fun zoom_reaches_from_half_the_fit_to_four_times_the_print() {
        // At fit page: half of it up to four printed pages.
        val atFit = zoomBounds(baseHeight = 1600f, fitHeight = 1600f, printedHeight = 3739f)
        assertEquals(0.5f, atFit.start, 0.001f)
        assertEquals(4f * 3739f / 1600f, atFit.endInclusive, 0.001f)
        // At 200 %: down to half the fit, up to 400 % (2x), not 800 %.
        val at200 = zoomBounds(baseHeight = 7478f, fitHeight = 1600f, printedHeight = 3739f)
        assertEquals(800f / 7478f, at200.start, 0.001f)
        assertEquals(2f, at200.endInclusive, 0.001f)
        // The chosen scale itself is always in range.
        val tiny = zoomBounds(baseHeight = 400f, fitHeight = 4000f, printedHeight = 50f)
        assertTrue(1f in tiny)
    }


    private val widths = listOf(60u, 120u, 180u, 270u).map { LineFile(it, ".notae/notation/abc/chant-$it.pdf") }

    @Test
    fun the_widest_drawing_that_fits_the_window_is_picked() {
        // A phone: 360 dp is 57 mm, under the narrowest, which it gets anyway.
        assertEquals(60u, pickLineFile(widths, 360f, 1f)?.widthMm)
        assertEquals(60u, pickLineFile(widths, 430f, 1f)?.widthMm)
        // 120 mm is 756 dp.
        assertEquals(60u, pickLineFile(widths, 755f, 1f)?.widthMm)
        assertEquals(120u, pickLineFile(widths, 800f, 1f)?.widthMm)
        assertEquals(180u, pickLineFile(widths, 1280f, 1f)?.widthMm)
        assertEquals(270u, pickLineFile(widths, 1800f, 1f)?.widthMm)
    }

    @Test
    fun zooming_in_picks_a_narrower_drawing() {
        assertEquals(180u, pickLineFile(widths, 1280f, 1.1f)?.widthMm)
        assertEquals(120u, pickLineFile(widths, 1280f, 1.2f)?.widthMm)
        assertEquals(60u, pickLineFile(widths, 1280f, 3f)?.widthMm)
        assertEquals("never narrower than the narrowest", 60u, pickLineFile(widths, 1280f, 10f)?.widthMm)
        assertEquals("zoomed out, wider", 270u, pickLineFile(widths, 1280f, 0.7f)?.widthMm)
    }

    @Test
    fun an_old_single_drawing_is_always_picked() {
        val old = LineFile(null, ".notae/notation/abc/chant.pdf")
        assertEquals(old, pickLineFile(listOf(old), 360f, 1f))
        assertEquals(old, pickLineFile(listOf(old), 1800f, 3f))
        assertNull(pickLineFile(emptyList(), 1280f, 1f))
    }

    /** Points for [mm] millimetres. */
    private fun points(mm: Float) = mm * 72f / 25.4f

    @Test
    fun a_drawing_much_wider_than_its_width_is_too_wide() {
        val drawn = LineFile(120u, ".notae/notation/abc/modern-120.pdf")
        // Its lines and 3.5 mm on each side.
        assertFalse(tooWide(drawn, points(127f)))
        assertFalse("up to a quarter wider", tooWide(drawn, points(150f)))
        assertTrue("lines that did not break", tooWide(drawn, points(151f)))
        assertTrue(tooWide(drawn, points(1470f)))
        assertFalse("an old drawing has no width to keep", tooWide(LineFile(null, ".notae/notation/abc/modern.pdf"), points(1470f)))
    }

    @Test
    fun a_page_wider_than_its_lines_passes_the_right_edge() {
        val drawn = LineFile(120u, ".notae/notation/abc/modern-120.pdf")
        assertEquals("its lines and margins fill the window", 1f, lineFill(drawn, points(127f)), 0.001f)
        assertEquals("never narrower than the window", 1f, lineFill(drawn, points(100f)), 0.001f)
        assertEquals(1.15f, lineFill(drawn, points(127f * 1.15f)), 0.001f)
        assertEquals(1f, lineFill(LineFile(null, ".notae/notation/abc/modern.pdf"), points(300f)), 0.001f)
    }

    @Test
    fun the_line_read_keeps_its_place_in_another_drawing() {
        assertEquals(20, sameFraction(10, 40, 80))
        assertEquals(5, sameFraction(10, 40, 20))
        assertEquals(0, sameFraction(0, 40, 80))
        assertEquals("the last stays in range", 19, sameFraction(39, 40, 20))
    }

    /** [inkMatrix] applied to an opaque pixel of 0–255 channels: red, green, blue, alpha. */
    private fun inked(ink: Color, r: Float, g: Float, b: Float): List<Float> {
        val m = inkMatrix(ink).values
        return (0 until 4).map { row -> m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 3] * 255f + m[row * 5 + 4] }
    }

    @Test
    fun lines_are_inked_in_the_text_colour_on_nothing() {
        val ink = Color(0xFFE6E8EC)
        val black = inked(ink, 0f, 0f, 0f)
        assertEquals(listOf(ink.red, ink.green, ink.blue, 1f).map { it * 255f }, black)
        assertEquals("white is transparent", 0f, inked(ink, 255f, 255f, 255f)[3], 0.01f)
        assertEquals("grey is half", 127.5f, inked(ink, 127.5f, 127.5f, 127.5f)[3], 0.01f)
        assertEquals("the colour does not change", black.take(3), inked(ink, 127.5f, 127.5f, 127.5f).take(3))
    }
}
