package com.c2yz.notae.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import com.c2yz.notae.platform.PageSource
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A notation file of [pageCount] lines, [width] points wide (400 by default): a heading, staves of [staff] lines (4 for chant, 5 for modern)
 * with notes, and a tall block of verses at the end. It records the widths [rendered] by page.
 */
class FakeLines(override val pageCount: Int, private val staff: Int = 4, private val width: Float = WIDTH) : PageSource {
    val rendered = mutableMapOf<Int, Int>()
    var closed = false

    private fun height(index: Int): Float = when (index) {
        0 -> 15f
        pageCount - 1 -> 544f
        else -> 60f
    }

    override fun pageAspect(index: Int): Float = height(index) / width

    override fun pageWidthPoints(index: Int): Float = width

    override suspend fun render(index: Int, widthPx: Int): ImageBitmap {
        rendered[index] = widthPx
        val point = widthPx / width
        val bitmap = ImageBitmap(widthPx, max(1, (widthPx * pageAspect(index)).roundToInt()))
        val canvas = Canvas(bitmap)
        val ink = Paint().apply { color = Color.Black }
        val bar = { x: Float, y: Float, w: Float, h: Float -> canvas.drawRect(Rect(Offset(x, y) * point, Size(w, h) * point), ink) }
        canvas.drawRect(Rect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), Paint().apply { color = Color.White })
        when (index) {
            0 -> bar(120f, 4f, 160f, 7f)
            pageCount - 1 -> for (line in 0 until 30) bar(40f, 10f + line * 18f, if (line % 5 == 4) 180f else 320f, 5f)
            else -> {
                for (line in 0 until staff) bar(0f, 10f + line * 6f, width, 0.6f)
                for (note in 0 until 24) {
                    val y = 8f + (note * 7 + index * 3) % 5 * 4f
                    bar(20f + note * 15f, y, 5f, 4f)
                    if (staff == 5) bar(24.4f + note * 15f, y - 12f, 0.6f, 13f)
                    if (note % 3 != 2) bar(17f + note * 15f, 46f, 11f, 5f)
                }
            }
        }
        return bitmap
    }

    override fun close() {
        closed = true
    }

    private companion object {
        const val WIDTH = 400f
    }
}
