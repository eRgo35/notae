package com.c2yz.notae.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.OpenScoresIn
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Row as ScoreRowData
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.components.SheetAction
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * The score's ⋮ sheet (0.3.0's `LibraryScreen`'s actions sheet): handle, page, title and "number · composer", then
 * Open score, the favorite toggle, Add to set…, Score details, Edit details and, inside a set, Add or Edit set note and Remove from
 * set. A piece missing from the library offers only Add or Edit set note and Remove from set. Every action closes the sheet; focus starts on the
 * first. Add or Edit set note opens the set note's editor, which the caller owns ([onEditSetNote]).
 */
@Composable
internal fun ScoreActionsSheet(row: ScoreRowData, openIcon: Int, onDismiss: () -> Unit, onAction: (Action) -> Unit, onEditSetNote: () -> Unit) {
    val c = NotaeTheme.colors
    val first = remember { FocusRequester() }
    ActionSheet(
        stringResource(R.string.score_actions_dialog),
        onDismiss,
        padding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 16.dp),
        spacing = 0.dp,
    ) {
        SheetHandle(Modifier.padding(bottom = 8.dp))
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PagePreview(row.thumbnail, Modifier.size(44.dp, 58.dp), radius = 6.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.title, color = c.foreground, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ScoreSubtitle(row, 14, missingInError = false)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        scoreActions(row, openIcon, onAction, onEditSetNote).forEachIndexed { index, action ->
            SheetAction(action.label, painterResource(action.icon), action.onClick, if (index == 0) Modifier.focusRequester(first) else Modifier)
        }
    }
    // A missing piece outside a set (which the core never sends) would have no action to focus.
    val hasAction = !row.missing || row.itemId != null
    LaunchedEffect(row.selectionId) {
        if (hasAction) first.requestFocus()
    }
}

/**
 * The score's ⋮ on a medium or expanded window (a tablet): [scoreActions] as a menu dropped down at the ⋮, styled as
 * the header's and the share menu, with the outline that sets it apart from the card it opens over. Back and a tap
 * outside close it ([onDismiss]); every action closes it too. Focus starts on the first action, as in the sheet.
 */
@Composable
internal fun ScoreActionsMenu(
    row: ScoreRowData,
    openIcon: Int,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAction: (Action) -> Unit,
    onEditSetNote: () -> Unit,
) {
    val c = NotaeTheme.colors
    val first = remember { FocusRequester() }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = c.card,
        border = BorderStroke(1.dp, c.divider),
    ) {
        val actions = scoreActions(row, openIcon, onAction, onEditSetNote)
        actions.forEachIndexed { index, action ->
            // Focus starts on the first action, as in the sheet, for a keyboard.
            Box(if (index == 0) Modifier.focusRequester(first) else Modifier) { MenuItem(action.label, painterResource(action.icon), action.onClick) }
        }
        LaunchedEffect(row.selectionId) { if (actions.isNotEmpty()) first.requestFocus() }
    }
}

private class ScoreAction(val label: String, val icon: Int, val onClick: () -> Unit)

/**
 * The ⋮'s actions in order, the same in the sheet and the menu: Open score, the favorite toggle, Add to set…, Score
 * details, Edit details and, inside a set, Add or Edit set note and Remove from set; a piece missing from the library only the last two.
 */
@Composable
private fun scoreActions(row: ScoreRowData, openIcon: Int, onAction: (Action) -> Unit, onEditSetNote: () -> Unit): List<ScoreAction> {
    val itemId = row.itemId
    val setActions = if (itemId != null) {
        listOf(
            ScoreAction(stringResource(if (row.setNote.isNullOrBlank()) R.string.add_set_note else R.string.edit_set_note), R.drawable.ic_note, onEditSetNote),
            ScoreAction(stringResource(R.string.score_remove_from_set), R.drawable.ic_delete) { onAction(Action.RemoveSetItem(itemId)) },
        )
    } else {
        emptyList()
    }
    if (row.missing) return setActions
    return listOf(
        ScoreAction(stringResource(R.string.score_open), openIcon) { onAction(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)) },
        ScoreAction(
            stringResource(if (row.favorite) R.string.score_remove_favorite else R.string.score_add_favorite),
            if (row.favorite) R.drawable.ic_star_filled else R.drawable.ic_star,
        ) { onAction(Action.ToggleFavorite(row.noteKey)) },
        ScoreAction(stringResource(R.string.score_add_to_set), R.drawable.ic_folder) { onAction(Action.AddToSet(row.noteKey)) },
        // Inside a set the selection id names this copy of a repeated piece.
        ScoreAction(stringResource(R.string.score_details), R.drawable.ic_info) { onAction(Action.SelectScore(row.selectionId)) },
        ScoreAction(stringResource(R.string.score_edit_details), R.drawable.ic_edit) { onAction(Action.EditMetadata(row.noteKey)) },
    ) + setActions
}

/** Open score's icon: a page when Notae shows the score, the external-link arrow only when another app does. */
internal fun openScoreIcon(openScoresIn: OpenScoresIn): Int =
    if (openScoresIn == OpenScoresIn.SYSTEM_APP) R.drawable.ic_external_link else R.drawable.ic_document
