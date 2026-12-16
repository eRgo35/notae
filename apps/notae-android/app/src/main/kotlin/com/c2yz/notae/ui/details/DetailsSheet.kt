package com.c2yz.notae.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibrarySection
import com.c2yz.notae.core.Row as ScoreRowData
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.AnimatedOverlay
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.library.NoteEditor
import com.c2yz.notae.ui.library.PagePreview
import com.c2yz.notae.ui.library.openScoreIcon
import com.c2yz.notae.ui.sets.overlayOpen
import com.c2yz.notae.ui.theme.NotaeTheme

internal const val DETAILS_SHEET_COVER_TAG = "details-sheet-cover"

/**
 * The selection shown as the details sheet where the details are one ([com.c2yz.notae.nav.detailsAsSheet]: a phone, a
 * tablet under two panes, a short window): over the library, or over Search for a chosen result. Search or Settings
 * opened over the details (R45) and the viewer opened from them hide it until they close.
 */
internal fun sheetSelection(snapshot: Snapshot, asSheet: Boolean): Selection? =
    snapshot.selection?.takeIf { asSheet && snapshot.viewer == null && (snapshot.screen == Screen.Library || snapshot.detailsOverSearch) }

/**
 * The details sheet over the screen below while [selection] is set (spec goal 11): it slides in, and dragging it down,
 * a tap on the scrim or Back clears the selection. Back leaves a dialog over it (the metadata editor, Add to set) to the
 * shell, and closes the score note's editor, which the sheet owns, first.
 */
@Composable
internal fun DetailsSheetOverlay(selection: Selection?, snapshot: Snapshot, onAction: (Action) -> Unit) {
    var editing by remember(selection?.row?.selectionId) { mutableStateOf(false) }
    val takesBack = selection != null && !editing && !overlayOpen(snapshot)
    val sheetBack = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = sheetBack, isBackEnabled = takesBack, onBackCompleted = { onAction(Action.ClearSelection) })
    ClaimBack(takesBack)
    val noteBack = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = noteBack, isBackEnabled = editing, onBackCompleted = { editing = false })
    ClaimBack(editing)
    CompositionLocalProvider(LocalBackProgress provides remember(sheetBack) { backProgress(sheetBack) }) {
        AnimatedOverlay(selection) { DetailsSheet(it.row, snapshot, onAction, onEditNote = { editing = true }) }
    }
    CompositionLocalProvider(LocalBackProgress provides remember(noteBack) { backProgress(noteBack) }) {
        AnimatedOverlay(selection?.row?.takeIf { editing }) { row ->
            val close = { editing = false }
            NoteEditor(stringResource(R.string.score_note), row.scoreNote.orEmpty(), close, allowBlank = true) { text ->
                close()
                onAction(Action.SaveScoreNote(row.noteKey, text))
            }
        }
    }
}

/**
 * Board 4 of the phone redesign: the handle; the cover beside "No. N · section", the title and the composer; the tags;
 * the file and its versions; Open score with Favorite, Add to set and Edit details; the score note. It scrolls when
 * it is taller than the window (large text); then only the handle drags it. In a short window (a phone on its side)
 * Open score and its buttons are pinned under the part that scrolls, so the primary action is always in view.
 */
@Composable
private fun DetailsSheet(row: ScoreRowData, snapshot: Snapshot, onAction: (Action) -> Unit, onEditNote: () -> Unit) {
    val c = NotaeTheme.colors
    ActionSheet(
        stringResource(R.string.score_details),
        { onAction(Action.ClearSelection) },
        padding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 20.dp),
        spacing = 0.dp,
    ) {
        SheetHandle(Modifier.padding(bottom = 16.dp))
        val pinned = windowHeightClass() == HeightClass.COMPACT
        val actions = @Composable {
            ActionsRow(8.dp) {
                PillButton(
                    stringResource(R.string.score_open),
                    { onAction(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)) },
                    icon = painterResource(openScoreIcon(snapshot.layout.openScoresIn)),
                    primary = true,
                )
                Tonal { FavoriteButton(row, onAction) }
                Tonal { IconButton(stringResource(R.string.score_add_to_set), painterResource(R.drawable.ic_folder), { onAction(Action.AddToSet(row.noteKey)) }) }
                Tonal { IconButton(stringResource(R.string.score_edit_details), painterResource(R.drawable.ic_edit), { onAction(Action.EditMetadata(row.noteKey)) }) }
            }
        }
        // Scrolls only when it overflows, so a drag anywhere on a sheet that fits moves the sheet.
        val scroll = rememberScrollState()
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(scroll, enabled = scroll.maxValue in 1 until Int.MAX_VALUE),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PagePreview(row.thumbnail, Modifier.testTag(DETAILS_SHEET_COVER_TAG).size(72.dp, 96.dp), radius = 10.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    caption(row, snapshot.libraryLayout?.sections.orEmpty())?.let {
                        Text(it, color = c.accentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        row.title,
                        Modifier.semantics { heading() },
                        color = c.foreground,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 28.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    row.composer?.takeIf { it.isNotEmpty() }?.let { Text(it, color = c.muted, fontSize = 16.sp) }
                }
            }
            if (row.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.tags.forEach { tag ->
                        Text(tag, Modifier.clip(RoundedCornerShape(16.dp)).background(c.field).padding(horizontal = 12.dp, vertical = 6.dp), color = c.foreground, fontSize = 14.sp)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.well).padding(horizontal = 20.dp, vertical = 4.dp)) {
                val status = if (row.textPending) null else statusText(row.status)
                InfoRow(stringResource(R.string.details_file), row.relativePath, status, Modifier, stacked = true)
                if (row.versions > 0u) {
                    Divider()
                    InfoRow(stringResource(R.string.details_versions), row.versions.toString(), null, Modifier, stacked = true)
                }
            }
            if (!pinned) actions()
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.well).padding(vertical = 4.dp)) {
                NoteBlock(stringResource(R.string.score_note), row.scoreNote, stringResource(R.string.add_score_note), onEditNote)
            }
        }
        if (pinned) Box(Modifier.padding(top = 12.dp)) { actions() }
    }
}

/**
 * Open score (the first child) taking the width the round buttons after it leave, on one line; when its whole label
 * does not fit there (a small phone, large text, a longer translation), it takes a line of its own above them.
 */
@Composable
private fun ActionsRow(gap: Dp, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val space = gap.roundToPx()
        val pill = measurables.first()
        val rounds = measurables.drop(1).map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val roundsWidth = rounds.sumOf { it.width + space }
        val oneLine = pill.maxIntrinsicWidth(constraints.maxHeight) <= width - roundsWidth
        val pillWidth = if (oneLine) width - roundsWidth else width
        val open = pill.measure(constraints.copy(minWidth = pillWidth, maxWidth = pillWidth, minHeight = 0))
        val roundsHeight = rounds.maxOfOrNull { it.height } ?: 0
        val height = if (oneLine) maxOf(open.height, roundsHeight) else open.height + space + roundsHeight
        layout(width, height) {
            open.placeRelative(0, if (oneLine) (height - open.height) / 2 else 0)
            var x = if (oneLine) pillWidth + space else 0
            val y = if (oneLine) (height - roundsHeight) / 2 else open.height + space
            rounds.forEach {
                it.placeRelative(x, y)
                x += it.width + space
            }
        }
    }
}

/** An icon button on a 52 dp tonal circle, beside the 52 dp Open score pill. */
@Composable
private fun Tonal(content: @Composable () -> Unit) {
    Box(Modifier.size(52.dp).clip(CircleShape).background(NotaeTheme.colors.field), contentAlignment = Alignment.Center) { content() }
}

/** "No. N · section" with the library section the number falls in, "No. N" outside every section, nothing without a number. */
@Composable
private fun caption(row: ScoreRowData, sections: List<LibrarySection>): String? {
    val number = row.number ?: return null
    val label = stringResource(R.string.details_number, number)
    val section = number.toLongOrNull()?.let { n -> sections.firstOrNull { n in it.from.toLong()..it.to.toLong() } }
    return section?.let { "$label · ${it.name}" } ?: label
}
