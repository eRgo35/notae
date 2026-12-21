package com.c2yz.notae.ui.setup

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.SetupError
import com.c2yz.notae.core.SetupScreen
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.assertInsideWindow
import com.c2yz.notae.ui.theme.NotaeTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The three setup states: the source cards and what each sends, the link page, Join sync and Restore a backup, the labels, 48 dp targets and screenshots (app/src/test/screenshots). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class WelcomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()

    private val calls = mutableListOf<String>()
    private val zip = ZipImports(null, choose = { calls += "choose" }, openLink = {}, confirm = {}, dismiss = {})

    private fun show(setup: SetupScreen, dark: Boolean = false, importAvailable: Boolean = false, syncOn: Boolean = false): Density {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme(dark = dark) {
                WelcomeScreen(setup, importAvailable, { actions += it }, zip = zip, syncOn = syncOn, joinSync = { calls += "join sync" })
            }
        }
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
        return density
    }

    @Test
    fun unconfigured_asks_where_the_scores_are() {
        show(SetupScreen.Unconfigured)

        compose.onNodeWithText("Welcome to Notæ").assertIsDisplayed()
        compose.onNodeWithText("Your sheet music, in good order.").assertIsDisplayed()
        compose.onNodeWithText("Where are your scores?").assertIsDisplayed()
        compose.onNodeWithText("Folder on this device").performClick()

        assertEquals(listOf<Action>(Action.PickLibraryRoot), actions)
    }

    @Test
    fun the_link_card_opens_the_link_page_and_back_returns() {
        show(SetupScreen.Unconfigured)

        compose.onNodeWithText("Link").performClick()
        compose.onNodeWithText("Library from a link").assertIsDisplayed()
        compose.onNodeWithText("Folder on this device").assertDoesNotExist()

        compose.onNodeWithContentDescription("Back to welcome").performClick()
        compose.onNodeWithText("Folder on this device").assertIsDisplayed()
    }

    @Test
    fun the_zip_card_opens_the_zip_chooser() {
        show(SetupScreen.Unconfigured)

        compose.onNodeWithText("ZIP file").performClick()

        assertEquals(listOf("choose"), calls)
        assertEquals(emptyList<Action>(), actions)
    }

    @Test
    fun join_sync_starts_the_qr_scan() {
        show(SetupScreen.Unconfigured)

        compose.onNodeWithText("Already use Notæ?").assertExists()
        compose.onNodeWithText("Join sync").performClick()

        assertEquals(listOf("join sync"), calls)
    }

    @Test
    fun join_sync_is_hidden_when_sync_is_on() {
        show(SetupScreen.Unconfigured, syncOn = true)

        compose.onNodeWithText("Join sync").assertDoesNotExist()
    }

    @Test
    fun restore_a_backup_shows_only_when_available() {
        show(SetupScreen.Unconfigured, importAvailable = true)

        compose.onNodeWithText("Restore a backup").performClick()

        // The same import as Settings' "Import sets".
        assertEquals(listOf<Action>(Action.ImportRequested), actions)
    }

    @Test
    fun restore_a_backup_is_hidden_otherwise() {
        show(SetupScreen.Unconfigured, importAvailable = false)

        compose.onNodeWithText("Restore a backup").assertDoesNotExist()
        compose.onNodeWithText("Join sync").assertExists()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-xhdpi")
    fun reconnect_body_and_button_fit_a_short_window() {
        show(SetupScreen.PermissionLost("Scores"))

        compose.onNodeWithText("Notæ no longer has access to “Scores”. Choose it again to reconnect your scores.").assertInsideWindow(compose)
        compose.onNodeWithText("Reconnect folder").assertInsideWindow(compose)
    }

    @Test
    fun permission_lost_offers_only_reconnect_folder() {
        show(SetupScreen.PermissionLost("Scores"), importAvailable = true)

        compose.onNodeWithText("Reconnect your library").assertIsDisplayed()
        compose.onNodeWithText("Notæ no longer has access to “Scores”. Choose it again to reconnect your scores.").assertIsDisplayed()
        // A recovering library has its folder to reconnect: no other source, which would replace it, and no other way in.
        compose.onNodeWithText("Where are your scores?").assertDoesNotExist()
        compose.onNodeWithText("ZIP file").assertDoesNotExist()
        compose.onNodeWithText("Already use Notæ?").assertDoesNotExist()
        compose.onNodeWithText("Restore a backup").assertDoesNotExist()
        compose.onNodeWithText("Reconnect folder").performClick()

        assertEquals(listOf<Action>(Action.PickLibraryRoot), actions)
    }

    @Test
    fun error_shows_the_text_of_each_storage_error_above_the_sources() {
        show(SetupScreen.Error(SetupError.Other("cannot open local index: sqlite error: file is not a database")))

        val error = compose.onNodeWithText("Notæ could not open your library: cannot open local index: sqlite error: file is not a database")
        error.assertIsDisplayed()
        assertTrue(error.getBoundsInRoot().bottom <= compose.onNodeWithText("Folder on this device").getBoundsInRoot().top)
        compose.onNodeWithText("Folder on this device").performClick()

        assertEquals(listOf<Action>(Action.PickLibraryRoot), actions)
    }

    @Test
    fun tablet_welcome_two_columns() {
        show(SetupScreen.Unconfigured, importAvailable = true)

        // The source cards on the start, "Already use Notæ?" beside them, both under the title.
        val sources = compose.onNodeWithText("Where are your scores?").getBoundsInRoot()
        val already = compose.onNodeWithText("Already use Notæ?").getBoundsInRoot()
        val zipCard = compose.onNodeWithText("ZIP file").getBoundsInRoot()
        val title = compose.onNodeWithText("Welcome to Notæ").getBoundsInRoot()
        assertEquals(sources.top, already.top)
        assertTrue(zipCard.right <= already.left)
        assertTrue(title.bottom <= sources.top)
        compose.onNodeWithText("Restore a backup").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun phone_welcome_unchanged() {
        show(SetupScreen.Unconfigured, importAvailable = true)

        // One column: "Already use Notæ?" under the source cards.
        val sources = compose.onNodeWithText("Where are your scores?").getBoundsInRoot()
        val already = compose.onNodeWithText("Already use Notæ?").getBoundsInRoot()
        assertEquals(sources.left, already.left)
        assertTrue(compose.onNodeWithText("ZIP file").getBoundsInRoot().bottom <= already.top)
    }

    private fun shot(state: String, setup: SetupScreen, landscape: Boolean, dark: Boolean) {
        RuntimeEnvironment.setQualifiers(if (landscape) "+w1280dp-h800dp-xhdpi" else "+w800dp-h1280dp-xhdpi")
        show(setup, dark)
        val orientation = if (landscape) "landscape" else "portrait"
        compose.onRoot().captureRoboImage("src/test/screenshots/setup-$state-$orientation-${if (dark) "dark" else "light"}.png")
    }

    private val unconfigured = SetupScreen.Unconfigured
    private val lost = SetupScreen.PermissionLost("Scores")
    private val failed = SetupScreen.Error(SetupError.Other("cannot open local index: sqlite error: file is not a database"))

    @Test
    fun shot_unconfigured_landscape_light() = shot("unconfigured", unconfigured, landscape = true, dark = false)

    @Test
    fun shot_unconfigured_landscape_dark() = shot("unconfigured", unconfigured, landscape = true, dark = true)

    @Test
    fun shot_unconfigured_portrait_light() = shot("unconfigured", unconfigured, landscape = false, dark = false)

    @Test
    fun shot_unconfigured_portrait_dark() = shot("unconfigured", unconfigured, landscape = false, dark = true)

    @Test
    fun shot_permission_lost_landscape_light() = shot("permission-lost", lost, landscape = true, dark = false)

    @Test
    fun shot_permission_lost_landscape_dark() = shot("permission-lost", lost, landscape = true, dark = true)

    @Test
    fun shot_permission_lost_portrait_light() = shot("permission-lost", lost, landscape = false, dark = false)

    @Test
    fun shot_permission_lost_portrait_dark() = shot("permission-lost", lost, landscape = false, dark = true)

    @Test
    fun shot_error_landscape_light() = shot("error", failed, landscape = true, dark = false)

    @Test
    fun shot_error_landscape_dark() = shot("error", failed, landscape = true, dark = true)

    @Test
    fun shot_error_portrait_light() = shot("error", failed, landscape = false, dark = false)

    @Test
    fun shot_error_portrait_dark() = shot("error", failed, landscape = false, dark = true)

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun shot_phone_light() {
        show(unconfigured, importAvailable = true)
        compose.onRoot().captureRoboImage("src/test/screenshots/setup-phone-light.png")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun shot_phone_dark() {
        show(unconfigured, dark = true, importAvailable = true)
        compose.onRoot().captureRoboImage("src/test/screenshots/setup-phone-dark.png")
    }

    @Test
    @Config(qualifiers = "pl-w360dp-h1100dp-xhdpi", fontScale = 1.3f)
    fun shot_phone_polish_large_text() {
        show(unconfigured, importAvailable = true)
        compose.onNodeWithText("Gdzie są Twoje nuty?").assertIsDisplayed()
        compose.onRoot().captureRoboImage("src/test/screenshots/setup-phone-pl-fs13-light.png")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun shot_phone_link_page_light() {
        show(unconfigured)
        compose.onNodeWithText("Link").performClick()
        compose.onRoot().captureRoboImage("src/test/screenshots/setup-link-phone-light.png")
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun shot_phone_link_page_dark() {
        show(unconfigured, dark = true)
        compose.onNodeWithText("Link").performClick()
        compose.onRoot().captureRoboImage("src/test/screenshots/setup-link-phone-dark.png")
    }
}
