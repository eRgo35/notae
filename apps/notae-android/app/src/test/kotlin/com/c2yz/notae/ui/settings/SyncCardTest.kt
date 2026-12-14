package com.c2yz.notae.ui.settings

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.QrMatrix
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SyncError
import com.c2yz.notae.core.SyncInfo
import com.c2yz.notae.core.SyncKinds
import com.c2yz.notae.core.SyncPhase
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Sync card: off (address, Create, Join, Scan) and on (status, Sync now, what syncs, the code, Turn off, Delete). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class SyncCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val kinds = mutableListOf<SyncKinds>()
    private var wordsAsked = 0

    private val actions = SyncActions(
        create = { calls += "create $it" },
        join = { server, words -> calls += "join $server | $words" },
        scan = { calls += "scan" },
        syncNow = { calls += "syncNow" },
        setKinds = { kinds += it },
        turnOff = { calls += "turnOff" },
        deleteOnServer = { calls += "delete" },
    )

    private fun show(sync: SyncInfo) {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            NotaeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SyncCard(sync, { wordsAsked++; WORDS }, { QR }, actions, Modifier)
                }
            }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    private fun field(name: String) = compose.onNode(hasSetTextAction() and hasContentDescription(name))

    @Test
    fun off_shows_address_create_join_scan() {
        show(OFF)

        compose.onNodeWithText("Sync").assertIsDisplayed()
        field("Server address").assertIsDisplayed()
        field("Type or paste the 24 words").assertIsDisplayed()
        compose.onNodeWithText("Create code").assertIsDisplayed()
        compose.onNodeWithText("Join").assertIsDisplayed()
        compose.onNodeWithText("Scan QR code").performScrollTo().performClick()
        compose.onNodeWithText("Sync now").assertDoesNotExist()

        assertEquals(listOf("scan"), calls)
    }

    @Test
    fun create_passes_the_typed_address() {
        show(OFF)

        field("Server address").performTextInput(" https://sync.example.com ")
        compose.onNodeWithText("Create code").performClick()

        assertEquals(listOf("create https://sync.example.com"), calls)
    }

    @Test
    fun join_passes_words_and_address() {
        show(OFF)

        field("Server address").performTextInput("https://sync.example.com")
        field("Type or paste the 24 words").performTextInput("abandon ability able")
        compose.onNodeWithText("Join").performScrollTo().performClick()

        assertEquals(listOf("join https://sync.example.com | abandon ability able"), calls)
    }

    @Test
    fun status_line_shows_last_sync_or_error() {
        var sync by mutableStateOf(ON.copy(lastSuccessMs = System.currentTimeMillis() - 330_000L))
        compose.setContent { NotaeTheme { SyncCard(sync, { null }, { null }, actions, Modifier) } }

        compose.onNodeWithText("Last synced 5 minutes ago").assertIsDisplayed()
        compose.onNodeWithText("https://sync.example.com").assertIsDisplayed()
        compose.onNodeWithText("Sync now").performClick()

        sync = ON.copy(lastSuccessMs = System.currentTimeMillis() - 330_000L, lastError = SyncError.Offline("timeout"))
        compose.waitForIdle()
        compose.onNodeWithText("Could not reach the server").assertIsDisplayed()

        sync = ON
        compose.waitForIdle()
        compose.onNodeWithText("Not synced yet").assertIsDisplayed()

        sync = ON.copy(running = true)
        compose.waitForIdle()
        compose.onNodeWithText("Syncing…").assertIsDisplayed()

        // An error that turned sync off (a deleted chain, a refused join) shows on the off card.
        sync = OFF.copy(lastError = SyncError.Deleted)
        compose.waitForIdle()
        compose.onNodeWithText("Sync data was deleted from the server").assertIsDisplayed()

        assertEquals(listOf("syncNow"), calls)
    }

    @Test
    fun turning_a_kind_off_clears_sync_everything() {
        show(ON)

        compose.onNode(hasText("Sync everything") and isToggleable()).assertIsOn()
        compose.onNode(hasText("Drawings") and isToggleable()).performScrollTo().assertIsOn().performClick()

        val all = SyncKinds(everything = true, favorites = true, sets = true, scoreNotes = true, drawings = true, recent = true, settings = true)
        assertEquals(listOf(all.copy(everything = false, drawings = false)), kinds)
    }

    @Test
    fun a_kind_follows_its_own_switch_without_sync_everything() {
        val some = SyncKinds(everything = false, favorites = true, sets = false, scoreNotes = true, drawings = true, recent = true, settings = true)
        show(ON.copy(kinds = some))

        compose.onNode(hasText("Sync everything") and isToggleable()).assertIsOff()
        compose.onNode(hasText("Sets") and isToggleable()).performScrollTo().assertIsOff().performClick()
        compose.onNode(hasText("Sync everything") and isToggleable()).performClick()

        assertEquals(listOf(some.copy(sets = true), some.copy(everything = true)), kinds)
    }

    @Test
    fun show_qr_reveals_the_code_only_on_tap() {
        show(ON)

        compose.onNodeWithText(WORDS).assertDoesNotExist()
        compose.onNodeWithTag(QR_TAG).assertDoesNotExist()
        assertEquals(0, wordsAsked)

        compose.onNodeWithText("Your code").performScrollTo().performClick()
        compose.onNodeWithText(WORDS).assertIsDisplayed()
        compose.onNodeWithText("Keep this code secret. Anyone who has it can read your synced data.").assertIsDisplayed()
        compose.onNodeWithTag(QR_TAG).assertDoesNotExist()

        compose.onNodeWithText("Show QR code").performScrollTo().performClick()
        compose.onNodeWithTag(QR_TAG).performScrollTo().assertIsDisplayed()

        compose.onNodeWithText("Hide QR code").performScrollTo().performClick()
        compose.onNodeWithTag(QR_TAG).assertDoesNotExist()

        compose.onNodeWithText("Your code").performScrollTo().performClick()
        compose.onNodeWithText(WORDS).assertDoesNotExist()
    }

    @Test
    fun copy_puts_words_on_the_clipboard() {
        show(ON)

        compose.onNodeWithText("Your code").performScrollTo().performClick()
        compose.onNodeWithText("Copy").performScrollTo().performClick()

        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        assertEquals(WORDS, clipboard.primaryClip?.getItemAt(0)?.text.toString())
        compose.onNodeWithText("Copied").assertIsDisplayed()
    }

    @Test
    fun delete_asks_first() {
        val snapshot = Fixture.library().copy(screen = Screen.Settings, sync = ON)
        val dispatched = mutableListOf<Action>()
        compose.setContent { NotaeTheme { SettingsScreen(snapshot, { dispatched += it }, AboutInfo("0.5.0", "abc1234"), syncActions = actions) } }

        compose.scrollListTo("Delete data on the server").performClick()
        compose.onNodeWithText("Delete synced data?").assertIsDisplayed()
        assertEquals(emptyList<String>(), calls)

        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Delete synced data?").assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)

        compose.scrollListTo("Delete data on the server").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete synced data?").assertDoesNotExist()
        assertEquals(listOf("delete"), calls)
    }

    @Test
    fun turn_off_forgets_the_code_at_once() {
        show(ON)

        compose.onNodeWithText("Forgets the code on this device. Your data stays here.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Turn off sync").performScrollTo().performClick()

        assertEquals(listOf("turnOff"), calls)
    }

    @Test
    fun error_texts_cover_every_sync_error() {
        val resources = RuntimeEnvironment.getApplication().resources
        val expected = mapOf(
            SyncError.BadAddress to "Enter an address that starts with https://",
            SyncError.BadCode("word 3 is not in the list") to "The code was not accepted. Check that it has all 24 words in the right order.",
            SyncError.NoChain to "No sync data for this code on this server",
            SyncError.Deleted to "Sync data was deleted from the server",
            SyncError.Unauthorized to "The server did not accept this code",
            SyncError.Offline("timeout") to "Could not reach the server",
            SyncError.Server(503u) to "The server returned an error (503)",
            SyncError.BadResponse to "The server sent an answer Notae could not read",
            SyncError.Storage to "Notae could not save the synced data on this device",
            SyncError.TooLarge(1u) to "1 item is too large to sync",
            SyncError.TooLarge(3u) to "3 items are too large to sync",
        )
        for ((error, text) in expected) assertEquals(text, syncErrorText(resources, error))
    }

    private companion object {
        const val WORDS = "abandon ability able about above absent absorb abstract absurd abuse access accident"
        const val QR_TAG = "sync-qr"
        val QR = QrMatrix(21u, List(21 * 21) { it % 3 == 0 })
        val OFF: SyncInfo = Fixture.library().sync
        val ON = OFF.copy(phase = SyncPhase.ON, server = "https://sync.example.com")
    }
}
