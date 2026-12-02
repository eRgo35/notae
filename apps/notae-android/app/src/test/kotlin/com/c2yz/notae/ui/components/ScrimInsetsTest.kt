package com.c2yz.notae.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.c2yz.notae.nav.shellFrame
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A dialog's or sheet's scrim inside the shell, which keeps the screens clear of the system bars and the cutout. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w915dp-h412dp-xhdpi")
class ScrimInsetsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun showInShell(content: @androidx.compose.runtime.Composable () -> Unit) {
        WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
        compose.setContent { NotaeTheme { Box(Modifier.shellFrame()) { content() } } }
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                compose.activity.window.decorView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 48, 0, 48))
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(64, 0, 0, 0))
                    .build(),
            )
        }
        compose.waitForIdle()
    }

    @Test
    fun a_dialog_scrim_runs_under_the_bars_and_the_cutout() {
        showInShell { NotaeDialog("Dialog", onDismiss = {}) { Text("Body") } }

        val scrim = compose.onNodeWithContentDescription("Close").fetchSemanticsNode()
        assertEquals(0f, scrim.positionInRoot.x, 0.5f)
        assertEquals(0f, scrim.positionInRoot.y, 0.5f)
        assertEquals(915 * 2, scrim.size.width)
        assertEquals(412 * 2, scrim.size.height)
    }

    @Test
    fun a_pane_scrim_stops_at_the_other_pane() {
        showInShell {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) { ActionSheet("Sheet", onDismiss = {}) { Text("Body") } }
                Box(Modifier.weight(1f).fillMaxHeight())
            }
        }

        // Under the cutout on the left and the bars, but not over the pane beside it.
        val scrim = compose.onNodeWithContentDescription("Close").fetchSemanticsNode()
        assertEquals(0f, scrim.positionInRoot.x, 0.5f)
        assertEquals(0f, scrim.positionInRoot.y, 0.5f)
        assertEquals(64 + (915 * 2 - 64) / 2, scrim.size.width)
        assertEquals(412 * 2, scrim.size.height)
    }
}
