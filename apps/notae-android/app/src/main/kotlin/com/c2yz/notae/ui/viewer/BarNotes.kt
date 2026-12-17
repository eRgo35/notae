package com.c2yz.notae.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.ViewerBarNote
import com.c2yz.notae.platform.formatMillisDate
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.ModalSurface
import com.c2yz.notae.ui.components.TextField
import com.c2yz.notae.ui.details.NoteBlock
import com.c2yz.notae.ui.library.NOTE_LINES
import com.c2yz.notae.ui.sets.closeOnEscape
import com.c2yz.notae.ui.theme.NotaeTheme

/** A bar note marker's size. */
private val MARKER = 24.dp

/**
 * Notes on bars over line [line] of a drawing with a bar map: a numbered marker in the notes' colours at the top of the
 * line, centred on each bar whose note is placed here ([BarMap.placeOf]), numbered by the note's place in [notes]. A tap
 * on the line while [armed], or a long press at any time, gives [onBar] the bar under the finger ([BarMap.barAt]); the
 * page then does not take it as a tap. A marker opens its note's popup: "Bar N", the text and the date, then Edit
 * ([onEdit]) and Delete ([onDelete]).
 */
@Composable
internal fun BarNotesLayer(
    line: Int,
    map: BarMap,
    notes: List<ViewerBarNote>,
    armed: Boolean,
    onBar: (Int) -> Unit,
    onEdit: (Int) -> Unit,
    onDelete: (Int) -> Unit,
) {
    val isArmed by rememberUpdatedState(armed)
    val pick by rememberUpdatedState(onBar)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(map, line) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val barAt = { x: Float -> map.barAt(line, x / size.width) }
                    if (isArmed) {
                        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                        up.consume()
                        barAt(up.position.x)?.let(pick)
                        return@awaitEachGesture
                    }
                    var ended = false
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        waitForUpOrCancellation()
                        ended = true
                    }
                    if (ended) return@awaitEachGesture
                    val bar = barAt(down.position.x) ?: return@awaitEachGesture
                    pick(bar)
                    // The rest of the press is this one's: the page does not take it as a tap.
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        notes.forEachIndexed { index, note ->
            val bar = note.bar.toInt()
            val place = map.placeOf(bar)?.takeIf { it.line == line } ?: return@forEachIndexed
            Box(Modifier.offset(x = maxWidth * place.centre - MARKER / 2)) {
                BarMarker(index + 1, note, { onEdit(bar) }, { onDelete(bar) })
            }
        }
    }
}

@Composable
private fun BarMarker(number: Int, note: ViewerBarNote, onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = NotaeTheme.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.bar_note_marker, number, note.bar.toInt())
    Box(
        Modifier
            .size(MARKER)
            .clip(CircleShape)
            .background(c.note)
            .border(1.dp, c.onNote.copy(alpha = 0.4f), CircleShape)
            // No ripple: the popup opening is the answer, and a 24 dp ripple hides the number.
            .clickable(interactionSource = null, indication = null, role = Role.Button) { open = true }
            .clearAndSetSemantics { contentDescription = label },
        Alignment.Center,
    ) {
        Text(number.toString(), color = c.onNote, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
    DropdownMenu(
        expanded = open,
        onDismissRequest = { open = false },
        shape = RoundedCornerShape(20.dp),
        containerColor = c.card,
        border = BorderStroke(1.dp, c.divider),
        modifier = Modifier.widthIn(min = 240.dp, max = 320.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.bar_label, note.bar.toInt()), color = c.foreground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(note.text, color = c.foreground, fontSize = 16.sp)
            Text(formatMillisDate(note.modified, LocalConfiguration.current.locales[0]), color = c.muted, fontSize = 13.sp)
        }
        BarMenuItem(stringResource(R.string.bar_note_edit), R.drawable.ic_edit) {
            open = false
            onEdit()
        }
        BarMenuItem(stringResource(R.string.bar_note_delete), R.drawable.ic_delete) {
            open = false
            onDelete()
        }
    }
}

@Composable
private fun BarMenuItem(label: String, icon: Int, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    DropdownMenuItem(
        text = { Text(label, fontSize = 16.sp) },
        onClick = onClick,
        leadingIcon = { Icon(painterResource(icon), null, Modifier.size(24.dp)) },
        colors = MenuDefaults.itemColors(textColor = c.foreground, leadingIconColor = c.foreground),
    )
}

/**
 * The note on [bar] in a bottom sheet: "Bar N", the text (from [initial]) and Cancel and Save note. Saving blank text
 * deletes a note, so Save note needs text only for a bar without one ([exists]).
 */
@Composable
internal fun BarNoteEditor(bar: Int, initial: String, exists: Boolean, onCancel: () -> Unit, onSave: (String) -> Unit) {
    val c = NotaeTheme.colors
    var text by remember { mutableStateOf(initial) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    val title = stringResource(R.string.bar_label, bar)
    ModalSurface(title, onDismiss = onCancel, bottomSheet = true, cardWidth = 560.dp, modifier = Modifier.closeOnEscape(onCancel)) {
        Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        TextField(text, { text = it }, stringResource(R.string.note_field), Modifier.focusRequester(field), multiLine = true, minLines = NOTE_LINES)
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.note_save), { onSave(text) }, confirmEnabled = exists || text.isNotBlank())
    }
}

/** The score's notes on bars, "Bar N" over each text; a tap gives [onPick] the bar. Without notes, how to write one. */
@Composable
internal fun BarNotesList(notes: List<ViewerBarNote>, onPick: (Int) -> Unit) {
    val c = NotaeTheme.colors
    if (notes.isEmpty()) {
        Text(stringResource(R.string.bar_notes_empty), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = c.muted, fontSize = 15.sp)
        return
    }
    Column {
        notes.forEach { note ->
            NoteBlock(stringResource(R.string.bar_label, note.bar.toInt()), note.text, "") { onPick(note.bar.toInt()) }
        }
    }
}
