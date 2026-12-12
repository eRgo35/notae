package com.c2yz.notae.ui.library

import com.c2yz.notae.core.SetEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScrollLabelTest {
    private fun pieces(vararg numbers: String?) = numbers.mapIndexed { index, number -> SetEntry.Piece(Fixture.row(index, "Title $index").copy(number = number)) }

    @Test
    fun rounds_down_to_the_step() {
        assertEquals("130", scrollLabel(pieces("137"), 0))
        assertEquals("130", scrollLabel(pieces("130"), 0))
        assertEquals("0", scrollLabel(pieces("7"), 0))
        assertEquals("135", scrollLabel(pieces("137"), 0, step = 5))
    }

    @Test
    fun first_and_last_item_use_their_own_number() {
        val entries = pieces("12", "57", "230")

        assertEquals("10", scrollLabel(entries, 0))
        assertEquals("230", scrollLabel(entries, 2))
    }

    @Test
    fun no_number_uses_the_nearest_number_above() = assertEquals("50", scrollLabel(pieces("12", "57", null, null, "230"), 3))

    @Test
    fun no_number_above_gives_no_label() = assertNull(scrollLabel(pieces(null, null, "230"), 1))

    /** A set's notes count in the list's indices but have no number. */
    @Test
    fun a_sets_note_uses_the_piece_above_it() {
        val (first, second) = pieces("12", "57")
        val note = SetEntry.Note(2u, "note", "Homilia")

        assertEquals("10", scrollLabel(listOf(first, note, second), 1))
        assertEquals("50", scrollLabel(listOf(first, note, second), 2))
    }

    @Test
    fun an_empty_list_gives_no_label() = assertNull(scrollLabel(emptyList(), 0))

    /** The list can shrink a frame before the scroll position follows it. */
    @Test
    fun an_index_past_the_end_uses_the_last_item() = assertEquals("50", scrollLabel(pieces("12", "57"), 9))
}
