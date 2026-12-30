package com.c2yz.notae.ui.library

import androidx.compose.ui.semantics.Role

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.c2yz.notae.nav.shellFrame
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.assertInsideWindow
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The library in a short window (a phone on its side): the slim rail, no side panel, the filter row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h360dp-xhdpi")
class SlimLayoutTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()

    private fun show(snapshot: Snapshot) {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme { LibraryScreen(snapshot, { actions += it }) }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    @Test
    fun short_window_gets_the_slim_rail_not_the_side_panel() {
        show(Fixture.library())

        compose.onNodeWithTag(SLIM_RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(RAIL_TAG).assertDoesNotExist()
        // The phone's filter row under the title, as on every wider window.
        compose.onNodeWithTag(FILTER_ROW_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun short_wide_window_gets_the_slim_rail_too() {
        show(Fixture.library())

        compose.onNodeWithTag(SLIM_RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(SIDE_PANEL_TAG).assertDoesNotExist()
    }

    @Test
    fun slim_rail_items_are_labelled_and_settings_fits() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Favorites").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Settings").assertInsideWindow(compose)
        assertEquals(Action.SelectSection("favorites"), actions.last())
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-xhdpi", fontScale = 1.3f)
    fun slim_rail_fits_360dp_at_font_scale_1_3() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Settings").assertInsideWindow(compose)
    }

    @Test
    fun composer_chip_opens_the_composer_sheet() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.onNode(hasText("Composers") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        compose.onNodeWithText("Bach").performClick()

        assertEquals(Action.SelectComposerFilter("Bach"), actions.last())
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun composer_sheet_scrim_covers_the_whole_window_over_the_insets() {
        WindowCompat.setDecorFitsSystemWindows(compose.activity.window, false)
        compose.setContent {
            NotaeTheme { Box(Modifier.shellFrame()) { LibraryScreen(Fixture.library(), { actions += it }) } }
        }
        compose.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                compose.activity.window.decorView,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 48, 0, 48))
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(64, 0, 0, 0))
                    .build(),
            )
        }
        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.waitForIdle()

        // The scrim (its tap closes the sheet) runs under the status bar, the navigation bar and the cutout.
        val scrim = compose.onNodeWithContentDescription("Close").fetchSemanticsNode()
        assertEquals(0f, scrim.positionInRoot.x, 0.5f)
        assertEquals(0f, scrim.positionInRoot.y, 0.5f)
        assertEquals(915 * 2, scrim.size.width)
        assertEquals(412 * 2, scrim.size.height)
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun composer_sheet_survives_rotation_to_landscape() {
        var landscape by mutableStateOf(false)
        compose.setContent {
            val base = LocalConfiguration.current
            val configuration = Configuration(base).apply {
                if (landscape) {
                    screenWidthDp = 832
                    screenHeightDp = 384
                }
            }
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                NotaeTheme { LibraryScreen(Fixture.library(), { actions += it }) }
            }
        }
        compose.onNodeWithContentDescription("Choose composer, All composers").performClick()
        compose.onNodeWithText("Bach").assertIsDisplayed()

        landscape = true
        compose.waitForIdle()

        compose.onNodeWithTag(SLIM_RAIL_TAG).assertIsDisplayed()
        // The sheet's row; the six columns behind it show Pange lingua's card with Bach under it too.
        compose.onNode(hasText("Bach") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "pl-w832dp-h384dp-xhdpi")
    fun polish_rail_is_labelled() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Wszystkie utwory").assertIsDisplayed()
        compose.onNodeWithContentDescription("Ustawienia").assertInsideWindow(compose)
    }

    private fun titleKeepsItsRoom() {
        show(Fixture.palmSunday())

        val title = compose.onNodeWithText("Niedziela Palmowa").fetchSemanticsNode().boundsInRoot
        assertTrue("title ${title.width} px", title.width >= HEADER_TITLE_MIN * compose.density.density - 0.5f)
        compose.onNodeWithTag(GRID_TAG).assertIsDisplayed()
    }

    @Test
    fun set_header_keeps_its_title() = titleKeepsItsRoom()

    @Test
    @Config(qualifiers = "w840dp-h600dp-xhdpi")
    fun set_header_keeps_its_title_at_840dp() = titleKeepsItsRoom()

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi")
    fun set_header_keeps_its_title_in_polish_on_a_tablet() = titleKeepsItsRoom()

    @Test
    fun overflowed_actions_stay_reachable() {
        show(Fixture.palmSunday())

        // Every action is on the bar or in ⋮: Share, the first to go into ⋮.
        if (compose.onAllNodesWithContentDescription("Share").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag(HEADER_OVERFLOW_TAG).performClick()
            compose.onNodeWithText("Share set").performClick()
        } else {
            compose.onNodeWithContentDescription("Share").performClick()
            compose.onNodeWithText("Share set").performClick()
        }

        assertEquals(Action.ShareSet("palm", false, false), actions.last())
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun set_header_with_notes_fits_a_short_window() {
        show(Fixture.palmWithNotes())

        compose.onNodeWithTag(GRID_TAG).assertIsDisplayed()
        compose.onNodeWithText("Niedziela Palmowa").assertInsideWindow(compose)
    }
}
