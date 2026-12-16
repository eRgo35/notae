package com.c2yz.notae.ui.setup

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Screen
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.assertInsideWindow
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first-run tour: four cards, Skip on each, Back and Next; over the library only; screenshots on a phone and a tablet. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class TourTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var finished = 0
    private var run by mutableIntStateOf(0)

    private val titles = listOf("Your library", "Press and hold to select", "Sets", "Reading")

    private fun show(dark: Boolean = false) {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = dark) { key(run) { Tour(onFinish = { finished++ }) } }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    @Test
    fun tour_has_four_cards_in_order() {
        show()

        titles.forEachIndexed { index, title ->
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithContentDescription("Card ${index + 1} of 4").assertExists()
            if (index < titles.lastIndex) click("Next")
        }
        assertEquals(0, finished)
    }

    @Test
    fun skip_on_every_card_finishes() {
        show()

        for (card in titles.indices) {
            repeat(card) { click("Next") }
            compose.onNodeWithText(titles[card]).assertIsDisplayed()
            click("Skip")
            assertEquals(card + 1, finished)
            run++
            compose.waitForIdle()
        }
    }

    @Test
    fun the_card_title_is_a_polite_live_region_and_names_the_pane() {
        show()

        click("Next")

        val title = hasText("Press and hold to select")
        compose.onNode(title and SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Press and hold to select")).assertExists()
    }

    @Test
    fun next_on_last_finishes() {
        show()

        repeat(3) { click("Next") }
        assertEquals(0, finished)
        // The last card ends the tour with Done, not Next (device check #16).
        compose.onNodeWithText("Next").assertDoesNotExist()
        click("Done")

        assertEquals(1, finished)
    }

    @Test
    fun back_returns_a_card() {
        show()

        click("Next")
        compose.onNodeWithText("Press and hold to select").assertIsDisplayed()
        click("Back")

        compose.onNodeWithText("Your library").assertIsDisplayed()
    }

    @Test
    fun back_on_first_does_nothing() {
        show()

        compose.onNodeWithText("Back").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Your library").assertIsDisplayed()
        assertEquals(0, finished)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun phone_card_fits_the_window() {
        show()

        click("Next")
        compose.onNodeWithText("Skip").assertInsideWindow(compose)
        compose.onNodeWithText("Next").assertInsideWindow(compose)
        compose.onNodeWithText("Back").assertInsideWindow(compose)
    }

    /** A phone on its side: every card's picture and dots sit between Skip and the Back/Next row (device check #6). */
    @Test
    @Config(qualifiers = "pl-w800dp-h360dp-xhdpi")
    fun phone_on_its_side_fits_each_card() {
        show()

        repeat(4) { card ->
            val skip = compose.onNodeWithText("Pomiń").getBoundsInRoot()
            val back = compose.onNodeWithText("Wstecz").getBoundsInRoot()
            val picture = compose.onNodeWithTag(TOUR_PICTURE_TAG).getBoundsInRoot()
            val dots = compose.onNodeWithContentDescription("Karta ${card + 1} z\u00A04").getBoundsInRoot()
            for ((name, part) in listOf("picture" to picture, "dots" to dots)) {
                assertTrue("card ${card + 1}: the $name $part above Back $back", part.bottom <= back.top)
                assertTrue("card ${card + 1}: the $name $part below Skip $skip", part.top >= skip.bottom)
            }
            if (card < 3) click("Dalej")
        }
    }

    // In the shell: over the library while the core asks for it, and its end is the core's TourFinished.

    private var shellSnapshot by mutableStateOf(Fixture.library())
    private var shellBacks = 0

    private fun shell(screen: Screen, actions: MutableList<Action>, showTour: Boolean = true) {
        shellSnapshot = Fixture.library().copy(screen = screen, showTour = showTour)
        compose.setContent { NotaeTheme { NotaeNavDisplay(shellSnapshot, onAction = { actions += it }, onBack = { shellBacks++ }) } }
        compose.waitForIdle()
    }

    private fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun the_tour_hides_the_library_from_talkback_and_focus() {
        val row = Fixture.library().rows.first().title
        shell(Screen.Library, mutableListOf(), showTour = false)
        compose.onNodeWithContentDescription(row).assertExists()

        shellSnapshot = shellSnapshot.copy(showTour = true)
        compose.waitForIdle()

        compose.onNodeWithContentDescription(row).assertDoesNotExist()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Your library")).assertExists()
    }

    @Test
    fun system_back_returns_a_card_and_on_the_first_finishes_the_tour() {
        val actions = mutableListOf<Action>()
        shell(Screen.Library, actions)
        click("Next")
        compose.onNodeWithText("Press and hold to select").assertIsDisplayed()

        systemBack()
        compose.onNodeWithText("Your library").assertIsDisplayed()
        assertEquals(emptyList<Action>(), actions)

        systemBack()
        assertEquals(listOf<Action>(Action.TourFinished), actions)
        assertEquals(0, shellBacks)
    }

    @Test
    fun the_shell_shows_the_tour_over_the_library_and_skip_finishes_it() {
        val actions = mutableListOf<Action>()
        shell(Screen.Library, actions)

        compose.onNodeWithText("Your library").assertIsDisplayed()
        click("Skip")

        assertEquals(listOf<Action>(Action.TourFinished), actions)
    }

    @Test
    fun the_shell_shows_no_tour_over_settings() {
        shell(Screen.Settings, mutableListOf())

        compose.onNodeWithText("Skip").assertDoesNotExist()
    }

    // Screenshots: card 2 of 4, as the board shows it.

    private fun shot(name: String, dark: Boolean) {
        show(dark)
        click("Next")
        compose.onRoot().captureRoboImage("src/test/screenshots/tour-$name-${if (dark) "dark" else "light"}.png")
    }

    @Test
    fun shot_tablet_light() = shot("tablet", dark = false)

    @Test
    fun shot_tablet_dark() = shot("tablet", dark = true)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_light() = shot("phone", dark = false)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_dark() = shot("phone", dark = true)
}
