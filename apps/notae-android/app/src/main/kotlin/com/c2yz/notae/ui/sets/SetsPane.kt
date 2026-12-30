package com.c2yz.notae.ui.sets

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Edited
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.SetCard
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.SetsSort
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.Subtitle
import com.c2yz.notae.platform.formatIsoDate
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.Chrome
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.NotaeCard
import com.c2yz.notae.ui.components.PILL_MIN_HEIGHT
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.PillShape
import com.c2yz.notae.ui.components.SheetAction
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.toCount
import com.c2yz.notae.ui.components.windowChrome
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.library.DropChip
import com.c2yz.notae.ui.library.FAB_CLEARANCE
import com.c2yz.notae.ui.library.GridScrollbar
import com.c2yz.notae.ui.library.MenuItem
import com.c2yz.notae.ui.library.NARROW_GRID
import com.c2yz.notae.ui.library.PagePreview
import com.c2yz.notae.ui.library.SetGridDrag
import com.c2yz.notae.ui.library.StayInPlace
import com.c2yz.notae.ui.library.cellHeight
import com.c2yz.notae.ui.library.gridColumns
import com.c2yz.notae.ui.library.heldTile
import com.c2yz.notae.ui.library.moveActions
import com.c2yz.notae.ui.library.moveKeys
import com.c2yz.notae.ui.library.rememberSetGridDrag
import com.c2yz.notae.ui.library.setGridDrag
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/** The Sets screen's pane of set cards or rows. */
internal const val SETS_TAG = "sets"


/** The sets' orders, as the sort chip's menu lists them. */
internal val SETS_SORTS = listOf(SetsSort.EDITED, SetsSort.NAME, SetsSort.DATE, SetsSort.CUSTOM)

/**
 * 0.3.0's `SetsPane`: the sets as cards (grid) or rows (list) in a card, with the scrollbar handle. On a tablet ([onNew])
 * an extended New set button floats at the card's bottom end (T4), and the last sets scroll up clear of it; a phone has
 * its own floating button.
 */
@Composable
internal fun SetsPane(
    cards: List<SetCard>,
    list: Boolean,
    onOpen: (SetCard) -> Unit,
    onMore: (SetCard) -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable (SetCard) -> Unit = {},
    onNew: (() -> Unit)? = null,
    openId: String? = null,
    relaxed: Boolean = false,
    archiveCollapsed: Boolean = false,
    onAction: ((Action) -> Unit)? = null,
) {
    // The extended button's height as laid out (it grows with the text) and its margins: the foot the sets leave free.
    val density = LocalDensity.current
    var newHeight by remember { mutableStateOf(PILL_MIN_HEIGHT) }
    val newRoom = if (onNew != null) newHeight + NEW_SET_MARGIN * 2 else 0.dp
    NotaeCard(modifier.fillMaxSize().testTag(SETS_TAG)) {
        if (list) {
            val state = rememberLazyGridState()
            // On a phone the rows end 12 dp from the card's edge, leaving the scrollbar's thumb that margin to itself.
            val phone = windowChrome() == Chrome.BOTTOM_BAR
            val tiles = rememberSetTiles(state, cards, archiveCollapsed, onMore, onAction)
            LazyVerticalGrid(
                GridCells.Fixed(1),
                Modifier.fillMaxSize().padding(vertical = 8.dp).padding(start = 8.dp, end = if (phone) 12.dp else 8.dp).then(tiles.drag),
                state = state,
                contentPadding = PaddingValues(bottom = newRoom),
            ) {
                setTiles(tiles) { card, place -> Box(place) { SetRow(card, card.id == openId, { onOpen(card) }, { onMore(card) }) { menu(card) } } }
            }
            GridScrollbar(state, Modifier.align(Alignment.TopEnd).padding(vertical = 8.dp), tiles.headings)
        } else if (relaxed) {
            // #190: one column on a phone, two on a tablet, more where two cards of RELAXED_SET_CELL fit more than twice.
            val phone = windowChrome() == Chrome.BOTTOM_BAR
            val bottom = if (phone) FAB_CLEARANCE else 20.dp + newRoom
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val narrow = maxWidth < NARROW_GRID
                val inset = if (narrow) 12.dp else 20.dp
                val gap = if (narrow) 12.dp else 16.dp
                val columns = relaxedSetColumns(maxWidth - inset * 2, gap, narrow)
                val state = rememberLazyGridState()
                val tiles = rememberSetTiles(state, cards, archiveCollapsed, onMore, onAction)
                key(columns, narrow) {
                    LazyVerticalGrid(
                        GridCells.Fixed(columns),
                        Modifier.fillMaxSize().padding(horizontal = inset).then(tiles.drag),
                        state = state,
                        contentPadding = PaddingValues(top = inset, bottom = bottom),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        setTiles(tiles) { card, place ->
                            RelaxedSetCard(card, card.id == openId, { onOpen(card) }, { onMore(card) }, place) { menu(card) }
                        }
                    }
                }
                GridScrollbar(state, Modifier.align(Alignment.TopEnd).padding(top = 20.dp, bottom = if (phone) FAB_CLEARANCE else 0.dp), tiles.headings)
            }
        } else {
            // 0.3.0's `SetGrid`: 20 dp inset, columns of at least 200 dp with 16 dp gaps, 24 dp between rows, and cards
            // 0.85 times as tall as wide plus room for the text: 88 dp at the default font size, growing with the font.
            val phone = windowChrome() == Chrome.BOTTOM_BAR
            // A phone's floating New set button covers the grid's foot: the last row scrolls up clear of it.
            val bottom = if (phone) FAB_CLEARANCE else 20.dp + newRoom
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val narrow = maxWidth < NARROW_GRID
                val inset = if (narrow) 12.dp else 20.dp
                val gap = if (narrow) 12.dp else 16.dp
                val inner = maxWidth - inset * 2
                // A short window scrolls rather than narrowing the cards below their minimum: a set name needs the width.
                val minCell = if (narrow) 140.dp else 200.dp
                // A narrow cell's name takes two lines; every card keeps room for both, so a row's cards line up.
                val nameLines = if (narrow) 2 else 1
                val text = with(density) { setCardText(nameLines) }
                val columns = gridColumns(inner, gap, minCell, maxHeight - inset - 20.dp, 0.85f, text, phone, minShortCell = minCell)
                val state = rememberLazyGridState()
                val tiles = rememberSetTiles(state, cards, archiveCollapsed, onMore, onAction)
                // As the score grid: other columns lay the grid out afresh, so its cards snap to their new places.
                key(columns, narrow) {
                    LazyVerticalGrid(
                        GridCells.Fixed(columns),
                        Modifier.fillMaxSize().padding(horizontal = inset).then(tiles.drag),
                        state = state,
                        contentPadding = PaddingValues(top = inset, bottom = bottom),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        setTiles(tiles) { card, place ->
                            SetFolderCard(card, card.id == openId, nameLines, { onOpen(card) }, { onMore(card) }, place.cellHeight(0.85f, text)) { menu(card) }
                        }
                    }
                }
                // On a phone the thumb ends above the floating New set button, as the grid's foot does.
                GridScrollbar(state, Modifier.align(Alignment.TopEnd).padding(top = 20.dp, bottom = if (phone) FAB_CLEARANCE else 0.dp), tiles.headings)
            }
        }
        onNew?.let { new ->
            FloatingPill(stringResource(R.string.library_new_set), new, Modifier.align(Alignment.BottomEnd).onSizeChanged { newHeight = with(density) { it.height.toDp() } - NEW_SET_MARGIN * 2 })
        }
    }
}

/** A wider window's floating Add in the corner of the list's card, with its label: New set, or an open set's Add. */
@Composable
internal fun FloatingPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PillButton(
        label,
        onClick,
        modifier.padding(NEW_SET_MARGIN).shadow(6.dp, PillShape),
        icon = painterResource(R.drawable.ic_add),
        primary = true,
    )
}

/** The key of the archive's heading among the set cards. */
private const val ARCHIVE_KEY = "archive heading"

/** The set cards as they show: the sets, then the archive's under its heading unless it is folded; and how they drag. */
private class SetTiles(
    val sets: List<SetCard>,
    val archived: List<SetCard>,
    val collapsed: Boolean,
    val dragging: SetGridDrag?,
    val onAction: ((Action) -> Unit)?,
) {
    val drag: Modifier get() = dragging?.let { Modifier.setGridDrag(it) } ?: Modifier

    /** The heading's place among the grid's items. */
    val headings: Set<Int> = if (archived.isEmpty()) emptySet() else setOf(sets.size)
}

@Composable
private fun rememberSetTiles(state: LazyGridState, cards: List<SetCard>, collapsed: Boolean, onMore: (SetCard) -> Unit, onAction: ((Action) -> Unit)?): SetTiles {
    val (archived, sets) = cards.partition { it.archived }
    val groups = listOf(sets, if (collapsed) emptyList() else archived).map { group -> group.map { it.id } }
    val drag = onAction?.let { act ->
        rememberSetGridDrag(state, groups, { id, index -> act(Action.MoveSetTo(id, index.toUInt())) }, { id -> cards.firstOrNull { it.id == id }?.let(onMore) })
    }
    val tiles = SetTiles(drag?.inOrder(sets) { it.id } ?: sets, if (collapsed) archived else drag?.inOrder(archived) { it.id } ?: archived, collapsed, drag, onAction)
    if (drag != null) StayInPlace(state, (tiles.sets + tiles.archived).map { it.id })
    return tiles
}

private fun LazyGridScope.setTiles(tiles: SetTiles, tile: @Composable (SetCard, Modifier) -> Unit) {
    val group = { cards: List<SetCard> ->
        itemsIndexed(cards, key = { _, card -> card.id }) { index, card ->
            val drag = tiles.dragging
            val act = tiles.onAction
            if (drag == null || act == null) {
                tile(card, Modifier.animateItem())
            } else {
                val move = { delta: Int -> act(Action.MoveSet(card.id, delta)) }
                val moves = moveActions(card.name, index, cards.size, move)
                val place = if (drag.held == card.id) Modifier.heldTile(drag, card.id) else Modifier.animateItem(placementSpec = NotaeMotion.medium())
                CompositionLocalProvider(LocalSetMoves provides moves) { tile(card, place.moveKeys(move)) }
            }
        }
    }
    group(tiles.sets)
    if (tiles.archived.isEmpty()) return
    item(ARCHIVE_KEY, span = { GridItemSpan(maxLineSpan) }, contentType = ARCHIVE_KEY) {
        ArchiveHeading(tiles.archived.size, tiles.collapsed, { tiles.onAction?.invoke(Action.SetSetsArchiveCollapsed(!tiles.collapsed)) }, Modifier.animateItem())
    }
    if (!tiles.collapsed) group(tiles.archived)
}

/** TalkBack's moves of the set card being drawn ([moveActions]); null where the cards do not drag. */
private val LocalSetMoves = compositionLocalOf<List<CustomAccessibilityAction>?> { null }

/** The line over the archived sets, as a section's name over its scores; a tap folds or unfolds them. */
@Composable
private fun ArchiveHeading(count: Int, collapsed: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val turn by animateFloatAsState(if (collapsed) -90f else 0f, NotaeMotion.short(), label = "archive")
    val state = stringResource(if (collapsed) R.string.sets_archive_folded else R.string.sets_archive_unfolded)
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                heading()
                stateDescription = state
            }
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.sets_archive), color = c.accentText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(count.toString(), Modifier.weight(1f), color = c.muted, fontSize = 14.sp)
        Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn }, tint = c.muted)
    }
}

/** The extended New set button's margin from the card's edges. */
private val NEW_SET_MARGIN = 16.dp

/**
 * The room under a set card's cover for its [nameLines] of name, its date and its edit time: 88 dp for one line at the
 * default font size, and as much more as those lines (16, 14 and 13 sp, each about 1.2 times its size tall) grow. Each
 * size is converted on its own, as Android scales small text more than large.
 */
private fun Density.setCardText(nameLines: Int): Dp {
    val lines = 16.sp.toDp() * nameLines + 14.sp.toDp() + 13.sp.toDp()
    return 88.dp + (lines - (16 + 14 + 13).dp) * 1.2f
}

@Composable
internal fun setsSortName(sort: SetsSort): String = stringResource(
    when (sort) {
        SetsSort.EDITED -> R.string.sets_sort_edited
        SetsSort.NAME -> R.string.sets_sort_name
        SetsSort.DATE -> R.string.sets_sort_date
        SetsSort.CUSTOM -> R.string.sets_sort_custom
    },
)

/** 0.3.0's `SetFolderCard`, now a [ScoreStack] on accent-soft with the count badge, then name, date and edit time. */
@Composable
private fun SetFolderCard(card: SetCard, open: Boolean, nameLines: Int, onOpen: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier, menu: @Composable () -> Unit) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(20.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(if (pressed) c.field else if (open) c.accentSoft else Color.Transparent)
                .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
                .setClick(card, open, source, onOpen, onMore)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.accentSoft)) {
                ScoreStack(card.previews, card.count == 0u, Modifier.fillMaxSize().padding(vertical = 14.dp))
                if (card.count > 0u) {
                    Box(
                        Modifier.align(Alignment.BottomStart).padding(12.dp).heightIn(min = 28.dp).clip(RoundedCornerShape(14.dp)).background(c.card).padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(setCounts(card.pieces, card.notes).split(" · ").joinToString(" · ") { it.replace(' ', '\u00A0') }, color = c.foreground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    }
                }
            }
            // The date goes right under a short name; an invisible name of [nameLines] holds the same height on every card,
            // as on a score card (#236).
            Box(Modifier.padding(start = 4.dp, end = 44.dp)) {
                Column(Modifier.alpha(0f).clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, minLines = nameLines)
                    Text("", fontSize = 14.sp)
                    Text("", fontSize = 13.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(card.name, Modifier.clearAndSetSemantics { }, color = if (open) c.onAccentSoft else c.foreground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = nameLines, overflow = TextOverflow.Ellipsis)
                    Text(setDate(card.date), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(edited(card.edited), color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // The menu drops down at the ⋮ ([menu], a tablet's).
        Box(Modifier.align(Alignment.BottomEnd).padding(2.dp)) {
            SetActions(card.name, onMore)
            menu()
        }
    }
}

/** A Relaxed set card at least this wide: room for three pages a phone's size. */
private val RELAXED_SET_CELL = 360.dp

/** A Relaxed set card's widest page, so one card across a wide window keeps its pages a card's size. */
private val RELAXED_PAGE_MAX = 120.dp

/** The gap between a Relaxed set card's pages. */
private val RELAXED_PAGE_GAP = 10.dp

/**
 * #190: the Relaxed sets' columns over [inner] width, [gap] apart. A [narrow] grid (a phone, a pane beside a set) has one;
 * any wider two; a window with room for three or more cards of [RELAXED_SET_CELL] that many, as the score grid adds
 * columns as the window widens.
 */
internal fun relaxedSetColumns(inner: Dp, gap: Dp, narrow: Boolean): Int =
    if (narrow) 1 else maxOf(2, ((inner + gap) / (RELAXED_SET_CELL + gap)).toInt())

/**
 * #190's Relaxed set card: the whole first pages of the set's first three pieces side by side on accent-soft, in set
 * order, unnumbered (#210); then the name, date · count, edit time and ⋮. A set with fewer pieces shows as many
 * pages; one without any, the [ScoreStack]'s note or empty page.
 */
@Composable
private fun RelaxedSetCard(card: SetCard, open: Boolean, onOpen: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier, menu: @Composable () -> Unit) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(20.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (pressed) c.field else if (open) c.accentSoft else Color.Transparent)
                .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
                .setClick(card, open, source, onOpen, onMore)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.accentSoft).padding(horizontal = 12.dp, vertical = 14.dp)) {
                // Every card's pages are the same size, a third of the strip, whatever the set holds.
                val pageWidth = minOf((maxWidth - RELAXED_PAGE_GAP * 2) / 3, RELAXED_PAGE_MAX)
                val pageHeight = pageWidth * PAGE_ASPECT
                val shown = card.previews.take(3)
                if (shown.isEmpty()) {
                    ScoreStack(shown, card.count == 0u, Modifier.fillMaxWidth().height(pageHeight), pages = 1)
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RELAXED_PAGE_GAP, Alignment.CenterHorizontally)) {
                        shown.forEach { preview -> PagePreview(preview, Modifier.width(pageWidth).height(pageHeight), pageWidth * 0.06f) }
                    }
                }
            }
            Column(Modifier.padding(start = 4.dp, end = 44.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(card.name, Modifier.clearAndSetSemantics { }, color = if (open) c.onAccentSoft else c.foreground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(setDetail(card.date, card.pieces, card.notes), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(edited(card.edited), color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // The menu drops down at the ⋮ ([menu], a tablet's).
        Box(Modifier.align(Alignment.BottomEnd).padding(2.dp)) {
            SetActions(card.name, onMore)
            menu()
        }
    }
}

/** 0.3.0's `SetRow`: an 80 dp line with the [MiniStack], name, "date · N items", the edit time at the right and the ⋮. */
@Composable
private fun SetRow(card: SetCard, open: Boolean, onOpen: () -> Unit, onMore: () -> Unit, menu: @Composable () -> Unit) {
    val c = NotaeTheme.colors
    val compact = windowWidthClass() == WidthClass.COMPACT
    val shape = RoundedCornerShape(18.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(if (compact) 88.dp else 80.dp)
            .clip(shape)
            .background(if (pressed) c.field else if (open) c.accentSoft else Color.Transparent)
            .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
            .setClick(card, open, source, onOpen, onMore)
            .padding(start = if (compact) 12.dp else 16.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiniStack(card.previews, card.count == 0u, if (compact) 44.dp else 52.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.name, Modifier.clearAndSetSemantics { }, color = if (open) c.onAccentSoft else c.foreground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(setDetail(card.date, card.pieces, card.notes), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // On a phone the edit time goes under the date, which leaves the name its width.
            if (compact) Text(edited(card.edited), color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!compact) {
            // At least 160 dp so the times line up, and as wide as the words need, so they are never cut; the name gives way.
            Text(edited(card.edited), Modifier.widthIn(min = 160.dp), color = c.muted, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
        }
        Box {
            SetActions(card.name, onMore)
            menu()
        }
    }
}

/**
 * The card or row's own target: named after the set, read with its date and count, opening it; a long press opens its
 * actions ([onMore]). The set [open] beside the list (T4) reads as selected.
 */
@Composable
private fun Modifier.setClick(card: SetCard, open: Boolean, source: MutableInteractionSource, onOpen: () -> Unit, onMore: () -> Unit): Modifier {
    val opens = stringResource(R.string.set_opens)
    val actions = stringResource(R.string.score_more_actions, card.name)
    val moves = LocalSetMoves.current
    // Where the cards drag, the grid has the long press: held and let go in place, it opens the actions too.
    val long: (() -> Unit)? = if (moves == null) onMore else null
    return semantics {
        contentDescription = card.name
        selected = open
        if (moves != null) {
            customActions = moves
            onLongClick(actions) { true.also { onMore() } }
        }
    }
        .combinedClickable(source, null, onClickLabel = opens, role = Role.Button, onLongClickLabel = actions, onLongClick = long, onClick = onOpen)
}

/** 0.3.0's `SetActions`: the set's ⋮, named after it, the way to Edit set and Delete set. */
@Composable
private fun SetActions(name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(stringResource(R.string.score_more_actions, name), painterResource(R.drawable.ic_more_vertical), onClick, modifier)
}

/**
 * The set's ⋮ sheet on a phone (0.3.0's `LibraryScreen`'s actions sheet for a set): handle, [MiniStack], name and "date · N items",
 * then Edit set, Share (its [ShareSetMenu]) and Delete set. Each action closes the sheet; focus starts on Edit set.
 */
@Composable
internal fun SetActionsSheet(card: SetCard, onDismiss: () -> Unit, onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    val first = remember { FocusRequester() }
    var sharing by remember { mutableStateOf(false) }
    ActionSheet(
        stringResource(R.string.set_actions_dialog),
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
            MiniStack(card.previews, card.count == 0u, 44.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(card.name, color = c.foreground, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(setDetail(card.date, card.pieces, card.notes), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        SheetAction(stringResource(R.string.set_edit), painterResource(R.drawable.ic_edit), { onAction(Action.EditSet(card.id)) }, Modifier.focusRequester(first))
        Box {
            SheetAction(stringResource(R.string.share_set), painterResource(R.drawable.ic_share), { sharing = true })
            ShareSetMenu(card.id, card.hasDrawings, sharing, { sharing = false }, onAction)
        }
        SheetAction(stringResource(archiveLabel(card.archived)), painterResource(R.drawable.ic_archive), { onAction(Action.ArchiveSet(card.id, !card.archived)) })
        SheetAction(stringResource(R.string.set_delete), painterResource(R.drawable.ic_delete), { onAction(Action.DeleteSet(card.id)) })
    }
    LaunchedEffect(card.id) { first.requestFocus() }
}

/**
 * The set's ⋮ on a medium or expanded window (a tablet): the sheet's actions as a menu dropped down at the ⋮, styled as
 * the score's ([com.c2yz.notae.ui.library.ScoreActionsMenu]). Back and a tap outside close it ([onDismiss]); every action closes it too, and
 * Share closes it for its [ShareSetMenu]. Focus starts on Edit set, as in the sheet.
 */
@Composable
internal fun SetActionsMenu(card: SetCard, expanded: Boolean, onDismiss: () -> Unit, onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    val first = remember { FocusRequester() }
    var sharing by remember { mutableStateOf(false) }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = c.card,
        border = BorderStroke(1.dp, c.divider),
    ) {
        Box(Modifier.focusRequester(first)) { MenuItem(stringResource(R.string.set_edit), painterResource(R.drawable.ic_edit), { onAction(Action.EditSet(card.id)) }) }
        MenuItem(stringResource(R.string.share_set), painterResource(R.drawable.ic_share), {
            onDismiss()
            sharing = true
        })
        MenuItem(stringResource(archiveLabel(card.archived)), painterResource(R.drawable.ic_archive), { onAction(Action.ArchiveSet(card.id, !card.archived)) })
        MenuItem(stringResource(R.string.set_delete), painterResource(R.drawable.ic_delete), { onAction(Action.DeleteSet(card.id)) })
        LaunchedEffect(card.id) { first.requestFocus() }
    }
    ShareSetMenu(card.id, card.hasDrawings, sharing, { sharing = false }, onAction)
}

/** The open set's Share icon, with its [ShareSetMenu] under it. */
@Composable
internal fun ShareSetButton(setId: String, hasDrawings: Boolean, onAction: (Action) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(stringResource(R.string.share_set), painterResource(R.drawable.ic_share), { open = true }, enabled = enabled)
        ShareSetMenu(setId, hasDrawings, open, { open = false }, onAction)
    }
}

/**
 * The open set's ⋮ on a phone: Sort by number and Sort by title, which ask [onSort] to put the set in that order once
 * ([canSort] with two items; the caller asks first), Share ([canShare]), which opens its [ShareSetMenu] in the menu's
 * place, then Edit set and Delete set (#228).
 */
@Composable
internal fun SetMenu(
    setId: String,
    hasDrawings: Boolean,
    canSort: Boolean,
    canShare: Boolean,
    archived: Boolean,
    onAction: (Action) -> Unit,
    onSort: (ScoreSort) -> Unit,
) {
    val c = NotaeTheme.colors
    var open by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val choose = { action: Action ->
        open = false
        onAction(action)
    }
    Box {
        IconButton(stringResource(R.string.set_options), painterResource(R.drawable.ic_more_vertical), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(20.dp), containerColor = c.card) {
            MenuItem(stringResource(R.string.set_sort_number), painterResource(R.drawable.ic_reorder), {
                open = false
                onSort(ScoreSort.NUMBER)
            }, enabled = canSort)
            MenuItem(stringResource(R.string.set_sort_title), painterResource(R.drawable.ic_reorder), {
                open = false
                onSort(ScoreSort.TITLE)
            }, enabled = canSort)
            MenuItem(
                stringResource(R.string.share_set),
                painterResource(R.drawable.ic_share),
                {
                    open = false
                    sharing = true
                },
                enabled = canShare,
            )
            HorizontalDivider(color = c.divider)
            MenuItem(stringResource(R.string.set_edit), painterResource(R.drawable.ic_edit), { choose(Action.EditSet(setId)) })
            MenuItem(stringResource(archiveLabel(archived)), painterResource(R.drawable.ic_archive), { choose(Action.ArchiveSet(setId, !archived)) })
            MenuItem(stringResource(R.string.set_delete), painterResource(R.drawable.ic_delete), { choose(Action.DeleteSet(setId)) })
        }
        ShareSetMenu(setId, hasDrawings, sharing, { sharing = false }, onAction)
    }
}

internal fun setArchived(snapshot: Snapshot, setId: String): Boolean = snapshot.setCards.any { it.id == setId && it.archived }

/** Archive, or for an archived set the way back. */
internal fun archiveLabel(archived: Boolean): Int = if (archived) R.string.set_unarchive else R.string.set_archive

/** Whether the open set has two items to put in order. */
internal fun setCanReorder(snapshot: Snapshot): Boolean = snapshot.setEntries.size >= 2

/** Whether the open set has a score to share. */
internal fun setCanShare(snapshot: Snapshot): Boolean = snapshot.setEntries.any { it is SetEntry.Piece }

/** Whether set `setId` has drawings, so Share offers [IncludeDrawingsItem]. */
internal fun setHasDrawings(snapshot: Snapshot, setId: String): Boolean = snapshot.setCards.any { it.id == setId && it.hasDrawings }

/**
 * D10's choice under Share: Share set or Share set with notes, each dispatching [Action.ShareSet] and closing the menu.
 * A set with drawings adds [IncludeDrawingsItem] above them, off each time the menu opens.
 */
@Composable
private fun ShareSetMenu(setId: String, hasDrawings: Boolean, expanded: Boolean, onDismiss: () -> Unit, onAction: (Action) -> Unit) {
    var includeDrawings by remember(expanded) { mutableStateOf(false) }
    val choose = { withNotes: Boolean ->
        onDismiss()
        onAction(Action.ShareSet(setId, withNotes, hasDrawings && includeDrawings))
    }
    val c = NotaeTheme.colors
    // The outline sets the menu apart from the set sheet, whose card colour it shares.
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = c.card,
        border = BorderStroke(1.dp, c.divider),
    ) {
        if (hasDrawings) IncludeDrawingsItem(includeDrawings) { includeDrawings = !includeDrawings }
        MenuItem(stringResource(R.string.share_set_plain), painterResource(R.drawable.ic_share), { choose(false) })
        MenuItem(stringResource(R.string.share_set_with_notes), painterResource(R.drawable.ic_note), { choose(true) })
    }
}

/** "Include drawings": a checkbox row in a share menu; ticking it leaves the menu open. */
@Composable
internal fun IncludeDrawingsItem(checked: Boolean, onToggle: () -> Unit) {
    val c = NotaeTheme.colors
    DropdownMenuItem(
        text = { Text(stringResource(R.string.share_include_drawings), fontSize = 16.sp) },
        onClick = onToggle,
        leadingIcon = { Checkbox(checked = checked, onCheckedChange = null) },
        colors = MenuDefaults.itemColors(textColor = c.foreground),
        modifier = Modifier.heightIn(min = 52.dp).semantics(mergeDescendants = true) {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
        },
    )
}

/** A core ISO date in the app's locale ([formatIsoDate]). */
@Composable
internal fun localDate(iso: String): String = formatIsoDate(iso, LocalConfiguration.current.locales[0])

/** A set's date, or "No date" (texts.rs `set_date`). */
@Composable
internal fun setDate(iso: String?): String = iso?.let { localDate(it) } ?: stringResource(R.string.set_no_date)

/** "9 pieces · 1 note": the non-zero counts, each only when present, as the set's header reads them (texts.rs `set_subtitle`). */
@Composable
internal fun setCounts(pieces: UInt, notes: UInt): String = listOfNotNull(
    pieces.takeIf { it > 0u }?.let { pluralStringResource(R.plurals.set_pieces, it.toCount(), it.toLong()) },
    notes.takeIf { it > 0u }?.let { pluralStringResource(R.plurals.set_notes, it.toCount(), it.toLong()) },
).joinToString(" · ")

/** "29 Mar 2026 · 9 pieces · 1 note", or "No date" for an empty set, as on set rows, the set sheet and the checklist. */
@Composable
internal fun setDetail(iso: String?, pieces: UInt, notes: UInt): String =
    listOf(setDate(iso), setCounts(pieces, notes)).filter { it.isNotEmpty() }.joinToString(" · ")

/** "Edited today", "Edited yesterday" or "Edited 29 Mar 2026" (texts.rs `edited`). */
@Composable
internal fun edited(edited: Edited): String = when (edited) {
    Edited.Today -> stringResource(R.string.set_edited_today)
    Edited.Yesterday -> stringResource(R.string.set_edited_yesterday)
    is Edited.On -> stringResource(R.string.set_edited_on, localDate(edited.date))
}

/** "29 Mar 2026 · 9 pieces · 1 note": the date and non-zero counts, each only when present (texts.rs `set_subtitle`). */
@Composable
internal fun setSubtitle(subtitle: Subtitle.Set): String = listOfNotNull(
    subtitle.date?.let { localDate(it) },
    subtitle.pieces.takeIf { it > 0u }?.let { pluralStringResource(R.plurals.set_pieces, it.toCount(), it.toLong()) },
    subtitle.notes.takeIf { it > 0u }?.let { pluralStringResource(R.plurals.set_notes, it.toCount(), it.toLong()) },
).joinToString(" · ")
