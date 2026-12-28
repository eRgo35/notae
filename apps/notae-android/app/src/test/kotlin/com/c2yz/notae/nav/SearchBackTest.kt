package com.c2yz.notae.nav

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.BackEventCompat
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SearchBox
import com.c2yz.notae.core.SearchScope
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back from a chosen result's details returns to Search as it was left, scrolled where it was (issue #76). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class SearchBackTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun back_from_a_chosen_result_returns_to_the_scrolled_results() {
        val results = Fixture.library().copy(screen = Screen.Search, search = SearchBox("a", SearchScope.TITLES), rows = Fixture.rows)
        val last = results.rows.last()
        var snapshot by mutableStateOf(results)
        val sent = mutableListOf<Action>()
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = { sent += it }, onBack = {}) } }
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(results.rows.lastIndex)
        compose.onNodeWithContentDescription(last.title).assertIsDisplayed()

        // The core opens the result's details over Search; Back closes them, and Search stays as it was.
        snapshot = results.copy(selection = Selection(row = last, previous = null, next = null, position = null), detailsOverSearch = true)
        compose.waitForIdle()
        compose.onNodeWithContentDescription(results.rows.first().title).assertDoesNotExist()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf<Action>(Action.ClearSelection), sent)
        snapshot = results
        compose.waitForIdle()

        compose.onNodeWithContentDescription(last.title).assertIsDisplayed()
        compose.onNodeWithContentDescription(results.rows.first().title).assertDoesNotExist()
    }

    private val results = Fixture.library().copy(screen = Screen.Search, search = SearchBox("a", SearchScope.TITLES), rows = Fixture.rows)
    private val chosen = results.copy(
        selection = Selection(row = results.rows.last(), previous = null, next = null, position = null),
        detailsOverSearch = true,
    )
    private val actions = mutableListOf<Action>()
    private var snapshot by mutableStateOf<Snapshot>(chosen)

    private fun showChosen() {
        snapshot = results
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = { actions += it }, onBack = {}) } }
        compose.waitForIdle()
        snapshot = chosen
        compose.waitForIdle()
    }

    @Test
    fun back_from_a_chosen_result_leaves_the_keys_on_the_results_without_the_keyboard() {
        showChosen()
        snapshot = results
        compose.waitForIdle()

        // Not the field, which would bring the keyboard up over the results.
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        compose.onNode(isFocused()).assertExists()
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf<Action>(Action.CloseSearch), actions)
    }

    @Test
    fun a_cancelled_back_gesture_from_a_chosen_result_leaves_the_keys_on_its_details() {
        showChosen()
        val dispatcher = compose.activity.onBackPressedDispatcher
        compose.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
        compose.runOnUiThread { dispatcher.dispatchOnBackProgressed(BackEventCompat(200f, 0f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
        compose.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        compose.waitForIdle()

        // Escape on the details goes back to the results.
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf<Action>(Action.ClearSelection), actions)
    }
}
