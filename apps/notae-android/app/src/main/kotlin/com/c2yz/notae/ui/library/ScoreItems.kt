package com.c2yz.notae.ui.library

import androidx.compose.animation.Crossfade
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Row as ScoreRowData
import com.c2yz.notae.core.LibrarySection
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.ui.components.Chrome
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowChrome
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.NotaeCard
import com.c2yz.notae.ui.components.ScrollLabel
import com.c2yz.notae.ui.components.PAST_THE_END
import com.c2yz.notae.ui.components.Scrollbar
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal const val GRID_TAG = "library-grid"
internal const val LIST_TAG = "library-list"
internal const val REORDER_TAG = "set-reorder-list"
internal const val FAVORITE_BADGE_TAG = "favorite-badge"

/** A card or row's page. */
internal const val PAGE_TAG = "page"

/** The headings' lazy content type: they are reused among themselves, not for scores. */
private const val HEADING = "heading"

/** A grid narrower than this (a phone) packs its cards tighter, two to a row. */
internal val NARROW_GRID = 480.dp

/**
 * Cards never get narrower than this to fit a short grid (a phone on its side), as a phone's own cards: narrower, the
 * title beside the ⋮ would read a few letters.
 */
private val MIN_SHORT_CELL = 140.dp

/** A phone's card width: a grid with room for three cards at least this wide shows three, not two huge ones. */
private val THREE_COLUMN_CELL = 140.dp

/** A score card is this many times as tall as wide, plus [SCORE_CARD_TEXT] and [TITLE_SECOND_LINE]; the Normal layout's half that. */
private const val SCORE_CARD_ASPECT = 1.3f

/** 0.3.0's room under the page for a one-line title and the subtitle. */
private val SCORE_CARD_TEXT = 64.dp

/** The title's second line (16 sp text). It makes the cards taller, but never adds a column, which would shrink the pages. */
private val TITLE_SECOND_LINE = 19.dp

/**
 * A grid's columns: as many cells of at least [minCell] as fit [inner] width, [gap] apart; then, while a card
 * ([aspect] times as tall as wide plus [extra] for its text) would be taller than [visibleHeight], one more column,
 * until it fits or the cells would be narrower than [minShortCell]. So a short window shows at least one whole row. A grid that
 * fits three cells of [THREE_COLUMN_CELL] shows at least three (a foldable or a small tablet). A [phone] in portrait (the
 * bottom bar) keeps two at most, at any screen zoom or height: neither rule applies, as three would cut its titles.
 */
internal fun gridColumns(inner: Dp, gap: Dp, minCell: Dp, visibleHeight: Dp, aspect: Float, extra: Dp, phone: Boolean = false, minShortCell: Dp = MIN_SHORT_CELL): Int {
    fun cell(columns: Int) = (inner - gap * (columns - 1)) / columns
    var columns = floor((inner + gap) / (minCell + gap)).toInt().coerceAtLeast(1)
    if (phone) return columns.coerceAtMost(2)
    if (columns < 3 && cell(3) >= THREE_COLUMN_CELL) columns = 3
    while (cell(columns) * aspect + extra > visibleHeight && cell(columns + 1) >= minShortCell) columns++
    return columns
}

/**
 * 0.3.0's `ScoreGrid` in its card: 20 dp inset, columns of at least 176 dp with 16 dp gaps, 20 dp between rows, and
 * cards 1.3 times as tall as wide plus 83 dp for the text, or as tall as a short window shows whole. Inside a set its text notes are tinted cards in their place.
 * Keyed by the selection id, or a note's item id. [entries] sorted by number can be split into [sections], each under a
 * heading across the grid ([scoreGroups]); [step] is what the scrollbar's label rounds down to, or [byTitle] its label is
 * the title's first letter. A [cropped] grid (the phone's Normal layout) shows the top half of each page; otherwise the
 * whole page (Relaxed). A wider window's chrome fixes the columns ([fixedColumns]); otherwise they follow the width.
 */
@Composable
internal fun ScoreGrid(
    entries: List<SetEntry>,
    onOpen: (ScoreRowData) -> Unit,
    onMore: (ScoreRowData) -> Unit,
    onNoteMore: (SetEntry.Note) -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    menu: @Composable (ScoreRowData) -> Unit = {},
    fabRoom: Boolean = false,
    sections: List<LibrarySection> = emptyList(),
    step: Int = 10,
    cropped: Boolean = false,
    byTitle: Boolean = false,
    picked: Set<String>? = null,
    onLongPress: ((ScoreRowData) -> Unit)? = null,
    fixedColumns: Int? = null,
) {
    val phone = windowChrome() == Chrome.BOTTOM_BAR
    val other = stringResource(R.string.section_other)
    val groups = remember(entries, sections, other) { scoreGroups(entries, sections, other) }
    // The headings' places among the grid's items, each on a line of its own.
    val headings = remember(groups) { headingItems(groups) }
    NotaeCard(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // On a phone the cards shrink to 140 dp with tighter gaps, so two columns fit.
            val narrow = maxWidth < NARROW_GRID
            val inset = if (narrow) 12.dp else 20.dp
            val gap = if (narrow) 12.dp else 16.dp
            val inner = maxWidth - inset * 2
            val columns = fixedColumns ?: gridColumns(inner, gap, if (narrow) 140.dp else 176.dp, maxHeight - inset - 20.dp, SCORE_CARD_ASPECT, SCORE_CARD_TEXT, phone)
            // Not on a phone in portrait: its grid grows as the large title folds, and the cards would grow with it.
            val visible = if (phone) Dp.Infinity else maxHeight - inset
            // Remembered: the same modifier while the title folds, so the cards are not composed again on every frame.
            val aspect = if (cropped) SCORE_CARD_ASPECT / 2 else SCORE_CARD_ASPECT
            val cardHeight = remember(visible, aspect) { Modifier.cellHeight(aspect, SCORE_CARD_TEXT + TITLE_SECOND_LINE, visible) }
            val state = rememberLazyGridState()
            StayAtTop(groups.first(), { !state.canScrollBackward }, { state.requestScrollToItem(0) })
            // Other columns lay the grid out afresh, keeping its scroll position: its cards snap to their new places,
            // even ones gliding, instead of flying over each other.
            key(columns, narrow) {
                LazyVerticalGrid(
                    GridCells.Fixed(columns),
                    Modifier.testTag(GRID_TAG).fillMaxSize().padding(horizontal = inset),
                    state = state,
                    contentPadding = PaddingValues(top = inset, bottom = if (fabRoom) FAB_CLEARANCE else 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    groups.forEach { group ->
                        if (group.heading != null) {
                            item(group.key, span = { GridItemSpan(maxLineSpan) }, contentType = HEADING) {
                                // In line with the pages under it, and nearer to them than to the cards above.
                                SectionHeading(group.heading, Modifier.animateItem().fillMaxWidth().padding(start = 6.dp, top = 8.dp, end = 6.dp))
                            }
                        }
                        items(group.entries, key = { it.key() }) { entry ->
                            // Items glide to their new places, and fade in or out, when the section's scores change.
                            Box(Modifier.animateItem()) {
                                when (entry) {
                                    is SetEntry.Piece -> {
                                        val row = entry.row
                                        ScoreCard(
                                            row,
                                            { onOpen(row) },
                                            { onMore(row) },
                                            cardHeight,
                                            selected = row.selectionId == selectedId,
                                            anySelected = selectedId != null,
                                            cropped = cropped,
                                            checked = picked?.let { row.selectionId in it },
                                            onLongPress = onLongPress?.let { { it(row) } },
                                        ) {
                                            menu(row)
                                        }
                                    }
                                    is SetEntry.Note -> NoteCard(entry, { onNoteMore(entry) }, cardHeight)
                                }
                            }
                        }
                    }
                }
            }
            // A phone's floating button covers the foot of the track: the thumb and its bubble stay above it.
            GridScrollbar(state, Modifier.align(Alignment.TopEnd).padding(top = 20.dp, bottom = if (fabRoom) FAB_CLEARANCE else 0.dp), headings) { bubbleLabel(groups, it, step, byTitle) }
        }
    }
}

/**
 * A grid card's height: [ratio] times its cell's width plus [extra], taken as the card is measured, so it changes in the
 * same frame as its width rather than a composition later. A card taller than [visible] shrinks to it, so a short window
 * shows it whole, but keeps at least half its width above its [extra]: in a window shorter still it scrolls.
 */
internal fun Modifier.cellHeight(ratio: Float, extra: Dp, visible: Dp = Dp.Infinity): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val text = extra.roundToPx()
    val height = minOf(width * ratio + text, maxOf(width / 2f + text, visible.toPx())).roundToInt()
    val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(placeable.width, height) { placeable.place(0, 0) }
}

/** 0.3.0's list layout: 80 dp rows in a card with an 8 dp inset; a set's notes are tinted rows. Keyed and split as [ScoreGrid]. */
@Composable
internal fun ScoreList(
    entries: List<SetEntry>,
    onOpen: (ScoreRowData) -> Unit,
    onMore: (ScoreRowData) -> Unit,
    onNoteMore: (SetEntry.Note) -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    menu: @Composable (ScoreRowData) -> Unit = {},
    fabRoom: Boolean = false,
    sections: List<LibrarySection> = emptyList(),
    step: Int = 10,
    byTitle: Boolean = false,
    picked: Set<String>? = null,
    onLongPress: ((ScoreRowData) -> Unit)? = null,
) {
    NotaeCard(modifier.fillMaxSize()) {
        val other = stringResource(R.string.section_other)
        val groups = remember(entries, sections, other) { scoreGroups(entries, sections, other) }
        val state = rememberLazyListState()
        StayAtTop(groups.first(), { !state.canScrollBackward }, { state.requestScrollToItem(0) })
        val phone = windowChrome() == Chrome.BOTTOM_BAR
        // On a phone the rows end 12 dp from the card's edge, leaving the scrollbar's thumb that margin to itself.
        LazyColumn(Modifier.testTag(LIST_TAG).fillMaxSize().padding(vertical = 8.dp).padding(start = 8.dp, end = if (phone) 12.dp else 8.dp), state = state, contentPadding = PaddingValues(bottom = if (fabRoom) FAB_CLEARANCE else 0.dp)) {
            groups.forEach { group ->
                if (group.heading != null) {
                    item(group.key, contentType = HEADING) {
                        SectionHeading(group.heading, Modifier.animateItem().fillMaxWidth().padding(start = 14.dp, top = 16.dp, end = 14.dp, bottom = 6.dp))
                    }
                }
                items(group.entries, key = { it.key() }) { entry ->
                    Box(Modifier.animateItem()) {
                        when (entry) {
                            is SetEntry.Piece -> {
                                val row = entry.row
                                ScoreRow(
                                    row,
                                    { onOpen(row) },
                                    { onMore(row) },
                                    selected = row.selectionId == selectedId,
                                    anySelected = selectedId != null,
                                    checked = picked?.let { row.selectionId in it },
                                    onLongPress = onLongPress?.let { { it(row) } },
                                ) { menu(row) }
                            }
                            is SetEntry.Note -> NoteRow(entry, { onNoteMore(entry) })
                        }
                    }
                }
            }
        }
        ListScrollbar(state, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, bottom = if (fabRoom) FAB_CLEARANCE else 8.dp)) { bubbleLabel(groups, it, step, byTitle) }
    }
}

/** A lazy key unique among a set's items: a piece's selection id (its item id in a set) or the note's item id. */
internal fun SetEntry.key(): String = when (this) {
    is SetEntry.Piece -> row.selectionId
    is SetEntry.Note -> itemId
}

/**
 * The scrollbar's label with [index] at the top: its score's number rounded down to a [step], as 130 for 137. A score
 * without a number, or a set's note, takes the nearest number above it; with none above there is no label.
 */
internal fun scrollLabel(entries: List<SetEntry>, index: Int, step: Int = 10): String? =
    (minOf(index, entries.lastIndex) downTo 0)
        .firstNotNullOfOrNull { entries[it].number() }
        ?.let { (it / step * step).toString() }

private fun SetEntry.number(): Long? = (this as? SetEntry.Piece)?.row?.number?.toLongOrNull()

/**
 * Scores under one [heading], or all of them without one. [from] is the section's first number; the group of the scores
 * outside every section has none.
 */
internal class ScoreGroup(val heading: String?, val from: Long?, val entries: List<SetEntry>) {
    /** A lazy key no score has: scores' keys are strings. */
    val key: Long get() = from ?: -1L
}

/**
 * [entries] cut into the [sections] that have any; those outside every section or without a number come last, under
 * [other]. The core lists them in this order already, so the groups are the list itself; each section is still gathered
 * whole, as a search's hits can show here for a moment, and a section met twice would repeat a lazy key. One group
 * without a heading when no score is in a section.
 */
internal fun scoreGroups(entries: List<SetEntry>, sections: List<LibrarySection>, other: String): List<ScoreGroup> {
    val bySection = entries.groupBy { entry ->
        entry.number()?.let { number -> sections.firstOrNull { number in it.from.toLong()..it.to.toLong() } }
    }
    if (bySection.keys.all { it == null }) return listOf(ScoreGroup(null, null, entries))
    return sections.mapNotNull { section -> bySection[section]?.let { ScoreGroup(section.name, section.from.toLong(), it) } } +
        listOfNotNull(bySection[null]?.let { ScoreGroup(other, null, it) })
}

/** Where each of the [groups]' headings stands among the items of a grid or list that shows them. */
internal fun headingItems(groups: List<ScoreGroup>): Set<Int> =
    if (groups.first().heading == null) emptySet() else groups.runningFold(0) { at, group -> at + 1 + group.entries.size }.dropLast(1).toSet()

/**
 * The scrollbar's label with the item at [index] at the top, where each group's heading is an item too and stands for its
 * first score: the section, and the score's number rounded down to [step] but never below the section's first. A score
 * without a number, under Other, names only its group. Without headings it is [scrollLabel], or [byTitle] (scores sorted
 * by title) the first letter of the title at the top.
 */
internal fun bubbleLabel(groups: List<ScoreGroup>, index: Int, step: Int, byTitle: Boolean = false): ScrollLabel? {
    if (byTitle) {
        val entries = groups.flatMap { it.entries }
        val title = (entries.getOrNull(index.coerceAtMost(entries.lastIndex)) as? SetEntry.Piece)?.row?.title
        return title?.trim()?.firstOrNull()?.uppercase()?.let { ScrollLabel(null, it) }
    }
    if (groups.first().heading == null) return scrollLabel(groups.first().entries, index, step)?.let { ScrollLabel(null, it) }
    val headings = groups.runningFold(0) { at, group -> at + 1 + group.entries.size }
    val shown = groups.indices.last { headings[it] <= index }
    val group = groups[shown]
    val number = group.entries[(index - headings[shown] - 1).coerceIn(0, group.entries.lastIndex)].number()
    return ScrollLabel(group.heading, number?.let { maxOf(it / step * step, group.from ?: 0) }?.toString())
}

/**
 * Keeps a list that is [atTop] there ([toTop]) when another heading comes to be its [first]. A lazy list keeps its first
 * item by key, so the new heading would otherwise come in above the window.
 */
@Composable
private fun StayAtTop(first: ScoreGroup, atTop: () -> Boolean, toTop: () -> Unit) {
    val key = first.key.takeIf { first.heading != null }
    var last by remember { mutableStateOf(key) }
    if (last != key) {
        // Unobserved: scrolling must not compose this again.
        if (key != null && Snapshot.withoutReadObservation(atTop)) toTop()
        last = key
    }
}

/** A section's name above its scores, as a settings card's title, on two lines at most. */
@Composable
private fun SectionHeading(name: String, modifier: Modifier) {
    Text(
        name,
        modifier.semantics { heading() },
        color = NotaeTheme.colors.accentText,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A grid's scrollbar, placed by pixels rather than items: its lines are worked out from the columns and the items that
 * take a whole line each ([headings], the sections' names), and a heading's or a row's height is measured on screen, so
 * the thumb stands where the grid does and is as long as the window is to the content, short headings and short last
 * rows included. The thumb is placed from the grid's state every frame; it composes again only when the first visible
 * item or the content's length changes.
 */
@Composable
internal fun GridScrollbar(state: LazyGridState, modifier: Modifier, headings: Set<Int> = emptySet(), label: ((first: Int) -> ScrollLabel?)? = null) {
    val info = { state.layoutInfo }
    val total by remember(state) { derivedStateOf { state.layoutInfo.totalItemsCount } }
    val columns by remember(state) { derivedStateOf { state.layoutInfo.maxSpan.coerceAtLeast(1) } }
    val lines = remember(total, columns, headings) { GridLines(total, columns) { it in headings } }
    val heights = remember(state) { LineHeights() }
    val scroll = { gridScroll(info(), lines, heights) }
    val scrollable by remember(state) { derivedStateOf { state.canScrollForward || state.canScrollBackward } }
    if (!scrollable) return
    // To a thousandth, so the thumb's length does not compose it again on every frame.
    val extent by remember(lines) {
        derivedStateOf {
            val (_, max, window) = scroll()
            ((window / (max + window).coerceAtLeast(1f)) * 1000).roundToInt() / 1000f
        }
    }
    val first by remember(state) { derivedStateOf { state.firstVisibleItemIndex } }
    val scope = rememberCoroutineScope()
    Scrollbar(
        extent = extent,
        position = {
            val (at, max) = scroll()
            if (max > 0f) at / max else 0f
        },
        first = first,
        scrolling = state.isScrollInProgress,
        onDragStart = {},
        onDrag = { fraction ->
            val (item, offset) = if (fraction == 1f) lines.total - 1 to PAST_THE_END else lines.itemAt(fraction * scroll().second, heights, info().mainAxisItemSpacing)
            scope.launch { state.scrollToItem(item, offset) }
        },
        modifier = modifier,
        label = label,
    )
}

/**
 * The lines of a grid of [total] items in so many [columns], where each [heading] item takes a line of its own and the
 * line before it may be short: each line's first item, and how many headings come before each line.
 */
internal class GridLines(val total: Int, columns: Int, heading: (Int) -> Boolean) {
    private val starts = ArrayList<Int>()
    private val headingsBefore = ArrayList<Int>().apply { add(0) }

    init {
        var filled = 0
        for (item in 0 until total) {
            val isHeading = heading(item)
            if (isHeading || filled == 0) {
                starts += item
                headingsBefore += headingsBefore.last() + if (isHeading) 1 else 0
            }
            filled = if (isHeading) 0 else (filled + 1) % columns
        }
    }

    val count: Int get() = starts.size

    /** Whether [line] is a heading's. */
    fun isHeading(line: Int): Boolean = headingsBefore[line + 1] > headingsBefore[line]

    /** The line [item] is on. */
    fun lineOf(item: Int): Int = starts.binarySearch(item).let { if (it >= 0) it else -it - 2 }.coerceIn(0, maxOf(0, count - 1))

    /** The top of [line] below the first's, headings [heading] and rows [row] pixels high, lines [spacing] apart. */
    fun top(line: Int, heading: Float, row: Float, spacing: Int): Float {
        val headings = headingsBefore[line]
        return line * spacing + headings * heading + (line - headings) * row
    }

    /** The item to scroll to, and the pixels into it, for [scroll] pixels below the top. */
    fun itemAt(scroll: Float, heights: LineHeights, spacing: Int): Pair<Int, Int> {
        var low = 0
        var high = count - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (top(middle, heights.heading, heights.row, spacing) <= scroll) low = middle else high = middle - 1
        }
        if (count == 0) return 0 to 0
        return starts[low] to (scroll - top(low, heights.heading, heights.row, spacing)).roundToInt().coerceAtLeast(0)
    }
}

/** A row's and a heading's height as last measured on screen; a heading not yet seen counts as a row. */
internal class LineHeights {
    var row = 0f
    private var seenHeading = 0f
    val heading: Float get() = if (seenHeading > 0f) seenHeading else row

    fun measure(info: LazyGridLayoutInfo, lines: GridLines) {
        var row = 0
        var heading = 0
        info.visibleItemsInfo.forEach { item ->
            val height = item.size.height
            if (lines.isHeading(lines.lineOf(item.index))) heading = maxOf(heading, height) else row = maxOf(row, height)
        }
        if (row > 0) this.row = row.toFloat()
        if (heading > 0) seenHeading = heading.toFloat()
    }
}

/** How far the grid is scrolled, how far it can be, and its window's height, in pixels, by its [lines] as measured now. */
private fun gridScroll(info: LazyGridLayoutInfo, lines: GridLines, heights: LineHeights): Triple<Float, Float, Float> {
    val window = info.viewportSize.height.toFloat()
    val head = info.visibleItemsInfo.minByOrNull { it.index } ?: return Triple(0f, 0f, window)
    heights.measure(info, lines)
    val spacing = info.mainAxisItemSpacing
    val line = lines.lineOf(head.index)
    val at = lines.top(line, heights.heading, heights.row, spacing) - head.offset.y
    val content = info.beforeContentPadding + lines.top(lines.count, heights.heading, heights.row, spacing) - spacing + info.afterContentPadding
    val max = (content - window).coerceAtLeast(0f)
    return Triple(at.coerceIn(0f, max), max, window)
}

@Composable
internal fun ListScrollbar(state: LazyListState, modifier: Modifier, label: ((first: Int) -> ScrollLabel?)? = null) {
    val window by remember(state) {
        derivedStateOf { Triple(state.firstVisibleItemIndex, state.layoutInfo.visibleItemsInfo.size, state.layoutInfo.totalItemsCount) }
    }
    val scrolled = {
        state.layoutInfo.visibleItemsInfo.firstOrNull()?.let { head -> state.firstVisibleItemScrollOffset.toFloat() / head.size.coerceAtLeast(1) } ?: 0f
    }
    Scrollbar(window.first, window.second, window.third, state.isScrollInProgress, { item, offset -> state.scrollToItem(item, offset) }, modifier, label, scrolled)
}

/**
 * Whether a score's item is blue: the [selected] one, or the set's item opened last ([justOpened]) while no score is
 * selected ([anySelected]), so a set beside a score's details marks only that score, as the library does (#220).
 */
internal fun itemHighlighted(selected: Boolean, justOpened: Boolean, anySelected: Boolean): Boolean =
    selected || (justOpened && !anySelected)

/**
 * 0.3.0's `ScoreCard`: the page with the title and "number · composer" (or "Missing from library") under it, a
 * position badge inside a set, a star on a favorite and the ⋮ in the bottom corner. A missing piece cannot be opened.
 * The set's item opened last carries the "Just opened" chip, and is highlighted like a selected one while no score is
 * selected ([anySelected], [itemHighlighted]).
 */
@Composable
internal fun ScoreCard(
    row: ScoreRowData,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    anySelected: Boolean = false,
    cropped: Boolean = false,
    checked: Boolean? = null,
    onLongPress: (() -> Unit)? = null,
    menu: @Composable () -> Unit = {},
) {
    val c = NotaeTheme.colors
    val highlighted = itemHighlighted(selected, row.justOpened, anySelected)
    // No ⋮ where a long press selects the score: the selection's bar holds its actions.
    val more = onLongPress == null
    val shape = RoundedCornerShape(20.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(itemBackground(highlighted, pressed))
                .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
                .scoreClick(row, source, onOpen, selected, checked, onLongPress)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PagePreview(row.thumbnail, Modifier.weight(1f).fillMaxWidth(), cropped = cropped)
            // The title takes up to two lines with the subtitle right under it; an invisible two-line title and
            // subtitle hold the same height on every card, so the pages in a row stay level.
            Box(Modifier.padding(start = 4.dp, end = if (more) 44.dp else 4.dp)) {
                Column(Modifier.alpha(0f).clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, minLines = 2)
                    Text("", fontSize = 14.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ScoreTitle(row, highlighted, lines = 2)
                    ScoreSubtitle(row, 14, selected = highlighted)
                }
            }
        }
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.position?.let { PositionBadge(it) }
            if (row.justOpened) JustOpenedChip()
        }
        // While selecting, the check circle takes the top corner and the star moves under it.
        checked?.let { CheckCircle(it, Modifier.align(Alignment.TopEnd).padding(14.dp)) }
        if (row.favorite) FavoriteBadge(Modifier.align(Alignment.TopEnd).padding(end = 14.dp, top = if (checked != null) 44.dp else 14.dp))
        // The menu drops down at the ⋮ ([menu], a tablet's).
        if (more) {
            Box(Modifier.align(Alignment.BottomEnd).padding(2.dp)) {
                MoreActions(row.title, onMore)
                menu()
            }
        }
    }
}

/**
 * 0.3.0's `ScoreRow`: one line at least 80 dp tall with the position, a small page, the text, a star on a favorite and
 * the ⋮. The set's item opened last has the "Just opened" chip before the star, highlighted as [ScoreCard]'s is.
 */
@Composable
internal fun ScoreRow(
    row: ScoreRowData,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    anySelected: Boolean = false,
    checked: Boolean? = null,
    onLongPress: (() -> Unit)? = null,
    menu: @Composable () -> Unit = {},
) {
    val c = NotaeTheme.colors
    val highlighted = itemHighlighted(selected, row.justOpened, anySelected)
    val compact = windowWidthClass() == WidthClass.COMPACT
    // No ⋮ where a long press selects the score: the selection's bar holds its actions.
    val more = onLongPress == null
    val shape = RoundedCornerShape(18.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 64.dp else 80.dp)
            .clip(shape)
            .background(itemBackground(highlighted, pressed))
            .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
            .scoreClick(row, source, onOpen, selected, checked, onLongPress)
            // Large text grows the row, never touching its edges; without a ⋮ the row ends at its star or check circle.
            .padding(start = 14.dp, top = 8.dp, end = if (more) 8.dp else 14.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        row.position?.let { PositionBadge(it) }
        // A phone's Compact layout keeps the cover small, so more rows show.
        PagePreview(row.thumbnail, if (compact) Modifier.size(36.dp, 46.dp) else Modifier.size(44.dp, 58.dp), radius = 6.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            ScoreTitle(row, highlighted)
            ScoreSubtitle(row, 14, selected = highlighted)
            if (row.tags.isNotEmpty()) {
                Text(row.tags.joinToString(", "), color = if (highlighted) c.onAccentSoft else c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // On a phone the chip goes under the text, which keeps the width for the title.
            if (row.justOpened && compact) JustOpenedChip()
        }
        if (row.justOpened && !compact) JustOpenedChip()
        if (row.favorite) FavoriteBadge()
        checked?.let { CheckCircle(it) }
        if (more) {
            Box {
                MoreActions(row.title, onMore)
                menu()
            }
        }
    }
}

/**
 * The card or row's title (the item's own label reads it) on up to [lines] lines, hyphenating long words when it wraps, followed inside a set by a small note
 * glyph when the piece has a set note; TalkBack reads that as "Has a set note" after the item's name.
 */
@Composable
private fun ScoreTitle(row: ScoreRowData, highlighted: Boolean, lines: Int = 1) {
    val c = NotaeTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            row.title,
            Modifier.weight(1f, fill = false).clearAndSetSemantics { },
            color = if (highlighted) c.onAccentSoft else c.foreground,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
            // A wrapped title breaks a long word with a hyphen, not at an arbitrary letter; one line keeps today's ellipsis.
            style = if (lines > 1) LocalTextStyle.current.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph) else LocalTextStyle.current,
        )
        if (!row.setNote.isNullOrBlank()) {
            Icon(
                painterResource(R.drawable.ic_note),
                stringResource(R.string.has_set_note),
                Modifier.size(16.dp),
                tint = if (highlighted) c.onAccentSoft else c.accentText,
            )
        }
    }
}

/** 0.3.0's item background: accent-soft while the score shows in the details beside the list or was just opened, else the press. */
@Composable
private fun itemBackground(highlighted: Boolean, pressed: Boolean): Color {
    val target = when {
        highlighted -> NotaeTheme.colors.accentSoft
        pressed -> NotaeTheme.colors.field
        else -> NotaeTheme.colors.field.copy(alpha = 0f)
    }
    return animateColorAsState(target, NotaeMotion.short(), label = "item fill").value
}

/**
 * The library's taps on its scores where a tap shows a score's details instead of opening it (a tablet, #163): a second
 * tap within the double-tap timeout of the last one opens the score the first tap showed ([open]), whichever tile is
 * under the finger by then (the grid reflows as the details pane opens). Held by the library, not by each tile.
 */
internal class ScoreTaps(val open: (ScoreRowData) -> Unit) {
    /** The score the last tap showed, and when that tap ended. */
    var lastRow: ScoreRowData? = null
    var lastUp = Long.MIN_VALUE / 2

    /** The tap ending now, while its click runs: when it went down and came up. Null for a click without one. */
    var armedDown: Long? = null
    var armedUp = Long.MIN_VALUE / 2
}

/** The library's [ScoreTaps] on a tablet; null (a phone, picking scores) leaves the tap alone. */
internal val LocalScoreTaps = compositionLocalOf<ScoreTaps?> { null }

/**
 * The card or row's own target: named "N. title" as in 0.3.0 (with ", Favorite" on a favorite and ", Just opened" on the
 * set's item opened last), read
 * with its composer line, and opening the PDF (on a tablet showing its details, a double tap opening it:
 * [ScoreTaps]). A piece missing from the library has nothing to open, so it is not
 * clickable. The score shown beside the list is marked selected.
 */
@Composable
private fun Modifier.scoreClick(
    row: ScoreRowData,
    source: MutableInteractionSource,
    onOpen: () -> Unit,
    selected: Boolean,
    checked: Boolean?,
    onLongPress: (() -> Unit)?,
): Modifier {
    val numbered = (row.position?.let { "$it. " } ?: "") + row.title
    // The star is only drawn, so the name says it.
    val name = if (row.favorite) stringResource(R.string.score_label_favorite, numbered) else numbered
    val label = if (row.justOpened) stringResource(R.string.score_label_just_opened, name) else name
    val taps = LocalScoreTaps.current.takeIf { checked == null }
    val opens = stringResource(if (taps != null) R.string.score_shows_details else R.string.score_opens)
    // A tap acts at once (on a tablet it shows the details); a second tap within the double-tap timeout opens the score
    // instead. The taps' times are read as they pass, so the first tap never waits to see whether a second follows.
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val watch = if (taps == null) Modifier else Modifier.pointerInput(taps, timeout) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Null when the touch is cancelled or turns into a scroll: then it is no tap at all.
            val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
            // The click, if this up makes one, runs in the main pass: it reads the tap's times. By the final pass it has
            // had its turn, so a click after that (a key, TalkBack) is not taken for this tap, nor is a tap that only
            // stopped a fling (no click).
            taps.armedDown = down.uptimeMillis
            taps.armedUp = up.uptimeMillis
            awaitPointerEvent(PointerEventPass.Final)
            taps.armedDown = null
        }
    }
    val click: () -> Unit = if (taps == null) onOpen else {
        {
            val down = taps.armedDown
            taps.armedDown = null
            val first = taps.lastRow?.takeIf { down != null && down - taps.lastUp <= timeout }
            if (first != null) {
                // A third tap starts over rather than opening again.
                taps.lastRow = null
                taps.open(first)
            } else {
                taps.lastRow = row.takeIf { down != null }
                taps.lastUp = taps.armedUp
                onOpen()
            }
        }
    }
    return then(watch).semantics {
        contentDescription = label
        // While selecting, whether the score is picked; otherwise whether it shows beside the list.
        if (checked != null) this.selected = checked else if (selected) this.selected = true
    }
        .combinedClickable(
            source,
            null,
            enabled = !row.missing,
            onClickLabel = if (checked == null) opens else null,
            role = if (checked == null) Role.Button else Role.Checkbox,
            onLongClickLabel = onLongPress?.let { stringResource(R.string.selection_select) },
            onLongClick = onLongPress,
            onClick = click,
        )
}

/**
 * "number · composer" (either alone when the other is missing), or "number · Missing from library" in the error colour; in the
 * accent-soft text colour on a selected item, as 0.3.0's. With neither it is left out, so the title centres on its own.
 */
@Composable
internal fun ScoreSubtitle(row: ScoreRowData, size: Int, missingInError: Boolean = true, selected: Boolean = false) {
    val c = NotaeTheme.colors
    // In a set the badge carries the place in the set, so the catalogue number says what it is.
    val number = row.number?.let { if (row.position != null) stringResource(R.string.details_number, it) else it }
    val text = listOfNotNull(number, if (row.missing) stringResource(R.string.score_missing) else row.composer).joinToString(" · ")
    if (text.isEmpty()) return
    Text(
        text,
        color = when {
            row.missing && missingInError -> c.error
            selected -> c.onAccentSoft
            else -> c.muted
        },
        fontSize = size.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 0.3.0's `PagePreview`: the thumbnail on paper with a 1 dp edge, or a document glyph until the scan draws it. [cropped]
 * fills the width and shows the top of the page; otherwise the whole page fits.
 */
@Composable
internal fun PagePreview(thumbnail: String?, modifier: Modifier = Modifier, radius: Dp = 14.dp, cropped: Boolean = false) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(radius)
    val image by rememberThumbnail(thumbnail)
    BoxWithConstraints(
        modifier.testTag(PAGE_TAG).clip(shape).border(BorderStroke(1.dp, c.paperEdge), shape),
        contentAlignment = Alignment.Center,
    ) {
        val glyph = minOf(40.dp, maxWidth / 2)
        // A page decoded after the card shows fades in over the glyph; one already in the cache shows at once.
        Crossfade(image, Modifier.fillMaxSize(), NotaeMotion.medium(), label = "page") { bitmap ->
            // The paper fades in with the page, instead of cutting in before it.
            Box(Modifier.fillMaxSize().background(if (bitmap != null) c.paper else c.pageBlank), contentAlignment = Alignment.Center) {
                if (bitmap != null) {
                    if (cropped) {
                        Image(bitmap, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth)
                    } else {
                        Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                } else {
                    Icon(painterResource(R.drawable.ic_document), null, Modifier.size(glyph), tint = c.muted)
                }
            }
        }
    }
}

/** 0.3.0's `FavoriteBadge`: a 16 dp accent star on a 24 dp card-coloured circle. */
@Composable
private fun FavoriteBadge(modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    Box(modifier.testTag(FAVORITE_BADGE_TAG).size(24.dp).clip(CircleShape).background(c.card), Alignment.Center) {
        Icon(painterResource(R.drawable.ic_star_filled), null, Modifier.size(16.dp), tint = c.accent)
    }
}

/** 0.3.0's `PositionBadge`: the item's number in its set, on an accent-soft pill at least 28 dp wide. */
@Composable
internal fun PositionBadge(position: UInt, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    Box(
        modifier.height(28.dp).widthIn(min = 28.dp).clip(RoundedCornerShape(14.dp)).background(c.accentSoft).padding(horizontal = 8.dp),
        Alignment.Center,
    ) {
        Text(position.toString(), Modifier.clearAndSetSemantics { }, color = c.onAccentSoft, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** "Just opened" on an accent pill as tall as the position badge; TalkBack reads it in the item's name instead. */
@Composable
internal fun JustOpenedChip(modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    Box(modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(c.accent).padding(horizontal = 10.dp), Alignment.Center) {
        Text(
            stringResource(R.string.just_opened),
            Modifier.clearAndSetSemantics { },
            color = c.onAccent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** 0.3.0's `MoreActions`: the ⋮, named after the score, the only way to its actions sheet. */
@Composable
internal fun MoreActions(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(stringResource(R.string.score_more_actions, title), painterResource(R.drawable.ic_more_vertical), onClick, modifier)
}
