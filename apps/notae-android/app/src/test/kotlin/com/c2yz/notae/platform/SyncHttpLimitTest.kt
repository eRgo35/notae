package com.c2yz.notae.platform

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SyncHttpLimitTest {
    @Test
    fun reads_an_answer_up_to_the_limit() {
        val bytes = ByteArray(200_000) { it.toByte() }

        assertArrayEquals(bytes, readAtMost(ByteArrayInputStream(bytes), bytes.size))
    }

    @Test
    fun refuses_an_answer_over_the_limit() {
        val bytes = ByteArray(200_001)

        assertThrows(IOException::class.java) { readAtMost(ByteArrayInputStream(bytes), 200_000) }
    }
}
