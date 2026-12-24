package com.c2yz.notae.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Banner
import com.c2yz.notae.core.Failure
import com.c2yz.notae.core.IndexFailure
import com.c2yz.notae.core.ScanSummary
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.nav.NotaeNavDisplay
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/** A failure reads in plain words, logs its detail once on screen, and offers its next step before Dismiss. */
@RunWith(RobolectricTestRunner::class)
// Real text measurement, for where the buttons go.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
    fun every_failure_reads_as_plain_sentences_without_its_detail() {
        val texts = mutableMapOf<Failure, String>()
        compose.setContent {
            NotaeTheme { all.forEach { texts[it] = failureText(it) } }
        }
        compose.waitForIdle()
        assertEquals(all.size, texts.size)
        texts.forEach { (failure, text) ->
            assertTrue("$failure: $text", text.first().isUpperCase() && text.endsWith("."))
            assertTrue("$failure: $text", DETAIL !in text && "sqlite" !in text.lowercase() && ";" !in text)
        }
    }

    @Test
    fun the_detail_is_logged_once_however_often_it_recomposes() {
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
    fun a_folder_that_cannot_be_opened_offers_choose_folder() {
        show(Failure.LibraryUnreadable(DETAIL))
        compose.onNodeWithText("Notæ cannot open your library folder.").assertIsDisplayed()
        compose.onNodeWithText("Choose folder").performClick()
        assertEquals(listOf<Action>(Action.PickLibraryRoot), actions)
        compose.onNodeWithText("Dismiss").performClick()
        assertEquals(Action.AcknowledgeOperation, actions.last())
    }

    @Test
    fun a_folder_that_cannot_be_listed_offers_a_new_scan() {
        show(Failure.EnumerationFailed(DETAIL))
        compose.onNodeWithText("Notæ could not list the files in your library folder.").assertIsDisplayed()
        compose.onNodeWithText("Choose folder").assertDoesNotExist()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf(Action.AcknowledgeOperation, Action.Rescan), actions)
    }

    @Test
    fun on_a_tablet_the_buttons_stay_beside_the_text() {
        show(Failure.EnumerationFailed(DETAIL))
        val text = compose.onNodeWithText("Notæ could not list the files in your library folder.").getBoundsInRoot()
        val button = compose.onNodeWithText("Try again").getBoundsInRoot()
        assertTrue("$button beside $text", button.top < text.bottom && button.left > text.right)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun on_a_phone_the_buttons_go_under_the_text() {
        show(Failure.EnumerationFailed(DETAIL))
        val text = compose.onNodeWithText("Notæ could not list the files in your library folder.").getBoundsInRoot()
        val retry = compose.onNodeWithText("Try again").getBoundsInRoot()
        val dismiss = compose.onNodeWithText("Dismiss").getBoundsInRoot()
        assertTrue("$retry under $text", retry.top >= text.bottom)
        assertTrue("Dismiss $dismiss ends the row after $retry", dismiss.left > retry.right && dismiss.top == retry.top)
    }

    @Test
    fun a_database_hiccup_offers_a_new_scan() {
        show(Failure.IndexUpdate(IndexFailure.Database(DETAIL)))
        compose.onNodeWithText("Notæ could not read or save its list of your scores.").assertIsDisplayed()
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

    private fun finished(problems: UInt) = Banner(
        StatusMessage.Finished(ScanSummary(120u, 0u, 0u, 0u, 0u, 0u, sidecarIgnored = false, packageProblems = problems)),
        busy = false, failed = false, fraction = null, cancelEnabled = false, acknowledgeEnabled = true,
    )

    private fun problemLines(vararg texts: Pair<UInt, String>) {
        var problems by mutableStateOf(0u)
        compose.setContent { NotaeTheme { OperationBanner(finished(problems), {}) } }
        for ((count, text) in texts) {
            problems = count
            compose.waitForIdle()
            compose.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    fun theProblemsOfAPackageAreALineUnderTheSummary() = problemLines(
        0u to "Finished: 120 added",
        1u to "Finished: 120 added\nThis package has 1 problem. Its scores still open.",
        3u to "Finished: 120 added\nThis package has 3 problems. Its scores still open.",
    )

    @Test
    @Config(qualifiers = "pl-w1280dp-h800dp-xhdpi")
    fun theProblemLineHasEveryPolishForm() = problemLines(
        1u to "Zakończono: dodano: 120\nTa paczka ma 1 problem. Utwory nadal się otwierają.",
        3u to "Zakończono: dodano: 120\nTa paczka ma 3 problemy. Utwory nadal się otwierają.",
        5u to "Zakończono: dodano: 120\nTa paczka ma 5 problemów. Utwory nadal się otwierają.",
    )

    /** The banner comes and goes over the screen: nothing under it moves, so a tap lands where it was aimed (#257). */
    private fun nothingMoves(snapshot: Snapshot, anchor: SemanticsMatcher) {
        var banner by mutableStateOf(finished(0u))
        compose.setContent { NotaeTheme { NotaeNavDisplay(snapshot.copy(banner = banner), {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Finished: 120 added").assertIsDisplayed()
        val with = compose.onAllNodes(anchor, useUnmergedTree = true).onFirst().getBoundsInRoot()
        banner = Banner(null, busy = false, failed = false, fraction = null, cancelEnabled = false, acknowledgeEnabled = false)
        compose.waitForIdle()
        compose.onNodeWithText("Finished: 120 added").assertDoesNotExist()
        assertEquals(with, compose.onAllNodes(anchor, useUnmergedTree = true).onFirst().getBoundsInRoot())
    }

    @Test
    fun the_library_stays_still_under_the_banner() = nothingMoves(Fixture.library(), hasContentDescription("Agnus Dei"))

    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun a_phones_library_stays_still_under_the_banner() = nothingMoves(Fixture.library(), hasContentDescription("Agnus Dei"))

    @Test
    fun settings_stay_still_under_the_banner() = nothingMoves(Fixture.library().copy(screen = Screen.Settings), hasText("Language"))

    @Test
    fun search_stays_still_under_the_banner() = nothingMoves(Fixture.library().copy(screen = Screen.Search), hasText("Lyrics"))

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
