package com.c2yz.notae.nav

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SearchBox
import com.c2yz.notae.core.SearchScope
import com.c2yz.notae.core.Selection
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
        var backs = 0
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot, onAction = {}, onBack = { backs++ }) } }
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(results.rows.lastIndex)
        compose.onNodeWithContentDescription(last.title).assertIsDisplayed()

        // The core opens the result's details over Search; Back asks the core, which returns to Search.
        snapshot = results.copy(selection = Selection(row = last, previous = null, next = null, position = null), detailsOverSearch = true)
        compose.waitForIdle()
        compose.onNodeWithContentDescription(results.rows.first().title).assertDoesNotExist()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, backs)
        snapshot = results
        compose.waitForIdle()

        compose.onNodeWithContentDescription(last.title).assertIsDisplayed()
        compose.onNodeWithContentDescription(results.rows.first().title).assertDoesNotExist()
    }
}
