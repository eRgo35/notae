package com.c2yz.notae.nav

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.metadata
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.PositionOf
import com.c2yz.notae.core.Row
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Library (or a set) and Details as one list-detail scene on a wide, tall window (R37: at least 840 × 480 dp), and Details alone
 * below that. The core stands in as the snapshot: each test changes it as the core would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ListDetailSceneTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<Action>()
    private var backs = 0
    private var snapshot by mutableStateOf(Fixture.library())

    private fun show(first: Snapshot, onBack: () -> Unit = { backs++ }) {
        snapshot = first
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = { actions += it }, onBack = onBack) } }
        compose.waitForIdle()
    }

    /** The score at [index] of All scores, with its neighbours and place as the core sends them. */
    private fun selecting(index: Int, from: Snapshot = Fixture.library()): Snapshot {
        val rows = from.rows
        return from.copy(
            selection = Selection(
                row = rows[index],
                previous = rows.getOrNull(index - 1)?.selectionId,
                next = rows.getOrNull(index + 1)?.selectionId,
                position = PositionOf((index + 1).toUInt(), rows.size.toUInt()),
            ),
        )
    }

    /** [snapshot] with a score note long enough that the details' body scrolls beside the page. */
    private fun tall(snapshot: Snapshot): Snapshot =
        snapshot.copy(selection = snapshot.selection!!.copy(row = snapshot.selection!!.row.copy(scoreNote = List(40) { "Line ${it + 1}" }.joinToString("\n"))))

    private val sheet = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Score details")

    private val rows: List<Row> = Fixture.rows
    private val libraryTitle = hasText("All scores") and isHeading()
    private val ave = rows.indexOfFirst { it.title == "Ave Maria" }

    /** Inside a set, where a tablet's tiles keep their ⋮ (outside one a long press picks): Kyrie eleison, item 2. */
    private val palm = Fixture.palmSunday()
    private val kyrie = 1

    @Test
    @Config(qualifiers = "w915dp-h412dp-xhdpi")
    fun short_wide_window_shows_details_as_a_sheet() {
        // #163: a short window has no two panes; the details are a sheet over the library.
        show(selecting(ave))

        compose.onNode(sheet).assertExists()
        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun narrow_window_shows_details_as_a_sheet() {
        // #163: under two panes (a portrait tablet) the details are a sheet over the library, not a screen.
        show(selecting(ave))

        compose.onNode(sheet).assertExists()
        compose.onNodeWithText("Open score").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to library").assertDoesNotExist()
        compose.onNodeWithTag(GRID_TAG).assertExists()
    }

    @Test
    fun a_new_snapshot_reaches_the_shown_screen() {
        // Navigation 3 remembers the entries until the back stack changes; a star toggled on the same details must
        // still show.
        show(selecting(ave))
        compose.onNodeWithContentDescription("Remove from favorites").assertIsDisplayed()

        snapshot = snapshot.copy(selection = snapshot.selection!!.copy(row = rows[ave].copy(favorite = false)))
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Add to favorites").assertIsDisplayed()
    }

    /** A scene of [keys], the last one on top, for the transition rule. */
    private fun scene(vararg keys: NavKey): Scene<NavKey> = object : Scene<NavKey> {
        override val key: Any = keys.last()
        override val entries: List<NavEntry<NavKey>> = listOf(entry(keys.last()))
        override val previousEntries: List<NavEntry<NavKey>> = keys.dropLast(1).map { entry(it) }
        override val content: @androidx.compose.runtime.Composable () -> Unit = {}
    }

    private fun entry(key: NavKey) = NavEntry(key, metadata = metadata { if (key is Route.Library) put(SectionKey, key.section) }) {}

    private val order = listOf("all", "favorites", "sets", "recent", "composer:Bach")

    @Test
    fun lateralSlidesInSectionOrder() {
        assertEquals(Lateral.Forward, lateral(scene(Route.Library("all")), scene(Route.Library("sets")), order))
        assertEquals(Lateral.Backward, lateral(scene(Route.Library("recent")), scene(Route.Library("favorites")), order))
    }

    @Test
    fun setupAndLoadingFade() {
        assertEquals(Lateral.Fade, lateral(scene(Route.Setup), scene(Route.Library("all")), order))
        assertEquals(Lateral.Fade, lateral(scene(Route.Loading), scene(Route.Library("sets")), order))
    }

    @Test
    fun deeperIsNotLateral() {
        val sets = scene(Route.Library("sets"))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Set("s1")), order))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Search), order))
        assertNull(lateral(sets, scene(Route.Library("sets"), Route.Settings), order))
    }

    @Test
    fun unknownSectionSlidesFromTheEnd() {
        assertEquals(Lateral.Forward, lateral(scene(Route.Library("all")), scene(Route.Library("composer:Unknown")), order))
        assertEquals(Lateral.Backward, lateral(scene(Route.Library("composer:Unknown")), scene(Route.Library("all")), order))
    }
}
