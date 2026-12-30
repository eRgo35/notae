package com.c2yz.notae.ui.settings

import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.DocumentContent
import com.c2yz.notae.core.DocumentEntry
import com.c2yz.notae.core.Effect
import com.c2yz.notae.core.ExportStatus
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.OpenScoresIn
import com.c2yz.notae.core.PlatformLibrary
import com.c2yz.notae.core.RecordingListener
import com.c2yz.notae.core.ScanSummary
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.LibraryLayout
import com.c2yz.notae.core.SettingsInfo
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.SyncPhase
import com.c2yz.notae.core.ViewerLayout
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.core.testCore
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.platform.setAppLanguage
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.viewer.notationStep
import com.github.takahirom.roborazzi.captureRoboImage
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings: the list of entries (Library and Sync; Opening scores, Library view and Language; Backup; About Notae) and
 * a page for each, which Back leaves for the list; Library status is under Library.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h2400dp-xhdpi")
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)
    private var dispatcher: OnBackPressedDispatcher? = null

    private fun show(snapshot: Snapshot, zip: ZipImports = ZipImports.None, onAction: (Action) -> Unit = { actions += it }) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            NotaeTheme { shown?.let { SettingsScreen(it, onAction, ABOUT, zip = zip) } }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private fun open(row: String) {
        compose.scrollListTo(row).performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { dispatcher?.onBackPressed() }
        compose.waitForIdle()
    }

    @After
    fun followTheSystemAgain() = setAppLanguage("")

    // The main page.

    @Test
    fun main_page_lists_the_entries_in_order() {
        show(settings())

        val order = listOf(
            "Library", "Folder · NotaeRef", "Sync", "Off",
            "Opening scores", "Notæ · Automatic", "Library view", "Normal", "Language", "System default",
            "Backup", "Sets and favorites", "About Notæ", "Version 0.5.0 · Tour",
        )
        val tops = order.map { compose.onNodeWithText(it, useUnmergedTree = true).getBoundsInRoot().top.value }
        assertEquals("in order: $order\n$tops", tops.sorted(), tops)
        // Off, the switch is a button to the Sync page.
        compose.onNode(hasContentDescription("Sync") and isToggleable()).assertDoesNotExist()
        // General is gone; the settings themselves are on their pages.
        compose.onNodeWithText("General").assertDoesNotExist()
        compose.onNodeWithText("White page").assertDoesNotExist()
        compose.onNodeWithText("Export sets and favorites").assertDoesNotExist()
    }

    @Test
    fun about_show_tour_dispatches() {
        show(settings())
        open("About Notæ")

        compose.onNodeWithText("A short walk through the app").assertIsDisplayed()
        open("Show the tour")

        // The tour shows over the library: Settings closes at once (device check #3).
        assertEquals(listOf(Action.ShowTour, Action.CloseSettings), actions)
    }

    @Test
    fun the_title_and_group_labels_are_headings() {
        show(settings(), zip = linkZip(LinkResult.UP_TO_DATE))

        compose.onNode(hasText("Settings") and isHeading()).assertExists()
        open("Library")
        for (heading in listOf("Library", "Where the scores come from", "Updates", "Status")) {
            compose.onNode(hasText(heading) and isHeading()).assertExists()
        }
    }

    @Test
    fun opening_scores_notae_is_chosen_without_native_notation() {
        show(settings())
        open("Opening scores")

        compose.onNode(hasText("Notæ") and isSelectable()).assertIsSelected()
        shown = settings().withLayout { it.copy(nativeNotation = true) }
        compose.waitForIdle()
        compose.onNode(hasText("Line by line") and isSelectable()).assertIsSelected()
        shown = settings().withLayout { it.copy(openScoresIn = OpenScoresIn.SYSTEM_APP, nativeNotation = true) }
        compose.waitForIdle()
        compose.onNode(hasText("Other app") and isSelectable()).assertIsSelected()
    }

    @Test
    fun opening_scores_line_by_line_dispatches_notae_and_native_on() {
        show(settings().withLayout { it.copy(openScoresIn = OpenScoresIn.SYSTEM_APP) })
        open("Opening scores")

        compose.onNodeWithText("Line by line").performClick()

        assertEquals(listOf(Action.SetOpenScoresIn(OpenScoresIn.NOTAE), Action.SetNativeNotation(true)), actions)
    }

    @Test
    fun opening_scores_notae_dispatches_notae_and_native_off() {
        show(settings().withLayout { it.copy(nativeNotation = true) })
        open("Opening scores")

        compose.onNodeWithText("Notæ").performClick()

        assertEquals(listOf(Action.SetOpenScoresIn(OpenScoresIn.NOTAE), Action.SetNativeNotation(false)), actions)
    }

    @Test
    fun other_app_dispatches_system_app() {
        show(settings())
        open("Opening scores")

        compose.onNodeWithText("Other app").performClick()

        assertEquals(listOf<Action>(Action.SetOpenScoresIn(OpenScoresIn.SYSTEM_APP)), actions)
    }

    @Test
    fun white_page_dispatches_set_white_paper() {
        show(settings())
        open("Opening scores")

        compose.onNode(hasText("White page") and isToggleable()).assertIsOff().performClick()
        shown = settings().withLayout { it.copy(whitePaper = true) }
        compose.waitForIdle()
        compose.onNode(hasText("White page") and isToggleable()).assertIsOn().performClick()

        assertEquals(listOf<Action>(Action.SetWhitePaper(true), Action.SetWhitePaper(false)), actions)
    }

    /** The menu opens at the ▾, the row's end, and not over the labels at its start. */
    @Test
    fun a_rows_choices_open_at_its_end() {
        show(settings())
        open("Opening scores")
        val row = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)).performScrollTo()
        // On the screen: the menu is a window of its own.
        val right = { node: SemanticsNode -> node.positionOnScreen.x + node.size.width }
        val end = right(row.fetchSemanticsNode())
        row.performClick()

        val item = right(compose.onNodeWithText("Fit width").fetchSemanticsNode())
        assertEquals(end, item, with(compose.density) { 24.dp.toPx() })
    }

    @Test
    fun tapping_the_sides_can_be_turned_off() {
        show(settings())
        open("Opening scores")

        compose.onNode(hasText("Tap the sides to turn") and isToggleable()).assertIsOn().performClick()

        assertEquals(listOf<Action>(Action.SetEdgeTaps(false)), actions)
    }

    @Test
    fun notation_size_steps_the_line_by_line_default() {
        show(settings().withLayout { it.copy(notationSize = 65u) })
        open("Opening scores")

        compose.onNodeWithText("Notation size").assertIsDisplayed()
        compose.onNodeWithText("65%").assertIsDisplayed()
        compose.onNodeWithContentDescription("Larger notation").performClick()
        val larger = notationStep(65, larger = true)!!.toUShort()
        assertEquals(listOf<Action>(Action.SetNotationSize(larger)), actions)
        shown = settings().withLayout { it.copy(notationSize = larger) }
        compose.waitForIdle()
        compose.onNodeWithText("$larger%").assertIsDisplayed()
        compose.onNodeWithContentDescription("Smaller notation").performClick()
        assertEquals(Action.SetNotationSize(65u), actions.last())
    }

    @Test
    fun default_scale_dispatches_set_viewer_look_with_scale() {
        show(settings().withLayout { it.copy(viewerLayout = ViewerLayout.SCROLL, viewerPages = ViewerPages.TWO, viewerScale = ViewerScale.FitPage) })
        open("Opening scores")

        compose.onNodeWithText("Fit page").assertIsDisplayed()
        compose.onNodeWithText("Default scale").performClick()
        compose.onNodeWithText("Fit width").performClick()
        compose.onNodeWithText("Default scale").performClick()
        compose.onNodeWithText("150%").performClick()

        assertEquals(
            listOf<Action>(
                Action.SetViewerLook(ViewerLayout.SCROLL, ViewerPages.TWO, ViewerScale.FitWidth),
                Action.SetViewerLook(ViewerLayout.SCROLL, ViewerPages.TWO, ViewerScale.Percent(150u)),
            ),
            actions,
        )
    }

    @Test
    fun default_scale_offers_fits_and_the_viewers_percentages() {
        show(settings())
        open("Opening scores")

        compose.onNodeWithText("Automatic").performClick()
        for (option in listOf("Fit page", "Fit width", "Fit height", "25%", "50%", "75%", "100%", "125%", "150%", "200%")) {
            compose.onNodeWithText(option).assertExists()
        }
    }

    @Test
    fun layout_dispatches_set_library_view() {
        show(settings())
        open("Library view")

        compose.onNode(hasText("Normal") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Compact").performClick()
        compose.onNodeWithText("Relaxed").performClick()

        assertEquals(listOf<Action>(Action.SetLibraryView(LibraryView.LIST), Action.SetLibraryView(LibraryView.RELAXED)), actions)
    }

    @Test
    @Config(sdk = [30, 34])
    fun language_page_sets_the_appcompat_locale_and_tells_the_core() {
        // From API 33 AppCompat reaches Android's LocaleManager through a live AppCompat activity, as MainActivity is.
        Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        setAppLanguage("")
        show(settings())
        open("Language")

        // Three choices; System default says which language the system has.
        compose.onNode(hasText("System default") and isSelectable()).assertIsSelected().assert(hasText("English"))
        compose.onNode(hasText("English") and isSelectable() and !hasText("System default")).assertExists()
        compose.onNode(hasText("Polski") and isSelectable()).performClick()
        compose.waitForIdle()

        assertEquals("pl", AppCompatDelegate.getApplicationLocales().toLanguageTags())
        assertEquals(listOf<Action>(Action.SetLanguage("pl", chosen = true)), actions)
    }

    @Test
    fun export_emits_write_export_and_shows_the_date() {
        val listener = RecordingListener()
        val dir = Files.createTempDirectory("notae-settings").toFile()
        val core = testCore(dir.path, NoPlatform, listener)
        try {
            show(settings()) { action ->
                actions += action
                core.dispatch(action)
            }
            open("Backup")
            compose.onNodeWithText("Sets, their notes and favorites, saved to a file you keep. Scores themselves stay in the library.").assertIsDisplayed()
            compose.onNodeWithText("Not exported yet", useUnmergedTree = true).assertIsDisplayed()

            compose.onNodeWithText("Export sets and favorites").performClick()
            compose.waitUntil {
                listener.rethrow()
                listener.effects.isNotEmpty()
            }

            assertEquals(listOf<Action>(Action.ExportSets), actions)
            val export = listener.effects.single() as Effect.WriteExport
            assertTrue(export.suggestedName, Regex("""notae-sets-\d{4}-\d{2}-\d{2}\.json""").matches(export.suggestedName))

            // The platform saved it: the core's next snapshot has its date, under the row.
            core.fileWritten(null)
            shown = settings().copy(settings = listener.snapshots.last().settings.copy(libraryName = "NotaeRef"))
            val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date())
            compose.onNodeWithText("Save to a file · last export $day", useUnmergedTree = true).assertIsDisplayed()
            listener.rethrow()
        } finally {
            core.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun import_and_export_failure_show_under_the_row() {
        show(settings(export = ExportStatus.Failed("disk full")))
        open("Backup")

        compose.onNodeWithText("Could not export sets: disk full", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("From a file exported on any device", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Import sets and favorites").performClick()
        assertEquals(listOf<Action>(Action.ImportRequested), actions)
    }

    @Test
    fun ctrl_k_and_escape_work_without_a_click() {
        show(settings())

        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }

        assertEquals(listOf(Action.OpenSearch, Action.CloseSettings), actions)
    }

    @Test
    fun the_back_arrow_closes_settings_from_the_main_page() {
        show(settings())

        compose.onNodeWithContentDescription("Back to library").performClick()

        assertEquals(listOf<Action>(Action.CloseSettings), actions)
    }

    // The pages.

    @Test
    fun back_from_sub_page_returns_to_main_not_library() {
        show(settings())

        // Every entry opens its own page, and Back comes back to the list.
        for (row in listOf("Library", "Sync", "Opening scores", "Library view", "Language", "Backup", "About Notæ")) {
            open(row)
            compose.onNodeWithText("Folder · NotaeRef").assertDoesNotExist()
            back()
            compose.onNodeWithText("Folder · NotaeRef", useUnmergedTree = true).assertIsDisplayed()
        }
        // The back arrow and Escape do the same on a page.
        open("Library")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Folder · NotaeRef", useUnmergedTree = true).assertIsDisplayed()
        open("Library")
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        compose.onNodeWithText("Folder · NotaeRef", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    fun library_status_goes_back_to_the_library_page() {
        show(settings())
        open("Library")
        open("Library status")

        back()
        compose.onNodeWithText("Where the scores come from").assertIsDisplayed()
        back()
        compose.onNodeWithText("Folder · NotaeRef", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun library_page_shows_only_chosen_source_options() {
        // A folder: Change, nothing of a link or a ZIP, and no Updates.
        show(settings())
        open("Library")
        compose.onNode(hasText("Folder on this device") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithText("Check for updates").assertDoesNotExist()
        compose.onNodeWithText("Updates").assertDoesNotExist()
        compose.onNodeWithText("Import").assertDoesNotExist()
        assertEquals(listOf<Action>(Action.PickLibraryRoot), actions)

        // Choosing ZIP file shows its Import, and Change goes.
        compose.onNodeWithText("ZIP file").performClick()
        compose.onNodeWithText("Import").assertIsDisplayed()
        compose.onNodeWithText("Change").assertDoesNotExist()
    }

    @Test
    fun library_page_of_a_link_shows_its_address_and_updates_under_the_card() {
        val calls = mutableListOf<String>()
        show(settings(), zip = linkZip(LinkResult.UP_TO_DATE, check = { calls += "check" }, stop = { calls += "stop" }))
        compose.onNodeWithText("Link · czyz.icu/nutki", useUnmergedTree = true).assertExists()
        open("Library")

        compose.onNode(hasText("Link") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("https://czyz.icu/nutki").assertIsDisplayed()
        compose.onNodeWithText("Change").assertDoesNotExist()
        // The card has no buttons: the updates are rows of their own group under it.
        compose.onNodeWithText("Check now").assertDoesNotExist()
        val card = compose.onNode(hasText("ZIP file") and isSelectable()).getBoundsInRoot().bottom
        val updates = compose.scrollListTo("Updates").getBoundsInRoot().top
        assertTrue("Updates under the card", updates > card)
        compose.scrollListTo("Check for updates").assert(hasText("Up to date · checked 5 minutes ago")).performClick()
        // Stop updating asks first (#212): Cancel keeps the link, Stop updating in the dialog forgets it.
        compose.scrollListTo("Stop updating").assert(hasText("Keep the scores, forget the link")).performClick()
        compose.onNodeWithText("Stop updating?").assertIsDisplayed()
        compose.onNodeWithText("The scores stay; the link is forgotten.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Stop updating?").assertDoesNotExist()
        assertEquals(listOf("check"), calls)
        compose.scrollListTo("Stop updating").performClick()
        // The dialog's button, drawn over the row of the same name.
        compose.onAllNodesWithText("Stop updating").onLast().performClick()
        compose.onNodeWithText("Stop updating?").assertDoesNotExist()
        assertEquals(listOf("check", "stop"), calls)
        val status = compose.scrollListTo("Library status").getBoundsInRoot().top
        assertTrue("Status after Updates", status > updates)
    }

    @Test
    fun a_zip_library_is_chosen_as_a_zip_file_and_imports_another() {
        val zip = ZipImports(null, choose = {}, openLink = {}, confirm = {}, dismiss = {}, zipLibrary = true)
        show(settings(), zip = zip)
        compose.onNodeWithText("ZIP · NotaeRef", useUnmergedTree = true).assertExists()
        open("Library")

        compose.onNode(hasText("ZIP file") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Import").performClick()
        compose.onNodeWithText("Choose ZIP file").assertExists()
    }

    @Test
    fun a_check_says_checking_until_it_ends() {
        show(settings(), zip = linkZip(LinkResult.CHECKING))
        open("Library")

        compose.scrollListTo("Check for updates").assert(hasText("Checking…")).assertIsNotEnabled()
    }

    @Test
    fun a_failed_check_says_so() {
        show(settings(), zip = linkZip(LinkResult.OFFLINE))
        open("Library")

        compose.scrollListTo("No connection at the last check.").assertIsDisplayed()
    }

    @Test
    fun a_busy_server_says_notae_tries_later() {
        show(settings(), zip = linkZip(LinkResult.LATER))
        open("Library")

        compose.scrollListTo("The server is busy. Notæ will try again later.").assertIsDisplayed()
    }

    @Test
    fun an_update_shows_its_download() {
        show(settings(), zip = ZipImports(null, {}, {}, {}, {}, link = LinkStatus("https://czyz.icu/nutki", 0L, LinkResult.CHECKING, 40_000_000, 80_000_000)))
        open("Library")

        compose.scrollListTo("Downloading new scores…").assertIsDisplayed()
        compose.onNodeWithText("40 MB of 80 MB").assertIsDisplayed()
    }

    @Test
    fun the_library_says_which_release_it_is() {
        show(settings().copy(libraryLayout = LibraryLayout(10u, emptyList(), release = 2_026_123_001u)))
        open("Library")
        compose.onNodeWithText("20 scores · nothing to fix · release 2026123001", useUnmergedTree = true).assertExists()
    }

    @Test
    fun library_status_page_has_facts_and_scan() {
        show(settings())
        open("Library")
        compose.onNodeWithText("20 scores · nothing to fix", useUnmergedTree = true).assertExists()
        open("Library status")

        compose.onNodeWithText("Indexed scores").assertIsDisplayed()
        compose.onNodeWithText("No scan this session").assertIsDisplayed()
        compose.onNodeWithText("Scan library").performClick()
        assertEquals(listOf<Action>(Action.Rescan), actions)

        shown = settings(scan = ScanSummary(added = 3u, updated = 1u, moved = 0u, deleted = 2u, conflicts = 1u, failures = 2u, sidecarIgnored = false, packageProblems = 0u))
        compose.waitForIdle()
        compose.onNodeWithText("3 added, 1 updated, 0 moved, 2 deleted").assertIsDisplayed()
        compose.onNodeWithText("Number conflicts").assertIsDisplayed()
        compose.onNodeWithText("Files that could not be read").assertIsDisplayed()
        back()
        compose.onNodeWithText("20 scores · 3 to fix", useUnmergedTree = true).assertExists()
    }

    /** About shows the name as Notæ, in the list and as the page's title; a screen reader reads Notae (#204). */
    @Test
    fun about_shows_notae_with_the_ligature() {
        show(settings())

        compose.onNodeWithText("About Notæ", useUnmergedTree = true).assertIsDisplayed().assert(hasContentDescription("About Notae"))
        open("About Notæ")
        compose.onNode(hasText("About Notæ") and isHeading()).assertIsDisplayed().assert(hasContentDescription("About Notae"))
    }

    /** About keeps everything it had (#212: nothing that was there may go) and adds Show the tour under it. */
    @Test
    fun about_page_shows_the_build_and_its_links() {
        show(settings())
        open("About Notæ")

        compose.onNodeWithText("0.5.0").assertIsDisplayed()
        compose.onNodeWithText("abc1234").assertIsDisplayed()
        compose.onNodeWithText("MIT License").assertIsDisplayed()
        compose.onNodeWithText("https://github.com/eRgo35/notae").assertIsDisplayed()
        compose.onNodeWithText("Your library stays on this device", substring = true).assertIsDisplayed()
        compose.scrollListTo("Privacy policy").performClick()
        compose.scrollListTo("Open-source licenses").performClick()
        assertEquals(listOf(Action.OpenPrivacyPolicy, Action.OpenLicenses), actions)
        // The tour comes after what was there before.
        val licenses = compose.onNodeWithText("Open-source licenses").getBoundsInRoot().top
        val tour = compose.scrollListTo("Show the tour").getBoundsInRoot().top
        assertTrue("Show the tour under the old card", tour > licenses)
    }

    @Test
    fun sync_row_switch_turns_sync_off_or_opens_the_sync_page() {
        val calls = mutableListOf<String>()
        val sync = SyncActions.None.copy(turnOff = { calls += "turnOff" })
        shown = syncOn()
        compose.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            NotaeTheme { shown?.let { SettingsScreen(it, { action -> actions += action }, ABOUT, syncActions = sync) } }
        }
        compose.onNodeWithText("On · Last synced 5 minutes ago", useUnmergedTree = true).assertExists()
        // Turning sync off asks first: Cancel keeps it.
        compose.onNode(hasContentDescription("Sync") and isToggleable()).assertIsOn().performClick()
        compose.onNodeWithText("Turn off sync?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Turn off sync?").assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)
        compose.onNode(hasContentDescription("Sync") and isToggleable()).performClick()
        compose.onNodeWithText("Turn off").performClick()
        assertEquals(listOf("turnOff"), calls)

        // Off, the row is a button to the page that creates or joins, and says so.
        shown = settings()
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Sync") and isToggleable()).assertDoesNotExist()
        val setUp = compose.onNodeWithContentDescription("Sync")
        assertEquals("Set up sync", setUp.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        setUp.performClick()
        compose.onNodeWithText("Create code").assertIsDisplayed()
    }

    @Test
    fun the_sync_page_switch_asks_before_turning_sync_off() {
        val calls = mutableListOf<String>()
        val sync = SyncActions.None.copy(turnOff = { calls += "turnOff" })
        shown = syncOn()
        compose.setContent { NotaeTheme { shown?.let { SettingsScreen(it, { action -> actions += action }, ABOUT, syncActions = sync) } } }
        compose.scrollListTo("Sync").performClick()
        compose.waitForIdle()

        // Only the switch turns it off; the card's text does nothing.
        compose.onNodeWithText("On").performClick()
        compose.onNodeWithText("Turn off sync?").assertDoesNotExist()
        compose.onNode(hasContentDescription("Sync") and isToggleable()).performClick()
        compose.onNodeWithText("Turn off").performClick()
        assertEquals(listOf("turnOff"), calls)
    }

    @Test
    fun the_turn_off_sync_question_survives_a_recreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { NotaeTheme { SettingsScreen(syncOn(), {}, ABOUT) } }
        compose.scrollListTo("Sync").performClick()
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Sync") and isToggleable()).performClick()
        compose.onNodeWithText("Turn off sync?").assertExists()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Turn off sync?").assertExists()
    }

    @Test
    fun an_unfinished_source_choice_is_not_kept() {
        show(settings())
        open("Library")
        compose.onNode(hasText("Link") and isSelectable()).performClick().assertIsSelected()
        back()
        open("Library")

        compose.onNode(hasText("Folder on this device") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Change").assertIsDisplayed()
    }

    @Test
    fun a_chosen_sources_options_start_at_its_text() {
        show(settings())
        open("Library")

        val title = compose.onNodeWithText("Folder on this device", useUnmergedTree = true).getBoundsInRoot().left
        val name = compose.onNodeWithText("NotaeRef", useUnmergedTree = true).getBoundsInRoot().left
        assertEquals(title.value, name.value, 0.5f)
    }

    @Test
    fun segmented_controls_name_their_group() {
        show(settings())

        open("Opening scores")
        compose.onNodeWithContentDescription("Opening scores").assertExists()
        back()
        open("Library view")
        compose.onNodeWithContentDescription("Layout").assertExists()
    }

    // Large text and Polish.

    @Test
    @Config(qualifiers = "w360dp-h2000dp-xhdpi", fontScale = 1.3f)
    fun segmented_labels_wrap_between_words_at_large_text() {
        show(settings())

        for ((page, labels) in listOf("Opening scores" to listOf("Notæ", "Line by line", "Other app"), "Library view" to listOf("Compact", "Normal", "Relaxed"))) {
            open(page)
            for (label in labels) {
                val layout = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
                val text = layout.first()
                for (line in 0 until text.lineCount - 1) {
                    val end = text.getLineEnd(line)
                    assertTrue("$label breaks inside a word at $end", label[end - 1] == ' ' || label[end] == ' ')
                }
            }
            back()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/settings-fs13-phone-light.png")
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h2000dp-xhdpi", fontScale = 1.3f)
    fun polish_main_page() {
        show(settings())

        for (text in listOf("Biblioteka", "Otwieranie nut", "Widok biblioteki", "Język", "Kopia zapasowa")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertExists()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/settings-fs13-phone-pl.png")
        open("Otwieranie nut")
        for (label in listOf("Widok nut", "Inna aplikacja")) {
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            val text = layout.first()
            for (line in 0 until text.lineCount - 1) {
                val end = text.getLineEnd(line)
                assertTrue("$label breaks inside a word at $end", label[end - 1] == ' ' || label[end] == ' ' || label[end - 1] == ' ')
            }
        }
        // One label size across the two controls: Kompaktowy does not shrink its control alone.
        fun size(label: String): Any {
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            return layout.first().layoutInput.style.fontSize
        }
        val notae = size("Notæ")
        back()
        open("Widok biblioteki")
        assertEquals(notae, size("Kompaktowy"))
        back()
        // The Polish names of the new pages and rows.
        open("Kopia zapasowa")
        compose.onNodeWithText("Eksportuj zestawy i\u00a0ulubione").assertIsDisplayed()
        compose.onNodeWithText("Importuj zestawy i\u00a0ulubione").assertIsDisplayed()
        back()
        open("O\u00a0aplikacji Notæ")
        compose.onNodeWithText("Pokaż przewodnik").assertIsDisplayed()
        compose.onNodeWithText("Licencje open source").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun the_scrollbar_sits_in_the_margin_beside_the_cards() {
        show(settings())

        val window = compose.onRoot().getBoundsInRoot()
        val entry = compose.onNode(hasText("Library") and hasClickAction(), useUnmergedTree = false).getBoundsInRoot()
        // The cards end 12 dp before the window's edge, the scrollbar's margin; an entry sits 8 dp inside its card.
        assertEquals(20f, (window.right - entry.right).value, 0.5f)
    }

    // A tablet: the list of entries on the left, the chosen page on the right (#162).

    /** The list's entry [title], chosen or not: its row is selectable, the page's title beside it is not. */
    private fun entry(title: String) = compose.onNode(hasText(title) and isSelectable())

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun expanded_settings_shows_list_and_page() {
        show(settings())

        val entries = listOf(
            "Library" to "Folder · NotaeRef",
            "Sync" to "Off",
            "Opening scores" to "Notæ · Automatic",
            "Library view" to "Normal",
            "Language" to "System default",
            "Backup" to "Sets and favorites",
            "About Notæ" to "Version 0.5.0 · Tour",
        )
        val tops = entries.map { (title, value) ->
            entry(title).assertIsDisplayed().assert(hasText(value))
            entry(title).getBoundsInRoot().top.value
        }
        assertEquals("in order: $entries\n$tops", tops.sorted(), tops)
        // Library is chosen first, its page beside the list.
        entry("Library").assertIsSelected()
        val page = compose.onNode(hasText("Library") and isHeading()).assertIsDisplayed().getBoundsInRoot()
        assertTrue("the page is right of the list", page.left > entry("Library").getBoundsInRoot().right)
        compose.onNodeWithText("Where the scores come from").assertIsDisplayed()
        // The settings themselves are on their pages, not in the list.
        compose.onNodeWithText("White page").assertDoesNotExist()
        compose.onNodeWithText("General").assertDoesNotExist()
    }

    /** Each page's title and its cards start on one left edge (#212). */
    @Test
    @Config(qualifiers = "w1600dp-h1000dp-xhdpi")
    fun a_pages_title_and_cards_share_their_left_edge() {
        show(settings())

        val title = compose.onNode(hasText("Library") and isHeading()).getBoundsInRoot().left
        val card = compose.onNode(hasText("Folder on this device") and isSelectable()).getBoundsInRoot().left
        assertEquals(title.value, card.value, 0.5f)
        entry("About Notæ").performClick()
        compose.waitForIdle()
        val about = compose.onNode(hasText("About Notæ") and isHeading()).getBoundsInRoot().left
        val version = compose.onNodeWithText("Version", useUnmergedTree = true).getBoundsInRoot().left
        // The row's text is 20 dp into its card.
        assertEquals(about.value, version.value - 20f, 0.5f)
    }

    /** Two panes have "Show the tour" on the About page, as the phone has it (device check #2). */
    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun two_panes_about_shows_the_tour() {
        show(settings())

        entry("About Notæ").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show the tour").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertEquals(listOf(Action.ShowTour, Action.CloseSettings), actions)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun choosing_entry_swaps_right_pane() {
        show(settings())

        entry("About Notæ").performClick()
        compose.waitForIdle()
        entry("About Notæ").assertIsSelected()
        compose.onNode(hasText("About Notæ") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("Show the tour").assertIsDisplayed()
        compose.onNodeWithText("Where the scores come from").assertDoesNotExist()

        entry("Opening scores").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("White page").assertIsDisplayed()
        compose.onNodeWithText("Show the tour").assertDoesNotExist()
        // The list stays: no route is pushed, nothing goes to the core.
        entry("Library").assertIsDisplayed()
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun back_closes_settings_from_two_panes() {
        var left = 0
        shown = settings()
        compose.setContent {
            val owner = LocalOnBackPressedDispatcherOwner.current
            dispatcher = owner?.onBackPressedDispatcher
            // The shell's Back, which leaves Settings; registered first, so Settings' own handler goes before it.
            remember { object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { left++ } }.also { dispatcher?.addCallback(it) } }
            NotaeTheme { shown?.let { SettingsScreen(it, { action -> actions += action }, ABOUT) } }
        }
        compose.waitForIdle()
        entry("Sync").performClick()
        compose.waitForIdle()

        back()
        assertEquals(1, left)
        // A page under a page still goes back to its parent first: Library status to Library.
        entry("Library").performClick()
        compose.onNodeWithText("Library status").performClick()
        compose.waitForIdle()
        back()
        assertEquals(1, left)
        compose.onNodeWithText("Where the scores come from").assertIsDisplayed()
        back()
        assertEquals(2, left)
        // Escape leaves too, from any entry.
        entry("Sync").performClick()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf<Action>(Action.CloseSettings), actions)
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-xhdpi")
    fun medium_window_keeps_sub_screens() {
        show(settings())

        // The phone's list, and its pages one at a time.
        compose.onNode(isSelectable() and hasText("Library")).assertDoesNotExist()
        compose.onNodeWithText("White page").assertDoesNotExist()
        open("Opening scores")
        compose.onNodeWithText("White page").assertIsDisplayed()
        compose.onNodeWithText("Folder · NotaeRef").assertDoesNotExist()
        back()
        compose.onNodeWithText("Folder · NotaeRef", useUnmergedTree = true).assertIsDisplayed()
    }

    // Screenshots (app/src/test/screenshots).

    private fun shot(
        name: String,
        snapshot: Snapshot,
        phone: Boolean,
        dark: Boolean,
        zip: ZipImports = ZipImports.None,
        page: List<String> = emptyList(),
        then: () -> Unit = {},
    ) {
        RuntimeEnvironment.setQualifiers(if (phone) "+w384dp-h832dp-xhdpi" else "+w1280dp-h800dp-xhdpi")
        shown = snapshot
        compose.setContent { NotaeTheme(dark = dark) { shown?.let { SettingsScreen(it, { action -> actions += action }, ABOUT, zip = zip) } } }
        compose.waitForIdle()
        page.forEach { open(it) }
        then()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name-${if (phone) "phone" else "tablet"}-${if (dark) "dark" else "light"}.png")
    }

    @Test fun shot_main_phone_light() = shot("settings", settings(), phone = true, dark = false)

    @Test fun shot_main_phone_dark() = shot("settings", settings(), phone = true, dark = true)

    @Test fun shot_main_tablet_light() = shot("settings", syncOn(), phone = false, dark = false, zip = linkZip(LinkResult.UP_TO_DATE))

    /** T5: the list and the Library page of a link, dark. */
    @Test fun shot_library_tablet_dark() = shot("settings-library", syncOn(), phone = false, dark = true, zip = linkZip(LinkResult.UP_TO_DATE))

    /** T6: the Sync page chosen, and the small Turn off sync question at the bottom, light. */
    @Test fun shot_sync_turn_off_tablet_light() = shot("settings-sync-turn-off", syncOn(), phone = false, dark = false) {
        entry("Sync").performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasContentDescription("Sync") and isToggleable())[1].performClick()
    }

    @Test fun shot_library_link_phone_light() = shot("settings-library", settings(), phone = true, dark = false, zip = linkZip(LinkResult.UP_TO_DATE), page = listOf("Library"))

    @Test fun shot_link_stop_phone_light() =
        shot("settings-link-stop", settings(), phone = true, dark = false, zip = linkZip(LinkResult.UP_TO_DATE), page = listOf("Library")) {
            compose.scrollListTo("Stop updating").performClick()
        }

    @Test fun shot_link_stop_tablet_dark() =
        shot("settings-link-stop", syncOn(), phone = false, dark = true, zip = linkZip(LinkResult.UP_TO_DATE)) {
            compose.onNodeWithText("Stop updating").performClick()
        }

    @Test fun shot_library_link_phone_dark() = shot("settings-library", settings(), phone = true, dark = true, zip = linkZip(LinkResult.UP_TO_DATE), page = listOf("Library"))

    @Test fun shot_library_status_phone_light() =
        shot("settings-library-status", settings(scan = SCAN), phone = true, dark = false, page = listOf("Library", "Library status"))

    @Test fun shot_sync_off_phone_light() = shot("settings-sync-off", settings(), phone = true, dark = false, page = listOf("Sync"))

    @Test fun shot_sync_on_phone_light() = shot("settings-sync-on", syncOn(), phone = true, dark = false, page = listOf("Sync"))

    @Test fun shot_sync_on_phone_dark() = shot("settings-sync-on", syncOn(), phone = true, dark = true, page = listOf("Sync"))

    @Test fun shot_about_phone_light() = shot("settings-about", settings(), phone = true, dark = false, page = listOf("About Notæ"))

    @Test fun shot_about_tablet_dark() = shot("settings-about", settings(), phone = false, dark = true) {
        entry("About Notæ").performClick()
    }

    @Test fun shot_backup_tablet_light() = shot("settings-backup", settings().let { it.copy(settings = it.settings.copy(lastExport = EXPORTED)) }, phone = false, dark = false) {
        entry("Backup").performClick()
    }

    @Test fun shot_backup_phone_dark() = shot("settings-backup", settings(), phone = true, dark = true, page = listOf("Backup"))

    @Test fun shot_language_tablet_light() = shot("settings-language", settings(), phone = false, dark = false) {
        entry("Language").performClick()
    }

    @Test fun shot_language_phone_light() = shot("settings-language", settings(), phone = true, dark = false, page = listOf("Language"))

    /** Sync on against a server, last synced five minutes ago, everything syncing. */
    private fun syncOn(): Snapshot = settings().let {
        it.copy(sync = it.sync.copy(phase = SyncPhase.ON, server = "https://sync.example.com", lastSuccessMs = System.currentTimeMillis() - 330_000L))
    }

    private fun linkZip(result: LinkResult, check: () -> Unit = {}, stop: () -> Unit = {}) = ZipImports(
        null, {}, {}, {}, {},
        link = LinkStatus("https://czyz.icu/nutki", System.currentTimeMillis() - 330_000L, result),
        check = check,
        stopUpdating = stop,
        zipLibrary = true,
    )

    private object NoPlatform : PlatformLibrary {
        override fun checkRoot(handle: String) = error("no library folder")

        override fun enumerate(handle: String): List<DocumentEntry> = error("no library folder")

        override fun hash(handle: String, path: String): DocumentContent = error("no library folder")

        override fun readFile(handle: String, path: String): ByteArray? = error("no library folder")

        override fun extractTextLayer(handle: String, path: String): String? = error("no library folder")

        override fun renderThumbnail(handle: String, path: String, outPng: String): Boolean = error("no library folder")
    }

    private companion object {
        val ABOUT = AboutInfo(version = "0.5.0", build = "abc1234")
        /** 2 December 2026, noon UTC: the Backup shots' last export. */
        const val EXPORTED = 1_796_212_800_000L
        val SCAN = ScanSummary(added = 3u, updated = 1u, moved = 0u, deleted = 2u, conflicts = 1u, failures = 0u, sidecarIgnored = false, packageProblems = 0u)

        /** The parity fixture's Settings: the NotaeRef folder with its 20 scores, before any scan this session. */
        fun settings(scan: ScanSummary? = null, export: ExportStatus? = null): Snapshot = Fixture.library().copy(
            screen = Screen.Settings,
            banner = Fixture.library().banner.copy(message = null),
            settings = SettingsInfo(libraryName = "NotaeRef", indexedCount = 20u, noTextCount = 0u, latestScan = scan, export = export, importStatus = null, lastExport = null),
        )

        fun Snapshot.withLayout(change: (com.c2yz.notae.core.LayoutPrefs) -> com.c2yz.notae.core.LayoutPrefs): Snapshot = copy(layout = change(layout))
    }
}

/** The node with [text], scrolled into view: a lazy list composes only the cards near the screen. */
internal fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.scrollListTo(text: String): androidx.compose.ui.test.SemanticsNodeInteraction {
    onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText(text))
    return onNodeWithText(text)
}
