package com.c2yz.notae.ui.components

import android.util.Log
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Banner
import com.c2yz.notae.core.Failure
import com.c2yz.notae.core.IndexFailure
import com.c2yz.notae.core.ScanSummary
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.StatusMessage
import com.c2yz.notae.platform.animationsEnabled
import com.c2yz.notae.ui.library.FAB_CLEARANCE
import com.c2yz.notae.ui.library.SET_PREFIX
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.theme.Tokens
import kotlin.math.max
import kotlin.math.roundToInt

/** How far over the foot of the screen the banner floats: clear of a phone's bottom bar and of the selection's actions. */
private val BANNER_FOOT = 88.dp

/**
 * The [OperationBanner] over the foot of the library, Search, Settings and the details: nothing under it moves when it
 * comes or goes, so a tap lands where it was aimed (#257). On a phone's sets it stays above the floating button too.
 */
@Composable
fun BoxScope.FloatingBanner(snapshot: Snapshot, onAction: (Action) -> Unit) {
    val here = snapshot.viewer == null && (snapshot.screen == Screen.Library || snapshot.screen == Screen.Search || snapshot.screen == Screen.Settings)
    val button = windowWidthClass() == WidthClass.COMPACT && snapshot.screen == Screen.Library &&
        (snapshot.sectionKey == "sets" || snapshot.sectionKey.startsWith(SET_PREFIX))
    OperationBanner(
        if (here) snapshot.banner else snapshot.banner.copy(message = null),
        onAction,
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = BANNER_FOOT + if (button) FAB_CLEARANCE else 0.dp),
    )
}

/**
 * 0.3.0's `OperationBanner` (library, Search and Settings): the phase text with a glyph, Cancel or Dismiss
 * (with a failure's next step, [failureStep], before it) beside the text or under it, and while busy a 4 dp bar, filled to [Banner.fraction]
 * or swept when the total is unknown. Shows nothing without a message.
 */
@Composable
fun OperationBanner(banner: Banner, onAction: (Action) -> Unit, modifier: Modifier = Modifier) {
    AnimatedPresence(
        banner.takeIf { it.message != null },
        fadeIn(NotaeMotion.medium()),
        fadeOut(NotaeMotion.short()),
        modifier,
    ) { BannerCard(it, onAction) }
}

@Composable
private fun BannerCard(banner: Banner, onAction: (Action) -> Unit) {
    val message = banner.message ?: return
    val c = NotaeTheme.colors
    val text = statusText(message)
    // As wide as its text and buttons; while busy a fixed width, so it does not change with the count.
    val width = Modifier.widthIn(max = 640.dp).then(if (banner.busy) Modifier.fillMaxWidth() else Modifier)
    val shape = RoundedCornerShape(26.dp)
    // The line keeps its edge in dark, where a shadow does not show and the cards under it have its color.
    NotaeCard(width.shadow(8.dp, shape).border(1.dp, c.divider, shape)) {
        Column(Modifier.padding(start = 20.dp, top = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextThenButtons(
                if (banner.busy) Modifier.fillMaxWidth() else Modifier,
                text = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val glyph = if (banner.busy) R.drawable.ic_scan else if (banner.failed) R.drawable.ic_warning else R.drawable.ic_check
                        Icon(painterResource(glyph), null, Modifier.size(24.dp), tint = if (banner.failed) c.error else c.muted)
                        Text(text, Modifier.weight(1f), color = if (banner.failed) c.error else c.foreground, fontSize = 15.sp)
                    }
                },
                buttons = {
                    if (banner.cancelEnabled) {
                        PillButton(stringResource(R.string.banner_cancel), { onAction(Action.CancelRescan) }, tonal = true)
                    }
                    if (banner.acknowledgeEnabled) {
                        val step = (message as? StatusMessage.Failed)?.let { failureStep(it.failure) }
                        step?.let { (label, actions) -> PillButton(stringResource(label), { actions.forEach(onAction) }, tonal = true) }
                        // Beside a next step, Dismiss is the quieter of the two.
                        PillButton(stringResource(R.string.banner_dismiss), { onAction(Action.AcknowledgeOperation) }, tonal = step == null)
                    }
                },
            )
            if (banner.busy) ProgressTrack(banner.fraction, text)
        }
    }
}

/**
 * The text and the buttons on one line, the buttons at the end, while the text beside them fits on one line or
 * keeps at least half the width; otherwise (a phone, large text) the buttons go under the text, at the end.
 */
@Composable
private fun TextThenButtons(modifier: Modifier, text: @Composable () -> Unit, buttons: @Composable () -> Unit) {
    val buttonRow = @Composable {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
    }
    Layout(listOf(text, buttonRow), modifier) { (texts, buttonRows), constraints ->
        val textPart = texts.single()
        val buttonPart = buttonRows.single()
        val gap = 12.dp.roundToPx()
        val buttonsWidth = buttonPart.maxIntrinsicWidth(Constraints.Infinity)
        val onOneLine = textPart.maxIntrinsicWidth(Constraints.Infinity) + if (buttonsWidth == 0) 0 else gap + buttonsWidth
        val width = onOneLine.coerceIn(constraints.minWidth, constraints.maxWidth)
        val beside = if (buttonsWidth == 0) width else (width - buttonsWidth - gap).coerceAtLeast(0)
        if (beside >= textPart.maxIntrinsicWidth(Constraints.Infinity) || beside * 2 >= width) {
            val t = textPart.measure(Constraints.fixedWidth(beside))
            val b = buttonPart.measure(Constraints(maxWidth = width))
            val height = max(t.height, b.height)
            layout(width, height) {
                t.place(0, (height - t.height) / 2)
                b.place(width - b.width, (height - b.height) / 2)
            }
        } else {
            val t = textPart.measure(Constraints.fixedWidth(width))
            val b = buttonPart.measure(Constraints.fixedWidth(width))
            layout(width, t.height + gap + b.height) {
                t.place(0, 0)
                b.place(0, t.height + gap)
            }
        }
    }
}

@Composable
private fun ProgressTrack(fraction: Float?, label: String) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(2.dp)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(shape)
            .background(c.field)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = if (fraction != null) ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f) else ProgressBarRangeInfo.Indeterminate
            },
    ) {
        if (fraction != null) {
            val filled by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(Tokens.motionShortMillis), label = "banner fill")
            Box(Modifier.fillMaxHeight().fillMaxWidth(filled).clip(shape).background(c.accent))
        } else if (animationsEnabled(LocalContext.current)) {
            // A segment 30% wide crossing the empty track, as 0.3.0's 1.1 s sweep; with motion off the track stays empty.
            val travel by rememberInfiniteTransition(label = "banner sweep").animateFloat(
                initialValue = -0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Restart),
                label = "banner sweep travel",
            )
            val trackPx = constraints.maxWidth
            Box(Modifier.offset { IntOffset((trackPx * travel).roundToInt(), 0) }.width(maxWidth * 0.3f).fillMaxHeight().clip(shape).background(c.accent))
        }
    }
}

/** The banner's text (texts.rs `status_message`). */
@Composable
fun statusText(message: StatusMessage): String = when (message) {
    StatusMessage.ScanningLibrary -> stringResource(R.string.banner_scanning)
    is StatusMessage.Indexing -> pluralStringResource(R.plurals.banner_indexing, message.total.toCount(), message.total.toLong())
    is StatusMessage.ReadingText -> stringResource(R.string.banner_reading, message.completed.toLong(), message.total.toLong())
    is StatusMessage.Finished -> listOfNotNull(
        stringResource(R.string.banner_finished, summaryText(message.summary)),
        if (message.summary.sidecarIgnored) stringResource(R.string.scan_sidecar_ignored) else null,
        message.summary.packageProblems.takeIf { it != 0u }?.let { pluralStringResource(R.plurals.scan_package_problems, it.toCount(), it.toLong()) },
    ).joinToString("\n")
    is StatusMessage.Failed -> failureText(message.failure)
}

/** "3 added, 1 ID conflicts", or "No changes" (texts.rs `rescan_summary`). */
@Composable
private fun summaryText(summary: ScanSummary): String {
    val parts = listOf(
        R.string.summary_added to summary.added,
        R.string.summary_updated to summary.updated,
        R.string.summary_moved to summary.moved,
        R.string.summary_deleted to summary.deleted,
    ).filter { it.second != 0u }.map { (id, count) -> stringResource(id, count.toLong()) } + listOf(
        R.plurals.summary_conflicts to summary.conflicts,
        R.plurals.summary_failures to summary.failures,
    ).filter { it.second != 0u }.map { (id, count) -> pluralStringResource(id, count.toCount(), count.toLong()) }
    return if (parts.isEmpty()) stringResource(R.string.summary_no_changes) else parts.joinToString(", ")
}

/**
 * A failed operation or metadata edit, in plain words. The technical detail is not shown: it is logged each time
 * the failure comes on screen (not on every recomposition), for the logcat advice in docs/android-debugging.md.
 */
@Composable
fun failureText(failure: Failure): String {
    LaunchedEffect(failure) { Log.w("Notae", "failure shown: $failure") }
    return when (failure) {
        is Failure.IndexQuery -> indexFailureText(failure.index)
        is Failure.IndexUpdate -> indexFailureText(failure.index)
        is Failure.InvalidNoteId -> stringResource(R.string.failure_invalid_note_id)
        Failure.EmptyTitle -> stringResource(R.string.failure_empty_title)
        Failure.InvalidSha256Digest -> stringResource(R.string.failure_invalid_sha256)
        is Failure.InvalidRelativePath -> stringResource(R.string.failure_invalid_path)
        Failure.MissingProvenance -> stringResource(R.string.failure_missing_provenance)
        is Failure.NoteNotFound -> stringResource(R.string.failure_note_not_found)
        Failure.OperationAlreadyInProgress -> stringResource(R.string.failure_already_running)
        Failure.NoOperationInProgress -> stringResource(R.string.failure_nothing_running)
        Failure.RescanNotCancellable -> stringResource(R.string.failure_not_cancellable)
        Failure.WorkerStopped -> stringResource(R.string.failure_worker_stopped)
        is Failure.WorkerStart -> stringResource(R.string.failure_worker_start)
        is Failure.LibraryUnreadable -> stringResource(R.string.failure_library_unreadable)
        Failure.LibraryPermissionLost -> stringResource(R.string.failure_permission_lost)
        is Failure.EnumerationFailed -> stringResource(R.string.failure_enumeration)
        Failure.CancellationStateClosed -> stringResource(R.string.failure_cancellation_closed)
    }
}

/**
 * What the user can do about a failure besides dismissing it, as a button label and the actions it sends, or
 * null. A folder that cannot be opened is chosen again; a scan or database hiccup is retried by a new scan,
 * which starts only once the failure is dismissed. (A lost permission never reaches the banner: the core
 * shows the reconnect screen instead.)
 */
internal fun failureStep(failure: Failure): Pair<Int, List<Action>>? = when (failure) {
    is Failure.LibraryUnreadable -> R.string.banner_choose_folder to listOf(Action.PickLibraryRoot)
    is Failure.IndexQuery -> failure.index.retryStep()
    is Failure.IndexUpdate -> failure.index.retryStep()
    is Failure.EnumerationFailed, Failure.CancellationStateClosed -> TRY_AGAIN
    else -> null
}

private val TRY_AGAIN = R.string.banner_try_again to listOf(Action.AcknowledgeOperation, Action.Rescan)

private fun IndexFailure.retryStep() = TRY_AGAIN.takeIf { this is IndexFailure.Database }

@Composable
private fun indexFailureText(failure: IndexFailure): String = when (failure) {
    is IndexFailure.Database -> stringResource(R.string.index_failure_database)
    is IndexFailure.DuplicateNoteId -> stringResource(R.string.index_failure_duplicate_id, failure.id.toLong())
    is IndexFailure.UnsupportedSchemaVersion -> stringResource(R.string.index_failure_schema_newer)
    is IndexFailure.IncompleteSchema -> stringResource(R.string.index_failure_schema_incomplete)
    is IndexFailure.UnknownNote -> stringResource(R.string.index_failure_unknown_note)
}

/** A count for a plural rule; one past `Int.MAX_VALUE` picks the same form as any large number. */
fun UInt.toCount(): Int = toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
