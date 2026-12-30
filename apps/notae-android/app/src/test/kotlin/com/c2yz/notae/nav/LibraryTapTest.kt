package com.c2yz.notae.nav

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.library.PullResult
import com.c2yz.notae.ui.library.downloaded
import com.c2yz.notae.ui.library.pullResult
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One tap opens a score on every window, its details are a sheet, an open set is the grid, and a pull refreshes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class LibraryTapTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()
    private var refreshes = 0
    private var snapshot by mutableStateOf(Fixture.library())
    private val rows = Fixture.rows
    private val ave = rows.indexOfFirst { it.title == "Ave Maria" }
    private val sheet = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Score details")

    private fun show(first: Snapshot, answer: Boolean = false) {
        snapshot = first
        compose.setContent {
            NotaeTheme {
                NotaeNavDisplay(
                    snapshot,
                    onAction = { action ->
                        actions += action
                        // As the core does: SelectScore shows the score, so its details open.
                        if (answer && action is Action.SelectScore) snapshot = selecting(rows.indexOfFirst { it.selectionId == action.selectionId })
                    },
                    onBack = {},
                    refresh = { refreshes++ },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun selecting(index: Int): Snapshot {
        val library = Fixture.library()
        return library.copy(
            selection = Selection(
                row = rows[index],
                previous = rows.getOrNull(index - 1)?.selectionId,
                next = rows.getOrNull(index + 1)?.selectionId,
                position = PositionOf((index + 1).toUInt(), rows.size.toUInt()),
            ),
        )
    }

    private fun widthDp(tag: String): Float {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        return node.size.width / compose.density.density
    }

    @Test
    fun a_pull_down_refreshes_once() {
        show(Fixture.library())

        compose.onNodeWithTag(GRID_TAG).performTouchInput { swipeDown(startY = centerY / 4, endY = bottom - 1) }
        compose.waitForIdle()

        assertEquals(1, refreshes)
    }

    @Test
    fun a_refresh_that_found_nothing_says_so() {
        assertEquals(PullResult.UP_TO_DATE, pullResult(LinkStatus("l", 0, LinkResult.UP_TO_DATE)))
        assertEquals(PullResult.UP_TO_DATE, pullResult(null))
        assertEquals(PullResult.OFFLINE, pullResult(LinkStatus("l", 0, LinkResult.OFFLINE)))
        assertEquals(null, downloaded(LinkStatus("l", 0, LinkResult.CHECKING, read = 5, total = -1)))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun a_pull_down_refreshes_on_a_phone_and_in_a_set() {
        show(Fixture.palmSunday())

        compose.onNodeWithTag(GRID_TAG).performTouchInput { swipeDown(startY = centerY / 4, endY = bottom - 1) }
        compose.waitForIdle()

        assertEquals(1, refreshes)
    }

    @Test
    fun a_pull_down_while_selecting_does_not_refresh() {
        show(Fixture.library())
        compose.onNodeWithContentDescription("Ave Maria, Favorite").performTouchInput { longClick() }
        compose.waitForIdle()

        compose.onNodeWithTag(GRID_TAG).performTouchInput { swipeDown(startY = centerY / 4, endY = bottom - 1) }
        compose.waitForIdle()

        assertEquals(0, refreshes)
    }

    @Test
    fun a_tablet_tap_opens_the_score_once() {
        show(Fixture.library(), answer = true)

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()
        compose.waitForIdle()

        val row = rows[ave]
        assertEquals(listOf<Action>(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)), actions)
    }

    @Test
    fun a_landscape_tablet_shows_details_as_the_sheet() {
        show(selecting(ave))

        compose.onNode(sheet).assertIsDisplayed()
        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    fun a_tablet_set_is_the_grid_on_its_own() {
        show(palm())

        // No list of sets beside it, the pieces are cards, and Back to sets leads out.
        compose.onNodeWithContentDescription("Pusty zestaw").assertDoesNotExist()
        compose.onNodeWithTag(GRID_TAG).assertExists()
        compose.onNodeWithContentDescription("Back to sets").assertIsDisplayed()
    }

    @Test
    fun a_set_is_the_grid_in_the_list_layout_too() {
        val palm = palm()
        show(palm.copy(layout = palm.layout.copy(libraryView = LibraryView.LIST)))

        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    @Config(qualifiers = "w960dp-h1500dp-xhdpi")
    fun a_portrait_tablet_shows_details_as_the_sheet() {
        show(selecting(ave))

        compose.onNode(sheet).assertExists()
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w960dp-h1500dp-xhdpi")
    fun wide_portrait_tablet_set_is_its_own_screen() {
        show(palm())

        compose.onNodeWithContentDescription("Back to sets").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun sideways_phone_tap_opens() {
        // A phone on its side (slim rail) is a phone: a tap opens the score, as upright.
        show(Fixture.library())

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()
        compose.waitForIdle()

        val row = rows[ave]
        assertEquals(listOf<Action>(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)), actions)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun phone_tap_still_opens() {
        show(Fixture.library())

        compose.onNodeWithContentDescription("Ave Maria, Favorite").performClick()
        compose.waitForIdle()

        val row = rows[ave]
        assertEquals(listOf<Action>(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)), actions)
    }

    @Test
    fun rotation_keeps_selection() {
        val selected = selecting(ave)
        snapshot = selected
        val base = Configuration(compose.activity.resources.configuration)
        var landscape by mutableStateOf(true)
        compose.setContent {
            val turned = Configuration(base).apply {
                screenWidthDp = if (landscape) 1280 else 800
                screenHeightDp = if (landscape) 800 else 1280
                orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(LocalConfiguration provides turned) {
                NotaeTheme { NotaeNavDisplay(snapshot, onAction = { actions += it }, onBack = {}) }
            }
        }
        compose.waitForIdle()
        compose.onNode(sheet).assertExists()

        landscape = false
        compose.waitForIdle()
        compose.onNode(sheet).assertExists()
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()

        landscape = true
        compose.waitForIdle()
        compose.onNode(sheet).assertExists()
        // Turning never asked the core for anything: the selection is the core's and stays.
        assertEquals(rows[ave].selectionId, snapshot.selection?.row?.selectionId)
        assertEquals(emptyList<Action>(), actions)
    }

    /** Inside Niedziela Palmowa, with the sets the core always sends. */
    private fun palm(): Snapshot = Fixture.palmSunday().copy(setCards = Fixture.setCards)

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun portrait_set_is_its_own_screen() {
        show(palm())

        compose.onNodeWithContentDescription("Pusty zestaw").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to sets").assertIsDisplayed()
        compose.onNodeWithText("Msza 10:00, kantor: Anna").assertIsDisplayed()
    }
}
