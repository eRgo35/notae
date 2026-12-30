package com.c2yz.notae.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.components.NotaeDialog
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.SheetAction
import com.c2yz.notae.ui.components.TextField
import com.c2yz.notae.ui.theme.NotaeTheme

/** A note's name in its controls' labels ("More actions for …", "Move … up"): its first line, at most 60 characters. */
internal fun noteName(text: String): String {
    val line = text.lineSequence().first()
    return if (line.length > NAME_MAX || line.length < text.length) line.take(NAME_MAX).trimEnd() + "…" else line
}

private const val NAME_MAX = 60

/** What TalkBack reads for a note: "3. Note: text", numbered as a score is. */
@Composable
internal fun noteLabel(note: SetEntry.Note): String = "${note.position}. " + stringResource(R.string.note_label, note.text)

/**
 * A text note in the set's grid: a tinted card the size of a score card with its number, the note glyph and the text.
 * Tapping it does nothing (a note has no details and nothing to open); its ⋮ holds Edit note and Remove from set.
 */
@Composable
internal fun NoteCard(note: SetEntry.Note, onMore: () -> Unit, modifier: Modifier = Modifier, moves: List<CustomAccessibilityAction> = emptyList()) {
    val c = NotaeTheme.colors
    val label = noteLabel(note)
    Box(modifier.fillMaxWidth()) {
        // Inset as a score card's page is, so the tint lines up with the pages beside it.
        Column(
            Modifier
                .fillMaxSize()
                .padding(6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.note)
                .clearAndSetSemantics {
                    contentDescription = label
                    if (moves.isNotEmpty()) customActions = moves
                }
                .padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 46.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PositionBadge(note.position)
                Icon(painterResource(R.drawable.ic_note), null, Modifier.size(24.dp), tint = c.onNote)
            }
            Text(note.text, color = c.onNote, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis)
        }
        MoreActions(noteName(note.text), onMore, Modifier.align(Alignment.BottomEnd).padding(2.dp))
    }
}

/** A text note in the set's list: an 80 dp tinted row with its number, the note glyph, the text and the ⋮. */
@Composable
internal fun NoteRow(note: SetEntry.Note, onMore: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val label = noteLabel(note)
    Row(
        modifier
            .fillMaxWidth()
            .height(80.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.note)
            .padding(start = 14.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).clearAndSetSemantics { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PositionBadge(note.position)
            NoteTile(44.dp, 58.dp)
            NoteText(note.text, Modifier.weight(1f))
        }
        MoreActions(noteName(note.text), onMore)
    }
}

/** The note glyph on a tinted tile, where a score shows its page. */
@Composable
internal fun NoteTile(width: Dp, height: Dp) {
    val c = NotaeTheme.colors
    Box(Modifier.size(width, height).clip(RoundedCornerShape(6.dp)).background(c.note), Alignment.Center) {
        Icon(painterResource(R.drawable.ic_note), null, Modifier.size(24.dp), tint = c.onNote)
    }
}

/** A note's text in a row: two lines at most, in the note ink. */
@Composable
internal fun NoteText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = NotaeTheme.colors.onNote, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** The note's ⋮ sheet: handle, glyph and text, then Edit note and Remove from set. Focus starts on Edit note. */
@Composable
internal fun NoteActionsSheet(note: SetEntry.Note, onDismiss: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    val c = NotaeTheme.colors
    val first = remember { FocusRequester() }
    ActionSheet(
        stringResource(R.string.note_actions_dialog),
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
            NoteTile(44.dp, 58.dp)
            Text(note.text, Modifier.weight(1f), color = c.foreground, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        SheetAction(stringResource(R.string.note_edit), painterResource(R.drawable.ic_edit), onEdit, Modifier.focusRequester(first))
        SheetAction(stringResource(R.string.score_remove_from_set), painterResource(R.drawable.ic_delete), onRemove)
    }
    LaunchedEffect(note.itemId) { first.requestFocus() }
}

/**
 * A note's editor, for a text note ("Edit note"), a score note or a set note ([title]): the text in a field [NOTE_LINES]
 * lines tall that grows with it (focused), Cancel and Save note. Save note stays disabled while the text is blank unless [allowBlank]: saving blank
 * text clears a score or set note, while the core ignores a blank text note. The text is this dialog's own state, set
 * from [initial] once when it opens, so a snapshot arriving while the owner types never resets it.
 */
@Composable
internal fun NoteEditor(title: String, initial: String, onCancel: () -> Unit, allowBlank: Boolean = false, onSave: (String) -> Unit) {
    val c = NotaeTheme.colors
    var text by remember { mutableStateOf(initial) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    NotaeDialog(title) {
        Text(title, color = c.foreground, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        TextField(text, { text = it }, stringResource(R.string.note_field), Modifier.focusRequester(field), multiLine = true, minLines = NOTE_LINES)
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.note_save), { onSave(text) }, confirmEnabled = allowBlank || text.isNotBlank())
    }
}

/** A note field (the note editor, the add picker's Text note) is this many lines tall before it grows, so it reads as a note and not as a title. */
internal const val NOTE_LINES = 4
