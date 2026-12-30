package com.c2yz.notae.ui.library

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A finger holding a tile this near the grid's top or bottom scrolls it: slowly at first, faster nearer the edge. */
private val EDGE = 72.dp
private val EDGE_SLOW = 100.dp
private val EDGE_FAST = 900.dp

/** How much larger a held tile is. */
private const val HELD_SCALE = 1.04f

/** A finger that moved less than this only held its tile. */
private val STILL = 8.dp

/** How long a dropped tile waits in its new place for the core to put it there, before it goes back. */
private const val ANSWER_MS = 1_000L

/**
 * Ordering an open set in its own grid (#263): a held tile lifts and follows the finger, the others make room for it at
 * the place it is nearest to, and the drop sends one [Action.MoveSetItemTo]. The grid shows [arranged] until the core's
 * new order arrives, so nothing moves twice.
 */
internal class SetGridDrag(private val state: LazyGridState, private val scope: CoroutineScope, private val haptics: HapticFeedback, private val density: Density) {
    /** The tiles' keys as the core has them, in groups a tile does not leave (a set's items are one). */
    var groups: List<List<String>> = emptyList()

    /** A tile was dropped on another place, its index within its group. */
    var onDrop: (key: String, index: Int) -> Unit = { _, _ -> }

    /** A tile was held and let go without moving. */
    var onHeld: (key: String) -> Unit = {}

    /** The order on screen, by key, while it is not the core's. */
    private var order by mutableStateOf<List<String>?>(null)

    /** The tile in the hand, or gliding to its place after the drop. */
    var held by mutableStateOf<String?>(null)
        private set
    private var inHand by mutableStateOf(false)
    private var finger by mutableStateOf(Offset.Zero)

    /** Where in the tile the finger holds it, and where it took it. */
    private var grab = Offset.Zero
    private var grabbedAt = Offset.Zero

    /** How far from its place the drop left the tile, and how much of that is left to glide. */
    private var dropped = Offset.Zero
    private var left by mutableFloatStateOf(0f)
    private var lift by mutableFloatStateOf(0f)
    private var glide: Job? = null
    private var edgeScroll: Job? = null

    /** [entries] in the order on screen, each numbered by its place there. */
    fun arranged(entries: List<SetEntry>): List<SetEntry> {
        val keys = order ?: return entries
        val byKey = entries.associateBy { it.key() }
        // Pieces came or went meanwhile: the core's order stands.
        if (keys.size != entries.size || !byKey.keys.containsAll(keys)) return entries
        return keys.mapIndexedNotNull { index, key ->
            val position = (index + 1).toUInt()
            when (val entry = byKey[key]) {
                is SetEntry.Piece -> SetEntry.Piece(entry.row.copy(position = position))
                is SetEntry.Note -> entry.copy(position = position)
                null -> null
            }
        }
    }

    /** [items] in the order on screen. */
    fun <T> inOrder(items: List<T>, key: (T) -> String): List<T> {
        val places = order?.withIndex()?.associate { (index, held) -> held to index } ?: return items
        if (items.any { key(it) !in places }) return items
        return items.sortedBy { places.getValue(key(it)) }
    }

    /** The core's order came, [keys]: it takes over from the one on screen once they agree, or when it does not in time. */
    suspend fun settle(keys: List<String>) {
        if (inHand || order == null) return
        if (keys != order) delay(ANSWER_MS)
        order = null
    }

    val settling: Boolean get() = !inHand && order != null

    private fun slot(key: String?): LazyGridItemInfo? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** The held tile's top left corner: under the finger, but never past the grid's top or foot. */
    private fun corner(size: Int): Offset {
        val info = state.layoutInfo
        val top = info.viewportStartOffset.toFloat()
        val foot = maxOf(top, (info.viewportEndOffset - size).toFloat())
        // One held where an edge cuts it off stays where it was.
        val from = grabbedAt.y - grab.y
        val at = finger - grab
        return Offset(at.x, at.y.coerceIn(minOf(top, from), maxOf(foot, from)))
    }

    /** How far the held tile is from its place in the grid. */
    fun offset(): Offset {
        if (!inHand) return dropped * left
        val slot = slot(held) ?: return Offset.Zero
        return corner(slot.size.height) - slot.offset.toOffset()
    }

    fun lift(): Float = lift

    /** Lifts the tile at [position] (in the grid's own pixels); false where there is none. */
    fun start(position: Offset): Boolean {
        val at = position + Offset(0f, state.layoutInfo.viewportStartOffset.toFloat())
        val tile = state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            at.x >= item.offset.x && at.x < item.offset.x + item.size.width && at.y >= item.offset.y && at.y < item.offset.y + item.size.height
        } ?: return false
        val key = (tile.key as? String)?.takeIf { key -> groups.any { key in it } } ?: return false
        glide?.cancel()
        grab = at - tile.offset.toOffset()
        grabbedAt = at
        finger = at
        held = key
        inHand = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        glide = scope.launch { animate(lift, 1f, animationSpec = NotaeMotion.short()) { value, _ -> lift = value } }
        return true
    }

    fun move(position: Offset) {
        finger = position + Offset(0f, state.layoutInfo.viewportStartOffset.toFloat())
        makeRoom()
        scrollAtEdge()
    }

    /** Puts the held tile's place where it is nearest to. */
    private fun makeRoom() {
        val info = state.layoutInfo
        val size = slot(held)?.size ?: return
        val corner = corner(size.height)
        val group = groups.firstOrNull { held in it } ?: return
        // Every tile is the same size, so the nearest corner is the nearest tile.
        val over = info.visibleItemsInfo.filter { it.key in group }.minByOrNull { (it.offset.toOffset() - corner).getDistanceSquared() } ?: return
        val keys = order ?: groups.flatten()
        val from = keys.indexOf(held)
        val to = keys.indexOf(over.key)
        if (from < 0 || to < 0 || to == from) return
        order = keys.toMutableList().apply { add(to, removeAt(from)) }
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }

    /** Pixels a second: up (negative) or down, near an edge the finger has moved towards. */
    private fun edgeSpeed(): Float = with(density) {
        if (!inHand) return 0f
        val info = state.layoutInfo
        val down = finger.y > grabbedAt.y
        val away = if (down) info.viewportEndOffset - finger.y else finger.y - info.viewportStartOffset
        if (away >= EDGE.toPx()) return 0f
        val speed = lerp(EDGE_FAST.toPx(), EDGE_SLOW.toPx(), (away / EDGE.toPx()).coerceAtLeast(0f))
        if (down) speed else -speed
    }

    private fun scrollAtEdge() {
        if (edgeScroll?.isActive == true || edgeSpeed() == 0f) return
        edgeScroll = scope.launch {
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val speed = edgeSpeed()
                val wanted = speed * (now - last) / 1_000_000_000f
                last = now
                if (speed == 0f || state.scrollBy(wanted) == 0f) break
                makeRoom()
            }
        }
    }

    /** Lets the tile go: it glides onto its place, which the core hears about if it is a new one. */
    fun drop() {
        val key = held ?: return
        val still = (finger - grabbedAt).getDistance() < with(density) { STILL.toPx() }
        letGo()
        haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
        val group = groups.firstOrNull { key in it }.orEmpty()
        val from = group.indexOf(key)
        val to = order?.filter { it in group }?.indexOf(key) ?: from
        if (to >= 0 && to != from) {
            onDrop(key, to)
        } else {
            order = null
            if (still) onHeld(key)
        }
    }

    /** The gesture was taken away: everything goes back. */
    fun cancel() {
        letGo()
        order = null
    }

    private fun letGo() {
        dropped = offset()
        left = 1f
        inHand = false
        glide?.cancel()
        glide = scope.launch {
            val lifted = lift
            animate(1f, 0f, animationSpec = NotaeMotion.short()) { value, _ ->
                left = value
                lift = lifted * value
            }
            held = null
        }
    }
}

/** A piece's set item id (always there inside a set) or a note's. */
private fun SetEntry.itemId(): String? = when (this) {
    is SetEntry.Piece -> row.itemId
    is SetEntry.Note -> itemId
}

@Composable
internal fun rememberSetGridDrag(state: LazyGridState, entries: List<SetEntry>, onAction: (Action) -> Unit): SetGridDrag =
    rememberSetGridDrag(state, listOf(entries.map { it.key() }), { key, index ->
        entries.firstOrNull { it.key() == key }?.itemId()?.let { onAction(Action.MoveSetItemTo(it, index.toUInt())) }
    })

/** The drag of a grid whose tiles have the keys of [groups]; a drop tells [onDrop] the tile's new place in its group. */
@Composable
internal fun rememberSetGridDrag(
    state: LazyGridState,
    groups: List<List<String>>,
    onDrop: (key: String, index: Int) -> Unit,
    onHeld: (key: String) -> Unit = {},
): SetGridDrag {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val drag = remember(state, haptics, density) { SetGridDrag(state, scope, haptics, density) }
    SideEffect {
        drag.groups = groups
        drag.onDrop = onDrop
        drag.onHeld = onHeld
    }
    val keys = groups.flatten()
    LaunchedEffect(drag, keys, drag.settling) { drag.settle(keys) }
    return drag
}

/**
 * A lazy grid keeps its first tile by key, and would scroll after one that moves: a set in another order ([keys]) stays
 * where it is instead. Asked for as the new order is composed; any sooner, and a layout of the old one would undo it.
 */
@Composable
internal fun StayInPlace(state: LazyGridState, keys: List<String>) {
    var last by remember(state) { mutableStateOf(keys) }
    if (last == keys) return
    if (last.size == keys.size) Snapshot.withoutReadObservation { state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) }
    last = keys
}

/** The grid's side of the drag: a long press takes the tile under it, and the finger is the tile's until it lifts. */
internal fun Modifier.setGridDrag(drag: SetGridDrag): Modifier = pointerInput(drag) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!drag.start(hold.position)) return@awaitEachGesture
        var dropped = false
        try {
            while (true) {
                // Before the tile and the grid see it: the lift is no tap on the score, and the drag is no scroll.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                val taken = change == null || change.isConsumed
                event.changes.forEach { it.consume() }
                if (change == null || taken) break
                if (!change.pressed) {
                    dropped = true
                    break
                }
                drag.move(change.position)
            }
        } finally {
            if (dropped) drag.drop() else drag.cancel()
        }
    }
}

/** The held tile [key]: lifted over the others, a little larger, and where the finger has it. */
@Composable
internal fun Modifier.heldTile(drag: SetGridDrag, key: String): Modifier {
    if (drag.held != key) return this
    val shape = RoundedCornerShape(20.dp)
    return zIndex(1f)
        .graphicsLayer {
            val offset = drag.offset()
            translationX = offset.x
            translationY = offset.y
            val scale = lerp(1f, HELD_SCALE, drag.lift())
            scaleX = scale
            scaleY = scale
        }
        .shadow(8.dp, shape)
        .background(NotaeTheme.colors.accentSoft, shape)
}

/** TalkBack's way to move the set's [entry] one place, at [index] of [count]. */
@Composable
internal fun setMoves(entry: SetEntry, index: Int, count: Int, onAction: (Action) -> Unit): List<CustomAccessibilityAction> {
    val itemId = entry.itemId() ?: return emptyList()
    val title = when (entry) {
        is SetEntry.Piece -> entry.row.title
        is SetEntry.Note -> noteName(entry.text)
    }
    return moveActions(title, index, count) { onAction(Action.MoveSetItem(itemId, it)) }
}

/** TalkBack's way to [move] the tile named [title] one place, at [index] of [count]. */
@Composable
internal fun moveActions(title: String, index: Int, count: Int, move: (delta: Int) -> Unit): List<CustomAccessibilityAction> = listOfNotNull(
    CustomAccessibilityAction(stringResource(R.string.set_move_up, title)) { true.also { move(-1) } }.takeIf { index > 0 },
    CustomAccessibilityAction(stringResource(R.string.set_move_down, title)) { true.also { move(1) } }.takeIf { index < count - 1 },
)

/** A keyboard's: Ctrl and an arrow move the focused [entry] one place. */
internal fun Modifier.setMoveKeys(entry: SetEntry, onAction: (Action) -> Unit): Modifier =
    entry.itemId()?.let { itemId -> moveKeys { onAction(Action.MoveSetItem(itemId, it)) } } ?: this

internal fun Modifier.moveKeys(move: (delta: Int) -> Unit): Modifier = onKeyEvent { event ->
    val delta = when (event.key) {
        Key.DirectionLeft -> -1
        Key.DirectionRight -> 1
        else -> 0
    }
    if (delta == 0 || !event.isCtrlPressed || event.type != KeyEventType.KeyDown) return@onKeyEvent false
    move(delta)
    true
}
