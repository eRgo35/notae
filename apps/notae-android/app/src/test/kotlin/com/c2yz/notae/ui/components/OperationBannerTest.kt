package com.c2yz.notae.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Banner
import com.c2yz.notae.core.Failure
import com.c2yz.notae.core.IndexFailure
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** A failure reads as one plain sentence, logs its detail once, and offers its next step beside Dismiss. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class OperationBannerTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions = mutableListOf<Action>()
    private var shown by mutableStateOf<Failure>(Failure.EmptyTitle)

    private fun show(failure: Failure) {
        shown = failure
        compose.setContent {
            NotaeTheme { OperationBanner(failed(shown), { actions += it }) }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
    }

    @Test
    fun every_failure_is_one_plain_sentence_without_its_detail() {
        val texts = mutableMapOf<Failure, String>()
        compose.setContent {
            NotaeTheme { all.forEach { texts[it] = failureText(it) } }
        }
        compose.waitForIdle()
        assertEquals(all.size, texts.size)
        texts.forEach { (failure, text) ->
            assertTrue("$failure: $text", text.first().isUpperCase() && text.endsWith("."))
            assertTrue("$failure: $text", DETAIL !in text && "sqlite" !in text.lowercase())
        }
    }

    @Test
    fun the_detail_is_logged_once_per_failure() {
        ShadowLog.clear()
        var recompose by mutableIntStateOf(0)
        compose.setContent {
            NotaeTheme { Text(failureText(Failure.EnumerationFailed(DETAIL)) + recompose) }
        }
        compose.waitForIdle()
        recompose++
        compose.waitForIdle()

        val logged = ShadowLog.getLogsForTag("Notae").filter { DETAIL in it.msg }
        assertEquals(1, logged.size)
    }

    @Test
    fun an_unreadable_folder_offers_choose_folder() {
        show(Failure.EnumerationFailed(DETAIL))
        compose.onNodeWithText("Notae could not read all the files in your library folder.").assertIsDisplayed()
        compose.onNodeWithText("Choose folder").performClick()
        assertEquals(listOf<Action>(Action.PickLibraryRoot), actions)

        shown = Failure.LibraryUnreadable(DETAIL)
        compose.waitForIdle()
        compose.onNodeWithText("Notae cannot open your library folder.").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        assertEquals(Action.AcknowledgeOperation, actions.last())
    }

    @Test
    fun a_database_hiccup_offers_a_new_scan() {
        show(Failure.IndexUpdate(IndexFailure.Database(DETAIL)))
        compose.onNodeWithText("Notae could not read or save its list of your scores.").assertIsDisplayed()
        compose.onNodeWithText("Choose folder").assertDoesNotExist()
        compose.onNodeWithText("Try again").performClick()
        // The failure is dismissed first: a scan starts only from an idle library.
        assertEquals(listOf(Action.AcknowledgeOperation, Action.Rescan), actions)
    }

    @Test
    fun a_failure_nothing_can_fix_offers_only_dismiss() {
        show(Failure.IndexUpdate(IndexFailure.UnsupportedSchemaVersion(3u, 2u)))
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithText("Choose folder").assertDoesNotExist()
        compose.onNodeWithText("Dismiss").assertIsDisplayed()
    }

    private fun failed(failure: Failure) =
        Banner(StatusMessage.Failed(failure), busy = false, failed = true, fraction = null, cancelEnabled = false, acknowledgeEnabled = true)

    private companion object {
        const val DETAIL = "cannot list SAF children of document primary:Documents/NotaeRef"

        val all = listOf(
            Failure.IndexQuery(IndexFailure.Database(DETAIL)),
            Failure.IndexUpdate(IndexFailure.DuplicateNoteId(12u)),
            Failure.IndexUpdate(IndexFailure.UnsupportedSchemaVersion(3u, 2u)),
            Failure.IndexUpdate(IndexFailure.IncompleteSchema(2u, DETAIL)),
            Failure.IndexUpdate(IndexFailure.UnknownNote(DETAIL)),
            Failure.InvalidNoteId(DETAIL),
            Failure.EmptyTitle,
            Failure.InvalidSha256Digest,
            Failure.InvalidRelativePath(DETAIL),
            Failure.MissingProvenance,
            Failure.NoteNotFound(DETAIL),
            Failure.OperationAlreadyInProgress,
            Failure.NoOperationInProgress,
            Failure.RescanNotCancellable,
            Failure.WorkerStopped,
            Failure.WorkerStart(DETAIL),
            Failure.LibraryUnreadable(DETAIL),
            Failure.LibraryPermissionLost,
            Failure.EnumerationFailed(DETAIL),
            Failure.CancellationStateClosed,
        )
    }
}
