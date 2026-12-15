package com.c2yz.notae.ui.library

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The thumbnail shown follows the row's path, including to none. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbnailsTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val dir = TemporaryFolder()

    private var path by mutableStateOf<String?>(null)

    private fun png(name: String, width: Int): String {
        val file = File(dir.root, name)
        val bitmap = Bitmap.createBitmap(width, width, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file.path
    }

    /** Waits for the decode on the IO dispatcher, then lets the assertion report what is shown. */
    private fun settle(done: () -> Boolean) {
        compose.waitForIdle()
        runCatching { compose.waitUntil(5_000, done) }
    }

    @Test
    fun thumbnail_follows_its_path() {
        val a = png("a.png", 10)
        val b = png("b.png", 20)
        path = a
        var shown: ImageBitmap? = null
        compose.setContent { shown = rememberThumbnail(path).value }

        settle { shown?.width == 10 }
        assertEquals("first path", 10, shown?.width)
        path = b
        settle { shown?.width == 20 }
        assertEquals("after the path changed", 20, shown?.width)
        path = null
        compose.waitForIdle()

        assertNull(shown)
    }

    private var cropped by mutableStateOf(false)

    /** The first card's page in a 384 dp grid: Normal ([cropped]) or Relaxed. */
    private fun page(): androidx.compose.ui.geometry.Rect {
        compose.waitForIdle()
        val bounds = compose.onAllNodesWithTag(PAGE_TAG, useUnmergedTree = true).onFirst().getBoundsInRoot()
        return androidx.compose.ui.geometry.Rect(bounds.left.value, bounds.top.value, bounds.right.value, bounds.bottom.value)
    }

    private fun showGrid() = compose.setContent {
        NotaeTheme {
            ScoreGrid(Fixture.rows.map { SetEntry.Piece(it) }, {}, {}, {}, Modifier.width(384.dp).height(2000.dp), cropped = cropped)
        }
    }

    @Test
    fun normal_grid_crops_to_top_half() {
        showGrid()
        val relaxed = page()
        cropped = true
        val normal = page()

        assertEquals("same width", relaxed.width, normal.width, 0.5f)
        assertEquals("half as tall: $normal, $relaxed", 0.5f, normal.height / relaxed.height, 0.06f)
    }

    @Test
    fun relaxed_grid_shows_whole_page() {
        showGrid()
        val relaxed = page()

        // Room for a portrait page, which the page fits whole.
        assertTrue("a page-shaped tile: $relaxed", relaxed.height / relaxed.width > 1.2f)
    }
}
