package com.c2yz.notae.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A drawing's bar map: read from its file, a tap made a bar and a bar a place. */
@RunWith(RobolectricTestRunner::class)
class BarMapTest {
    // Bar 3 is split by the line break: it ends line 1 and starts line 2. Line 3 is words.
    private val text = """
        {"lines":[
          [{"bar":1,"from":0.05,"to":0.3},{"bar":2,"from":0.3,"to":0.6},{"bar":3,"from":0.6,"to":0.95}],
          [{"bar":3,"from":0.05,"to":0.2},{"bar":4,"from":0.2,"to":0.9}],
          []
        ]}
    """.trimIndent()

    private val map = parseBarMap(text)!!

    @Test
    fun aTapIsTheBarWhoseSpanHoldsIt() {
        assertEquals(1, map.barAt(0, 0.1f))
        assertEquals(2, map.barAt(0, 0.45f))
        assertEquals(3, map.barAt(0, 0.7f))
        assertEquals(3, map.barAt(1, 0.1f))
        assertEquals(4, map.barAt(1, 0.5f))
    }

    @Test
    fun aTapOutsideEveryBarIsTheNearestOnItsLine() {
        assertEquals("the left margin", 1, map.barAt(0, 0.01f))
        assertEquals("the right margin", 3, map.barAt(0, 0.99f))
        assertEquals(4, map.barAt(1, 0.97f))
    }

    @Test
    fun aLineWithoutBarsHasNone() {
        assertNull("words", map.barAt(2, 0.5f))
        assertNull("past the last line", map.barAt(3, 0.5f))
        assertNull(map.barAt(-1, 0.5f))
    }

    @Test
    fun aBarIsPlacedOnTheFirstLineHoldingIt() {
        assertEquals(BarPlace(0, 0.05f, 0.3f), map.placeOf(1))
        assertEquals("split by the break: its first part", BarPlace(0, 0.6f, 0.95f), map.placeOf(3))
        assertEquals(BarPlace(1, 0.2f, 0.9f), map.placeOf(4))
        assertEquals(0.55f, map.placeOf(4)!!.centre, 0.0001f)
        assertNull("not in this drawing", map.placeOf(9))
    }

    @Test
    fun aBadFileIsNoBarMap() {
        for (bad in listOf("", "not json", "[]", """{"bars":[]}""", """{"lines":[[{"bar":1}]]}""", """{"lines":[["x"]]}""")) {
            assertNull(bad, parseBarMap(bad))
        }
    }
}
