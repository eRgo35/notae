package com.c2yz.notae.ui.viewer

import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.VersionChoice
import com.c2yz.notae.core.VersionName
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerLayout
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerVersion
import com.c2yz.notae.core.ViewerScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.swipe
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.PageSpan
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.Tool
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.FileNotFoundException
import com.c2yz.notae.platform.PageSourceFactory
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Notae's viewer: its bars, pages, set navigation, notes, hint and errors. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ViewerScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Viewer?>(null)
    private var layout by mutableStateOf(Fixture.layout)
    private var inputMode: InputModeManager? = null

    private fun show(viewer: Viewer, dark: Boolean = false, pages: PageSourceFactory = { _, _ -> FakePages(3) }) {
        shown = viewer
        compose.setContent {
            inputMode = LocalInputModeManager.current
            NotaeTheme(dark = dark) { shown?.let { ViewerScreen(it, { action -> actions += action }, pages, layout) } }
        }
        compose.waitForIdle()
    }

    @Test
    fun viewer_back_button_dispatches_close() {
        show(Fixture.viewer())

        compose.onNodeWithText(Fixture.rows[0].title).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf<Action>(Action.CloseViewer), actions)
    }

    @Test
    fun pages_render_from_the_source() {
        val pages = FakePages(3)
        show(Fixture.viewer()) { _, _ -> pages }

        compose.onNodeWithText("1 / 3").assertIsDisplayed()
        assertTrue("the first page is drawn", 0 in pages.rendered)
    }

    @Test
    fun unreadable_pdf_shows_the_error_with_back() {
        show(Fixture.viewer()) { _, _ -> throw FileNotFoundException("Ave Maria.pdf is gone") }

        compose.onNodeWithText("Ave Maria.pdf is gone", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf<Action>(Action.CloseViewer), actions)
    }

    @Test
    fun the_source_closes_when_the_viewer_leaves() {
        val pages = FakePages(3)
        show(Fixture.viewer()) { _, _ -> pages }
        shown = null
        compose.waitForIdle()
        assertTrue(pages.closed)
    }

    private fun inSet() = Fixture.viewer(Fixture.rows[0].copy(itemId = "item-1", scoreNote = "Capo 2", setNote = "Slowly"), setId = "palm")

    @Test
    fun set_bar_moves_between_pieces() {
        show(inSet().copy(hasPrevious = false, hasNext = true))

        compose.onNodeWithContentDescription("Previous piece").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next piece").assertIsEnabled().performClick()
        shown = inSet().copy(hasPrevious = true, hasNext = false)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Next piece").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous piece").performClick()

        assertEquals(listOf(Action.ViewerNext, Action.ViewerPrevious), actions)
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
    }

    /** A hardware keyboard takes Android out of touch mode, so buttons take the focus; Robolectric's key input does not. */
    private fun keyboardMode() = compose.runOnIdle { inputMode?.requestInputMode(InputMode.Keyboard) }

    @Test
    fun keys_turn_while_a_toolbar_button_has_the_focus() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(Fixture.viewer()) { _, _ -> FakePages(5) }
        keyboardMode()
        compose.onNodeWithContentDescription("Notes").performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        press(Key.PageDown)
        compose.onNodeWithText("2 / 5").assertIsDisplayed()
        press(Key.MoveEnd)
        compose.onNodeWithText("5 / 5").assertIsDisplayed()
        compose.onNodeWithContentDescription("Notes").assertIsFocused()
    }

    @Test
    fun keys_turn_again_once_the_focused_button_is_gone() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(inSet().copy(hasNext = true)) { _, _ -> FakePages(5) }
        keyboardMode()
        compose.onNodeWithContentDescription("Draw").performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        // A middle tap hides the bars and the button with them.
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Draw").assertDoesNotExist()
        press(Key.PageDown)
        // The bars, with the page count, come back for a look.
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        compose.onNodeWithText("2 / 5").assertIsDisplayed()
    }

    @Test
    fun keys_typed_in_a_note_stay_in_its_field() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(Fixture.viewer()) { _, _ -> FakePages(5) }
        compose.onNodeWithContentDescription("Notes").performClick()
        compose.onNodeWithText("Add score note").performClick()
        compose.waitForIdle()
        press(Key.Spacebar)
        press(Key.MoveEnd)
        press(Key.DirectionDown)
        press(Key.PageDown)
        compose.onNodeWithText("1 / 5").assertIsDisplayed()
        press(Key.Escape)
        compose.onNodeWithText("Add score note").assertIsDisplayed()
        assertEquals("Escape closed the editor, not the viewer", emptyList<Action>(), actions)
        press(Key.PageDown)
        compose.onNodeWithText("2 / 5").assertIsDisplayed()
    }

    @Test
    fun the_set_and_the_place_in_it_show_under_the_title() {
        show(inSet())

        compose.onNodeWithText("Niedziela Palmowa · 1 of 2").assertIsDisplayed()
    }

    @Test
    fun turning_past_the_last_page_opens_the_next_piece() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(inSet().copy(hasNext = true)) { _, _ -> FakePages(2) }
        repeat(2) {
            compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
            compose.waitForIdle()
        }

        assertEquals(listOf<Action>(Action.ViewerNext), actions)
    }

    @Test
    fun swiping_past_the_last_page_opens_the_next_piece() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(inSet().copy(hasNext = true)) { _, _ -> FakePages(2) }
        repeat(2) {
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitForIdle()
        }

        assertEquals(listOf<Action>(Action.ViewerNext), actions)
    }

    @Test
    fun turning_back_from_the_first_page_opens_the_previous_piece_at_its_last_page() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(inSet().copy(hasPrevious = true))
        compose.onRoot().performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.ViewerPrevious), actions)

        shown = inSet().copy(row = Fixture.rows[1].copy(itemId = "item-0"), hasNext = true)
        compose.waitForIdle()
        compose.onNodeWithText("3 / 3").assertIsDisplayed()
    }

    @Test
    fun turning_past_the_end_of_the_set_says_so() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(inSet()) { _, _ -> FakePages(1) }
        compose.onRoot().performKeyInput { pressKey(Key.PageDown) }

        compose.onNodeWithText("End of the set").assertIsDisplayed()
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    fun opening_a_piece_names_it_and_its_place() {
        compose.mainClock.autoAdvance = false
        show(inSet())
        compose.mainClock.advanceTimeBy(500)

        compose.onNodeWithText("1 of 2 · ${Fixture.rows[0].title}").assertIsDisplayed()
    }

    @Test
    fun no_set_bar_outside_a_set() {
        show(Fixture.viewer())

        compose.onNodeWithContentDescription("Next piece").assertDoesNotExist()
        compose.onNodeWithContentDescription("Previous piece").assertDoesNotExist()
    }

    @Test
    fun notes_sheet_lists_score_note_then_set_note() {
        show(inSet())

        compose.onNodeWithContentDescription("Notes").performClick()
        val score = compose.onNodeWithText("Capo 2").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val set = compose.onNodeWithText("Slowly").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the score note comes first", score.top < set.top)
        compose.onNodeWithText("Note for Niedziela Palmowa").assertIsDisplayed()
        compose.onNodeWithText("Slowly").performClick()
        compose.onNodeWithText("Save note").performClick()

        assertEquals(listOf<Action>(Action.SaveSetNote("item-1", "Slowly")), actions)
    }

    @Test
    fun outside_a_set_the_notes_sheet_has_only_the_score_note() {
        show(Fixture.viewer())

        compose.onNodeWithContentDescription("Notes").performClick()
        compose.onNodeWithText("Add score note").performClick()
        compose.onNodeWithText("Save note").performClick()

        assertEquals(listOf<Action>(Action.SaveScoreNote(Fixture.rows[0].noteKey, "")), actions)
    }

    @Test
    fun hint_shows_and_is_dismissed() {
        show(Fixture.viewer().copy(showHint = true))

        compose.onNodeWithText("Scores now open in Notae. Change it in Settings.").assertIsDisplayed()
        compose.onNodeWithText("OK").performClick()

        assertEquals(listOf<Action>(Action.ViewerHintSeen), actions)
    }

    @Test
    fun changed_pdf_shows_the_warning() {
        show(inSet().copy(contentChanged = true))

        compose.onNodeWithText("This score's PDF changed; drawings may not line up.").assertIsDisplayed()
    }

    @Test
    fun view_menu_marks_the_current_look() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Pages").assertIsSelected()
        compose.onNodeWithText("Scroll").assertIsNotSelected()
        compose.onNodeWithText("2 pages").assertIsSelected()
        compose.onNodeWithText("Fit pages").assertIsSelected()
        compose.onNodeWithText("Fit width").assertIsNotSelected()
        compose.onNodeWithText("100%").assertIsNotSelected()
    }

    @Test
    fun picking_scroll_dispatches_the_look() {
        layout = Fixture.layout.copy(viewerScale = ViewerScale.Percent(150u))
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("150%").assertIsSelected()
        compose.onNodeWithText("Scroll").performClick()
        assertEquals(
            listOf<Action>(Action.SetViewerLook(ViewerLayout.SCROLL, ViewerPages.AUTO, ViewerScale.Percent(150u))),
            actions.filterIsInstance<Action.SetViewerLook>(),
        )
        compose.onNodeWithText("Scroll").assertDoesNotExist()
    }

    @Test
    fun switching_layout_keeps_the_page() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(Fixture.viewer()) { _, _ -> FakePages(5) }
        repeat(3) {
            compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
            compose.waitForIdle()
        }
        compose.onNodeWithText("4 / 5").assertIsDisplayed()
        layout = layout.copy(viewerLayout = ViewerLayout.SCROLL)
        compose.waitForIdle()
        compose.onNodeWithText("4 / 5").assertIsDisplayed()
        // Pages pair as printed (3–4), and the page you were on is kept: back to one page, it is page 4 again.
        layout = layout.copy(viewerPages = ViewerPages.TWO, viewerLayout = ViewerLayout.PAGES)
        compose.waitForIdle()
        compose.onNodeWithText("4 / 5").assertIsDisplayed()
        layout = layout.copy(viewerPages = ViewerPages.ONE)
        compose.waitForIdle()
        compose.onNodeWithText("4 / 5").assertIsDisplayed()
    }

    @Test
    fun pinched_view_shows_live_percent() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Scale", substring = true).assertTextEquals("Scale")
        compose.onNodeWithText("Pages").performClick()
        compose.onRoot().performTouchInput {
            pinch(center - Offset(10f, 0f), center - Offset(80f, 0f), center + Offset(10f, 0f), center + Offset(80f, 0f))
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Scale (", substring = true).assertExists()
        compose.onNodeWithText("Fit pages").assertIsNotSelected()
    }

    private val longTitle = "Ave Maria from the Mass in honour of Saint Cecilia"

    /** A set's piece with drawings, so the top bar holds every button it can. */
    private fun fullBar() = Fixture.viewer(Fixture.rows[0].copy(itemId = "item-1", title = longTitle), setId = "palm").copy(
        overlay = Overlay(
            Fixture.rows[0].noteKey,
            listOf(PageOverlay(0u, listOf(Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))), emptyList())),
        ),
    )

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun on_a_phone_the_title_keeps_its_room() {
        show(fullBar())

        val width = with(compose.density) { compose.onNodeWithText(longTitle).fetchSemanticsNode().size.width.toDp() }
        assertTrue("the title is $width wide", width >= 100.dp)
        compose.onNodeWithContentDescription("Hide drawings").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun on_a_phone_the_page_count_sits_under_the_title() {
        show(fullBar())

        val title = compose.onNodeWithText(longTitle).fetchSemanticsNode().boundsInRoot
        val set = compose.onNodeWithText("Niedziela Palmowa · 1 of 2").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val count = compose.onNodeWithText("· 1 / 3", substring = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the count is under the title", count.top >= title.bottom)
        assertTrue("the count follows the set, within the title's room", count.left >= set.right && count.right <= title.right + 1f)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun on_a_phone_the_page_count_shows_outside_a_set() {
        show(Fixture.viewer())

        val title = compose.onNodeWithText(Fixture.rows[0].title).fetchSemanticsNode().boundsInRoot
        val count = compose.onNodeWithText("1 / 3").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the count is under the title", count.top >= title.bottom)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun on_a_phone_the_view_menu_shows_and_hides_drawings() {
        show(fullBar())
        compose.onNodeWithTag("drawings-0").assertExists()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        // The phone's menu scrolls inside the room below its button; the row ends it.
        compose.onNodeWithText("Show drawings").performScrollTo().assertIsOn().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawings-0").assertDoesNotExist()

        // Like the share menu's "Include drawings", the row leaves the menu open.
        compose.onNodeWithText("Show drawings").assertIsOff().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawings-0").assertExists()
    }

    @Test
    fun a_wide_window_keeps_the_drawings_button_in_the_bar() {
        show(fullBar())

        compose.onNodeWithContentDescription("Hide drawings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Show drawings").assertDoesNotExist()
    }

    /** #161: a score's marks show outside a set too, so the eye hides them there as well. */
    @Test
    fun outside_a_set_the_eye_hides_the_scores_drawings() {
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))
        show(Fixture.viewer().copy(overlay = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(0u, listOf(stroke), emptyList())))))
        compose.onNodeWithTag("drawings-0").assertExists()
        compose.onNodeWithContentDescription("Hide drawings").performClick()
        compose.onNodeWithTag("drawings-0").assertDoesNotExist()
    }

    @Test
    fun each_page_is_named_with_its_number() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(Fixture.viewer())

        compose.onNodeWithContentDescription("Page 1 of 3").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi")
    fun pages_are_named_in_polish() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(Fixture.viewer())

        compose.onNodeWithContentDescription("Strona 1 z\u00a03").assertIsDisplayed()
    }

    /** A six-page chant score whose modern notation starts on page [modernFrom]. */
    private fun chant(modernFrom: UInt? = 3u) = Fixture.viewer().copy(modernFromPage = modernFrom)

    private val sixPages: PageSourceFactory = { _, _ -> FakePages(6) }

    @Test
    fun versionGroupOnlyWithValidSplit() {
        show(chant(3u), pages = sixPages)
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Version").assertIsDisplayed()
        segment("Chant").assertIsSelected()
        segment("Modern").assertIsNotSelected()

        for (invalid in listOf(null, 7u)) {
            compose.onNodeWithText("Pages").performClick()
            shown = chant(invalid)
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Page layout and size").performClick()
            compose.onNodeWithText("Layout").assertIsDisplayed()
            compose.onNodeWithText("Version").assertDoesNotExist()
        }
    }

    @Test
    fun modernShowsOnlyModernPages() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE, viewerVersion = VersionChoice.Named("Modern"))
        show(chant(), pages = sixPages)

        compose.onNodeWithText("1 / 4", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 1 of 4").assertIsDisplayed()
    }

    @Test
    fun pickingAVersionDispatchesAction() {
        show(chant(), pages = sixPages)
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Version").assert(isHeading)
        segment("Chant").assert(hasRole(Role.Tab)).assert(hasParent(isSelectableGroup))
        segment("Modern").assert(hasRole(Role.Tab)).performClick()

        assertEquals(listOf<Action>(Action.SetViewerVersion(VersionChoice.Named("Modern"))), actions)
        segment("Modern").assertDoesNotExist()
    }

    @Test
    fun drawingsFollowPdfPageInModernPart() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE, viewerVersion = VersionChoice.Named("Modern"))
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))
        val overlay = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(2u, listOf(stroke), emptyList())))
        show(Fixture.viewer(Fixture.rows[0].copy(itemId = "item-1"), setId = "palm").copy(modernFromPage = 3u, overlay = overlay), pages = sixPages)

        // Shown page 0 of the modern part is PDF page index 2.
        compose.onNodeWithText("1 / 4", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("drawings-2").assertIsDisplayed()

        layout = layout.copy(viewerVersion = VersionChoice.Named("Chant"))
        compose.waitForIdle()
        compose.onNodeWithText("1 / 2", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("drawings-2").assertDoesNotExist()
    }

    @Test
    fun previousPieceOpensAtLastPageOfPart() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE, viewerVersion = VersionChoice.Named("Modern"))
        show(inSet().copy(hasPrevious = true, modernFromPage = 3u), pages = sixPages)
        compose.onRoot().performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.ViewerPrevious), actions)

        shown = inSet().copy(row = Fixture.rows[1].copy(itemId = "item-0"), hasNext = true, modernFromPage = 3u)
        compose.waitForIdle()
        compose.onNodeWithText("4 / 4", substring = true).assertIsDisplayed()
    }

    /** [this] six-page score with pages 1-2 and 5 for the chant and 5, 3 and 5 again for the modern notation. */
    private fun Viewer.withSets(chant: List<PageSpan> = listOf(PageSpan(1u, 2u), PageSpan(5u, 5u))) = copy(
        versions = listOf(
            ViewerVersion(VersionName.Chant, chant),
            ViewerVersion(VersionName.Modern, listOf(PageSpan(5u, 5u), PageSpan(3u, 3u), PageSpan(5u, 5u))),
        ),
    )

    @Test
    fun pageSetsOfferChantModernAndAllPages() {
        show(Fixture.viewer().withSets(), pages = sixPages)
        compose.onNodeWithText("1 / 3", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        segment("Chant").assertIsSelected()
        segment("Modern").assertIsNotSelected()
        segment("All pages").assertIsNotSelected().performClick()

        assertEquals(listOf<Action>(Action.SetViewerVersion(VersionChoice.All)), actions)
        layout = layout.copy(viewerVersion = VersionChoice.All)
        compose.waitForIdle()
        compose.onNodeWithText("All pages").assertIsDisplayed()
        compose.onNodeWithText("1 / 6", substring = true).assertIsDisplayed()
    }

    @Test
    fun anInvalidPageSetHidesTheVersions() {
        show(Fixture.viewer().withSets(), pages = sixPages)
        compose.onNodeWithText("Chant").assertIsDisplayed()

        shown = Fixture.viewer().withSets(chant = listOf(PageSpan(1u, UInt.MAX_VALUE)))
        compose.waitForIdle()
        compose.onNodeWithText("1 / 6").assertIsDisplayed()
        compose.onNodeWithText("Chant").assertDoesNotExist()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Layout").assertIsDisplayed()
        compose.onNodeWithText("Version").assertDoesNotExist()
    }

    /** The node tagged [tag] on shown page [page] of three; a neighbouring page may hold the same PDF page. */
    private fun onPage(page: Int, tag: String) = compose.onNode(hasTestTag(tag) and hasAnyAncestor(hasContentDescription("Page $page of 3")))

    @Test
    fun drawingsFollowPdfPageInASet() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE, viewerVersion = VersionChoice.Named("Modern"))
        val stroke = Stroke(Tool.PEN, 0xFF000000u, 0.003f, listOf(0.1f, 0.1f, 0.9f, 0.9f))
        // PDF page 4 is in neither set.
        val overlay = Overlay(Fixture.rows[0].noteKey, listOf(PageOverlay(3u, listOf(stroke), emptyList()), PageOverlay(4u, listOf(stroke), emptyList())))
        show(inSet().copy(overlay = overlay).withSets(), pages = sixPages)

        // PDF page 5 shows first and third, with its drawing both times.
        compose.onNodeWithTag("drawings-4").assertIsDisplayed()
        compose.onNodeWithContentDescription("Draw").performClick()
        compose.onNodeWithTag("page-4").performTouchInput { swipe(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.6f, height * 0.55f)) }
        compose.waitForIdle()
        compose.onNodeWithText("Done").performClick()

        val pages = actions.filterIsInstance<Action.SaveScoreOverlay>().single().overlay.pages
        assertEquals("the hidden page keeps its drawing", listOf(3u to 1, 4u to 2), pages.map { it.page to it.strokes.size })

        for ((shownPage, pdfPage) in listOf(2 to 2, 3 to 4)) {
            compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
            compose.waitForIdle()
            compose.onNodeWithText("$shownPage / 3", substring = true).assertIsDisplayed()
            onPage(shownPage, "page-$pdfPage").assertIsDisplayed()
        }
        onPage(3, "drawings-4").assertIsDisplayed()
    }

    @Test
    fun previousPieceOpensAtTheLastPageOfItsSet() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(inSet().copy(hasPrevious = true), pages = sixPages)
        compose.onRoot().performKeyInput { pressKey(Key.PageUp) }
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.ViewerPrevious), actions)

        shown = inSet().copy(row = Fixture.rows[1].copy(itemId = "item-0"), hasNext = true).withSets()
        compose.waitForIdle()
        compose.onNodeWithText("3 / 3", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("page-4").assertIsDisplayed()
    }

    /**
     * Opens the View menu on [viewer] and checks that its Version [labels] are whole, apart, in the window and 48 dp
     * tall, and either side by side on one row or stacked one per row: never a row that wraps part of the way.
     */
    private fun assertVersionsFit(menu: String, labels: List<String>, viewer: Viewer = Fixture.viewer().withSets()) {
        layout = Fixture.layout.copy(viewerVersion = VersionChoice.All)
        show(viewer, pages = sixPages)
        compose.onNodeWithContentDescription(menu).performClick()
        compose.waitForIdle()
        val popup = compose.onNode(isPopup()).fetchSemanticsNode().boundsInRoot
        val segments = labels.map { label ->
            val layouts = mutableListOf<TextLayoutResult>()
            val node = segment(label).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val text = layouts.single()
            assertEquals("$label is cut", label.length, text.getLineEnd(text.lineCount - 1, visibleEnd = true))
            assertTrue("$label is cut short", !text.didOverflowHeight && text.size.width >= text.multiParagraph.maxIntrinsicWidth.toInt())
            node.fetchSemanticsNode().boundsInRoot
        }
        assertTrue("$segments in $popup", segments.first().left >= popup.left && segments.last().right <= popup.right)
        for ((a, b) in segments.zipWithNext()) assertTrue("$a overlaps $b", b.left >= a.right || b.top >= a.bottom)
        val oneRow = segments.all { it.top == segments.first().top }
        val stacked = segments.all { it.left == segments.first().left && it.width == segments.first().width }
        assertTrue("$segments neither share a row nor stack", oneRow || stacked)
    }

    private val polishLabels = listOf("Chorał", "Współczesny", "Wszystkie strony")

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi")
    fun theThreeVersionChoicesFitAPhoneInPolish() {
        assertVersionsFit("Układ i\u00a0rozmiar stron", polishLabels)
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-notation-phone-pl.png")
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun theThreeVersionChoicesFitAPhoneInPolishWithLargeText() {
        assertVersionsFit("Układ i\u00a0rozmiar stron", polishLabels)
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-notation-phone-pl-fs13.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun fourLongVersionNamesStackOnAPhone() {
        val names = listOf("Organ accompaniment", "Choir in four parts", "Cantor", "Simplified for the congregation")
        val viewer = Fixture.viewer().copy(
            versions = names.mapIndexed { index, name -> ViewerVersion(VersionName.Named(name), listOf(PageSpan(index.toUInt() + 1u, index.toUInt() + 1u))) },
        )
        assertVersionsFit("Page layout and size", names + "All pages", viewer)
    }

    @Test
    fun shortVersionsShareARowOnATablet() {
        assertVersionsFit("Page layout and size", listOf("Chant", "Modern", "All pages"))
        val tops = listOf("Chant", "Modern", "All pages").map { segment(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(1, tops.distinct().size)
    }

    /** A Version segment of the View menu (the top bar's version label is not selectable). */
    private fun segment(text: String) = compose.onNode(hasText(text) and isSelectable())

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val isSelectableGroup = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)
    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    /** Opens the View menu and checks that it starts at or below its button, so it never covers the top bar. */
    private fun assertMenuOpensBelowItsButton() {
        show(chant(), pages = sixPages)
        val button = compose.onNodeWithContentDescription("Page layout and size")
        button.performClick()
        compose.waitForIdle()
        val anchor = button.fetchSemanticsNode()
        val anchorBottom = anchor.positionOnScreen.y + anchor.size.height
        val menuTop = compose.onNode(isPopup()).fetchSemanticsNode().positionOnScreen.y
        assertTrue("the menu starts at $menuTop, above its button's bottom $anchorBottom", menuTop >= anchorBottom - 1f)
        // Every group can still be reached, by scrolling inside the menu.
        compose.onNodeWithText("200%").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun on_a_tablet_in_landscape_the_view_menu_opens_below_its_button() = assertMenuOpensBelowItsButton()

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun on_a_phone_in_portrait_the_view_menu_opens_below_its_button() = assertMenuOpensBelowItsButton()

    @Test
    fun the_top_bar_names_the_version_only_with_a_valid_split() {
        show(chant(3u), pages = sixPages)
        compose.onNodeWithText("Chant").assertIsDisplayed()

        layout = layout.copy(viewerVersion = VersionChoice.Named("Modern"))
        compose.waitForIdle()
        compose.onNodeWithText("Modern").assertIsDisplayed()
        compose.onNodeWithText("Chant").assertDoesNotExist()

        for (invalid in listOf(null, 7u)) {
            shown = chant(invalid)
            compose.waitForIdle()
            compose.onNodeWithText("Modern").assertDoesNotExist()
            compose.onNodeWithText("Chant").assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi")
    fun on_a_phone_the_version_sits_under_the_title_in_polish() {
        layout = Fixture.layout.copy(viewerVersion = VersionChoice.Named("Współczesny"))
        show(fullBar().copy(modernFromPage = 3u), pages = sixPages)

        val title = compose.onNodeWithText(longTitle).fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText("Współczesny", substring = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("the version is under the title", label.top >= title.bottom)
        val width = with(compose.density) { compose.onNodeWithText(longTitle).fetchSemanticsNode().size.width.toDp() }
        assertTrue("the title is $width wide", width >= 100.dp)
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi")
    fun on_a_phone_the_page_count_is_whole_beside_all_pages_in_polish() {
        layout = Fixture.layout.copy(viewerVersion = VersionChoice.All)
        show(fullBar().withSets(), pages = sixPages)

        compose.onNodeWithText("Wszystkie strony", substring = true).assertIsDisplayed()
        val count = compose.onNodeWithText("1 / 6", substring = true).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        count.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val needed = layouts.single().multiParagraph.maxIntrinsicWidth
        val width = count.fetchSemanticsNode().size.width
        assertTrue("the page count has $width of $needed px", width >= needed.toInt())
    }

    /** A six-page score with the library's versions Cyfrowa (pages 1-2) and Skan (pages 3-6). */
    private fun scanned() = Fixture.viewer().copy(
        modernFromPage = 2u,
        versions = listOf(
            ViewerVersion(VersionName.Named("Cyfrowa"), listOf(PageSpan(1u, 2u))),
            ViewerVersion(VersionName.Named("Skan"), listOf(PageSpan(3u, 6u))),
        ),
    )

    @Test
    fun theLibrarysVersionsAreOfferedByName() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE)
        show(scanned(), pages = sixPages)
        compose.onNodeWithText("Cyfrowa").assertIsDisplayed()
        compose.onNodeWithText("1 / 2", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        segment("Cyfrowa").assertIsSelected()
        segment("All pages").assertIsNotSelected()
        segment("Skan").assertIsNotSelected().performClick()

        assertEquals(listOf<Action>(Action.SetViewerVersion(VersionChoice.Named("Skan"))), actions)
        layout = layout.copy(viewerVersion = VersionChoice.Named("Skan"))
        compose.waitForIdle()
        compose.onNodeWithText("Skan").assertIsDisplayed()
        compose.onNodeWithText("1 / 4", substring = true).assertIsDisplayed()
    }

    @Test
    fun aRememberedNameTheScoreLacksOpensItsFirstVersion() {
        layout = Fixture.layout.copy(viewerPages = ViewerPages.ONE, viewerVersion = VersionChoice.Named("Modern"))
        show(scanned(), pages = sixPages)
        compose.onNodeWithText("Cyfrowa").assertIsDisplayed()
        compose.onNodeWithText("1 / 2", substring = true).assertIsDisplayed()

        // The name chosen in another score applies here.
        layout = layout.copy(viewerVersion = VersionChoice.Named("Skan"))
        compose.waitForIdle()
        compose.onNodeWithText("1 / 4", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("page-2").assertIsDisplayed()
    }

    @Test
    fun oneVersionIsNoChoice() {
        show(scanned().copy(versions = scanned().versions.take(1)), pages = sixPages)
        compose.onNodeWithText("Cyfrowa").assertDoesNotExist()
        compose.onNodeWithText("1 / 6", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.onNodeWithText("Layout").assertIsDisplayed()
        compose.onNodeWithText("Version").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun manyLongVersionNamesStayInTheMenuOnAPhone() {
        val names = listOf("Wersja cyfrowa z akompaniamentem organowym na cztery głosy mieszane", "Skan", "Trzecia", "Czwarta", "Piąta")
        show(Fixture.viewer().copy(versions = names.map { ViewerVersion(VersionName.Named(it), listOf(PageSpan(1u, 6u))) }), pages = sixPages)
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.waitForIdle()
        val popup = compose.onNode(isPopup()).fetchSemanticsNode().boundsInRoot
        for (name in names + "All pages") {
            val bounds = segment(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$name at $bounds in $popup", bounds.left >= popup.left && bounds.right <= popup.right)
        }
    }

    @Test
    fun view_menu_groups_are_headings_over_selectable_groups() {
        show(chant(), pages = sixPages)
        compose.onNodeWithContentDescription("Page layout and size").performClick()

        for (title in listOf("Layout", "On screen", "Scale")) compose.onNodeWithText(title).assert(isHeading)
        for (choice in listOf("Pages", "Scroll", "1 page", "2 pages", "Fit pages", "Fit width", "Fit height", "50%")) {
            compose.onNodeWithText(choice).assert(hasRole(Role.RadioButton)).assert(hasParent(isSelectableGroup))
        }
    }

    @Test
    fun scale_percentages_read_the_english_way() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Page layout and size").performClick()

        compose.onNodeWithText("50%").assertExists()
        compose.onNodeWithText("200%").assertExists()
    }

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi")
    fun scale_percentages_read_the_polish_way() {
        show(Fixture.viewer())
        compose.onNodeWithContentDescription("Układ i\u00a0rozmiar stron").performClick()

        compose.onNodeWithText("50\u00a0%").assertExists()
        compose.onNodeWithText("200\u00a0%").assertExists()
    }

    private fun viewMenuWithVersions(dark: Boolean) {
        show(chant(), dark, pages = sixPages)
        compose.onNodeWithContentDescription("Page layout and size").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/viewer-view-menu-notation${if (dark) "-dark" else ""}.png")
    }

    @Test
    fun view_menu_with_versions_screenshot() = viewMenuWithVersions(dark = false)

    @Test
    fun view_menu_with_versions_dark_screenshot() = viewMenuWithVersions(dark = true)
}
