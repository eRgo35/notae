package com.c2yz.notae.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A one-letter Polish word (w, z, i, o, a, u) must not end a line: a non-breaking space follows it. */
class PolishStringsTest {
    @Test
    fun no_one_letter_word_is_followed_by_a_breaking_space() {
        val xml = File("src/main/res/values-pl/strings.xml").readText()
        val text = Regex(">([^<>]+)<").findAll(xml).map { it.groupValues[1] }
        val lone = Regex("(^|\\s)[wzioauWZIOAU] ")
        val bad = text.filter { lone.containsMatchIn(it) }.toList()

        assertTrue("one-letter words followed by a breaking space: $bad", bad.isEmpty())
    }
}
