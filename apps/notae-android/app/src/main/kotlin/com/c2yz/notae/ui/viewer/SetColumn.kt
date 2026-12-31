package com.c2yz.notae.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.VersionChoice
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.platform.LibraryTextReader
import com.c2yz.notae.platform.PageRange
import com.c2yz.notae.platform.PageSource
import com.c2yz.notae.platform.PageSourceFactory
import com.c2yz.notae.platform.scoreVersions
import com.c2yz.notae.platform.shownVersion
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** The piece a viewer shows: the set item (a set may hold the same score twice), else the score. */
internal val Viewer.piece: String get() = row.itemId ?: row.noteKey

/** The score has marks drawn by hand on its pages, which line by line does not show, and none on its lines. */
internal val Viewer.handDrawn: Boolean get() = overlay?.let { it.onPages && !it.onLines } == true

/** The score has native notation. */
internal val Viewer.hasLines: Boolean get() = notes?.byVersion.orEmpty().isNotEmpty()

/** The piece being read is the one this far down the window. */
private const val READING_LINE = 0.4f

/** How long a piece is on the reading line before it counts as shown, so a fling opens none it passes. */
private const val SHOWN_MILLIS = 120L

/**
 * Where a [SetColumn] is, kept over a rotation: row [row] of [rows] of [piece]. [goTo] scrolls to a row of a piece, once
 * it is open.
 */
internal class SetColumnState(piece: String? = null, row: Int = 0, rows: Int = 0) {
    var piece: String? = piece
        private set
    var row = row
        private set
    var rows = rows
        private set
    internal var target by mutableStateOf<Pair<String, Int>?>(null)

    fun goTo(piece: String, row: Int = 0) {
        target = piece to row
    }

    internal fun at(piece: String, row: Int, rows: Int) {
        this.piece = piece
        this.row = row
        this.rows = rows
    }

    companion object {
        val Saver = listSaver<SetColumnState, Any?>({ listOf(it.piece, it.row, it.rows) }) { SetColumnState(it[0] as String?, it[1] as Int, it[2] as Int) }
    }
}

/** A piece's files, open: its pages, or its lines (a [LineSheet]) with their bar map; or why they could not be. */
internal class OpenSheet(
    val pages: PageSource?,
    val bars: BarMap?,
    val error: String?,
    /** The part of each page its ink takes, all there is to show of its height; null for whole pages. */
    val spans: List<InkSpan>? = null,
) {
    /** Its lines, when it shows them. */
    val lines: LineSheet? get() = pages as? LineSheet

    /** The page number marks on the page or line [index] shown are kept under. */
    fun markPage(index: Int): Int = lines?.markPage(index) ?: (pages as? PageRange)?.pdfIndex(index) ?: index
}

/** What a [SetColumn] shows its pieces with. */
internal class ColumnLook(
    val pages: ViewLook,
    val linesOn: (Viewer) -> Boolean,
    val version: VersionChoice?,
    val linesZoom: Float,
    val windowDp: Float,
    val whitePaper: Boolean,
    /** The piece being drawn on, which keeps the lines it has until that is over. */
    val drawing: String?,
)

/**
 * A set as one column to scroll through (#252): [pieces], those near [current] in the set's order, one under another,
 * each after the first of the set under a rule with its place. A piece shows its lines ([ColumnLook.linesOn]) or, when it
 * has none, its pages: with [wholeWidth], among lines, as wide as the window or, in a set with any, in the size of the
 * notes ([sizedPageDp]), else as the viewer's look has them. The
 * others open around the current one as they are ready, and [onShow] tells which one is being read. With [only] (while
 * drawing) the column holds that piece alone. [onPage] gives the page read of the current piece, and [onBeyond] a turn
 * past an end of the set or, with [only], of the piece.
 */
@Composable
internal fun SetColumn(
    state: SetColumnState,
    pieces: List<Viewer>,
    current: String,
    only: String?,
    look: ColumnLook,
    wholeWidth: Boolean,
    open: PageSourceFactory,
    readText: LibraryTextReader,
    onLinesFailed: (Viewer) -> Unit,
    onShow: (String) -> Unit,
    onPage: (Int) -> Unit,
    onBeyond: (Int) -> Unit,
    onToggleBars: () -> Unit,
    modifier: Modifier,
    zoom: PageZoom,
    keys: PageKeys,
    overlay: @Composable (piece: Viewer, sheet: OpenSheet, index: Int) -> Unit,
) {
    val sheets = remember { mutableStateMapOf<String, OpenSheet>() }
    for (piece in pieces) {
        key(piece.piece) {
            val sheet = rememberSheet(piece, look, wholeWidth, open, readText) { onLinesFailed(piece) }
            SideEffect { if (sheet != null && sheets[piece.piece] !== sheet) sheets[piece.piece] = sheet }
            DisposableEffect(Unit) { onDispose { sheets.remove(piece.piece) } }
        }
    }
    val focused = modifier.answering(keys)
    // The pieces open without a gap around the current one, or around the one last read while that opens.
    val at = pieces.indexOfFirst { it.piece == current && it.piece in sheets }.takeIf { it >= 0 }
        ?: pieces.indexOfFirst { it.piece == state.piece && it.piece in sheets }
    if (at < 0) {
        Box(focused)
        return
    }
    var from = at
    var to = at
    if (only == null) {
        while (from > 0 && pieces[from - 1].piece in sheets) from--
        while (to < pieces.lastIndex && pieces[to + 1].piece in sheets) to++
    }
    val shown = pieces.subList(from, to + 1)
    val parts = shown.map { piece ->
        val sheet = sheets.getValue(piece.piece)
        // Drawn on, a page shows its margins too.
        val ink = sheet.spans?.let { spans -> spans.minOf { it.across.start }..spans.maxOf { it.across.endInclusive } }
            ?.takeIf { look.drawing != piece.piece } ?: 0f..1f
        val pageDp = sheet.pages?.takeIf { wholeWidth && piece.setHasLines && it.pageCount > 0 }
            ?.let { sizedPageDp(it.pageWidthPoints(0), ink, textAlone = !piece.hasLines, look.windowDp, look.linesZoom) } ?: 0f
        val sheetLook = sheet.lines?.files?.firstOrNull()?.let { file ->
            val width = sheet.pages?.takeIf { it.pageCount > 0 }?.pageWidthPoints(0) ?: 0f
            LINES_LOOK.copy(
                lineDp = linePageDp(file, width, look.windowDp, look.linesZoom) ?: 0f,
                blankDp = lineBlankDp(file, look.windowDp, look.linesZoom),
                whitePaper = look.whitePaper,
            )
        } ?: if (wholeWidth) ViewLook(scroll = true, twoPages = false, scale = ViewerScale.FitWidth, lineDp = pageDp) else look.pages
        val rows = remember(sheet, sheetLook.twoPages) { rowsFor(sheet.pages?.pageCount ?: 0, sheetLook.twoPages) }
        val place = piece.setPosition
        SheetPart(
            piece.piece,
            sheet.pages,
            rows,
            sheetLook,
            heading = place?.takeIf { it.position > 1u }?.let { { PieceRule(it.position.toInt(), it.total.toInt(), piece.row.title) } },
            message = sheet.error?.let { stringResource(R.string.viewer_cannot_open, it) },
            spans = sheet.spans?.map { it.down },
            across = if (sheet.lines == null) shownAcross(pageDp, ink, look.windowDp) else 0f..1f,
        ) { index -> overlay(piece, sheet, index) }
    }
    val live by rememberUpdatedState(parts)
    val itemOf = { piece: String, row: Int ->
        val part = live.indexOfFirst { it.key == piece }
        if (part < 0) null else live.take(part).sumOf { it.size } + row.coerceIn(0, live[part].size - 1)
    }
    // The first row on screen, in the parts as last laid out.
    val list = remember {
        val size = parts[at - from].size
        val row = if (state.piece == parts[at - from].key) sameFraction(state.row, state.rows, size) else 0
        LazyListState(parts.take(at - from).sumOf { it.size } + row)
    }
    // A piece drawn anew with more or fewer lines goes on from the same place.
    val before = remember { arrayOf(parts.associate { it.key to it.size }) }
    val sizes = parts.associate { it.key to it.size }
    if (sizes != before[0]) {
        val old = state.piece?.let { before[0][it] }
        val new = state.piece?.let { sizes[it] }
        if (old != null && new != null && old != new) {
            val first = parts.takeWhile { it.key != state.piece }.sumOf { it.size }
            Snapshot.withoutReadObservation { list.requestScrollToItem(first + sameFraction(state.row, old, new)) }
        }
        before[0] = sizes
    }
    // A new layout or notation size starts at its own scale from its first frame.
    remember(look.linesZoom, look.pages, wholeWidth) {
        zoom.reset()
        look
    }
    // A piece opened or gone to is the one read until the column is scrolled, however short it is.
    var held by remember { mutableStateOf<String?>(current) }
    var going by remember { mutableStateOf(false) }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress && !going }.collect { if (it) held = null } }
    LaunchedEffect(state.target, parts.map { it.key }) {
        val (piece, row) = state.target ?: return@LaunchedEffect
        val item = itemOf(piece, row) ?: return@LaunchedEffect
        going = true
        try {
            held = piece
            list.animateScrollToItem(item)
        } finally {
            going = false
        }
        state.target = null
    }
    val first by rememberUpdatedState(pieces[from].hasPrevious.not())
    val end by rememberUpdatedState(pieces[to].hasNext.not())
    val show by rememberUpdatedState(onShow)
    val read = read@{
        held?.let { return@read it }
        val visible = list.layoutInfo.visibleItemsInfo
        val item = when {
            end && !list.canScrollForward && list.canScrollBackward -> visible.lastOrNull()
            first && !list.canScrollBackward && list.canScrollForward -> visible.firstOrNull()
            else -> visible.lastOrNull { it.offset <= list.layoutInfo.viewportSize.height * READING_LINE }
        }
        item?.let { partKey(it.key) }
    }
    LaunchedEffect(list) {
        snapshotFlow { read() }.collectLatest { piece ->
            delay(SHOWN_MILLIS)
            piece?.let { show(it) }
        }
    }
    // The first row of the current piece on screen: its page for the bar, and the place a rotation comes back to.
    val page by rememberUpdatedState(onPage)
    LaunchedEffect(list, current) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.firstOrNull { partKey(it.key) == current }?.index }.collect { index ->
            val part = live.firstOrNull { it.key == current } ?: return@collect
            val row = (index ?: return@collect) - live.takeWhile { it.key != current }.sumOf { it.size }
            if (row !in 0 until part.size) return@collect
            state.at(current, row, part.size)
            part.rows.getOrNull(row)?.let { page(it.first) }
        }
    }
    ScrolledParts(
        parts,
        list,
        onToggleBars,
        // A piece still opening is not the end of the set.
        { by -> if (only != null || (if (by > 0) end else first)) onBeyond(by) },
        focused,
        zoom,
        keys,
    )
}

/** Where a piece of a set begins: a rule with its place in the middle; a screen reader names the piece too. */
@Composable
private fun PieceRule(position: Int, total: Int, title: String) {
    val c = NotaeTheme.colors
    val spoken = stringResource(R.string.viewer_piece_cue, position, total, title)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 20.dp)
            .clearAndSetSemantics {
                contentDescription = spoken
                heading()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(c.muted.copy(alpha = 0.4f)))
        Text("$position / $total", Modifier.padding(horizontal = 12.dp), color = c.muted, fontSize = 14.sp)
        Box(Modifier.weight(1f).height(1.dp).background(c.muted.copy(alpha = 0.4f)))
    }
}

/**
 * [viewer]'s files for a column in [look], closed as it leaves: the lines drawn for the window's width when they are on
 * and it has some, else its pages in the version shown, with [trim] without their blank ends. Null until they are open; an
 * open one stays while another drawing opens.
 */
@Composable
private fun rememberSheet(viewer: Viewer, look: ColumnLook, trim: Boolean, open: PageSourceFactory, readText: LibraryTextReader, onLinesFailed: () -> Unit): OpenSheet? {
    val score = viewer.row.noteKey
    var pdf by remember(score) { mutableStateOf<PageSource?>(null) }
    var error by remember(score) { mutableStateOf<String?>(null) }
    LaunchedEffect(score) {
        holdOpen({ open(viewer.uri, viewer.row.relativePath) }, { pdf = it }) { error = it.message ?: it.toString() }
    }
    val versions = remember(pdf, viewer.versions, viewer.modernFromPage) { pdf?.let { scoreVersions(viewer, it.pageCount) }.orEmpty() }
    val version = shownVersion(versions.map { versionLabel(it.name) }, look.version)
    val pages = remember(pdf, versions, version) {
        pdf?.let { source -> if (versions.isEmpty()) source else PageRange(source, version?.let { versions[it].pages } ?: List(source.pageCount) { it }) }
    }
    var tooWideFiles by remember(score) { mutableStateOf(emptySet<String>()) }
    val drawings = viewer.notes.takeIf { pdf != null }.drawingsOf(if (versions.isEmpty()) 0 else version, tooWideFiles)
    var lines by remember(score) { mutableStateOf<OpenSheet?>(null) }
    val wanted = when {
        !look.linesOn(viewer) -> emptyList()
        look.drawing == viewer.piece -> lines?.lines?.files.orEmpty()
        else -> pickLines(drawings, lineRoomDp(look.windowDp), look.linesZoom, viewer.overlay)
    }
    LaunchedEffect(score, wanted) {
        if (wanted.isEmpty()) {
            lines = null
            return@LaunchedEffect
        }
        holdOpen({ LineSheet.open(wanted) { open(viewer.uri, it) } }, { opened ->
            val wide = opened.tooWide()
            if (wide.isEmpty()) lines = OpenSheet(opened, null, null) else tooWideFiles = tooWideFiles + wide.map { it.path }
        }) { onLinesFailed() }
    }
    val drawn = lines
    val trimmed = pages?.takeIf { trim && wanted.isEmpty() && it.pageCount <= MOST_TRIMMED }
    val spans by produceState<Pair<PageSource, List<InkSpan>>?>(null, trimmed) {
        value = trimmed?.let { source -> source to List(source.pageCount) { inkSpan(source, it) } }
    }
    var bars by remember(score) { mutableStateOf<Pair<LineSheet, BarMap>?>(null) }
    LaunchedEffect(drawn) {
        val sheet = drawn?.lines ?: return@LaunchedEffect
        bars = sheet.bars { readBarMap(readText, viewer.uri, it) }?.let { sheet to it }
    }
    val failed = error
    return when {
        failed != null -> remember(failed) { OpenSheet(null, null, failed) }
        wanted.isNotEmpty() && drawn != null -> remember(drawn, bars) { OpenSheet(drawn.pages, bars?.takeIf { it.first === drawn.lines }?.second, null) }
        wanted.isEmpty() && trimmed != null -> spans?.takeIf { it.first === trimmed }?.let { ready ->
            remember(ready, viewer.overlay) {
                OpenSheet(trimmed, null, null, ready.second.mapIndexed { at, span -> span.with(viewer.overlay, (trimmed as? PageRange)?.pdfIndex(at) ?: at) })
            }
        }
        wanted.isEmpty() && pages != null -> remember(pages) { OpenSheet(pages, null, null) }
        else -> null
    }
}
