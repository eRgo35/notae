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


    private val widths = listOf(60u, 120u, 180u, 270u).map { LineFile(it, ".notae/notation/abc/chant-$it.pdf", null) }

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
        val old = LineFile(null, ".notae/notation/abc/chant.pdf", null)
        assertEquals(old, pickLineFile(listOf(old), 360f, 1f))
        assertEquals(old, pickLineFile(listOf(old), 1800f, 3f))
        assertNull(pickLineFile(emptyList(), 1280f, 1f))
    }

    /** Points for [mm] millimetres. */
    private fun points(mm: Float) = mm * 72f / 25.4f

    @Test
    fun a_drawing_much_wider_than_its_width_is_too_wide() {
        val drawn = LineFile(120u, ".notae/notation/abc/modern-120.pdf", null)
        // Its lines and 3.5 mm on each side.
        assertFalse(tooWide(drawn, points(127f)))
        assertFalse("up to a quarter wider", tooWide(drawn, points(150f)))
        assertTrue("lines that did not break", tooWide(drawn, points(151f)))
        assertTrue(tooWide(drawn, points(1470f)))
        assertFalse("an old drawing has no width to keep", tooWide(LineFile(null, ".notae/notation/abc/modern.pdf", null), points(1470f)))
    }

    /** The widths `notae build --notation` draws since 0.22.2. */
    private val six = listOf(60u, 75u, 90u, 110u, 165u, 270u).map { LineFile(it, ".notae/notation/abc/modern-$it.pdf", null) }

    /** The notation size until one is chosen, as the core gives it: lyrics of 11 pt at 65 % are 16 dp, the app's body text. */
    private val defaultZoom = 0.65f

    @Test
    fun lines_keep_a_side_margin_of_8_dp_on_a_phone_and_24_dp_from_600_dp() {
        assertEquals(344f, lineRoomDp(360f), 0.001f)
        assertEquals(396f, lineRoomDp(412f), 0.001f)
        assertEquals(583f, lineRoomDp(599f), 0.001f)
        assertEquals(552f, lineRoomDp(600f), 0.001f)
        assertEquals(752f, lineRoomDp(800f), 0.001f)
        assertEquals(1232f, lineRoomDp(1280f), 0.001f)
        assertEquals("never nothing", 1f, lineRoomDp(10f), 0.001f)
    }

    @Test
    fun the_default_size_picks_a_drawing_whose_lyrics_are_body_text() {
        // Phone portrait, phone, tablet portrait, tablet landscape.
        val windows = listOf(360f, 411f, 800f, 1280f)
        assertEquals(listOf(75u, 90u, 165u, 270u), windows.map { pickLineFile(six, lineRoomDp(it), defaultZoom)?.widthMm })
        // Until 0.22.1 the widest of four that fit the whole window, filled to it: notes 95–113 % of print.
        val four = listOf(60u, 120u, 180u, 270u).map { LineFile(it, ".notae/notation/abc/modern-$it.pdf", null) }
        assertEquals(listOf(60u, 60u, 120u, 180u), windows.map { pickLineFile(four, it, 1f)?.widthMm })
        for (window in windows) {
            val file = pickLineFile(six, lineRoomDp(window), defaultZoom)!!
            assertEquals("$window dp: shown at the size chosen", defaultZoom, minOf(lineScale(file, window, defaultZoom)!!, defaultZoom), 0.001f)
        }
    }

    @Test
    fun a_drawing_is_shown_at_its_size_centred_and_never_past_the_margins() {
        val file = LineFile(270u, ".notae/notation/abc/modern-270.pdf", null)
        // 270 mm lines at 65 % on a 1280 dp tablet: 175.5 mm, 1105 dp, with 88 dp each side; the page's own 3.5 mm too.
        assertEquals(1105.5f, lineScale(file, 1280f, 0.65f)!! * 270f / 0.15875f, 0.5f)
        assertEquals((270f + 7f) * 0.65f / 0.15875f, linePageDp(file, points(277f), 1280f, 0.65f)!!, 0.5f)
        // Too big for the room: shrunk until its lines fit it.
        val narrowest = LineFile(60u, ".notae/notation/abc/modern-60.pdf", null)
        assertEquals(344f * 0.15875f / 60f, lineScale(narrowest, 360f, 1.7f)!!, 0.001f)
        assertNull("an old drawing keeps its own width", lineScale(LineFile(null, ".notae/notation/abc/modern.pdf", null), 360f, 0.65f))
        assertNull(linePageDp(LineFile(null, ".notae/notation/abc/modern.pdf", null), points(100f), 360f, 0.65f))
    }

    /** [six]'s drawing for [zoom] on a window [window] dp wide, and its scale. */
    private fun shown(window: Float, zoom: Float): Pair<LineFile, Float> {
        val file = pickLineFile(six, lineRoomDp(window), zoom)!!
        return file to lineScale(file, window, zoom)!!
    }

    @Test
    fun on_a_phone_the_notes_grow_to_fill_the_width() {
        // 90 mm at 65 % would leave 22 dp each side; filled, 8 dp, the page's blank past the window's edges (#217).
        val (file, scale) = shown(412f, 0.65f)
        assertEquals(396f, file.widthMm!!.toFloat() * scale / 0.15875f, 0.1f)
        val page = linePageDp(file, points(97f), 412f, 0.65f)!!
        assertTrue("$page dp is wider than the window", page > 412f)
        assertTrue("only blank is cut", page - 412f < 2 * lineBlankDp(file, 412f, 0.65f))
        for (window in listOf(360f, 412f)) {
            val scales = NOTATION_SIZES.map { shown(window, it / 100f).second }
            NOTATION_SIZES.zip(scales) { size, at -> assertTrue("$window dp, $size %: $at", at <= size / 100f * 1.1f + 0.001f) }
            // Each size up to 95 % is larger than the one before; from there the narrowest drawing fills the width.
            scales.take(8).zipWithNext { small, big -> assertTrue("$window dp: $small, $big", big > small + 0.02f) }
        }
        assertEquals("a tablet keeps the size", 0.65f, shown(800f, 0.65f).second, 0.001f)
    }

    @Test
    fun a_chant_page_is_never_cut() {
        val chant = LineFile(60u, ".notae/notation/abc/chant-60.pdf", null)
        assertEquals("the size chosen", 0.65f, lineScale(chant, 412f, 0.65f)!!, 0.001f)
        // Its lines may reach the page's edge: the whole page fits the window.
        assertEquals(412f, linePageDp(chant, points(67f), 412f, 1.7f)!!, 0.5f)
        assertEquals(0f, lineBlankDp(chant, 412f, 1.7f), 0f)
    }

    @Test
    fun the_size_steps_about_a_fifth_at_a_time_and_stops_at_the_ends() {
        assertEquals(80, notationStep(65, larger = true))
        assertEquals(55, notationStep(65, larger = false))
        assertEquals("from a pinched size, the next one up", 95, notationStep(83, larger = true))
        assertEquals(80, notationStep(83, larger = false))
        assertNull(notationStep(NOTATION_SIZES.last(), larger = true))
        assertNull(notationStep(NOTATION_SIZES.first(), larger = false))
        NOTATION_SIZES.zipWithNext { small, big -> assertTrue("$small → $big", big / small.toFloat() in 1.15f..1.3f) }
    }

    @Test
    fun stepping_up_on_a_tablet_takes_narrower_drawings() {
        val room = lineRoomDp(1280f)
        val picked = NOTATION_SIZES.map { pickLineFile(six, room, it / 100f)?.widthMm }
        assertEquals(listOf(270u, 270u, 270u, 270u, 270u, 270u, 165u, 165u, 165u, 110u, 110u), picked)
        // An old library of four widths still steps through what it has.
        val four = listOf(60u, 120u, 180u, 270u).map { LineFile(it, ".notae/notation/abc/modern-$it.pdf", null) }
        assertEquals(listOf(270u, 180u, 120u), listOf(65, 95, 140).map { pickLineFile(four, room, it / 100f)?.widthMm })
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
