package com.c2yz.notae.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val SCROLL_BUBBLE_TAG = "scroll-bubble"

/** How long the thumb stays after the content stops scrolling, before it fades. */
private const val HIDE_DELAY_MILLIS = 1_000L

/** An offset in pixels into the last item that is taller than any; the list stops at its end. */
internal const val PAST_THE_END = 1_000_000

/** The scrollbar's label: the library section at the top of the window and a score number there, either of which can be missing. */
data class ScrollLabel(val section: String?, val number: String?) {
    val text: String get() = listOfNotNull(section, number).joinToString(" · ")
}

/**
 * 0.3.0's `Scrollbar` for a lazy list: a thin thumb on the right edge of a 48 dp track that shows while the content
 * scrolls or the thumb is dragged and fades about a second later. Dragging it scrolls to the matching item
 * ([onScrollTo]). Positions are in items: [first] visible of [total], [visible] on screen, and how much of the first
 * is [scrolled] away (0 to 1, read as the thumb is placed), so the thumb follows the scroll smoothly rather than item by
 * item. A [label] for the first visible item shows in a bubble beside the thumb while it is dragged, and TalkBack reads
 * it as the thumb's state.
 */
@Composable
fun Scrollbar(
    first: Int,
    visible: Int,
    total: Int,
    scrolling: Boolean,
    onScrollTo: suspend (item: Int, offset: Int) -> Unit,
    modifier: Modifier = Modifier,
    label: ((first: Int) -> ScrollLabel?)? = null,
    scrolled: () -> Float = { 0f },
) {
    if (total <= visible || visible <= 0) return
    val scope = rememberCoroutineScope()
    val range = total - visible
    val currentVisible by rememberUpdatedState(visible)
    val currentTotal by rememberUpdatedState(total)
    // Held through a drag: the items on screen vary in number, and a range following them would shake the list. The
    // total is not held: rows may arrive meanwhile.
    var dragVisible by remember { mutableIntStateOf(0) }
    var dragged by remember { mutableFloatStateOf(0f) }
    Scrollbar(
        extent = visible.toFloat() / total,
        position = { ((first + scrolled()) / range).coerceIn(0f, 1f) },
        first = first,
        scrolling = scrolling,
        onDragStart = { dragVisible = currentVisible },
        onDrag = { fraction ->
            // At the end the range is exact, so the way back up starts where the list stands.
            if (dragged == 1f) dragVisible = currentVisible
            dragged = fraction
            // Items partly on screen count as visible, so the range can fall short of the end: go to the last item's foot.
            val end = fraction == 1f
            val item = if (end) currentTotal - 1 else (fraction * (currentTotal - dragVisible).coerceAtLeast(0)).roundToInt()
            scope.launch { onScrollTo(item, if (end) PAST_THE_END else 0) }
        },
        modifier = modifier,
        label = label,
    )
}

/**
 * The thumb itself, for any scrolling content: [extent] is how much of the content the window shows (0 to 1, the
 * thumb's share of the track), [position] how far it is scrolled (0 to 1, read as the thumb is placed, so the thumb
 * follows every frame without composing again). [first] is the first item on screen, for the [label]; a change keeps
 * the thumb shown. A drag reports where the finger holds the thumb, as a fraction of the track ([onDrag]).
 */
@Composable
internal fun Scrollbar(
    extent: Float,
    position: () -> Float,
    first: Int,
    scrolling: Boolean,
    onDragStart: () -> Unit,
    onDrag: (fraction: Float) -> Unit,
    modifier: Modifier = Modifier,
    label: ((first: Int) -> ScrollLabel?)? = null,
) {
    val c = NotaeTheme.colors
    var dragging by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    LaunchedEffect(scrolling, dragging, first) {
        if (scrolling || dragging) {
            active = true
        } else if (active) {
            delay(HIDE_DELAY_MILLIS)
            active = false
        }
    }
    val shown = active || dragging
    val name = stringResource(R.string.scroll_position)
    val shownLabel = label?.invoke(first)
    val text = shownLabel?.text
    val currentPosition by rememberUpdatedState(position)
    // In whole percents, so TalkBack's state does not compose the thumb again on every frame of a scroll.
    val percent by remember { derivedStateOf { (currentPosition() * 100).roundToInt() } }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    // As wide as the content, so the label's bubble knows its room; only the thumb takes touches.
    BoxWithConstraints(modifier.fillMaxSize()) {
        val thumb = (maxHeight * extent.coerceIn(0f, 1f)).coerceAtLeast(48.dp).coerceAtMost(maxHeight)
        val travel = maxHeight - thumb
        val travelPx = with(LocalDensity.current) { travel.toPx() }
        val currentTravelPx by rememberUpdatedState(travelPx)
        // Where the finger holds the thumb, as a fraction of the track: pixels would lose the end as the thumb's height changes.
        var dragged by remember { mutableFloatStateOf(0f) }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (travelPx * currentPosition().coerceIn(0f, 1f)).roundToInt()) }
                .width(48.dp)
                .height(thumb)
                // Hidden, the thumb takes no touches, so the ⋮ buttons beneath it stay tappable (0.3.0's `enabled: root.shown`).
                .then(
                    if (shown && travelPx > 0f) {
                        // Not keyed by the travel or the range: both change with the items on screen, and a restart would drop the drag.
                        Modifier.pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    dragging = true
                                    dragged = currentPosition().coerceIn(0f, 1f)
                                    currentOnDragStart()
                                },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                            ) { change, delta ->
                                change.consume()
                                dragged = (dragged + delta / currentTravelPx).coerceIn(0f, 1f)
                                currentOnDrag(dragged)
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            // TalkBack's thumb is only the line's 12 dp at the end, so touch exploration reaches the rows' ⋮ beside it.
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .width(12.dp)
                    .fillMaxHeight()
                    .semantics {
                        contentDescription = name
                        if (text != null) stateDescription = text
                        progressBarRangeInfo = ProgressBarRangeInfo(percent / 100f, 0f..1f)
                    },
            )
            val width by animateDpAsState(if (dragging) 8.dp else 4.dp, tween(Tokens.motionShortMillis), label = "thumb width")
            val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(Tokens.motionShortMillis), label = "thumb fade")
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 4.dp, top = 6.dp, bottom = 6.dp)
                    .width(width)
                    .fillMaxHeight()
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(if (dragging) c.accent else c.muted),
            )
        }
        if (dragging && shownLabel != null) {
            ScrollBubble(
                shownLabel,
                // Outside the track, clear of the thumb and the finger on it, centred on the thumb within the track's height.
                Modifier.align(Alignment.TopEnd).layout { measurable, constraints ->
                    val track = 48.dp.roundToPx()
                    val bubble = measurable.measure(Constraints(maxWidth = maxOf(0, constraints.maxWidth - track - 8.dp.roundToPx())))
                    val centred = travelPx * currentPosition().coerceIn(0f, 1f) + (thumb.toPx() - bubble.height) / 2
                    layout(0, 0) { bubble.place(-track - bubble.width, centred.roundToInt().coerceIn(0, maxOf(0, constraints.maxHeight - bubble.height))) }
                },
            )
        }
    }
}

/**
 * The dragged thumb's label on an accent pill: a long section name is cut short, its number never. It takes no
 * touches, and TalkBack reads the thumb's state instead.
 */
@Composable
private fun ScrollBubble(label: ScrollLabel, modifier: Modifier) {
    val c = NotaeTheme.colors
    Row(
        modifier.testTag(SCROLL_BUBBLE_TAG).clip(CircleShape).background(c.accent).padding(horizontal = 20.dp, vertical = 10.dp).clearAndSetSemantics { },
    ) {
        val section = label.section
        if (section != null) {
            var line by remember { mutableStateOf<TextLayoutResult?>(null) }
            Text(
                section,
                // A shortened name is laid out as wide as its room, not its letters: without the rest, the number follows it.
                Modifier.weight(1f, fill = false).layout { measurable, constraints ->
                    val text = measurable.measure(constraints)
                    layout(line?.let { ceil(it.getLineRight(0)).toInt().coerceAtMost(text.width) } ?: text.width, text.height) { text.place(0, 0) }
                },
                color = c.onAccent,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { line = it },
            )
        }
        if (label.number != null) {
            Text(if (section != null) " · ${label.number}" else label.number, color = c.onAccent, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
