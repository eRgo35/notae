package com.c2yz.notae.ui.library

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.SetCard
import com.c2yz.notae.nav.screenBar
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.sets.MiniStack
import com.c2yz.notae.ui.sets.closeOnEscape
import com.c2yz.notae.ui.sets.setDetail
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/** The selection top bar's All checkbox. */
internal const val SELECT_ALL_TAG = "selectAll"

/** The check circle on a tile while selecting. */
internal const val CHECK_CIRCLE_TAG = "checkCircle"

/**
 * The scores picked by a long press (One UI's selection mode), by selection id, on a phone and a tablet alike. The
 * library keeps it per section and across a turn of the window; it is selecting while any picked score is still on screen,
 * or from ⋮ › Select ([start], [selecting]) until [clear], with nothing picked as well.
 */
@Stable
class SelectionState(initial: Set<String> = emptySet(), selecting: Boolean = false) {
    var ids: Set<String> by mutableStateOf(initial)
        private set

    /** Selecting with or without picks: set by [start], ended by [clear]. */
    var selecting: Boolean by mutableStateOf(selecting)
        private set

    /** ⋮ › Select: the selection mode with nothing picked yet. */
    fun start() {
        selecting = true
    }

    /** Picks [id], or puts it back. */
    fun toggle(id: String) {
        ids = if (id in ids) ids - id else ids + id
    }

    /** Picks exactly [all] (the All checkbox). */
    fun selectAll(all: Collection<String>) {
        ids = all.toSet()
    }

    /** Leaves the selection mode: no picks, and no longer [selecting]. */
    fun clear() {
        ids = emptySet()
        selecting = false
    }

    companion object {
        /**
         * Saves [selecting], then the picks, but none past [SAVED_PICKS_MAX]: they would push the activity's saved state
         * past its limit.
         */
        val Saver: Saver<SelectionState, Any> = listSaver(
            { listOf<Any>(it.selecting) + if (it.ids.size > SAVED_PICKS_MAX) emptyList() else it.ids.toList() },
            { SelectionState(it.filterIsInstance<String>().toSet(), selecting = it.firstOrNull() == true) },
        )
    }
}

/** The most picks a section saves across process death; a bigger selection (All on a large library) is not saved. */
internal const val SAVED_PICKS_MAX = 500

/** The most scores Share sends at once: each rides twice in one intent, and about a thousand pass the Binder limit. */
internal const val SHARE_MAX = 100

/**
 * What the chrome shows while selecting: [count] in the top bar with the All checkbox ([allSelected], [onAll]), and the
 * action bar in place of a phone's bottom navigation, or at a tablet's foot beside the rail.
 */
internal class SelectionChrome(
    val count: Int,
    val allSelected: Boolean,
    val onAll: () -> Unit,
    val onCancel: () -> Unit,
    val actions: @Composable () -> Unit,
)

/** The ✕ at the title's end: ends the selecting, nothing picked. */
@Composable
internal fun CancelSelection(onCancel: () -> Unit) {
    IconButton(stringResource(R.string.selection_cancel), painterResource(R.drawable.ic_close), onCancel, Modifier.screenBar("cancelSelection"))
}

/** "N selected", the large title while selecting. */
@Composable
internal fun selectionTitle(count: Int): String = pluralStringResource(R.plurals.selection_count, count, count)

/** One UI's round All checkbox at the start of the top bar, its label under it; it selects every score shown, or none. */
@Composable
internal fun SelectAll(selected: Boolean, onToggle: () -> Unit) {
    val c = NotaeTheme.colors
    Column(
        Modifier
            .testTag(SELECT_ALL_TAG)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .toggleable(selected, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CheckCircle(selected)
        Text(stringResource(R.string.selection_all), color = c.foreground, fontSize = 12.sp, maxLines = 1)
    }
}

/**
 * The tile's check circle while selecting: accent with a tick when [checked], an empty ring otherwise. Drawn only;
 * the tile itself reads as selected or not.
 */
@Composable
internal fun CheckCircle(checked: Boolean, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val fill by animateColorAsState(if (checked) c.accent else c.card, NotaeMotion.short(), label = "check fill")
    val ring by animateColorAsState(if (checked) c.accent else c.muted, NotaeMotion.short(), label = "check ring")
    Box(
        modifier
            .testTag(CHECK_CIRCLE_TAG)
            .clearAndSetSemantics { }
            .size(24.dp)
            .clip(CircleShape)
            .background(fill)
            .border(BorderStroke(2.dp, ring), CircleShape),
        Alignment.Center,
    ) {
        if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = c.onAccent)
    }
}

/**
 * The action bar while selecting (in place of a phone's bottom navigation, beside a tablet's rail): Favorite (Unfavorite
 * when every picked score is one already), Add to set, Share and Details, which needs exactly one score; on a tablet
 * Details shows it in the pane. Share is held back above [SHARE_MAX] picks ([canShare] false): it looks dimmed, and a tap
 * says why instead of sharing. With nothing picked yet (⋮ › Select) every action is disabled ([enabled] false).
 */
@Composable
internal fun SelectionActions(
    allFavorite: Boolean,
    canAddToSet: Boolean,
    single: Boolean,
    canShare: Boolean,
    onFavorite: () -> Unit,
    onAddToSet: () -> Unit,
    onShare: () -> Unit,
    onDetails: () -> Unit,
    enabled: Boolean = true,
) {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxWidth().background(c.background)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        // 71 dp, taller when large text needs it for a two-line label.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val item = Modifier.weight(1f).heightIn(min = 71.dp)
            BarAction(
                stringResource(if (allFavorite) R.string.selection_unfavorite else R.string.selection_favorite),
                painterResource(if (allFavorite) R.drawable.ic_star_filled else R.drawable.ic_star),
                onFavorite,
                item,
                enabled = enabled,
            )
            BarAction(stringResource(R.string.selection_add_to_set), painterResource(R.drawable.ic_folder), onAddToSet, item, enabled = enabled && canAddToSet)
            val context = LocalContext.current
            val tooMany = stringResource(R.string.selection_share_too_many, SHARE_MAX)
            BarAction(
                stringResource(R.string.selection_share),
                painterResource(R.drawable.ic_share),
                if (canShare) onShare else ({ Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show() }),
                item.semantics { if (enabled && !canShare) stateDescription = tooMany },
                enabled = enabled,
                dimmed = !canShare,
            )
            BarAction(stringResource(R.string.selection_details), painterResource(R.drawable.ic_info), onDetails, item, enabled = enabled && single)
        }
    }
}

/**
 * One action of [SelectionActions]: an icon over a short label, dimmed when not [enabled], or when [dimmed] (still
 * tappable, to say why it cannot act).
 */
@Composable
private fun BarAction(
    label: String,
    icon: Painter,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean = true,
    dimmed: Boolean = false,
) {
    val c = NotaeTheme.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val fill by animateColorAsState(if (pressed) c.field else c.field.copy(alpha = 0f), NotaeMotion.short(), label = "bar action fill")
    Column(
        modifier
            .padding(4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(fill)
            .clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled && !dimmed) 1f else 0.38f)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = c.foreground)
        Text(
            label,
            color = c.foreground,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            // Polish labels ("Dodaj do zestawu") take two short lines.
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Add to set for the picked scores: "Add to set…" and "N selected", then a row per set (about six show, more scroll);
 * a tap adds the scores the set does not hold yet ([onPick]). A new set holds one score at a time (the core's
 * `AddToSetNewSet` follows the single score's checklist), so this sheet does not offer one.
 */
@Composable
internal fun AddScoresToSetSheet(sets: List<SetCard>, count: Int, onDismiss: () -> Unit, onPick: (SetCard) -> Unit) {
    val c = NotaeTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val listHeight = minOf(64.dp * sets.size, maxOf(128.dp, maxHeight - 240.dp))
        ActionSheet(stringResource(R.string.add_to_set_dialog), onDismiss, Modifier.closeOnEscape(onDismiss)) {
            SheetHandle()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.selection_add_to_set), Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(selectionTitle(count), color = c.muted, fontSize = 14.sp, maxLines = 1)
            }
            LazyColumn(Modifier.heightIn(max = listHeight)) {
                items(sets, key = { it.id }) { set -> SetPickRow(set) { onPick(set) } }
            }
        }
    }
}

/** A set to add the picked scores to: its [MiniStack], name and "date · N items". */
@Composable
private fun SetPickRow(set: SetCard, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (pressed) c.field else Color.Transparent)
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniStack(set.previews, set.count == 0u, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(set.name, color = c.foreground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(setDetail(set.date, set.pieces, set.notes), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
