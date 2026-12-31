package com.c2yz.notae.ui.viewer

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.Alignment
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.c2yz.notae.R
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.platform.PageSource
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val PAGE_GAP = 8.dp

/**
 * The widest a column of lines drawn at one width only (before widths) gets: wider, the notes are larger than print
 * needs and fewer fit.
 */
private val LINES_MAX_WIDTH = 900.dp

/** The part of the window a turn scrolls lines of music by; the rest stays, so a line cut at the edge shows whole. */
private const val LINES_TURN = 0.85f

/** The share of a window each side takes for a tap that turns: less on a phone, where a thumb rests there. */
private const val EDGE = 1 / 3f
private const val COMPACT_EDGE = 1 / 6f
private val COMPACT_WIDTH = 600.dp

/** What an arrow key up or down scrolls pages one under another, or lines, by. */
private val KEY_STEP = 40.dp

/**
 * The keys of a [PageArea]: what it does with a key wherever the focus is, so a screen can hand on the keys that a
 * button with the focus leaves alone, and give the pages the focus back.
 */
class PageKeys {
    internal val focus = FocusRequester()
    internal var answer: (KeyEvent) -> Boolean = { false }
    internal var shown = false

    /** A tap on either side turns; off, a tap anywhere is one in the middle. */
    var edgeTaps = true

    /** Moves the pages for a key pressed, as they would with the focus; false for a key that is not theirs. */
    fun handle(event: KeyEvent): Boolean = event.type == KeyEventType.KeyDown && answer(event)

    /** Gives the focus to the pages on screen, if any. */
    fun focusPages() {
        if (shown) focus.requestFocus()
    }
}

/**
 * The score's pages in [look]: turned a row at a time (one page or a pair) or, when [ViewLook.scroll], one row under
 * another. [page] is the page being read and [onPage] reports a new one: the first of a row turned to, while the row on
 * screen holding [page] keeps it. A tap on the outer third of either side (a sixth on a phone, nowhere without
 * [PageKeys.edgeTaps]) turns as the finger lifts, animated; a tap in the middle calls [onToggleBars]. Turned a row at a time, the arrow keys, Page Up/Down and Space (with Shift,
 * back) turn and Home and End go to the first and last rows; one under another, Up and Down scroll [KEY_STEP], Page
 * Up/Down and Space most of a window, Home and End to either end, and Left and Right turn. [keys] answers them. Two
 * fingers zoom anywhere ([pinchZoom]) on top of the chosen scale, from half the fit to four times the printed size, and
 * a double tap in the middle returns to it. [overlay] draws over each page, sized to it. A turn past the last page, or
 * before the first, calls [onBeyond] with 1 or -1 instead, and so does a swipe past them when the pages are turned a row
 * at a time. Lines of music ([ViewLook.lines]) are one sheet: no gaps, in the app's colours ([inkFilter]), the width
 * [ViewLook.lineDp] for a drawing of a width, else of the area or at most [LINES_MAX_WIDTH], and a turn scrolls most of a
 * window.
 */
@Composable
fun PageArea(
    source: PageSource,
    look: ViewLook,
    page: Int,
    onPage: (Int) -> Unit,
    onToggleBars: () -> Unit,
    modifier: Modifier = Modifier,
    zoom: PageZoom = remember { PageZoom() },
    onBeyond: (Int) -> Unit = {},
    keys: PageKeys = remember { PageKeys() },
    overlay: @Composable (pageIndex: Int) -> Unit = {},
) {
    val rows = remember(source, look.twoPages) { rowsFor(source.pageCount, look.twoPages) }
    val focused = modifier.answering(keys)
    val reading by rememberUpdatedState(page)
    val report by rememberUpdatedState(onPage)
    val shown = remember(rows) { { first: Int -> if (reading !in rows[rowOf(first, rows)]) report(first) } }
    val beyond by rememberUpdatedState(onBeyond)
    // A new layout starts at the chosen scale from its first frame, on the row holding the page.
    val fresh = remember(look) {
        zoom.reset()
        look
    }
    key(fresh) {
        if (look.scroll) {
            ScrolledRows(source, rows, look, rowOf(page, rows), shown, onToggleBars, { beyond(it) }, focused, zoom, keys, overlay)
        } else {
            PagedRows(source, rows, look, rowOf(page, rows), shown, onToggleBars, { beyond(it) }, focused, zoom, keys, overlay)
        }
    }
}

/** The pages that [keys] move, focused as they come. */
@Composable
internal fun Modifier.answering(keys: PageKeys): Modifier {
    DisposableEffect(keys) {
        keys.shown = true
        onDispose {
            keys.shown = false
            keys.answer = { false }
        }
    }
    LaunchedEffect(Unit) { keys.focus.requestFocus() }
    return focusRequester(keys.focus).focusable().onKeyEvent(keys::handle)
}

/** 1 for Space, -1 for Shift+Space. */
private fun KeyEvent.spaceWay(): Int = if (isShiftPressed) -1 else 1

/**
 * Taps: the outer thirds call [turn] as soon as the finger lifts, the middle third [onToggleBars] once no second tap
 * follows, and a second tap in the middle [onDoubleTap]. A second tap outside it toggles the bars for the first and
 * turns. A tap another handler consumed (a drag, a pinch, a stroke) does nothing.
 */
private fun Modifier.pageTaps(keys: PageKeys, turn: (Int) -> Unit, onToggleBars: () -> Unit, onDoubleTap: () -> Unit): Modifier =
    pointerInput(Unit) {
        // -1 or 1 on the sides, 0 in the middle.
        val side = { x: Float ->
            val edge = size.width * if (size.width < COMPACT_WIDTH.toPx()) COMPACT_EDGE else EDGE
            if (!keys.edgeTaps) 0 else if (x < edge) -1 else if (x > size.width - edge) 1 else 0
        }
        awaitEachGesture {
            awaitFirstDown()
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            up.consume()
            val by = side(up.position.x)
            if (by != 0) {
                turn(by)
                return@awaitEachGesture
            }
            // Only the middle waits, to tell a double tap from a single one.
            val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
            val again = second?.let { waitForUpOrCancellation() }
            again?.consume()
            val next = again?.let { side(it.position.x) }
            if (next == 0) {
                onDoubleTap()
            } else {
                onToggleBars()
                next?.let(turn)
            }
        }
    }

/**
 * A swipe of one finger across a quarter of the width, mostly sideways, that starts where the pager has nowhere to
 * go: [ends] gives which way it cannot turn (-1 on the first row, 1 on the last, 0 for both on a single row, null
 * when it can turn both ways or swipes do not turn), and a swipe that way calls [beyond]. It only watches, after the
 * pager and the taps, and leaves alone a touch the overlay took (a stroke or an erasing).
 */
private fun Modifier.swipeBeyond(key: Any, ends: () -> Int?, beyond: (Int) -> Unit): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Final)
            val end = ends() ?: return@awaitEachGesture
            var drag = Offset.Zero
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                drag = change.position - down.position
                if (!change.pressed) break
            }
            if (abs(drag.x) < size.width / 4f || abs(drag.x) < 2f * abs(drag.y)) return@awaitEachGesture
            val by = if (drag.x < 0f) 1 else -1
            if (end == 0 || end == by) beyond(by)
        }
    }

/** The screen's dots per inch, for a percentage of the printed size. */
@Composable
private fun screenDpi(): Float = LocalContext.current.resources.displayMetrics.xdpi.takeIf { it > 0f } ?: 160f

/** How a look's rows are sized in an [area]: at the chosen scale, and the fit and printed sizes that bound the zoom. */
private class RowSizes(source: PageSource, rows: List<IntRange>, look: ViewLook, val area: Size, gap: Float, dpi: Float) {
    private val capacity = if (look.twoPages) 2 else 1
    private val sizeAt = { scale: ViewerScale ->
        rows.map { row -> rowSize(row.map(source::pageAspect), row.map(source::pageWidthPoints), area, gap, scale, dpi, capacity) }
    }
    val base = sizeAt(look.scale)
    private val fit = sizeAt(ViewerScale.FitPage)
    private val printed = sizeAt(ViewerScale.Percent(100.toUShort()))

    fun of(row: Int): Size = base.getOrNull(row) ?: Size.Zero

    /** Row [row] pinched by [factor] as a percentage of its printed size. */
    fun percent(row: Int, factor: Float): Int {
        val print = printed.getOrNull(row)?.height ?: 0f
        return if (print > 0f) (of(row).height * factor / print * 100f).roundToInt() else 100
    }

    /** The pinch factors row [row] may take. */
    fun bounds(row: Int): ClosedFloatingPointRange<Float> =
        zoomBounds(of(row).height, fit.getOrNull(row)?.height ?: 0f, printed.getOrNull(row)?.height ?: 0f)
}

@Composable
private fun PagedRows(
    source: PageSource,
    rows: List<IntRange>,
    look: ViewLook,
    initialRow: Int,
    onPage: (Int) -> Unit,
    onToggleBars: () -> Unit,
    onBeyond: (Int) -> Unit,
    modifier: Modifier,
    zoom: PageZoom,
    keys: PageKeys,
    overlay: @Composable (pageIndex: Int) -> Unit,
) {
    val pager = remember(rows) { PagerState(initialRow.coerceIn(0, (rows.size - 1).coerceAtLeast(0))) { rows.size } }
    val scope = rememberCoroutineScope()
    val report by rememberUpdatedState(onPage)
    // Turns under way. Meanwhile the pager leaves touches to the taps: it would claim a quick next tap as a drag and
    // settle back, losing that turn.
    var turning by remember(pager) { mutableIntStateOf(0) }
    LaunchedEffect(pager) {
        var settled = pager.settledPage
        // Not between two quick turns, where the pager settles for a moment.
        snapshotFlow { pager.settledPage.takeIf { turning == 0 } }.collect { row ->
            if (row == null) return@collect
            if (row != settled) zoom.reset()
            settled = row
            rows.getOrNull(row)?.let { report(it.first) }
        }
    }
    val last = (rows.size - 1).coerceAtLeast(0)
    val goTo: (Int) -> Unit = { next ->
        if (next != pager.targetPage) {
            zoom.reset()
            turning++
            scope.launch {
                try {
                    pager.animateScrollToPage(next)
                } finally {
                    turning--
                }
            }
        }
    }
    val turn: (Int) -> Unit = { by ->
        val next = (pager.targetPage + by).coerceIn(0, last)
        if (next == pager.targetPage) onBeyond(by) else goTo(next)
    }
    SideEffect {
        keys.answer = answer@{ event ->
            when (event.key) {
                Key.DirectionRight, Key.DirectionDown, Key.PageDown -> turn(1)
                Key.DirectionLeft, Key.DirectionUp, Key.PageUp -> turn(-1)
                Key.Spacebar -> turn(event.spaceWay())
                Key.MoveHome -> goTo(0)
                Key.MoveEnd -> goTo(last)
                else -> return@answer false
            }
            true
        }
    }
    val dpi = screenDpi()
    val gap = with(LocalDensity.current) { PAGE_GAP.toPx() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val sizes = remember(rows, look, area, gap, dpi) { RowSizes(source, rows, look, area, gap, dpi) }
        // Sizes during a pinch are read while laying out, so a pinch moves the pages without composing them again.
        val shown = { sizes.of(pager.currentPage) * zoom.factor }
        val overflowX by remember(sizes) { derivedStateOf { shown().width > area.width + 0.5f } }
        val overflowY by remember(sizes) { derivedStateOf { shown().height > area.height + 0.5f } }
        LaunchedEffect(sizes) { snapshotFlow { sizes.percent(pager.currentPage, zoom.factor) }.collect { zoom.percent = it } }
        val onPinch = remember(sizes) {
            { centroid: Offset, change: Float, pan: Offset ->
                val base = sizes.of(pager.currentPage)
                val old = zoom.factor
                val new = (old * change).coerceIn(sizes.bounds(pager.currentPage))
                val before = base * old
                val after = base * new
                // The content point under the fingers before the move stays under them.
                val start = Offset(contentStart(before.width, area.width, zoom.offset.x), contentStart(before.height, area.height, zoom.offset.y))
                val point = centroid - pan - start
                val newStart = centroid - point * (new / old)
                zoom.factor = new
                zoom.offset = Offset(clampPan(-newStart.x, after.width, area.width), clampPan(-newStart.y, after.height, area.height))
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .swipeBeyond(sizes, {
                    val last = rows.size - 1
                    val row = pager.settledPage
                    when {
                        overflowX || turning != 0 || pager.isScrollInProgress -> null
                        last <= 0 -> 0
                        row == 0 -> -1
                        row == last -> 1
                        else -> null
                    }
                }, onBeyond)
                .pinchZoom(onPinch)
                .pageTaps(keys, turn, onToggleBars) { zoom.reset() }
                .then(
                    if (overflowX || overflowY) {
                        Modifier.pointerInput(sizes) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val size = shown()
                                val pan = zoom.offset - drag
                                zoom.offset = Offset(clampPan(pan.x, size.width, area.width), clampPan(pan.y, size.height, area.height))
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !overflowX && turning == 0, key = { rows[it].first }) { index ->
                val current = index == pager.currentPage
                val zoomed by remember(current) { derivedStateOf { current && zoom.factor > 1f } }
                val row = rows[index]
                val aspects = row.map(source::pageAspect)
                val base = sizes.of(index)
                val fitBoxes = pageBoxes(aspects, base, gap)
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    aspects.indices.forEach { at ->
                        PageBox(source, row.first + at, renderWidth(fitBoxes[at].width, zoomed, aspects[at], area.width), overlay) {
                            val factor = if (current) zoom.factor else 1f
                            val pan = if (current) zoom.offset else Offset.Zero
                            val size = base * factor
                            val origin = Offset(contentStart(size.width, area.width, pan.x), contentStart(size.height, area.height, pan.y))
                            pageBoxes(aspects, size, gap * factor)[at].translate(origin)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Page [index], rendered [renderWidth] wide, with its [overlay], in the [box] its parent's pixels give while laying out.
 * A screen reader names it "Page 2 of 8", or "Line 2 of 8" with [lines].
 */
@Composable
private fun PageBox(
    source: PageSource,
    index: Int,
    renderWidth: Int,
    overlay: @Composable (pageIndex: Int) -> Unit,
    lines: Boolean = false,
    tint: ColorFilter? = null,
    box: () -> Rect,
) {
    val description = stringResource(if (lines) R.string.viewer_line_description else R.string.viewer_page_description, index + 1, source.pageCount)
    Box(
        Modifier
            .layout { measurable, constraints ->
                val at = box()
                val placeable = measurable.measure(Constraints.fixed(at.width.roundToInt().coerceAtLeast(0), at.height.roundToInt().coerceAtLeast(0)))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(at.left.roundToInt(), at.top.roundToInt()) }
            }
            .semantics { contentDescription = description },
    ) {
        PageImage(source, index, renderWidth.coerceAtLeast(1), tint)
        overlay(index)
    }
}

@Composable
private fun ScrolledRows(
    source: PageSource,
    rows: List<IntRange>,
    look: ViewLook,
    initialRow: Int,
    onPage: (Int) -> Unit,
    onToggleBars: () -> Unit,
    onBeyond: (Int) -> Unit,
    modifier: Modifier,
    zoom: PageZoom,
    keys: PageKeys,
    overlay: @Composable (pageIndex: Int) -> Unit,
) {
    val list = remember(rows) { LazyListState(initialRow.coerceIn(0, (rows.size - 1).coerceAtLeast(0))) }
    val report by rememberUpdatedState(onPage)
    LaunchedEffect(list) { snapshotFlow { list.shownRow(rows.lastIndex) }.collect { row -> rows.getOrNull(row)?.let { report(it.first) } } }
    ScrolledParts(listOf(SheetPart("", source, rows, look, overlay = overlay)), list, onToggleBars, onBeyond, modifier, zoom, keys)
}

/** The row being read: at the end the last one, up to [last], which may be too short to reach the top. */
private fun LazyListState.shownRow(last: Int): Int = if (!canScrollForward && canScrollBackward) last else firstVisibleItemIndex

/**
 * A score in a scrolled column: the [rows] of [source]'s pages in [look], under [heading], each page with its [overlay];
 * or, when it could not be opened, only the [message]. [spans] is the part of each page's height shown, null for all of it,
 * and [across] the part of every page's width.
 * [key] tells it from the column's other parts.
 */
internal class SheetPart(
    val key: String,
    val source: PageSource?,
    val rows: List<IntRange>,
    val look: ViewLook,
    val heading: (@Composable () -> Unit)? = null,
    val message: String? = null,
    val spans: List<ClosedFloatingPointRange<Float>>? = null,
    val across: ClosedFloatingPointRange<Float> = 0f..1f,
    val overlay: @Composable (pageIndex: Int) -> Unit = {},
) {
    /** Its items in the column: its rows, or one for the message. */
    val size: Int get() = rows.size.coerceAtLeast(1)

    fun itemKey(row: Int): String = "$key:${rows.getOrNull(row)?.first ?: 0}"
}

/** The key of the [SheetPart] the column's item [itemKey] is of. */
internal fun partKey(itemKey: Any): String = itemKey.toString().substringBeforeLast(':')

/** [parts] one under another in one column, which [list] scrolls and every part zooms with. */
@Composable
internal fun ScrolledParts(
    parts: List<SheetPart>,
    list: LazyListState,
    onToggleBars: () -> Unit,
    onBeyond: (Int) -> Unit,
    modifier: Modifier,
    zoom: PageZoom,
    keys: PageKeys,
) {
    // Each item's part and its row there.
    val items = parts.flatMapIndexed { at, part -> List(part.size) { at to it } }
    val last by rememberUpdatedState(items.lastIndex)
    val anyLines = parts.any { it.look.lines }
    val whitePaper = parts.any { it.look.whitePaper }
    val scope = rememberCoroutineScope()
    val shownRow = { list.shownRow(last) }
    // Turns under way, and the row they go to: a quick next turn goes on from it. Meanwhile the list leaves touches to
    // the taps, as the pager does.
    var turning by remember(list) { mutableIntStateOf(0) }
    var target by remember(list) { mutableIntStateOf(0) }
    // What the turns under way still have to scroll, in lines of music.
    var left by remember(list) { mutableFloatStateOf(0f) }
    val scrollWindow: (Int) -> Unit = { by ->
        if (if (by > 0) !list.canScrollForward else !list.canScrollBackward) {
            onBeyond(by)
        } else {
            left = (if (turning > 0) left else 0f) + by * LINES_TURN * list.layoutInfo.viewportSize.height
            turning++
            scope.launch {
                try {
                    list.scroll {
                        val distance = left
                        var done = 0f
                        animate(0f, distance) { value, _ ->
                            done += scrollBy(value - done)
                            left = distance - done
                        }
                    }
                } finally {
                    turning--
                }
            }
        }
    }
    val turnRow: (Int) -> Unit = { by ->
        val from = if (turning > 0) {
            target
        } else {
            if (if (by > 0) !list.canScrollForward else !list.canScrollBackward) onBeyond(by)
            val first = shownRow()
            // Back from part way down a row goes to that row's top first.
            if (by < 0 && first == list.firstVisibleItemIndex && list.firstVisibleItemScrollOffset > 0) first + 1 else first
        }
        val next = (from + by).coerceIn(0, last.coerceAtLeast(0))
        if (turning > 0 && next == from) onBeyond(by)
        target = next
        turning++
        scope.launch {
            try {
                list.animateScrollToItem(next)
            } finally {
                turning--
            }
        }
    }
    val turn = if (anyLines) scrollWindow else turnRow
    // The taps stay while the column goes on into other pieces.
    val tapped by rememberUpdatedState(turn)
    val step = with(LocalDensity.current) { KEY_STEP.toPx() }
    SideEffect {
        keys.answer = answer@{ event ->
            when (event.key) {
                Key.DirectionRight -> turn(1)
                Key.DirectionLeft -> turn(-1)
                Key.DirectionDown -> scope.launch { list.scrollBy(step) }
                Key.DirectionUp -> scope.launch { list.scrollBy(-step) }
                Key.PageDown -> scrollWindow(1)
                Key.PageUp -> scrollWindow(-1)
                Key.Spacebar -> scrollWindow(event.spaceWay())
                Key.MoveHome -> scope.launch { list.scrollToItem(0) }
                // An offset past the end stops at it, so a last row taller than the window shows its bottom.
                Key.MoveEnd -> scope.launch { list.scrollToItem(last.coerceAtLeast(0), Int.MAX_VALUE) }
                else -> return@answer false
            }
            true
        }
    }
    val dpi = screenDpi()
    val spacing = if (anyLines) 0.dp else PAGE_GAP
    val gap = with(LocalDensity.current) { spacing.toPx() }
    val linesMax = with(LocalDensity.current) { LINES_MAX_WIDTH.toPx() }
    val pxPerDp = LocalDensity.current.density
    val ink = NotaeTheme.colors.foreground
    val inked = remember(ink) { inkFilter(ink) }
    BoxWithConstraints(modifier.fillMaxSize().then(if (whitePaper) Modifier.background(Color.White) else Modifier)) {
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val sizes = parts.map { part ->
            key(part.key) {
                remember(part.source, part.rows, part.look, area, gap, dpi, linesMax) {
                    part.source?.let { source ->
                        // Lines fit the width alone: a block of verses taller than the window zooms as the lines around it do.
                        val linesWidth = if (part.look.lineDp > 0f) part.look.lineDp * pxPerDp else minOf(area.width, linesMax)
                        val fitted = when {
                            part.look.lines -> Size(linesWidth, Float.POSITIVE_INFINITY)
                            part.look.lineDp > 0f -> Size(linesWidth, area.height)
                            else -> area
                        }
                        RowSizes(source, part.rows, part.look, fitted, gap, dpi)
                    }
                }
            }
        }
        // A page of lines wider than the window loses its blank sides first, so the notes stay centred without a pan.
        val widest = parts.indices.maxOfOrNull { at ->
            val width = (sizes[at]?.base?.maxOfOrNull { it.width } ?: 0f) * parts[at].across.let { it.endInclusive - it.start }
            // A page cut to the window's width may be a dp wider, which is nothing to pan to.
            if (parts[at].across != 0f..1f) return@maxOfOrNull width.coerceAtMost(area.width)
            width - (width - area.width).coerceIn(0f, 2 * parts[at].look.blankDp * pxPerDp)
        } ?: 0f
        val sizesOf = { index: Int -> items.getOrNull(index)?.let { (at, row) -> sizes[at]?.let { it to row } } }
        // Rows are centred in the content, as wide as the widest row or the area. Across, it is panned by zoom.offset.x.
        val contentWidth = { factor: Float -> maxOf(area.width, widest * factor) }
        val across = { clampPan(zoom.offset.x, contentWidth(zoom.factor), area.width) }
        LaunchedEffect(sizes) {
            snapshotFlow { sizesOf(list.firstVisibleItemIndex)?.let { (size, row) -> size.percent(row, zoom.factor) } }.collect { percent -> percent?.let { zoom.percent = it } }
        }
        val onPinch = remember(list, sizes) {
            { centroid: Offset, change: Float, pan: Offset ->
                val old = zoom.factor
                val new = (old * change).coerceIn(sizesOf(list.firstVisibleItemIndex)?.let { (size, row) -> size.bounds(row) } ?: old..old)
                val k = new / old
                // The point under the fingers before the move, from the content's centre line, grows by k and stays put.
                val fromCentre = centroid.x - pan.x - (contentWidth(old) / 2f - across())
                zoom.factor = new
                zoom.offset = Offset(clampPan(contentWidth(new) / 2f + fromCentre * k - centroid.x, contentWidth(new), area.width), 0f)
                // Rows grow from the point under the fingers: scroll by what grows above it.
                list.dispatchRawDelta((list.firstVisibleItemScrollOffset + centroid.y) * (k - 1f) - pan.y)
                Unit
            }
        }
        val panAcross = rememberScrollableState { delta ->
            val old = across()
            val new = clampPan(old - delta, contentWidth(zoom.factor), area.width)
            zoom.offset = Offset(new, 0f)
            old - new
        }
        val zoomed by remember { derivedStateOf { zoom.factor > 1f } }
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .pinchZoom(onPinch)
                .pageTaps(keys, { tapped(it) }, onToggleBars) { zoom.reset() }
                .scrollable(panAcross, Orientation.Horizontal),
        ) {
            LazyColumn(
                Modifier
                    .layout { measurable, constraints ->
                        val width = contentWidth(zoom.factor).roundToInt()
                        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                        layout(constraints.maxWidth, placeable.height) { placeable.place(-across().roundToInt(), 0) }
                    }
                    .fillMaxHeight(),
                state = list,
                userScrollEnabled = turning == 0,
                verticalArrangement = Arrangement.spacedBy(spacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(items.size, key = { items[it].let { (at, row) -> parts[at].itemKey(row) } }) { index ->
                    val (at, rowAt) = items[index]
                    val part = parts[at]
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (rowAt == 0) part.heading?.invoke()
                        val source = part.source
                        val size = sizes[at]
                        if (source == null || size == null) {
                            part.message?.let { Text(it, Modifier.padding(24.dp), color = NotaeTheme.colors.error, fontSize = 15.sp) }
                            return@Column
                        }
                        val row = part.rows.getOrNull(rowAt) ?: return@Column
                        val lines = part.look.lines
                        val aspects = row.map(source::pageAspect)
                        val base = size.of(rowAt)
                        val fitBoxes = pageBoxes(aspects, base, gap)
                        val span = part.spans?.getOrNull(row.first)?.takeIf { row.first == row.last }
                        Box(
                            (if (span != null || part.across != 0f..1f) Modifier.clipToBounds() else Modifier).layout { measurable, _ ->
                                val scaled = base * zoom.factor
                                val width = scaled.width.roundToInt()
                                val height = scaled.height.roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(width, height))
                                val top = (height * (span?.start ?: 0f)).roundToInt()
                                val bottom = (height * (span?.endInclusive ?: 1f)).roundToInt()
                                val left = (width * part.across.start).roundToInt()
                                val right = (width * part.across.endInclusive).roundToInt()
                                layout(right - left, bottom - top) { placeable.place(-left, -top) }
                            },
                        ) {
                            aspects.indices.forEach { page ->
                                val tint = inked.takeIf { lines && !part.look.whitePaper }
                                PageBox(source, row.first + page, renderWidth(fitBoxes[page].width, zoomed, aspects[page], area.width), part.overlay, lines, tint) {
                                    pageBoxes(aspects, base * zoom.factor, gap * zoom.factor)[page]
                                }
                            }
                        }
                        // Among lines, which have no gaps, a score's pages keep theirs.
                        if (anyLines && !lines) Spacer(Modifier.height(PAGE_GAP))
                    }
                }
            }
        }
    }
}

@Composable
private fun PageImage(source: PageSource, index: Int, widthPx: Int, tint: ColorFilter?) {
    val bitmap by produceState<ImageBitmap?>(null, source, index, widthPx) {
        value = runCatching { source.render(index, widthPx) }.getOrNull()
    }
    bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = tint) }
}

/**
 * Black and white made [ink] on nothing: each pixel takes [ink]'s colour, as opaque as it is dark (1 − luminance), so
 * white paper lets the app's background through.
 */
internal fun inkMatrix(ink: Color): ColorMatrix {
    val dark = floatArrayOf(-0.299f, -0.587f, -0.114f, 0f, 255f)
    return ColorMatrix(
        floatArrayOf(
            0f, 0f, 0f, 0f, ink.red * 255f,
            0f, 0f, 0f, 0f, ink.green * 255f,
            0f, 0f, 0f, 0f, ink.blue * 255f,
        ) + dark,
    )
}

/** [inkMatrix] as a filter for a page's bitmap. */
internal fun inkFilter(ink: Color): ColorFilter = ColorFilter.colorMatrix(inkMatrix(ink))
