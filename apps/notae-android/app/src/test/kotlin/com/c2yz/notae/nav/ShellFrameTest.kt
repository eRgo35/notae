package com.c2yz.notae.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import com.c2yz.notae.platform.LinkException
import com.c2yz.notae.platform.ZipImport
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shell keeps every screen clear of the system bars. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ShellFrameTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun content_stays_clear_of_the_system_bars() {
        WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
        compose.setContent {
            NotaeTheme { Box(Modifier.shellFrame().fillMaxSize().testTag("content")) }
        }
        val bars = Insets.of(0, 48, 0, 96)
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), bars).build(),
            )
        }
        compose.waitForIdle()

        val bounds = compose.onNodeWithTag("content").fetchSemanticsNode().boundsInRoot
        assertEquals(48f, bounds.top, 0.5f)
        assertEquals(800f * 2 - 48f - 96f, bounds.height, 0.5f)
    }

    /** The app as MainActivity draws it, on a phone with a 48 px status bar and a 96 px navigation bar. */
    private fun showApp(state: ZipImport) {
        WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
        val zip = ZipImports(state, {}, {}, {}, {})
        compose.setContent { NotaeTheme { NotaeNavDisplay(Fixture.library(), {}, {}, zip = zip) } }
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                compose.activity.window.decorView,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 48, 0, 96)).build(),
            )
        }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun a_zip_import_dialog_floats_12_dp_above_the_navigation_bar_on_a_phone() {
        showApp(ZipImport.Downloading("nutki-nightly", 15_000_000, 91_000_000))

        val card = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNode().boundsInRoot
        assertEquals(891f * 2 - 96 - 24, card.bottom, 0.5f)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun a_zip_import_dialog_scrim_runs_under_the_bars() {
        showApp(ZipImport.LinkFailed(LinkException.Reason.OFFLINE, "https://czyz.icu/nutki", false))

        val scrim = compose.onNodeWithContentDescription("Close").fetchSemanticsNode()
        assertEquals(0f, scrim.positionInRoot.y, 0.5f)
        assertEquals(891 * 2, scrim.size.height)
    }
}
