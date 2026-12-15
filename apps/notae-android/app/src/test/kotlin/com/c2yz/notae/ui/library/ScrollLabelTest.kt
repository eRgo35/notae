package com.c2yz.notae.ui.library

import com.c2yz.notae.core.LibrarySection
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.ui.components.ScrollLabel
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

    private val sections = listOf(LibrarySection(101u, 199u, "Adwent"), LibrarySection(305u, 399u, "Boże Narodzenie"), LibrarySection(400u, 499u, "Wielki Post"))

    /** Each group's heading and its scores' numbers. */
    private fun split(vararg numbers: String?) = scoreGroups(pieces(*numbers), sections, "Other")
        .map { group -> group.heading to group.entries.map { (it as SetEntry.Piece).row.number } }

    @Test
    fun scoresSplitIntoTheirSections() = assertEquals(
        listOf("Adwent" to listOf("101", "199"), "Boże Narodzenie" to listOf("305")),
        split("101", "199", "305"),
    )

    @Test
    fun unsectionedScoresComeLastUnderOther() = assertEquals(
        listOf("Adwent" to listOf("120"), "Boże Narodzenie" to listOf("310"), "Other" to listOf("7", "200", "800", null, null)),
        split("7", "120", "200", "310", "800", null, null),
    )

    @Test
    fun withEveryScoreOutsideTheSectionsThereIsNoHeading() =
        assertEquals(listOf(null to listOf("7", null)), split("7", null))

    private fun label(index: Int, vararg numbers: String?, step: Int = 10) =
        bubbleLabel(scoreGroups(pieces(*numbers), sections, "Other"), index, step)?.text

    /** Items: the heading Adwent, 120, the heading Boże Narodzenie, 317. A heading stands for the score under it. */
    @Test
    fun bubbleNamesTheSection() {
        assertEquals("Adwent · 120", label(1, "120", "317"))
        assertEquals("Boże Narodzenie · 310", label(2, "120", "317"))
        assertEquals("Boże Narodzenie · 310", label(3, "120", "317"))
        assertEquals("Boże Narodzenie · 310", label(9, "120", "317"))
    }

    @Test
    fun bubbleNamesNoNumberBelowItsSection() = assertEquals("Boże Narodzenie · 305", label(1, "307"))

    @Test
    fun bubbleUnderOtherNamesANumberOnlyForAScoreThatHasOne() {
        // Adwent, 120, Other, 805, no number.
        assertEquals("Other · 800", label(2, "120", "805", null))
        assertEquals("Other", label(4, "120", "805", null))
    }

    @Test
    fun bubbleUsesTheLibraryStep() {
        assertEquals("Boże Narodzenie · 325", label(1, "329", step = 25))
        assertEquals("without headings, the number alone", "25", label(0, "49", step = 25))
    }

    /** Sorted by title, the bubble shows the title's first letter, not a number or a section the rows no longer follow. */
    @Test
    fun title_sort_shows_the_first_letter() {
        val entries = listOf("agnus Dei", "Benedictus", "Ćwiczenie").mapIndexed { index, title ->
            SetEntry.Piece(Fixture.row(index, title).copy(number = "${101 + index}"))
        }
        val groups = scoreGroups(entries, emptyList(), "Other")

        assertEquals(ScrollLabel(null, "A"), bubbleLabel(groups, 0, 10, byTitle = true))
        assertEquals(ScrollLabel(null, "Ć"), bubbleLabel(groups, 2, 10, byTitle = true))
    }
}
