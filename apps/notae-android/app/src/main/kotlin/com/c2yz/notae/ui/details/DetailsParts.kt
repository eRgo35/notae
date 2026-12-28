package com.c2yz.notae.ui.details

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Row as ScoreRowData
import com.c2yz.notae.core.RowStatus
import com.c2yz.notae.ui.components.IconButton
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import com.c2yz.notae.ui.theme.NotaeTheme

@Composable
internal fun FavoriteButton(row: ScoreRowData, onAction: (Action) -> Unit) {
    // The star pops when it turns on; not when the screen opens on a favorite, nor when it turns off.
    val pop = remember { Animatable(1f) }
    var was by remember { mutableStateOf(row.favorite) }
    LaunchedEffect(row.favorite) {
        if (row.favorite && !was) {
            pop.animateTo(1.2f, NotaeMotion.short())
            pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
        }
        was = row.favorite
    }
    val haptics = LocalHapticFeedback.current
    IconButton(
        stringResource(if (row.favorite) R.string.score_remove_favorite else R.string.score_add_favorite),
        painterResource(if (row.favorite) R.drawable.ic_star_filled else R.drawable.ic_star),
        {
            haptics.performHapticFeedback(if (row.favorite) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
            onAction(Action.ToggleFavorite(row.noteKey))
        },
        Modifier.graphicsLayer {
            scaleX = pop.value
            scaleY = pop.value
        },
        selected = row.favorite,
    )
}

/** One note in [NotesCard]: its label, then its text or the accent "Add …" line; the whole block is the button. */
@Composable
internal fun NoteBlock(label: String, text: String?, add: String, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    Column(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = c.muted, fontSize = 13.sp)
        if (text.isNullOrBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp), tint = c.accentText)
                Text(add, color = c.accentText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Text(text, color = c.foreground, fontSize = 16.sp)
        }
    }
}

@Composable
internal fun InfoRow(label: String, value: String, note: String?, modifier: Modifier, stacked: Boolean) {
    val c = NotaeTheme.colors
    if (stacked) {
        // A phone puts the label above its value, so a long file path keeps the whole width.
        Column(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = c.muted, fontSize = 13.sp)
            Text(value.ifEmpty { "—" }, color = c.foreground, fontSize = 16.sp)
            note?.takeIf { it.isNotEmpty() }?.let { Text(it, color = c.muted, fontSize = 13.sp) }
        }
        return
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(96.dp * LocalDensity.current.fontScale), color = c.muted, fontSize = 15.sp)
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value.ifEmpty { "—" }, color = c.foreground, fontSize = 16.sp)
            note?.takeIf { it.isNotEmpty() }?.let { Text(it, color = c.muted, fontSize = 13.sp) }
        }
    }
}

@Composable
internal fun Divider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(NotaeTheme.colors.divider))
}

/** A row's status (texts.rs `row_status`) as a plain sentence; a ready score and text pending show none. */
@Composable
internal fun statusText(status: RowStatus): String? = when (status) {
    RowStatus.READY -> null
    RowStatus.TEXT_PENDING -> null
    RowStatus.MISSING_FROM_LIBRARY -> stringResource(R.string.status_missing)
    RowStatus.UNREADABLE -> stringResource(R.string.status_unreadable)
    RowStatus.INVALID_PDF -> stringResource(R.string.status_invalid_pdf)
    RowStatus.DISCOVERED -> stringResource(R.string.status_discovered)
    RowStatus.INDEXING -> stringResource(R.string.status_indexing)
    RowStatus.STALE -> stringResource(R.string.status_stale)
    RowStatus.ID_CONFLICT -> stringResource(R.string.status_id_conflict)
    RowStatus.IMPORT_MISMATCH -> stringResource(R.string.status_import_mismatch)
}
