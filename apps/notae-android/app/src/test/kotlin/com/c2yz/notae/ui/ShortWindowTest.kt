package com.c2yz.notae.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.AddPicker
import com.c2yz.notae.core.AddToSetSheet
import com.c2yz.notae.core.PickerRow
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.SetChoice
import com.c2yz.notae.core.SettingsInfo
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.ui.details.DetailsScreen
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.library.LibraryScreen
import com.c2yz.notae.ui.sets.SetOverlays
import com.c2yz.notae.ui.settings.AboutInfo
import com.c2yz.notae.ui.settings.LicensesScreen
import com.c2yz.notae.ui.settings.SettingsScreen
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screens in short windows (a phone on its side) and narrow ones: titles on one line, main content in view. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h360dp-xhdpi")
class ShortWindowTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = Fixture.library().copy(
        screen = Screen.Settings,
        settings = SettingsInfo(libraryName = "NotaeRef", indexedCount = 20u, noTextCount = 0u, latestScan = null, export = null, importStatus = null, lastExport = null),
    )

    /** The title's height in sp lines: one line of [sp] text is about 1.17 [sp] tall. */
    private fun titleHeightInSp(text: String): Float =
        compose.onNodeWithText(text).fetchSemanticsNode().size.height / (compose.density.density * compose.density.fontScale)

    @Test
    fun settings_title_is_one_line_in_short_window() {
        compose.setContent { NotaeTheme { SettingsScreen(settings, {}, AboutInfo(version = "0.8.0", build = "abc1234")) } }

        val height = titleHeightInSp("Settings")
        assertTrue("one line at 24 sp: $height sp", height < 1.3f * 24)
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi")
    fun licenses_title_is_one_line_on_a_phone() {
        compose.setContent { NotaeTheme { LicensesScreen({}) } }

        val height = titleHeightInSp("Licencje open source")
        assertTrue("one line at 26 sp: $height sp", height < 1.3f * 26)
    }

    private fun scoreTitleIsVisible() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.library(), {}) } }

        // The card reads as its title (the title itself is hidden from TalkBack): the whole card, title and padding included.
        compose.onNodeWithContentDescription("Agnus Dei").assertInsideWindow(compose)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-xhdpi", fontScale = 1.3f)
    fun a_whole_card_is_visible_at_large_text() = scoreTitleIsVisible()

    @Test
    fun a_whole_card_is_visible_in_a_set() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.palmSunday(), {}) } }

        compose.onNodeWithContentDescription("2. Kyrie eleison").assertInsideWindow(compose)
    }

    /** The status and navigation bars take 48 dp of a phone on its side; the card still fits the grid whole. */
    private fun aWholeCardFitsBetweenTheBars() {
        compose.setContent {
            NotaeTheme { Box(Modifier.padding(vertical = 24.dp)) { LibraryScreen(Fixture.library(), {}) } }
        }

        // Unclipped: the part a scroll would have to bring in counts too.
        val card = compose.onNodeWithContentDescription("Agnus Dei").getUnclippedBoundsInRoot()
        val grid = compose.onNodeWithTag(GRID_TAG).getUnclippedBoundsInRoot()
        assertTrue("$card in $grid", card.top >= grid.top && card.bottom <= grid.bottom)
    }

    @Test
    fun a_whole_card_fits_between_the_system_bars() = aWholeCardFitsBetweenTheBars()

    @Test
    @Config(qualifiers = "w640dp-h360dp-xhdpi", fontScale = 1.3f)
    fun a_whole_card_fits_between_the_system_bars_at_large_text() = aWholeCardFitsBetweenTheBars()

    /** The title's second line must not cost a large phone on its side a fifth, narrower column. */
    @Test
    @Config(qualifiers = "w932dp-h430dp-xhdpi")
    fun a_large_phone_on_its_side_shows_four_whole_cards() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.library(), {}) } }

        // The cards, which a long press selects (a phone's have no ⋮).
        val tops = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).fetchSemanticsNodes().map { it.positionInRoot.y }
        assertEquals("$tops", 4, tops.count { it == tops.first() })
        compose.onNodeWithContentDescription("Agnus Dei").assertInsideWindow(compose)
    }

    private fun setNameIsVisible() {
        compose.setContent { NotaeTheme { LibraryScreen(Fixture.sets(), {}) } }

        compose.onNodeWithContentDescription("Niedziela Palmowa").assertInsideWindow(compose)
    }

    @Test
    fun a_score_title_is_visible() = scoreTitleIsVisible()

    @Test
    @Config(qualifiers = "w832dp-h384dp-xhdpi")
    fun a_score_title_is_visible_at_832x384() = scoreTitleIsVisible()

    @Test
    @Config(qualifiers = "w700dp-h500dp-xhdpi")
    fun a_score_title_is_visible_at_700x500() = scoreTitleIsVisible()

    @Test
    fun a_set_name_is_visible() = setNameIsVisible()

    @Test
    @Config(qualifiers = "w832dp-h384dp-xhdpi")
    fun a_set_name_is_visible_at_832x384() = setNameIsVisible()

    @Test
    @Config(qualifiers = "w700dp-h500dp-xhdpi")
    fun a_set_name_is_visible_at_700x500() = setNameIsVisible()

    private fun detailsActionsVisible() {
        val library = Fixture.library()
        val row = library.rows.first { it.title == "Agnus Dei" }
        compose.setContent { NotaeTheme { DetailsScreen(library.copy(selection = Selection(row, previous = null, next = "key-2", position = null)), {}) } }

        // The headline; the info card further down names the score too.
        compose.onAllNodesWithText("Agnus Dei")[0].assertInsideWindow(compose)
        compose.onNodeWithText("Open score").assertInsideWindow(compose)
        compose.onNodeWithText("Edit details").assertInsideWindow(compose)
    }

    @Test
    fun details_actions_visible() = detailsActionsVisible()

    @Test
    @Config(qualifiers = "w700dp-h500dp-xhdpi")
    fun details_actions_visible_at_700x500() = detailsActionsVisible()

    @Test
    @Config(qualifiers = "w700dp-h500dp-xhdpi")
    fun details_open_score_visible_in_the_app_at_700x500() {
        val library = Fixture.library()
        // A score with a composer: one more line above the button.
        val row = library.rows.first { it.title == "Ave Maria" }
        // Through the app's navigation: its screen frame leaves the details less height than DetailsScreen alone.
        compose.setContent {
            NotaeTheme { NotaeNavDisplay(library.copy(selection = Selection(row, previous = null, next = "key-2", position = null)), {}, {}) }
        }

        compose.onNodeWithText("Open score").assertInsideWindow(compose)
    }

    private fun withOverlays(snapshot: Snapshot) {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme {
                Box {
                    LibraryScreen(snapshot, {})
                    SetOverlays(snapshot, {})
                }
            }
        }
        // A squeezed footer still lies inside the window; its 48 dp target does not survive.
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private fun pickerDoneVisible() {
        val inPalm = Fixture.palmRows.map { it.title }.toSet()
        val rows = Fixture.rows.map { PickerRow(it.noteKey, it.title, it.number, it.composer, it.title in inPalm, false, it.thumbnail) }
        withOverlays(Fixture.palmSunday().copy(addPicker = AddPicker("", rows, 0u)))

        compose.onNodeWithText("Done").assertIsDisplayed().assertInsideWindow(compose)
    }

    @Test
    fun add_picker_done_visible() = pickerDoneVisible()

    @Test
    @Config(qualifiers = "w832dp-h384dp-xhdpi")
    fun add_picker_done_visible_at_832x384() = pickerDoneVisible()

    @Test
    fun add_to_set_shows_two_sets() {
        val ave = Fixture.rows.first { it.title == "Ave Maria" }
        val choices = Fixture.setCards.map { SetChoice(it.id, it.name, it.date, it.count, it.pieces, it.notes, checked = it.id == "palm", previews = it.previews) }
        withOverlays(Fixture.library().copy(addToSet = AddToSetSheet(ave.noteKey, ave.title, choices)))

        compose.onNodeWithText("Niedziela Palmowa").assertInsideWindow(compose)
        compose.onNodeWithText("Pusty zestaw").assertInsideWindow(compose)
    }
}
