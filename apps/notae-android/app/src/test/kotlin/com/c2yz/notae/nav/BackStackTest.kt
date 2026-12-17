package com.c2yz.notae.nav

import com.c2yz.notae.core.Origin
import com.c2yz.notae.core.Row
import com.c2yz.notae.core.RowStatus
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.SetupScreen
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.library.Fixture
import org.junit.Assert.assertEquals
import org.junit.Test

/** One assertion per row of the back stack table in the design spec (§4.4). */
class BackStackTest {

    @Test
    fun details_are_a_sheet_below_two_panes() {
        // A phone, a portrait tablet, a window just under two panes, two panes, and a wide but short window.
        assertEquals(true, detailsAsSheet(WidthClass.COMPACT, 360, 800, HeightClass.REGULAR))
        assertEquals(true, detailsAsSheet(WidthClass.MEDIUM, 800, 1280, HeightClass.REGULAR))
        assertEquals(true, detailsAsSheet(WidthClass.EXPANDED, 959, 800, HeightClass.REGULAR))
        assertEquals(false, detailsAsSheet(WidthClass.EXPANDED, 960, 800, HeightClass.REGULAR))
        assertEquals(true, detailsAsSheet(WidthClass.EXPANDED, 1280, 400, HeightClass.COMPACT))
        // #211: a portrait window, however wide, has the sheet; a square one keeps the pane.
        assertEquals(true, detailsAsSheet(WidthClass.EXPANDED, 960, 1500, HeightClass.REGULAR))
        assertEquals(false, detailsAsSheet(WidthClass.EXPANDED, 1500, 960, HeightClass.REGULAR))
        assertEquals(false, detailsAsSheet(WidthClass.EXPANDED, 1000, 1000, HeightClass.REGULAR))
    }

    @Test
    fun back_stack_for_each_screen() {
        // A fresh core's snapshot, without loading the core outside a Robolectric sandbox (CoreSmokeTest explains).
        val base = Fixture.base

        assertEquals(listOf(Route.Loading), backStackFor(base.copy(screen = Screen.Loading)))
        assertEquals(listOf(Route.Setup), backStackFor(base.copy(screen = Screen.Setup(SetupScreen.Unconfigured))))
        assertEquals(
            listOf(Route.Library("favorites")),
            backStackFor(base.copy(screen = Screen.Library, sectionKey = "favorites")),
        )
        assertEquals(
            listOf(Route.Library("sets"), Route.Set("0123456789abcdef")),
            backStackFor(base.copy(screen = Screen.Library, sectionKey = "set:0123456789abcdef")),
        )
        assertEquals(
            listOf(Route.Library("all"), Route.Details("score")),
            backStackFor(base.copy(screen = Screen.Library, sectionKey = "all", selection = selection("score"))),
        )
        assertEquals(
            listOf(Route.Library("recent"), Route.Search),
            backStackFor(base.copy(screen = Screen.Search, sectionKey = "recent")),
        )
        assertEquals(
            listOf(Route.Library("sets"), Route.Set("0123456789abcdef"), Route.Settings),
            backStackFor(base.copy(screen = Screen.Settings, sectionKey = "set:0123456789abcdef")),
        )
        assertEquals(
            listOf(Route.Library("all"), Route.Settings, Route.Licenses),
            backStackFor(base.copy(screen = Screen.Licenses, sectionKey = "all")),
        )
        // Search and settings close before the details (NotaeCore.back, ruling R45), so they sit above them.
        assertEquals(
            listOf(Route.Library("all"), Route.Details("score"), Route.Search),
            backStackFor(base.copy(screen = Screen.Search, sectionKey = "all", selection = selection("score"))),
        )
        assertEquals(
            listOf(Route.Library("all"), Route.Details("score"), Route.Settings),
            backStackFor(base.copy(screen = Screen.Settings, sectionKey = "all", selection = selection("score"))),
        )
    }

    @Test
    fun a_chosen_result_sits_above_search() {
        // NotaeCore.back closes a chosen result's details first, back to Search, then Search (issue #76).
        val overSearch = Fixture.base.copy(screen = Screen.Search, sectionKey = "all", selection = selection("score"), detailsOverSearch = true)
        assertEquals(listOf(Route.Library("all"), Route.Search, Route.Details("score")), backStackFor(overSearch))
        assertEquals(
            listOf(Route.Library("all"), Route.Search, Route.Details("score"), Route.Viewer("score", null)),
            backStackFor(overSearch.copy(viewer = Fixture.viewer(selection("score").row))),
        )
        // Search alone once the details close, and the library once Search does.
        assertEquals(listOf(Route.Library("all"), Route.Search), backStackFor(overSearch.copy(selection = null, detailsOverSearch = false)))
        assertEquals(listOf(Route.Library("all")), backStackFor(Fixture.base.copy(screen = Screen.Library, sectionKey = "all")))
    }

    @Test
    fun a_phone_draws_the_details_as_a_sheet_not_a_route() {
        // Spec goal 11: on a phone the selection is a sheet over the screen below, so no route stands for it.
        val base = Fixture.base
        assertEquals(
            listOf(Route.Library("all")),
            backStackFor(base.copy(screen = Screen.Library, sectionKey = "all", selection = selection("score")), detailsAsSheet = true),
        )
        assertEquals(
            listOf(Route.Library("all"), Route.Search),
            backStackFor(base.copy(screen = Screen.Search, sectionKey = "all", selection = selection("score"), detailsOverSearch = true), detailsAsSheet = true),
        )
        assertEquals(
            listOf(Route.Library("all"), Route.Viewer("score", null)),
            backStackFor(
                base.copy(screen = Screen.Library, sectionKey = "all", selection = selection("score"), viewer = Fixture.viewer(selection("score").row)),
                detailsAsSheet = true,
            ),
        )
    }

    @Test
    fun viewer_sits_above_the_screen_it_opened_from() {
        val base = Fixture.base
        val details = selection("score")
        val viewer = Fixture.viewer(details.row)
        assertEquals(
            listOf(Route.Library("all"), Route.Details("score"), Route.Viewer("score", null)),
            backStackFor(base.copy(screen = Screen.Library, sectionKey = "all", selection = details, viewer = viewer)),
        )
        assertEquals(
            listOf(Route.Library("recent"), Route.Search, Route.Viewer("score", null)),
            backStackFor(base.copy(screen = Screen.Search, sectionKey = "recent", viewer = viewer)),
        )
        val inSet = Fixture.viewer(details.row.copy(itemId = "item-1"), setId = "0123456789abcdef")
        assertEquals(
            listOf(Route.Library("sets"), Route.Set("0123456789abcdef"), Route.Viewer("score", "item-1")),
            backStackFor(base.copy(screen = Screen.Library, sectionKey = "set:0123456789abcdef", viewer = inSet)),
        )
    }

    @Test
    fun the_system_takes_back_on_all_scores_with_nothing_open() {
        val all = Fixture.base.copy(screen = Screen.Library, sectionKey = "all")
        // A launcher task on Android 12 and later goes to the background by itself, with the back-to-home preview.
        assertEquals(false, rootBackHandled(all, systemSendsHome = true))
        // Elsewhere the system would finish the activity, so Notae keeps Back (R19).
        assertEquals(true, rootBackHandled(all, systemSendsHome = false))
        // Another section goes back to All scores first.
        assertEquals(true, rootBackHandled(all.copy(sectionKey = "favorites"), systemSendsHome = true))
        assertEquals(false, rootBackHandled(Fixture.base.copy(screen = Screen.Setup(SetupScreen.Unconfigured)), systemSendsHome = true))
    }

    private fun selection(id: String) = Selection(
        row = Row(
            selectionId = id,
            noteKey = id,
            number = null,
            title = "Ave Maria",
            composer = null,
            tags = emptyList(),
            status = RowStatus.READY,
            textPending = false,
            relativePath = "Ave Maria.pdf",
            titleOrigin = Origin.FILENAME_DERIVED,
            composerOrigin = Origin.FILENAME_DERIVED,
            snippet = null,
            itemId = null,
            justOpened = false,
            position = null,
            missing = false,
            favorite = false,
            thumbnail = null,
            scoreNote = null,
            setNote = null,
        ),
        previous = null,
        next = null,
        position = null,
    )
}
