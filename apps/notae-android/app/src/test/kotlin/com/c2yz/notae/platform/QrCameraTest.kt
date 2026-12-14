package com.c2yz.notae.platform

import com.c2yz.notae.core.DocumentContent
import com.c2yz.notae.core.DocumentEntry
import com.c2yz.notae.core.PlatformLibrary
import com.c2yz.notae.core.QrMatrix
import com.c2yz.notae.core.RecordingListener
import com.c2yz.notae.core.testCore
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The camera frame's luma, and a frame of a QR code the core drew read back by the core. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QrCameraTest {
    @get:Rule
    val dataDir = TemporaryFolder()

    @Test
    fun lumaOf_drops_row_padding() {
        // 3×2 pixels in rows of 5 bytes; the last row stops at its last pixel, as a camera's Y plane may.
        val plane = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 9, 9, 4, 5, 6))

        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), lumaOf(plane, rowStride = 5, width = 3, height = 2))
    }

    @Test
    fun decode_finds_a_rendered_qr() {
        val core = testCore(dataDir.root.path, NoLibrary, RecordingListener())
        try {
            // Create makes the code at once; nothing is sent before the host asks for a request.
            assertNull(core.syncCreate(SERVER))
            val words = requireNotNull(core.syncWords())
            val matrix = requireNotNull(core.syncQr())
            val (gray, width, height) = cameraFrame(matrix)

            val payload = requireNotNull(core.syncDecodeQr(gray, width.toUInt(), height.toUInt()))

            assertEquals(SERVER, payload.server)
            assertEquals(words, payload.words)
        } finally {
            core.close()
        }
    }

    /**
     * [matrix] as a camera would see it: 4 pixels a module, a 4-module quiet zone, dark 0 and light 255, in a Y plane
     * whose rows are padded to a 64-byte stride, read back with [lumaOf].
     */
    private fun cameraFrame(matrix: QrMatrix): Triple<ByteArray, Int, Int> {
        val size = matrix.size.toInt()
        val side = (size + 2 * QUIET) * SCALE
        val stride = (side + 63) / 64 * 64
        val plane = ByteArray(stride * side) { 0x55 }
        for (y in 0 until side) for (x in 0 until side) {
            val column = x / SCALE - QUIET
            val row = y / SCALE - QUIET
            val dark = row in 0 until size && column in 0 until size && matrix.dark[row * size + column]
            plane[y * stride + x] = if (dark) 0 else 255.toByte()
        }
        return Triple(lumaOf(ByteBuffer.wrap(plane), stride, side, side), side, side)
    }

    private companion object {
        const val SERVER = "https://sync.example.com"
        const val SCALE = 4
        const val QUIET = 4
    }
}

/** No library folder: sync needs none. */
private object NoLibrary : PlatformLibrary {
    override fun checkRoot(handle: String) = error("no library folder")

    override fun enumerate(handle: String): List<DocumentEntry> = error("no library folder")

    override fun hash(handle: String, path: String): DocumentContent = error("no library folder")

    override fun readFile(handle: String, path: String): ByteArray? = error("no library folder")

    override fun extractTextLayer(handle: String, path: String): String? = error("no library folder")

    override fun renderThumbnail(handle: String, path: String, outPng: String): Boolean = error("no library folder")
}
