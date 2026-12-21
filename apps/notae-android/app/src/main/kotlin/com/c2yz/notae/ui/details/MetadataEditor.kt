package com.c2yz.notae.ui.details

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.MetadataDraft
import com.c2yz.notae.ui.components.COMPACT_WIDTH
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.EXPANDED_WIDTH
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.ModalSurface
import com.c2yz.notae.ui.components.TextField
import com.c2yz.notae.ui.components.failureText
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * 0.3.0's "Score details" sheet: a card at most 600 × 620 over a scrim that ignores taps, with the title
 * and close, the intro, Title, Composer or artist, Score number and Tags, the core's error in red, then Cancel and
 * Save details at the bottom; it scrolls when the window is shorter. On a phone it takes the whole screen. The fields are this composable's own state, filled
 * again whenever the core sends a different draft (the record has loaded); Save sends them, Close and Cancel drop them.
 * The dialog takes the focus itself, as buttons cannot hold it in touch mode, so Escape cancels at once.
 */
@Composable
fun MetadataEditor(draft: MetadataDraft, onAction: (Action) -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val tagsText = draft.tags.joinToString(", ")
    var title by remember(draft.noteKey, draft.title) { mutableStateOf(draft.title) }
    var composer by remember(draft.noteKey, draft.composer) { mutableStateOf(draft.composer) }
    var number by remember(draft.noteKey, draft.number) { mutableStateOf(draft.number) }
    var tags by remember(draft.noteKey, tagsText) { mutableStateOf(tagsText) }
    val cancel = { onAction(Action.CancelMetadata) }
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) { keys.requestFocus() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val expanded = maxWidth >= EXPANDED_WIDTH
        // A phone gives the form the whole screen, so the keyboard leaves room for the fields.
        val compact = maxWidth < COMPACT_WIDTH
        ModalSurface(
            stringResource(R.string.metadata_dialog),
            onDismiss = null,
            bottomSheet = false,
            cardWidth = 600.dp,
            modifier = Modifier
                .onPreviewKeyEvent { event ->
                    (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) cancel() }
                }
                .focusRequester(keys)
                .focusable()
                // With the soft keyboard up the fields scroll above it, and Cancel and Save stay in view (R47).
                .imePadding(),
            padding = PaddingValues(0.dp),
            spacing = 0.dp,
            cardHeight = 620.dp,
            fullScreen = compact,
        ) {
            val side = if (expanded) 28.dp else 20.dp
            // The fields scroll; Cancel and Save stay pinned under them, in view in a short window too (R47).
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = side, top = side, end = side),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.score_edit_details),
                                Modifier.weight(1f).semantics { heading() },
                                color = c.foreground,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            IconButton(stringResource(R.string.dismiss), painterResource(R.drawable.ic_close), cancel)
                        }
                        Text(stringResource(R.string.metadata_intro), color = c.muted, fontSize = 14.sp)
                        Field(stringResource(R.string.details_title), title, { title = it }, stringResource(R.string.metadata_title_hint), WORDS)
                        Field(stringResource(R.string.metadata_composer), composer, { composer = it }, stringResource(R.string.metadata_composer_hint), WORDS)
                        Field(stringResource(R.string.metadata_number), number, { number = it }, stringResource(R.string.metadata_number_hint))
                        Field(stringResource(R.string.details_tags), tags, { tags = it }, stringResource(R.string.metadata_tags_hint))
                        draft.error?.let { Text(failureText(it), color = c.error, fontSize = 14.sp) }
                    }
                }
                DialogButtons(
                    stringResource(R.string.metadata_cancel),
                    cancel,
                    stringResource(R.string.metadata_save),
                    { onAction(Action.SaveMetadata(draft.noteKey, number, title, composer, tags)) },
                    Modifier.padding(start = side, top = 16.dp, end = side, bottom = 8.dp),
                )
            }
        }
    }
}

/** A field's label, 6 dp above it: 14 sp semi-bold, muted. */
@Composable
private fun Field(label: String, value: String, onValueChange: (String) -> Unit, placeholder: String, keyboardOptions: KeyboardOptions = KeyboardOptions.Default) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = NotaeTheme.colors.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        TextField(value, onValueChange, placeholder, keyboardOptions = keyboardOptions)
    }
}

/** A title or a name: each word starts with a capital. */
private val WORDS = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
