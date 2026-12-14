package com.c2yz.notae.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.QrMatrix

/**
 * The core's [QrMatrix] drawn square, with a quiet zone of [QUIET_ZONE] modules on each side: dark modules black on
 * white in both themes, as scanners expect. Each module is a whole number of pixels, so the edges stay sharp; the code
 * sits centred in what is left over.
 */
@Composable
fun QrCode(matrix: QrMatrix, modifier: Modifier = Modifier) {
    val size = matrix.size.toInt()
    Canvas(modifier.size(224.dp)) {
        val side = minOf(this.size.width, this.size.height)
        val module = kotlin.math.floor(side / (size + 2 * QUIET_ZONE)).coerceAtLeast(1f)
        val drawn = module * (size + 2 * QUIET_ZONE)
        val left = (this.size.width - drawn) / 2
        val top = (this.size.height - drawn) / 2
        drawRect(Color.White, Offset(left, top), Size(drawn, drawn))
        for (row in 0 until size) {
            for (column in 0 until size) {
                if (matrix.dark.getOrElse(row * size + column) { false }) {
                    drawRect(Color.Black, Offset(left + (column + QUIET_ZONE) * module, top + (row + QUIET_ZONE) * module), Size(module, module))
                }
            }
        }
    }
}

/** The blank border a QR code needs around it, in modules (the standard's four). */
private const val QUIET_ZONE = 4
