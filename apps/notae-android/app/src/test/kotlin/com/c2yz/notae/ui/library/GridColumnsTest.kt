package com.c2yz.notae.ui.library

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridColumnsTest {
    @Test
    fun tall_window_keeps_width_columns() = assertEquals(3, gridColumns(600.dp, 16.dp, 176.dp, 900.dp, 1.3f, 64.dp))

    @Test
    fun short_window_adds_columns_until_a_card_fits() {
        val n = gridColumns(700.dp, 16.dp, 176.dp, 300.dp, 1.3f, 64.dp)
        val cell = (700.dp - 16.dp * (n - 1)) / n

        assertTrue("$n columns, cell $cell", n > 3)
        assertTrue("$n columns, cell $cell", cell * 1.3f + 64.dp <= 300.dp)
        assertTrue("$n columns, cell $cell", cell >= 140.dp)
    }

    @Test
    fun never_narrower_than_140dp() {
        val n = gridColumns(496.dp, 16.dp, 176.dp, 80.dp, 1.3f, 64.dp)
        val cell = (496.dp - 16.dp * (n - 1)) / n

        assertTrue("$n columns, cell $cell", cell >= 140.dp)
    }

    /** A phone on its side keeps cards wide enough for a title beside the ⋮, rather than four cards to the row. */
    @Test
    fun a_phone_on_its_side_keeps_three_columns() = assertEquals(3, gridColumns(460.dp, 16.dp, 176.dp, 200.dp, 1.3f, 64.dp))

    /** A large phone on its side (932 × 430: an 804 dp grid, 310 dp visible) keeps four columns; a fifth would shrink its pages. */
    @Test
    fun a_large_phone_on_its_side_keeps_four_columns() = assertEquals(4, gridColumns(804.dp, 16.dp, 176.dp, 310.dp, 1.3f, 64.dp))

    /** A foldable or small tablet (a 490 dp grid) shows three columns, not two huge ones. */
    @Test
    fun mid_size_grid_gets_three_columns() = assertEquals(3, gridColumns(490.dp, 16.dp, 176.dp, 800.dp, 1.3f, 64.dp))

    /** A phone's grid keeps two columns: three would be narrower than a phone's 140 dp card. */
    @Test
    fun phone_grid_keeps_two_columns() = assertEquals(2, gridColumns(330.dp, 16.dp, 140.dp, 500.dp, 1.3f, 64.dp))

    /** A phone at a small screen zoom (a 500 dp window, a 452 dp narrow grid) keeps two columns, not three of 142 dp. */
    @Test
    fun phone_in_portrait_never_gets_a_third_column() =
        assertEquals(2, gridColumns(452.dp, 12.dp, 140.dp, 800.dp, 1.3f, 64.dp, phone = true))

    /** Nor when the banner leaves a short grid, nor at the widest bottom-bar window (a 535 dp grid). */
    @Test
    fun short_phone_in_portrait_keeps_two_columns() {
        assertEquals(2, gridColumns(452.dp, 12.dp, 140.dp, 300.dp, 1.3f, 64.dp, phone = true))
        assertEquals(2, gridColumns(535.dp, 16.dp, 176.dp, 300.dp, 1.3f, 64.dp, phone = true))
    }

    /** The sets grid's cards on the same phone keep two columns too. */
    @Test
    fun phone_sets_grid_keeps_two_columns() = assertEquals(2, gridColumns(452.dp, 12.dp, 140.dp, 300.dp, 0.85f, 88.dp, phone = true))

    /** A phone's columns never go 2 → 3 → 2 → 3 as its width grows past the narrow grid's 480 dp. */
    @Test
    fun phone_columns_do_not_flip_at_the_narrow_boundary() {
        for (window in 360..599) {
            val narrow = window - 24 < 480
            val inner = (window - 24 - if (narrow) 24 else 40).dp
            val columns = gridColumns(inner, if (narrow) 12.dp else 16.dp, if (narrow) 140.dp else 176.dp, 300.dp, 1.3f, 64.dp, phone = true)
            assertEquals("a $window dp phone", 2, columns)
        }
    }

    /** A phone on its side (a 638 dp grid, 200 dp visible): the sets grid's cells stay 200 dp wide, scrolling instead of four narrow cards. */
    @Test
    fun sets_grid_on_a_short_window_keeps_its_cells_wide() {
        val n = gridColumns(638.dp, 16.dp, 200.dp, 200.dp, 0.85f, 88.dp, minShortCell = 200.dp)
        val cell = (638.dp - 16.dp * (n - 1)) / n

        assertEquals(3, n)
        assertTrue("cell $cell", cell >= 200.dp)
    }

    @Test
    fun a_narrow_grid_keeps_one_column() = assertEquals(1, gridColumns(100.dp, 16.dp, 176.dp, 80.dp, 1.3f, 64.dp))
}
