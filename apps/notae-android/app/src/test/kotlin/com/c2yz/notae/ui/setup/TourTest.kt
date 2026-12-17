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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlin.math.abs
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

/**
 * The first-run tour: four cards with One UI's buttons (#189): a flat Skip, the dots and a flat Next in one bar, no Back
 * button (the swipe and the system Back go back), one full-width Done on the last card; over the library only;
 * screenshots on a phone and a tablet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class TourTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var finished = 0
    private var run by mutableIntStateOf(0)

    private val titles = listOf("Your library", "Select several", "Sets", "Reading")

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

    private fun swipe(next: Boolean) {
        compose.onRoot().performTouchInput { if (next) swipeLeft() else swipeRight() }
        compose.waitForIdle()
    }

    @Test
    fun tour_has_four_cards_in_order_each_with_its_picture() {
        show()

        titles.forEachIndexed { index, title ->
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithContentDescription("Card ${index + 1} of 4").assertExists()
            compose.onNodeWithTag(TOUR_PICTURE_TAGS[index]).assertIsDisplayed()
            if (index < titles.lastIndex) click("Next")
        }
        assertEquals(0, finished)
    }

    @Test
    fun skip_on_each_card_before_the_last_finishes() {
        show()

        for (card in 0 until titles.lastIndex) {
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

        val title = hasText("Select several")
        compose.onNode(title and SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Select several")).assertExists()
    }

    /** One UI's tours have no Back button: the swipe and the system Back go back. */
    @Test
    fun no_card_has_a_back_button() {
        show()

        repeat(4) { card ->
            compose.onNodeWithText("Back").assertDoesNotExist()
            if (card < 3) click("Next")
        }
    }

    /** The last card: only the dots and one full-width Done (no Skip, no Next). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun the_last_card_has_one_full_width_done() {
        show()

        repeat(3) { click("Next") }
        compose.onNodeWithText("Next").assertDoesNotExist()
        compose.onNodeWithText("Skip").assertDoesNotExist()
        val window = compose.onRoot().getBoundsInRoot()
        val done = compose.onNodeWithText("Done").getBoundsInRoot()
        assertTrue("Done $done spans the window $window", done.width >= window.width - 48.dp)
        click("Done")

        assertEquals(1, finished)
    }

    /** Skip at the start, the dots in the middle, Next at the end: one bar at the bottom. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun skip_dots_and_next_share_the_bottom_bar() {
        show()

        val window = compose.onRoot().getBoundsInRoot()
        val skip = compose.onNodeWithText("Skip").getBoundsInRoot()
        val dots = compose.onNodeWithContentDescription("Card 1 of 4").getBoundsInRoot()
        val next = compose.onNodeWithText("Next").getBoundsInRoot()
        assertTrue("Skip $skip before the dots $dots", skip.right <= dots.left)
        assertTrue("the dots $dots before Next $next", dots.right <= next.left)
        for ((name, part) in listOf("Skip" to skip, "dots" to dots, "Next" to next)) {
            assertTrue("$name $part in the bottom quarter of $window", part.top >= window.bottom - window.height / 4)
        }
        val middle = (dots.left + dots.right) / 2
        assertTrue("the dots $dots centred in $window", abs((middle - (window.left + window.right) / 2).value) < 2f)
    }

    @Test
    fun swiping_moves_between_cards_and_never_out_of_the_tour() {
        show()

        swipe(next = false)
        compose.onNodeWithText("Your library").assertIsDisplayed()
        swipe(next = true)
        compose.onNodeWithText("Select several").assertIsDisplayed()
        swipe(next = false)
        compose.onNodeWithText("Your library").assertIsDisplayed()
        repeat(4) { swipe(next = true) }
        compose.onNodeWithText("Reading").assertIsDisplayed()
        assertEquals(0, finished)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun phone_card_fits_the_window() {
        show()

        click("Next")
        compose.onNodeWithText("Skip").assertInsideWindow(compose)
        compose.onNodeWithText("Next").assertInsideWindow(compose)
        repeat(2) { click("Next") }
        compose.onNodeWithText("Done").assertInsideWindow(compose)
    }

    /** A phone on its side: every card's picture sits above the bottom bar and inside the window (device check #6). */
    @Test
    @Config(qualifiers = "pl-w800dp-h360dp-xhdpi")
    fun phone_on_its_side_fits_each_card() {
        show()

        repeat(4) { card ->
            val bar = compose.onNodeWithText(if (card < 3) "Dalej" else "Gotowe").getBoundsInRoot()
            val picture = compose.onNodeWithTag(TOUR_PICTURE_TAGS[card]).getBoundsInRoot()
            val dots = compose.onNodeWithContentDescription("Karta ${card + 1} z\u00A04").getBoundsInRoot()
            assertTrue("card ${card + 1}: the picture $picture above the bar $bar", picture.bottom <= bar.top)
            assertTrue("card ${card + 1}: the picture $picture inside the window", picture.top >= 0.dp)
            assertTrue("card ${card + 1}: the dots $dots above or beside the bar $bar", dots.bottom <= bar.bottom)
            if (card < 3) click("Dalej")
        }
    }

    /** Polish: "Zaznaczanie kilku", and the line view is "Widok nut" as in the viewer (N2), never "Linia po linii". */
    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi")
    fun polish_names_select_several_and_the_line_view_as_the_apps_do() {
        show()

        click("Dalej")
        compose.onNodeWithText("Zaznaczanie kilku").assertIsDisplayed()
        repeat(2) { click("Dalej") }
        compose.onNodeWithText("Widok nut", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Linia po linii", substring = true).assertDoesNotExist()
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
        compose.onNodeWithText("Select several").assertIsDisplayed()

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

    // Screenshots: card 2 of 4, as the board shows it, and on a phone the other cards too (their pictures, #189).

    private fun shot(name: String, dark: Boolean, card: Int = 1) {
        show(dark)
        repeat(card) { click("Next") }
        compose.onRoot().captureRoboImage("src/test/screenshots/tour-$name-${if (dark) "dark" else "light"}.png")
    }

    @Test
    fun shot_tablet_light() = shot("tablet", dark = false)

    @Test
    fun shot_tablet_dark() = shot("tablet", dark = true)

    @Test
    fun shot_tablet_reading_light() = shot("tablet-reading", dark = false, card = 3)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_light() = shot("phone", dark = false)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_dark() = shot("phone", dark = true)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_library_dark() = shot("phone-library", dark = true, card = 0)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_sets_light() = shot("phone-sets", dark = false, card = 2)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun shot_phone_reading_light() = shot("phone-reading", dark = false, card = 3)

    @Test
    @Config(qualifiers = "pl-w800dp-h360dp-xhdpi")
    fun shot_phone_landscape_pl_light() {
        show()
        compose.onRoot().captureRoboImage("src/test/screenshots/tour-phone-landscape-pl-light.png")
    }
}
