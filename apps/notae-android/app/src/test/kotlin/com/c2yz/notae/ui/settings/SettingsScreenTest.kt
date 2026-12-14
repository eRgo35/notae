package com.c2yz.notae.ui.settings

import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import com.c2yz.notae.ui.theme.Tokens
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.OpenScoresIn
import com.c2yz.notae.core.DocumentContent
import com.c2yz.notae.core.DocumentEntry
import com.c2yz.notae.core.Effect
import com.c2yz.notae.core.ExportStatus
import com.c2yz.notae.core.PlatformLibrary
import com.c2yz.notae.core.RecordingListener
import com.c2yz.notae.core.ScanSummary
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SettingsInfo
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.SyncPhase
import com.c2yz.notae.core.testCore
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.platform.setAppLanguage
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.assertInsideWindow
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureRoboImage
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
import java.nio.file.Files

/** The Settings screen: its cards from the snapshot, Change, Export, the language list and the keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Snapshot?>(null)

    private fun show(snapshot: Snapshot, onAction: (Action) -> Unit = { actions += it }) {
        shown = snapshot
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme { shown?.let { SettingsScreen(it, onAction, ABOUT) } }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    @After
    fun followTheSystemAgain() = setAppLanguage("")

    @Test
    fun open_scores_in_row_dispatches_the_choice() {
        show(settings())

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("System default app"))
        compose.onNodeWithText("Open scores in").assertIsDisplayed()
        compose.onNodeWithText("Notae").assertIsSelected()
        compose.onNodeWithText("System default app").performClick()

        assertEquals(listOf<Action>(Action.SetOpenScoresIn(OpenScoresIn.SYSTEM_APP)), actions)
    }

    @Test
    fun native_notation_switch_dispatches_the_setting() {
        show(settings())
        compose.scrollListTo("Native notation").assertIsDisplayed()
        compose.onNodeWithText("Open scores line by line, in the app's colors, when the library has them").assertIsDisplayed()
        compose.onNode(hasText("Native notation") and isToggleable()).assertIsOff().performClick()
        shown = settings().let { it.copy(layout = it.layout.copy(nativeNotation = true)) }
        compose.waitForIdle()
        compose.onNode(hasText("Native notation") and isToggleable()).assertIsOn().performClick()
        assertEquals(listOf<Action>(Action.SetNativeNotation(true), Action.SetNativeNotation(false)), actions)
    }

    @Test
    fun native_notation_switch_off_shows_its_thumb_in_the_muted_colour() {
        show(settings())
        compose.scrollListTo("Native notation")
        // The switch ends the row 4 dp in; its off thumb is centred 16 dp into the 52 dp track.
        val row = compose.onNode(hasText("Native notation") and isToggleable()).captureToImage()
        val thumb = row.toPixelMap()[row.width - with(Density(2f)) { 40.dp.roundToPx() }, row.height / 2]
        assertEquals(Tokens.light.muted.toArgb(), thumb.toArgb())
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h640dp-xhdpi")
    fun about_buttons_keep_one_line_labels() {
        show(settings())

        val licenses = compose.scrollListTo("Licencje open source")
        val height = licenses.fetchSemanticsNode().size.height
        // The label merges into its pill, which stays at its 52 dp minimum while the label is one line.
        assertTrue("one line, not wrapped: $height px", height <= 53 * compose.density.density)
        licenses.assertInsideWindow(compose)
        val privacy = compose.scrollListTo("Polityka prywatności")
        assertTrue(privacy.fetchSemanticsNode().size.height <= 53 * compose.density.density)
        privacy.assertInsideWindow(compose)
    }

    @Test
    @Config(sdk = [30, 34])
    fun language_switch_dispatches_appcompat_locale() {
        // From API 33 AppCompat reaches Android's LocaleManager through a live AppCompat activity, as MainActivity is.
        Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        setAppLanguage("")
        show(settings())
        compose.scrollListTo("System default").assertIsSelected()

        compose.scrollListTo("Polski").performClick()

        assertEquals("pl", AppCompatDelegate.getApplicationLocales().toLanguageTags())
        compose.onNodeWithText("Polski").assertIsSelected()
        // Below API 33 AppCompat re-translates the screen at once; Robolectric's LocaleManager (API 33+) does not.
        val system = compose.onNode(hasText("System default") or hasText("Język systemu"))
        system.assertIsNotSelected()

        system.performScrollTo().performClick()

        assertTrue(AppCompatDelegate.getApplicationLocales().isEmpty)
        system.assertIsSelected()
    }

    @Test
    fun language_switch_dispatches_set_language_chosen() {
        Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        setAppLanguage("")
        show(settings())

        compose.scrollListTo("Polski").performClick()
        compose.onNode(hasText("System default") or hasText("Język systemu")).performScrollTo().performClick()

        // AppCompat still switches the UI; the core hears of the choice too, so it can sync it.
        assertEquals(listOf<Action>(Action.SetLanguage("pl", chosen = true), Action.SetLanguage("", chosen = true)), actions)
    }

    @Test
    fun export_emits_write_export() {
        val listener = RecordingListener()
        val dir = Files.createTempDirectory("notae-settings").toFile()
        val core = testCore(dir.path, NoPlatform, listener)
        try {
            show(settings()) { action ->
                actions += action
                core.dispatch(action)
            }

            compose.scrollListTo("Export sets").performClick()
            compose.waitForIdle()
            compose.waitUntil {
                listener.rethrow()
                listener.effects.isNotEmpty()
            }

            assertEquals(listOf<Action>(Action.ExportSets), actions)
            val export = listener.effects.single() as Effect.WriteExport
            assertTrue(export.suggestedName, Regex("""notae-sets-\d{4}-\d{2}-\d{2}\.json""").matches(export.suggestedName))
            assertTrue(export.json, export.json.contains("\"favorites\""))

            // The platform saved it: the core's next snapshot shows the outcome under the button.
            core.fileWritten(null)
            shown = settings().copy(settings = listener.snapshots.last().settings.copy(libraryName = "NotaeRef"))
            compose.scrollListTo("Favorites and sets exported").assertIsDisplayed()
            listener.rethrow()
        } finally {
            core.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun export_failure_names_the_reason() {
        show(settings(export = ExportStatus.Failed("disk full")))

        compose.scrollListTo("Could not export sets: disk full").assertIsDisplayed()
    }

    @Test
    fun change_and_back_dispatch_their_actions() {
        show(settings())

        compose.onNodeWithText("NotaeRef").assertIsDisplayed()
        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithContentDescription("Back to library").performClick()

        assertEquals(listOf(Action.PickLibraryRoot, Action.CloseSettings), actions)
    }

    @Test
    fun the_title_and_group_labels_are_headings() {
        show(settings())

        compose.onNode(hasText("Settings") and isHeading()).assertExists()
        compose.onNode(hasText("Library folder") and isHeading()).assertExists()
        compose.onNode(hasText("Open scores in") and isHeading()).assertExists()
    }

    @Test
    fun a_zip_is_imported_with_a_labelled_button_like_change() {
        val zip = ZipImports(null, choose = {}, openLink = {}, confirm = {}, dismiss = {})
        shown = settings()
        compose.setContent { NotaeTheme { shown?.let { SettingsScreen(it, {}, ABOUT, zip = zip) } } }

        compose.onNodeWithText("Import scores from a ZIP").assertIsDisplayed()
        compose.onNodeWithText("Import").performClick()
        compose.onNodeWithText("Choose ZIP file").assertExists()
    }

    @Test
    fun the_rows_share_one_text_size_and_the_choices_align_with_the_title() {
        show(settings())

        for (text in listOf("NotaeRef", "Import scores from a ZIP", "Notae")) {
            val layout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            assertEquals(text, 16.sp, layout.first().layoutInput.style.fontSize)
        }
        val title = compose.onNodeWithText("Open scores in").getBoundsInRoot()
        val choice = compose.onNodeWithText("Notae", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(title.left.value, choice.left.value, 0.5f)
    }

    @Test
    fun maintenance_shows_counts_and_the_last_scan() {
        show(settings())
        compose.scrollListTo("No scan this session").assertIsDisplayed()
        compose.onNodeWithText("Number conflicts").assertDoesNotExist()

        shown = settings(scan = ScanSummary(added = 3u, updated = 1u, moved = 0u, deleted = 2u, conflicts = 1u, failures = 0u, sidecarIgnored = false, packageProblems = 0u))
        compose.waitForIdle()
        compose.scrollListTo("3 added, 1 updated, 0 moved, 2 deleted").assertIsDisplayed()
        compose.scrollListTo("Number conflicts").assertIsDisplayed()
        compose.scrollListTo("Files that could not be read").assertIsDisplayed()
    }

    @Test
    fun about_shows_the_build() {
        show(settings())

        compose.scrollListTo("0.5.0").assertIsDisplayed()
        compose.onNodeWithText("abc1234").assertIsDisplayed()
        compose.onNodeWithText("MIT License").assertIsDisplayed()
        compose.scrollListTo("https://github.com/eRgo35/notae").assertIsDisplayed()
    }

    @Test
    fun privacy_policy_dispatches_its_action() {
        show(settings())

        compose.scrollListTo("Privacy policy").performClick()

        assertEquals(listOf<Action>(Action.OpenPrivacyPolicy), actions)
    }

    @Test
    fun open_source_licenses_dispatches_its_action() {
        show(settings())

        compose.scrollListTo("Open-source licenses").performClick()

        assertEquals(listOf<Action>(Action.OpenLicenses), actions)
    }

    @Test
    fun ctrl_k_and_escape_work_without_a_click() {
        show(settings())

        // Nothing clicked first: Settings has the keys as soon as it shows, as in 0.3.0's root shortcut scope.
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }

        assertEquals(listOf(Action.OpenSearch, Action.CloseSettings), actions)
    }

    @Test
    fun the_banner_shows_here_too() {
        show(settings().copy(banner = Fixture.running))

        compose.onNodeWithText("Scanning library…").assertIsDisplayed()
    }

    // Screenshots (app/src/test/screenshots), named after their docs/compose-parity references.

    private fun shot(state: String, snapshot: Snapshot, landscape: Boolean, dark: Boolean, scrollTo: String? = null, zip: ZipImports = ZipImports.None) {
        RuntimeEnvironment.setQualifiers(if (landscape) "+w1280dp-h800dp-xhdpi" else "+w800dp-h1280dp-xhdpi")
        shown = snapshot
        compose.setContent { NotaeTheme(dark = dark) { shown?.let { SettingsScreen(it, { action -> actions += action }, ABOUT, zip = zip) } } }
        compose.waitForIdle()
        scrollTo?.let { compose.scrollListTo(it) }
        compose.waitForIdle()
        val orientation = if (landscape) "landscape" else "portrait"
        compose.onRoot().captureRoboImage("src/test/screenshots/$state-$orientation-${if (dark) "dark" else "light"}.png")
    }

    @Test fun shot_landscape_light() = shot("settings", settings(), landscape = true, dark = false)

    @Test fun shot_landscape_dark() = shot("settings", settings(), landscape = true, dark = true)

    @Test fun shot_portrait_light() = shot("settings", settings(), landscape = false, dark = false)

    @Test fun shot_portrait_dark() = shot("settings", settings(), landscape = false, dark = true)

    @Test fun shot_export_done_landscape_light() =
        shot("settings-export-done", settings(export = ExportStatus.Exported), landscape = true, dark = false, scrollTo = EXPORTED)

    @Test fun shot_export_done_landscape_dark() =
        shot("settings-export-done", settings(export = ExportStatus.Exported), landscape = true, dark = true, scrollTo = EXPORTED)

    @Test fun shot_sync_off_portrait_light() = shot("settings-sync-off", settings(), landscape = false, dark = false, scrollTo = "Create code")

    @Test fun shot_sync_off_portrait_dark() = shot("settings-sync-off", settings(), landscape = false, dark = true, scrollTo = "Create code")

    @Test fun shot_sync_on_portrait_light() = shot("settings-sync-on", syncOn(), landscape = false, dark = false, scrollTo = "Turn off sync")

    @Test fun shot_sync_on_portrait_dark() = shot("settings-sync-on", syncOn(), landscape = false, dark = true, scrollTo = "Turn off sync")

    /** Sync on against a server, last synced five minutes ago, everything syncing. */
    private fun syncOn(): Snapshot = settings().let {
        it.copy(sync = it.sync.copy(phase = SyncPhase.ON, server = "https://sync.example.com", lastSuccessMs = System.currentTimeMillis() - 330_000L))
    }

    @Test
    fun the_link_shows_its_last_check_with_check_now_and_stop() {
        val calls = mutableListOf<String>()
        shown = settings()
        compose.setContent {
            NotaeTheme { shown?.let { SettingsScreen(it, { action -> actions += action }, ABOUT, zip = linkZip(LinkResult.UP_TO_DATE, check = { calls += "check" }, stop = { calls += "stop" })) } }
        }
        compose.onNodeWithText("Kept up to date from https://czyz.icu/nutki").assertIsDisplayed()
        compose.onNodeWithText("Up to date · checked 5 minutes ago").assertIsDisplayed()
        compose.onNodeWithText("Check now").performClick()
        compose.onNodeWithText("Stop updating").performClick()
        assertEquals(listOf("check", "stop"), calls)
    }

    @Test
    fun a_failed_check_says_so() {
        shown = settings()
        compose.setContent { NotaeTheme { shown?.let { SettingsScreen(it, {}, ABOUT, zip = linkZip(LinkResult.OFFLINE)) } } }
        compose.onNodeWithText("No connection at the last check.").assertIsDisplayed()
    }

    @Test
    fun a_busy_server_says_notae_tries_later() {
        shown = settings()
        compose.setContent { NotaeTheme { shown?.let { SettingsScreen(it, {}, ABOUT, zip = linkZip(LinkResult.LATER)) } } }
        compose.onNodeWithText("The server is busy. Notae will try again later.").assertIsDisplayed()
    }

    @Test
    fun an_update_shows_its_download() {
        shown = settings()
        val zip = ZipImports(null, {}, {}, {}, {}, link = LinkStatus("https://czyz.icu/nutki", 0L, LinkResult.CHECKING, 40_000_000, 80_000_000))
        compose.setContent { NotaeTheme { shown?.let { SettingsScreen(it, {}, ABOUT, zip = zip) } } }
        compose.onNodeWithText("Downloading new scores…").assertIsDisplayed()
        compose.onNodeWithText("40 MB of 80 MB").assertIsDisplayed()
    }

    @Test fun shot_link_landscape_light() = shot("settings-link", settings(), landscape = true, dark = false, zip = linkZip(LinkResult.UP_TO_DATE))

    @Test fun shot_link_landscape_dark() = shot("settings-link", settings(), landscape = true, dark = true, zip = linkZip(LinkResult.UP_TO_DATE))

    @Test fun shot_link_portrait_light() = shot("settings-link", settings(), landscape = false, dark = false, zip = linkZip(LinkResult.UP_TO_DATE))

    private fun linkZip(result: LinkResult, check: () -> Unit = {}, stop: () -> Unit = {}) = ZipImports(
        null, {}, {}, {}, {},
        link = LinkStatus("https://czyz.icu/nutki", System.currentTimeMillis() - 330_000L, result),
        check = check,
        stopUpdating = stop,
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
        const val EXPORTED = "Favorites and sets exported"
        val ABOUT = AboutInfo(version = "0.5.0", build = "abc1234")

        /** The parity fixture's Settings: the NotaeRef folder with its 20 scores, before any scan this session. */
        fun settings(scan: ScanSummary? = null, export: ExportStatus? = null): Snapshot = Fixture.library().copy(
            screen = Screen.Settings,
            banner = Fixture.library().banner.copy(message = null),
            settings = SettingsInfo(libraryName = "NotaeRef", indexedCount = 20u, noTextCount = 0u, latestScan = scan, export = export, importStatus = null),
        )
    }
}

/** The node with [text], scrolled into view: a lazy list composes only the cards near the screen. */
internal fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.scrollListTo(text: String): androidx.compose.ui.test.SemanticsNodeInteraction {
    onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText(text))
    return onNodeWithText(text)
}
