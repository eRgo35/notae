package com.c2yz.notae.ui.library

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.NotaeCard
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.roundToInt

private val ROW_HEIGHT = 80.dp

/**
 * A row held past the list's edge scrolls it: from this share of a row out, so the last place on screen can be taken
 * without scrolling, at the slow speed, up to the fast one a whole row out. Slow enough to stop at a place (#253).
 */
private const val EDGE_SLACK = 0.4f
private const val EDGE_SLOW_ROWS_PER_SECOND = 1f
private const val EDGE_FAST_ROWS_PER_SECOND = 5f

/**
 * A set in reorder mode (favorites spec §5.4): the list layout whatever the grid/list choice, one 80 dp row per piece
 * or text note (tinted) with a drag handle, up, down and remove. Up and down are the dependable path for TalkBack and keyboards; the handle
 * drags a row by whole rows and sends one [Action.MoveSetItemTo] when it is dropped.
 *
 * Outside [reordering] every set shows this way ([DragSetRow]): a row has the handle, a small cover, the title and its
 * number, and its ⋮ ([onMore], [onNoteMore]); a tap opens the score ([onOpen]) and only a long press drags the row, by
 * its handle too, so a scroll never moves a piece. A row held past the list's edge scrolls it. TalkBack moves a row with its actions instead of the arrows. A phone has no reorder mode; a tablet
 * (T4) shows each piece's place in the set.
 */
@Composable
internal fun ReorderList(
    entries: List<SetEntry>,
    onAction: (Action) -> Unit,
    modifier: Modifier = Modifier,
    onOpen: (com.c2yz.notae.core.Row) -> Unit = {},
    onMore: (com.c2yz.notae.core.Row) -> Unit = {},
    onNoteMore: (SetEntry.Note) -> Unit = {},
    reordering: Boolean = true,
    // A tablet's ⋮ drops its actions down at the ⋮ itself, as the tiles' do.
    menu: @Composable (com.c2yz.notae.core.Row) -> Unit = {},
) {
    val phone = windowWidthClass() == WidthClass.COMPACT
    // Rows a long press drags; a tablet's reorder mode has the arrows and remove instead.
    val pressRows = phone || !reordering
    val act by rememberUpdatedState(onAction)
    val current by rememberUpdatedState(entries)
    // The row under the finger and how far it has moved; only the drop reaches the core.
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    // A tick each time the dragged row passes another, a firmer one when it is picked up and when it is let go.
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // A dropped row stays where the finger left it until the core's new order arrives, instead of jumping back first.
    var settling by remember { mutableStateOf<String?>(null) }
    // Compared by order, so a row that changes in place (its page decoded, say) does not end the hold.
    val order = entries.map { it.key() }
    var orderAtDrop by remember { mutableStateOf<List<String>?>(null) }
    // Where the dropped row glides to (from its old place), and the glide: an order arriving mid-glide does not cut it short.
    var dropTarget by remember { mutableFloatStateOf(0f) }
    var glide by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(order) {
        if (settling != null && order != orderAtDrop && glide?.isActive != true) {
            settling = null
            offset = 0f
        }
    }
    // After a keyboard removal, the neighbour whose remove button takes the focus the removed row held.
    var focusRemoveOn by remember { mutableStateOf<String?>(null) }
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    // The rows between the moving row's place and where it would land make room for it, one row the other way, until the
    // new order arrives. The frame it arrives on they are already where it puts them: nothing moves twice.
    val landed = settling != null && order != orderAtDrop
    // Derived, so the list recomposes when the moving row passes another, not at every pixel of the drag.
    val passing by remember(rowPx) {
        derivedStateOf {
            val keys = current.map { it.key() }
            val from = (dragging ?: settling?.takeIf { keys == orderAtDrop })?.let { keys.indexOf(it) } ?: -1
            if (from < 0) null else from to (from + (offset / rowPx).roundToInt()).coerceIn(0, keys.lastIndex)
        }
    }
    fun room(index: Int): Float {
        val (from, to) = passing ?: return 0f
        return when (index) {
            in (from + 1)..to -> -rowPx
            in to until from -> rowPx
            else -> 0f
        }
    }
    val state = rememberLazyListState()
    // Where the dragged row was on screen when it was picked up, and how far the finger has moved since.
    var grabbedAt by remember { mutableFloatStateOf(0f) }
    var travel by remember { mutableFloatStateOf(0f) }
    // How far the list has scrolled under it.
    var scrolledBy by remember { mutableFloatStateOf(0f) }
    var edgeScroll by remember { mutableStateOf<Job?>(null) }
    /** The highest and lowest the row in the hand shows: the list's edges, or where it was if an edge cut it off when it was picked up. */
    fun reach(): ClosedFloatingPointRange<Float> {
        val info = state.layoutInfo
        val bottom = maxOf(info.viewportStartOffset.toFloat(), info.viewportEndOffset - rowPx)
        return minOf(info.viewportStartOffset.toFloat(), grabbedAt)..maxOf(bottom, grabbedAt)
    }
    /** How fast the row in the hand scrolls the list, in rows a second: up (negative) or down past an edge, the way the finger took it. */
    fun edgeSpeed(): Float {
        if (dragging == null) return 0f
        // Past where the row is held, not past the edge: a row picked up cut off by an edge is already past that (#253).
        val reach = reach()
        val above = reach.start - (grabbedAt + travel)
        val below = grabbedAt + travel - reach.endInclusive
        val way = if (travel < 0f) -1f else 1f
        val out = (if (travel < 0f) above else below) / rowPx - EDGE_SLACK
        if (out <= 0f) return 0f
        return way * lerp(EDGE_SLOW_ROWS_PER_SECOND, EDGE_FAST_ROWS_PER_SECOND, (out / (1f - EDGE_SLACK)).coerceAtMost(1f))
    }
    /** Puts the row under the finger, or at the edge of the list the finger is past, so it never leaves the screen. */
    fun follow() {
        // A row picked up half out of view stays where it was.
        val top = (grabbedAt + travel).coerceIn(reach())
        offset = top - grabbedAt + scrolledBy
    }
    /** While the row is held past an edge the list scrolls under it, faster further out, until it ends. */
    fun scrollAtEdge() {
        if (edgeScroll?.isActive == true || edgeSpeed() == 0f) return
        edgeScroll = scope.launch {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val speed = edgeSpeed()
                if (speed == 0f) break
                val wanted = speed * rowPx * (now - last) / 1_000_000_000f
                last = now
                val scrolled = state.scrollBy(wanted)
                // The row stays at the edge, so it passes the rows the list brings in.
                if (dragging != null) {
                    scrolledBy += scrolled
                    follow()
                }
                if (scrolled == 0f) break
            }
        }
    }
    val moving = dragging != null || settling != null
    NotaeCard(modifier.fillMaxSize()) {
        // A lazy list keeps its first row by key, so a dropped first row would scroll the list after it; the drop keeps
        // the list where it is instead.
        if (settling != null && order != orderAtDrop) {
            state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
        LazyColumn(
            Modifier.testTag(REORDER_TAG).fillMaxSize().padding(vertical = 8.dp).padding(start = 8.dp, end = if (phone) 12.dp else 8.dp),
            state = state,
            // A phone's floating Add button covers the foot of the list: the last rows scroll up clear of it.
            contentPadding = PaddingValues(bottom = if (phone) FAB_CLEARANCE else 0.dp),
        ) {
            itemsIndexed(entries, key = { _, entry -> entry.key() }) { index, entry ->
                val key = entry.key()
                val dragged = dragging == key
                // Glides into the room it makes. The new order puts the row there itself: what is left of the glide then
                // goes on from where the row is, instead of being cut to a jump.
                val roomFor = room(index)
                // A row scrolled into view mid-drag starts where it belongs.
                val shift = remember { Animatable(roomFor) }
                // The room the row was making when the order arrived, which its new place has taken up.
                var made by remember { mutableFloatStateOf(roomFor) }
                LaunchedEffect(roomFor, landed) {
                    if (landed) {
                        shift.snapTo(shift.value - made)
                        made = 0f
                    } else {
                        made = roomFor
                    }
                    shift.animateTo(roomFor, NotaeMotion.medium())
                }
                val lifted = dragged || settling == key
                // The list may scroll the moving row's own place away: it stays composed, and so does its gesture.
                val pinnable = LocalPinnableContainer.current
                DisposableEffect(lifted, pinnable) {
                    val pin = if (lifted) pinnable?.pin() else null
                    onDispose { pin?.release() }
                }
                // The drag, from the handle at once or from the row after a long press.
                val start = {
                    glide?.cancel()
                    settling = null
                    dragging = key
                    offset = 0f
                    travel = 0f
                    scrolledBy = 0f
                    grabbedAt = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset?.toFloat() ?: 0f
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
                val move = { amount: Float ->
                    val rows = (offset / rowPx).roundToInt()
                    travel += amount
                    follow()
                    scrollAtEdge()
                    if ((offset / rowPx).roundToInt() != rows) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                }
                val end = {
                    // The entries are all the set's items, so the list index is the core's place.
                    val from = current.indexOfFirst { it.key() == key }
                    val to = (from + (offset / rowPx).roundToInt()).coerceIn(0, current.lastIndex)
                    val itemId = entry.itemId()
                    dragging = null
                    haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                    if (from >= 0 && to != from && itemId != null) {
                        settling = key
                        orderAtDrop = current.map { it.key() }
                        act(Action.MoveSetItemTo(itemId, to.toUInt()))
                        // Glide onto the whole row it lands on, so the new order arrives without a jump.
                        dropTarget = (to - from) * rowPx
                        glide = scope.launch {
                            animate(offset, dropTarget, animationSpec = NotaeMotion.short()) { value, _ -> offset = value }
                            // The order came while it glided: the row is on its slot now.
                            if (current.map { it.key() } != orderAtDrop) {
                                settling = null
                                offset = 0f
                            }
                        }
                    } else {
                        offset = 0f
                    }
                }
                val cancel = {
                    dragging = null
                    offset = 0f
                }
                // Keyed on the item only, so a snapshot arriving mid-drag (a banner, say) does not cancel the gesture.
                val handle: Modifier.() -> Modifier = {
                    pointerInput(key) {
                        detectVerticalDragGestures(onDragStart = { start() }, onDragEnd = { end() }, onDragCancel = { cancel() }) { change, amount ->
                            change.consume()
                            move(amount)
                        }
                    }
                }
                val longPress: Modifier.() -> Modifier = {
                    pointerInput(key) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            start()
                            val dropped = verticalDrag(held.id) { change ->
                                move(change.positionChange().y)
                                change.consume()
                            }
                            // The lift ends a drag, not a tap: the row's click must not open the score.
                            currentEvent.changes.forEach { it.consume() }
                            if (dropped) end() else cancel()
                        }
                    }
                }
                // The row under the finger, or held after its drop, places itself; the others glide to their places.
                // The frame the order arrives on, every row shows where it was: one that had made its room does not move again.
                val placed = Modifier
                    // Not while a row moves: the rows make room themselves, and it would hold a row the new order puts above
                    // the window at the top edge, over the first one.
                    .then(if (moving) Modifier else Modifier.animateItem(placementSpec = NotaeMotion.medium()))
                    .zIndex(if (lifted) 1f else 0f)
                    .layout { measurable, constraints ->
                        val row = measurable.measure(constraints)
                        layout(row.width, row.height) {
                            // Where the list puts the row, which is not its place once that is scrolled out of view: the
                            // list then keeps it somewhere beside the rows on screen (#253).
                            val laidAt = if (lifted) coordinates?.positionInParent()?.y ?: 0f else 0f
                            row.placeWithLayer(0, 0) {
                                translationY = when {
                                    // Placed on its new slot once the order arrives, it glides on from where it is.
                                    settling == key && landed -> offset - dropTarget
                                    dragging == key || settling == key -> grabbedAt + offset - scrolledBy - laidAt
                                    landed -> shift.value - made
                                    else -> shift.value
                                }
                            }
                        }
                    }
                if (pressRows) {
                    DragSetRow(entry, index == 0, index == entries.lastIndex, onAction, longPress, onOpen, onMore, onNoteMore, dragged, numbered = !phone, menu = menu, modifier = placed)
                    return@itemsIndexed
                }
                ReorderRow(
                    entry,
                    first = index == 0,
                    last = index == entries.lastIndex,
                    onAction = onAction,
                    onRemove = { it, focused ->
                        if (focused) focusRemoveOn = (entries.getOrNull(index + 1) ?: entries.getOrNull(index - 1))?.key()
                        act(Action.RemoveSetItem(it))
                    },
                    focusRemove = focusRemoveOn == key,
                    onRemoveFocused = { focusRemoveOn = null },
                    handle = handle,
                    dragged = dragged,
                    modifier = placed,
                )
            }
        }
        // On a phone the thumb ends above the floating button.
        ListScrollbar(
            state,
            Modifier.align(Alignment.TopEnd).padding(top = 8.dp, bottom = if (phone) FAB_CLEARANCE else 8.dp),
        )
    }
}

private enum class Arrow { UP, DOWN }

/** A piece's set item id (always there inside a set) or a note's. */
private fun SetEntry.itemId(): String? = when (this) {
    is SetEntry.Piece -> row.itemId
    is SetEntry.Note -> itemId
}

/**
 * One item in reorder mode: handle, position, then a piece's page, title and subtitle or a note's glyph and text on the
 * note tint, then up, down and remove. A note is named by its text in the controls' labels, as a piece by its title.
 */
@Composable
private fun ReorderRow(
    entry: SetEntry,
    first: Boolean,
    last: Boolean,
    onAction: (Action) -> Unit,
    onRemove: (itemId: String, focused: Boolean) -> Unit,
    focusRemove: Boolean,
    onRemoveFocused: () -> Unit,
    handle: Modifier.() -> Modifier,
    dragged: Boolean,
    modifier: Modifier = Modifier,
) {
    val c = NotaeTheme.colors
    val itemId = entry.itemId() ?: return
    val (title, position) = when (entry) {
        is SetEntry.Piece -> entry.row.title to entry.row.position
        is SetEntry.Note -> noteName(entry.text) to entry.position
    }
    val up = remember { FocusRequester() }
    val down = remember { FocusRequester() }
    val moveUp = stringResource(R.string.set_move_up, title)
    val moveDown = stringResource(R.string.set_move_down, title)
    val remove = remember { FocusRequester() }
    var removeFocused by remember { mutableStateOf(false) }
    // The arrow that has the keyboard focus. A move that disables it (the row reached an end) hands the focus to the
    // row's other arrow, or to remove when both are disabled, instead of letting it fall back to the screen.
    var arrow by remember { mutableStateOf<Arrow?>(null) }
    val firstNow by rememberUpdatedState(first)
    val lastNow by rememberUpdatedState(last)
    LaunchedEffect(first, last) {
        val lost = (arrow == Arrow.UP && first) || (arrow == Arrow.DOWN && last)
        if (lost) {
            arrow = null
            when {
                !first -> up.requestFocus()
                !last -> down.requestFocus()
                else -> remove.requestFocus()
            }
        }
    }
    LaunchedEffect(focusRemove) {
        if (focusRemove) {
            remove.requestFocus()
            onRemoveFocused()
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .clip(RoundedCornerShape(18.dp))
            .background(
                when {
                    dragged -> c.accentSoft
                    entry is SetEntry.Note -> c.note
                    else -> Color.Transparent
                },
            )
            .padding(end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val drag = stringResource(R.string.set_drag, title)
        Box(Modifier.handle().size(48.dp).semantics { contentDescription = drag }, Alignment.Center) {
            Icon(painterResource(R.drawable.ic_grip_vertical), null, Modifier.size(24.dp), tint = c.muted)
        }
        position?.let { PositionBadge(it) }
        when (entry) {
            is SetEntry.Piece -> {
                val row = entry.row
                PagePreview(row.thumbnail, Modifier.size(44.dp, 58.dp), radius = 6.dp)
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val label = (position?.let { "$it. " } ?: "") + title
                    ScoreTitle(row, highlighted = false, textModifier = Modifier.semantics { contentDescription = label })
                    ScoreSubtitle(row, 14)
                }
            }
            is SetEntry.Note -> {
                NoteTile(44.dp, 58.dp)
                val label = noteLabel(entry)
                NoteText(entry.text, Modifier.weight(1f).clearAndSetSemantics { contentDescription = label })
            }
        }
        IconButton(
            moveUp,
            painterResource(R.drawable.ic_arrow_up),
            { onAction(Action.MoveSetItem(itemId, -1)) },
            Modifier.focusRequester(up).onFocusChanged {
                if (it.isFocused) arrow = Arrow.UP else if (arrow == Arrow.UP && !firstNow) arrow = null
            },
            enabled = !first,
        )
        IconButton(
            moveDown,
            painterResource(R.drawable.ic_arrow_down),
            { onAction(Action.MoveSetItem(itemId, 1)) },
            Modifier.focusRequester(down).onFocusChanged {
                if (it.isFocused) arrow = Arrow.DOWN else if (arrow == Arrow.DOWN && !lastNow) arrow = null
            },
            enabled = !last,
        )
        IconButton(
            stringResource(R.string.picker_remove, title),
            painterResource(R.drawable.ic_delete),
            { onRemove(itemId, removeFocused) },
            Modifier.focusRequester(remove).onFocusChanged { removeFocused = it.isFocused },
        )
    }
}

/**
 * A set's row: the handle, on a tablet the item's place in the set ([numbered]), a small cover (or a note's glyph), the
 * title and its number (or the note's text), and the ⋮. A piece opens on a tap; a long press anywhere on the row, its handle too, drags it ([longPress]). TalkBack moves the row up and down with its actions. The score just opened is on accent-soft with its chip, so
 * the place in the set is easy to find again.
 */
@Composable
private fun DragSetRow(
    entry: SetEntry,
    first: Boolean,
    last: Boolean,
    onAction: (Action) -> Unit,
    longPress: Modifier.() -> Modifier,
    onOpen: (com.c2yz.notae.core.Row) -> Unit,
    onMore: (com.c2yz.notae.core.Row) -> Unit,
    onNoteMore: (SetEntry.Note) -> Unit,
    dragged: Boolean,
    numbered: Boolean,
    menu: @Composable (com.c2yz.notae.core.Row) -> Unit,
    modifier: Modifier,
) {
    val c = NotaeTheme.colors
    val itemId = entry.itemId() ?: return
    val title = when (entry) {
        is SetEntry.Piece -> entry.row.title
        is SetEntry.Note -> noteName(entry.text)
    }
    val moveUp = stringResource(R.string.set_move_up, title)
    val moveDown = stringResource(R.string.set_move_down, title)
    val moves = listOfNotNull(
        CustomAccessibilityAction(moveUp) { true.also { onAction(Action.MoveSetItem(itemId, -1)) } }.takeIf { !first },
        CustomAccessibilityAction(moveDown) { true.also { onAction(Action.MoveSetItem(itemId, 1)) } }.takeIf { !last },
    )
    val opens = stringResource(R.string.score_opens)
    val justOpened = entry is SetEntry.Piece && entry.row.justOpened
    Row(
        modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .clip(RoundedCornerShape(18.dp))
            .background(
                when {
                    dragged -> c.accentSoft
                    entry is SetEntry.Note -> c.note
                    else -> Color.Transparent
                },
            )
            .then(
                if (entry is SetEntry.Piece) {
                    Modifier.clickable(enabled = !entry.row.missing, onClickLabel = opens, role = Role.Button) { onOpen(entry.row) }
                        .semantics { customActions = moves }
                } else {
                    Modifier
                },
            )
            .longPress(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val drag = stringResource(R.string.set_drag, title)
        Box(Modifier.size(48.dp).semantics { contentDescription = drag }, Alignment.Center) {
            Icon(painterResource(R.drawable.ic_grip_vertical), null, Modifier.size(24.dp), tint = c.muted)
        }
        if (numbered) {
            when (entry) {
                is SetEntry.Piece -> entry.row.position
                is SetEntry.Note -> entry.position
            }?.let { PositionBadge(it, Modifier.clearAndSetSemantics { }) }
        }
        when (entry) {
            is SetEntry.Piece -> {
                val row = entry.row
                PagePreview(row.thumbnail, Modifier.size(36.dp, 48.dp), radius = 4.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    val placed = (row.position?.let { "$it. " } ?: "") + title
                    val name = if (row.favorite) stringResource(R.string.score_label_favorite, placed) else placed
                    val label = if (justOpened) stringResource(R.string.score_label_just_opened, name) else name
                    ScoreTitle(row, highlighted = false, textModifier = Modifier.semantics { contentDescription = label })
                    ScoreSubtitle(row, 14, justOpened = justOpened && !numbered)
                }
                // A phone's row has the clock under the title instead: the chip would cut the title short (#234).
                if (justOpened && numbered) JustOpenedChip()
                if (row.favorite) FavoriteBadge()
                Box {
                    MoreActions(title, { onMore(row) })
                    menu(row)
                }
            }
            is SetEntry.Note -> {
                NoteTile(36.dp, 48.dp)
                val label = noteLabel(entry)
                NoteText(entry.text, Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = label
                    customActions = moves
                })
                MoreActions(title, { onNoteMore(entry) })
            }
        }
    }
}
