package com.c2yz.notae.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LayoutPrefs
import com.c2yz.notae.core.LineFile
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.core.ViewerLayout
import com.c2yz.notae.core.ViewerNotes
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.nav.screenContent
import com.c2yz.notae.platform.LibraryTextReader
import com.c2yz.notae.platform.PageRange
import com.c2yz.notae.platform.PageSource
import com.c2yz.notae.platform.PageSourceFactory
import com.c2yz.notae.platform.PdfPageSource
import com.c2yz.notae.platform.readLibraryText
import com.c2yz.notae.platform.scoreVersions
import com.c2yz.notae.platform.shownVersion
import com.c2yz.notae.ui.components.AnimatedOverlay
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.ModalSurface
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.details.NoteBlock
import com.c2yz.notae.ui.library.NoteEditor
import com.c2yz.notae.ui.sets.closeOnEscape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Notae's viewer: a bar with Back, the score's title and the page over its pages ([PageArea]). It is drawn over the
 * screen that opened it; Back (the button, the gesture or Escape) closes it through the core. A tap in the middle of
 * the page hides or shows the bar, and the screen stays on while the viewer shows. In a set, turning past the last
 * page opens the next piece and turning before the first opens the previous one at its last page; a short cue names
 * the piece and its place, or says the set ends there. [openPages] opens the score's pages; by default with
 * [PdfPageSource]. A score with at least two valid versions ([scoreVersions]) shows only the pages of the stored
 * version, or All pages (picked in the View menu); page numbers on screen count within those pages, while drawings stay
 * on their PDF pages. A score with native notation can show that line by line instead: the drawing of the version on
 * screen, or every version's one after another ([drawingsOf]), for the window's width ([pickLines]), in the app's colours; a
 * version without one, or whose drawings are all [tooWide], shows its pages. It opens so when the Native notation setting is on and
 * the piece has no hand drawings on its PDF alone (which say so in a cue); the View menu's switch turns it off or on for
 * the piece on screen. Draw draws on what is on screen: marks on lines are kept apart from those on the pages, with the
 * width they were made on. A pinch that zooms past another width's drawing takes it. When the file cannot be opened the
 * PDF stays.
 *
 * A drawing with a bar map ([LineFile.bars], read with [readFile]) takes notes on bars ([BarNotesLayer]): Note arms one
 * tap on a bar, a long press on a bar does the same, and Notes · N lists them (a panel beside the lines on a wide window,
 * else a sheet). On a phone the two buttons sit in a bar under the lines. Without a bar map nothing of this shows.
 *
 * With [near], the pieces of the set around this one, a set read line by line or with its pages scrolled is one column
 * ([SetColumn]): scrolling goes on into the next piece, and the core hears which one is on screen. Turned pages, and
 * a score outside a set, stay as above.
 */
@Composable
fun ViewerScreen(
    viewer: Viewer,
    onAction: (Action) -> Unit,
    openPages: PageSourceFactory? = null,
    layout: LayoutPrefs? = null,
    near: List<Viewer> = emptyList(),
    readFile: LibraryTextReader? = null,
) {
    val stylusSeen = layout?.stylusSeen ?: false
    val stored = Triple(layout?.viewerLayout ?: ViewerLayout.AUTO, layout?.viewerPages ?: ViewerPages.AUTO, layout?.viewerScale ?: ViewerScale.Auto)
    val choice = layout?.viewerVersion
    val c = NotaeTheme.colors
    val resolver = LocalContext.current.contentResolver
    val open = openPages ?: { treeUri, path -> PdfPageSource.open(resolver, treeUri, path) }
    val readText = readFile ?: { treeUri, path -> readLibraryText(resolver, treeUri, path) }
    var source by remember(viewer.row.noteKey) { mutableStateOf<PageSource?>(null) }
    var error by remember(viewer.row.noteKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(viewer.row.noteKey) {
        holdOpen({ open(viewer.uri, viewer.row.relativePath) }, { source = it }) { error = it.message ?: it.toString() }
    }
    // The score's versions and the one shown (null for All pages), then its pages, or null for the whole score with no
    // choice. Only the source above is closed.
    val versions = remember(source, viewer.versions, viewer.modernFromPage) { source?.let { scoreVersions(viewer, it.pageCount) }.orEmpty() }
    val labels = versions.map { versionLabel(it.name) }
    val version = shownVersion(labels, choice)
    val range = remember(source, versions, version) {
        source?.takeIf { versions.isNotEmpty() }?.let { pdf -> PageRange(pdf, version?.let { versions[it].pages } ?: List(pdf.pageCount) { it }) }
    }
    val shown: PageSource? = range ?: source
    val pdfIndex = { index: Int -> range?.pdfIndex(index) ?: index }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // The piece on screen: the set item (a set may hold the same score twice), else the score.
    val piece = viewer.piece
    // What stays while the viewer goes through a set: the set, or without one (or alone in it) the piece.
    val kept = viewer.setId?.takeIf { near.size > 1 } ?: piece
    val configuration = LocalConfiguration.current
    val look = resolveLook(
        stored.first,
        stored.second,
        stored.third,
        configuration.screenWidthDp > configuration.screenHeightDp,
        windowWidthClass(),
        windowHeightClass(),
    )
    // The line-by-line view: the drawings of the version on screen, as the core gives them, every version's for
    // All pages, the first's for a score without versions; a version without them shows its pages. Not offered before the PDF opened, so a PDF that
    // cannot be opened says so. On by the setting unless the piece has hand drawings on the PDF alone; the View menu's
    // switch decides for the piece on screen.
    val hasLines = viewer.hasLines
    val handDrawn = viewer.handDrawn
    val nativeNotation = layout?.nativeNotation ?: false
    // White background is paper-white notes in the dark theme; the light theme's background is already light, so there it
    // is neither offered nor applied.
    val darkTheme = NotaeTheme.dark
    val whitePaper = darkTheme && layout?.whitePaper == true
    // In a set the switch is for all of it.
    var setLines by rememberSaveable(kept) { mutableStateOf<Boolean?>(null) }
    var pieceLines by rememberSaveable(kept) { mutableStateOf(emptyMap<String, Boolean>()) }
    val linesFor = { of: Viewer -> pieceLines[of.piece] ?: ((setLines ?: nativeNotation) && !of.handDrawn) }
    val linesOn = linesFor(viewer)
    // A set scrolls as one column when it is read line by line or its pages are scrolled. A piece without native notation
    // (a text, a scan) read line by line is such a column too, alone as well: its pages as wide as the window.
    val linesColumn = if (near.size > 1) setLines ?: nativeNotation else linesOn && !hasLines
    val column = linesColumn || (near.size > 1 && look.scroll)
    val columnPieces = near.ifEmpty { listOf(viewer) }
    val columnState = rememberSaveable(kept, saver = SetColumnState.Saver) { SetColumnState() }
    // Drawings found too wide once opened: their lines did not break, so the next width that fits is taken, else the PDF.
    var tooWideFiles by remember(piece) { mutableStateOf(emptySet<String>()) }
    val drawings = viewer.notes.takeIf { source != null }.drawingsOf(if (range != null) version else 0, tooWideFiles)
    // The notes' size, as a part of their printed size: the stored notation size, then as pinched; a pinch past another
    // width's drawing takes it. The drawing is the widest whose lines fit the window less its side margins at that size.
    val notationSize = layout?.notationSize?.toInt() ?: DEFAULT_NOTATION_SIZE
    var linesZoom by rememberSaveable(kept, notationSize) { mutableFloatStateOf(notationSize / 100f) }
    val windowDp = configuration.screenWidthDp.toFloat()
    val roomDp = lineRoomDp(windowDp)
    val pickAt = { zoomed: Float -> pickLines(drawings, roomDp, zoomed, viewer.overlay) }
    // Open only while the view is on; until it is, the PDF stays. Another drawing replaces it once open.
    var lines by remember(piece, linesOn) { mutableStateOf<LineSheet?>(null) }
    // Drawing: the session while drawing mode is on, saved when it ends, on Previous/Next and on leaving.
    var session by remember(piece) { mutableStateOf<DrawSession?>(null) }
    // The lines drawn on stay until that is over.
    val linesFiles = if (session != null) lines?.files.orEmpty() else pickAt(linesZoom)
    // The View menu's stepper, for a drawing of a width: the size chosen, or less where the lines fill the room, and the
    // next ones; no larger once that would show the same.
    val notationStepper = linesFiles.firstOrNull()?.let { file ->
        lineScale(file, windowDp, linesZoom)?.let { scale ->
            val now = (linesZoom * 100).roundToInt()
            val larger = notationStep(now, larger = true)?.takeIf { size ->
                val zoomed = size / 100f
                val next = pickAt(zoomed).firstOrNull()?.let { lineScale(it, windowDp, zoomed) }
                next != null && next > scale + 0.005f
            }
            NotationStepper((min(scale, linesZoom) * 100).roundToInt(), notationStep(now, larger = false), larger)
        }
    } ?: (linesZoom * 100).roundToInt().takeIf { linesColumn && viewer.setHasLines }?.let { now ->
        // A piece shown by its pages among others' lines: their size, which its pages follow.
        NotationStepper(now, notationStep(now, larger = false), notationStep(now, larger = true))
    }
    // Also while the PDF is still opening, as after a rotation: no drawing starts that the lines would cover.
    val linesShown = linesOn && if (source == null) hasLines else linesFiles.isNotEmpty()
    // Not by the path, which is unknown until the PDF is open again after a rotation. [lineCount] is how many lines
    // [line] counts in, so another drawing (a pinch, a rotation) opens at the same place.
    var line by rememberSaveable(piece, choice) { mutableIntStateOf(0) }
    var lineCount by rememberSaveable(piece, choice) { mutableIntStateOf(0) }
    // The first page on screen, kept across a rotation that changes how pages pair. Another version starts again only in
    // a score with versions or a split: without them it is the same whole PDF. Not by the range, which is unknown until
    // the PDF is open again after a rotation.
    val parts = viewer.versions to viewer.modernFromPage
    var page by rememberSaveable(piece, choice.takeIf { viewer.versions.isNotEmpty() || viewer.modernFromPage != null }, parts) { mutableIntStateOf(0) }
    var bars by remember { mutableStateOf(true) }
    val zoom = remember(kept, choice) { PageZoom() }
    var viewMenu by remember { mutableStateOf(false) }
    var notes by remember(piece) { mutableStateOf(false) }
    // "In this set only" turned off, waiting for the confirmation.
    var leavingSetOnly by remember(piece) { mutableStateOf(false) }
    var showDrawings by remember { mutableStateOf(true) }
    var clearing by remember(piece) { mutableStateOf(false) }
    var textRequest by remember(piece) { mutableStateOf<TextRequest?>(null) }
    var stylusReported by remember { mutableStateOf(stylusSeen) }
    // Turning back from a piece's first page opens the previous piece at its last page.
    var openAtEnd by remember { mutableStateOf(false) }
    LaunchedEffect(shown, piece) {
        val pages = shown ?: return@LaunchedEffect
        if (openAtEnd) {
            page = rowsFor(pages.pageCount, look.twoPages).lastOrNull()?.first ?: 0
            openAtEnd = false
        }
    }
    // The piece and its place in the set as each piece opens, or where the set ends; gone after a moment.
    val place = viewer.setPosition
    val arrival = place?.let { stringResource(R.string.viewer_piece_cue, it.position.toInt(), it.total.toInt(), viewer.row.title) }
    val setStart = stringResource(R.string.viewer_set_start)
    val setEnd = stringResource(R.string.viewer_set_end)
    // The text stays while the cue fades out; each new cue restarts the wait.
    var cue by remember { mutableStateOf("") }
    var cueShown by remember { mutableStateOf(false) }
    var cues by remember { mutableIntStateOf(0) }
    val showCue = { text: String ->
        cue = text
        cueShown = true
        cues++
    }
    val keptOnPdf = stringResource(R.string.viewer_lines_has_drawings)
    LaunchedEffect(piece) {
        // In a column the rule over the piece says it.
        if (column) return@LaunchedEffect
        arrival?.let(showCue)
        if (nativeNotation && hasLines && handDrawn && setLines == null && piece !in pieceLines) {
            // After the piece's cue has faded.
            if (arrival != null) delay(CUE_MILLIS + CUE_GAP_MILLIS)
            showCue(keptOnPdf)
        }
    }
    val linesFailed = stringResource(R.string.viewer_lines_failed)
    LaunchedEffect(piece, linesFiles, linesOn) {
        if (!linesOn) return@LaunchedEffect
        if (linesFiles.isEmpty()) {
            // A version without drawings, or none that fits: its pages.
            lines = null
            return@LaunchedEffect
        }
        holdOpen({ LineSheet.open(linesFiles) { open(viewer.uri, it) } }, { opened ->
            val wide = opened.tooWide()
            if (wide.isNotEmpty()) {
                // Held until the next drawing opens, or the PDF shows.
                tooWideFiles = tooWideFiles + wide.map { it.path }
            } else {
                if (lineCount > 0 && lineCount != opened.pageCount) line = sameFraction(line, lineCount, opened.pageCount)
                lineCount = opened.pageCount
                lines = opened
            }
        }) {
            pieceLines = pieceLines + (piece to false)
            showCue(linesFailed)
        }
    }
    // The bar map of the lines on screen; a file that is missing or not a bar map is none.
    var barMap by remember(piece) { mutableStateOf<BarMap?>(null) }
    LaunchedEffect(lines) { barMap = lines?.bars { readBarMap(readText, viewer.uri, it) } }
    // A pinch, once it rests, that zooms past another drawing's width takes that drawing.
    LaunchedEffect(zoom, lines, drawings, roomDp, viewer.overlay, session == null) {
        if (lines == null || session != null || drawings.all { it.size < 2 }) return@LaunchedEffect
        snapshotFlow { zoom.factor }.collectLatest { factor ->
            delay(PINCH_REST_MILLIS)
            val wanted = linesZoom * factor
            if (pickAt(wanted) != pickAt(linesZoom)) linesZoom = wanted
        }
    }
    LaunchedEffect(cues) {
        delay(CUE_MILLIS)
        cueShown = false
    }
    val drawOnPdf = stringResource(R.string.viewer_lines_draw_on_pdf)
    val setId = viewer.setId
    val itemId = viewer.row.itemId
    // Marks go on the score, or on the set item while it is "In this set only" (as the switch is when they are saved).
    val setOnly by rememberUpdatedState(viewer.overlaySetOnly)
    // Switched on, until the core's snapshot says so: a quick Done or Next then still saves to the item, not the score.
    var pendingSetOnly by remember(piece) { mutableStateOf(false) }
    val noteKey = viewer.row.noteKey
    val save = { drawn: DrawSession? ->
        if (drawn != null && drawn.changed) {
            onAction(
                if ((setOnly || pendingSetOnly) && setId != null && itemId != null) Action.SaveOverlay(setId, itemId, drawn.overlay())
                else Action.SaveScoreOverlay(noteKey, drawn.overlay()),
            )
        }
    }
    // The switch moved the marks (the item's own copy, or the score's again): drawing goes on over the marks now shown.
    LaunchedEffect(viewer.overlaySetOnly) {
        if (viewer.overlaySetOnly) pendingSetOnly = false
        val old = session ?: return@LaunchedEffect
        session = drawSession(viewer.overlay, noteKey, layout, old.tool)
    }
    // Lines not yet saved go where they were drawn before the switch moves the marks; drawing goes on from them.
    val saveBeforeSwitch = {
        session?.let { drawn ->
            save(drawn)
            session = drawSession(drawn.overlay(), noteKey, layout, drawn.tool)
        }
    }
    // On, the item takes the marks on screen, the unsaved ones too; off, after a confirmation, its own are deleted.
    val switchSetOnly = { on: Boolean ->
        if (setId != null && itemId != null) {
            if (on) {
                saveBeforeSwitch()
                pendingSetOnly = true
                onAction(Action.SaveOverlay(setId, itemId, session?.overlay() ?: viewer.overlay ?: Overlay(noteKey, emptyList())))
            } else {
                leavingSetOnly = true
            }
        }
    }
    val finishDrawing = {
        save(session)
        session = null
    }
    DisposableEffect(piece) {
        onDispose { save(session) }
    }
    // The piece before or after, from the one a turn under way goes to.
    val stepColumn = { by: Int ->
        val from = near.indexOfFirst { it.piece == (columnState.target?.first ?: piece) }
        near.getOrNull(from + by)?.takeIf { from >= 0 }?.let { columnState.goTo(it.piece) }
    }
    val step = { by: Int ->
        finishDrawing()
        if (column) stepColumn(by) else onAction(if (by > 0) Action.ViewerNext else Action.ViewerPrevious)
        Unit
    }
    val turnBeyond: (Int) -> Unit = { by ->
        when {
            setId == null -> Unit
            column && (if (by > 0) viewer.hasNext else viewer.hasPrevious) -> step(by)
            by > 0 && viewer.hasNext -> {
                finishDrawing()
                onAction(Action.ViewerNext)
            }
            by < 0 && viewer.hasPrevious -> {
                finishDrawing()
                openAtEnd = true
                onAction(Action.ViewerPrevious)
            }
            else -> showCue(if (by > 0) setEnd else setStart)
        }
    }
    // Android may end the app once it is in the background: save what is drawn when it stops.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val saveNow by rememberUpdatedState { save(session) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) saveNow() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var editing by remember(piece) { mutableStateOf<ViewerNote?>(null) }
    // Notes on bars: shown over a drawing with a bar map. Note arms one tap; the bar whose note is being written; the list.
    val barTools = lines != null && barMap != null && session == null
    var noteArmed by remember(kept) { mutableStateOf(false) }
    // The score and its bar: in a column a bar of another piece on screen can be the one.
    var barEditing by remember(kept) { mutableStateOf<Pair<String, Int>?>(null) }
    var barListOpen by remember(piece) { mutableStateOf(false) }
    val barList = barListOpen && barTools
    // Each jump to a bar's line lays the lines out again from that line.
    var jumps by remember(piece) { mutableIntStateOf(0) }
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = notes || editing != null || session != null || barEditing != null || barList,
        onBackCompleted = {
            when {
                barEditing != null -> barEditing = null
                barList -> barListOpen = false
                editing != null -> editing = null
                notes -> notes = false
                else -> finishDrawing()
            }
        },
    )
    ClaimBack(notes || editing != null || session != null || barEditing != null || barList)
    val compact = windowWidthClass() == WidthClass.COMPACT
    val wide = windowWidthClass() == WidthClass.EXPANDED
    val rows = rowsFor(shown?.pageCount ?: 0, look.twoPages && !linesColumn)
    // Lines are not pages, so they are not counted.
    val pageCount = shown?.takeIf { lines == null }?.let { stringResource(R.string.viewer_page_of, page + 1, it.pageCount) }
    // With versions the bar names the one on screen, or All pages, before the page count.
    val versionName = if (range == null) null else version?.let { labels[it] } ?: stringResource(R.string.viewer_version_all)
    // Previous and Next piece: in the top bar, or on a phone in a bar of their own under the pages.
    val previousButton = @Composable {
        IconButton(stringResource(R.string.viewer_previous_piece), painterResource(R.drawable.ic_chevron_left), { step(-1) }, enabled = viewer.hasPrevious)
    }
    val nextButton = @Composable {
        IconButton(stringResource(R.string.viewer_next_piece), painterResource(R.drawable.ic_chevron_right), { step(1) }, enabled = viewer.hasNext)
    }
    val pieceButtons = @Composable {
        previousButton()
        nextButton()
    }
    // Note and Notes · N: in the top bar, or on a phone in the bar under the lines.
    val barButtons = @Composable {
        IconButton(stringResource(R.string.bar_note), painterResource(R.drawable.ic_add), { noteArmed = !noteArmed }, selected = noteArmed)
        PillButton(stringResource(R.string.bar_notes_count, viewer.barNotes.size), {
            notes = false
            barListOpen = !barListOpen
        }, tonal = barList && wide)
    }
    val goToBar = { bar: Int ->
        barMap?.placeOf(bar)?.let {
            if (column) columnState.goTo(piece, it.line)
            line = it.line
            jumps++
        }
        if (!wide) barListOpen = false
    }
    // The pages answer their keys wherever the focus is on this screen, unless what has it takes them (a button its
    // Space, a field its text). The dialogs and the notes sheet lie outside, so their keys never reach the pages. Once
    // the focus leaves this screen with none of them open (a dialog closed), it goes back to the pages.
    val pageKeys = remember { PageKeys() }
    SideEffect { pageKeys.edgeTaps = layout?.edgeTaps != false }
    var screenFocused by remember { mutableStateOf(false) }
    val overlayOpen = viewMenu || clearing || leavingSetOnly || textRequest != null || editing != null || (notes && !wide) ||
        barEditing != null || (barList && !wide)
    LaunchedEffect(screenFocused, overlayOpen) { if (!screenFocused && !overlayOpen) pageKeys.focusPages() }
    Column(
        Modifier
            .fillMaxSize()
            // The bar slides with the pages, as one sheet over the screen below (#248).
            .screenContent(c.background)
            .background(c.background)
            .onFocusChanged { screenFocused = it.hasFocus }
            .onPreviewKeyEvent { event ->
                (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) onAction(Action.CloseViewer) }
            }
            .onKeyEvent(pageKeys::handle),
    ) {
        AnimatedVisibility(bars || error != null || session != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(stringResource(R.string.viewer_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.CloseViewer) })
                Column(Modifier.weight(1f)) {
                    Text(
                        viewer.row.title,
                        color = c.foreground,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val setName = viewer.setName
                    val setPlace = setName?.let { name -> place?.let { stringResource(R.string.viewer_set_place, name, it.position.toInt(), it.total.toInt()) } }
                    // On a phone the version and the page count end the line under the title, so the title keeps its
                    // room; a long set name gives way to them, then the version to the page count.
                    Row {
                        setPlace?.let {
                            Text(it, Modifier.weight(1f, fill = false), color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (compact) {
                            Row {
                                versionName?.let {
                                    Text(
                                        if (setPlace != null) " · $it" else it,
                                        Modifier.weight(1f, fill = false),
                                        color = c.muted,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                pageCount?.let {
                                    Text(if (setPlace != null || versionName != null) " · $it" else it, color = c.muted, fontSize = 14.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                if (!compact) {
                    Row {
                        versionName?.let { Text(it, color = c.muted, fontSize = 15.sp, maxLines = 1) }
                        pageCount?.let { Text(if (versionName != null) " · $it" else it, color = c.muted, fontSize = 15.sp, maxLines = 1) }
                    }
                }
                // The eye shows or hides the drawings; on a phone it is a row of the View menu instead.
                val canHideDrawings = session == null && if (linesShown) viewer.overlay?.onLines == true else viewer.overlay?.onPages == true
                Box {
                    IconButton(stringResource(R.string.viewer_view), painterResource(R.drawable.ic_book_open), { viewMenu = true }, selected = viewMenu)
                    ViewMenu(
                        look,
                        stored,
                        zoom.percent.takeIf { zoom.factor != 1f },
                        viewMenu,
                        { viewMenu = false },
                        showDrawings.takeIf { compact && canHideDrawings },
                        { showDrawings = !showDrawings },
                        labels.takeIf { range != null }.orEmpty(),
                        version,
                        { onAction(Action.SetViewerVersion(it)) },
                        linesOn.takeIf { drawings.isNotEmpty() || !hasLines },
                        { on ->
                            finishDrawing()
                            if (near.size > 1) setLines = on
                            pieceLines = mapOf(piece to on)
                        },
                        whitePaper.takeIf { darkTheme && (hasLines || near.any { it.hasLines }) },
                        { onAction(Action.SetWhitePaper(it)) },
                        { l, p, s -> onAction(Action.SetViewerLook(l, p, s)) },
                        notationStepper,
                        { size ->
                            linesZoom = size / 100f
                            onAction(Action.SetNotationSize(size.toUShort()))
                        },
                    )
                }
                if (canHideDrawings && !compact) {
                    IconButton(
                        stringResource(if (showDrawings) R.string.drawings_hide else R.string.drawings_show),
                        painterResource(if (showDrawings) R.drawable.ic_eye_off else R.drawable.ic_eye),
                        { showDrawings = !showDrawings },
                    )
                }
                if (barTools && !compact) barButtons()
                IconButton(
                    stringResource(R.string.viewer_draw),
                    painterResource(R.drawable.ic_edit),
                    {
                        if (session != null) {
                            finishDrawing()
                        } else {
                            // Lines still opening would come over the drawing: it is on the PDF then.
                            if (linesShown && lines == null) {
                                showCue(drawOnPdf)
                                pieceLines = pieceLines + (piece to false)
                            }
                            showDrawings = true
                            session = drawSession(viewer.overlay, viewer.row.noteKey, layout)
                        }
                    },
                    selected = session != null,
                )
                if (setId != null && !compact) pieceButtons()
                IconButton(stringResource(R.string.viewer_notes), painterResource(R.drawable.ic_note), {
                    barListOpen = false
                    notes = !notes
                }, selected = notes && wide)
            }
        }
        val drawing = session
        val drawBar = @Composable { drawn: DrawSession ->
            DrawToolBar(
                drawn,
                onColor = { tool, color -> onAction(Action.SetDrawColor(tool, color)) },
                onClearPage = { clearing = true },
                onDone = finishDrawing,
                setOnly = viewer.overlaySetOnly.takeIf { itemId != null },
                onSetOnly = switchSetOnly,
            )
        }
        if (drawing != null && !compact) drawBar(drawing)
        if (viewer.contentChanged) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(20.dp), tint = c.error)
                Text(stringResource(R.string.viewer_content_changed), color = c.error, fontSize = 15.sp)
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            error?.takeUnless { column }?.let { Text(stringResource(R.string.viewer_cannot_open, it), Modifier.padding(24.dp), color = c.error, fontSize = 15.sp) }
            val sheet = lines
            val stylusTouched = {
                if (!stylusSeen && !stylusReported) {
                    stylusReported = true
                    onAction(Action.StylusSeen)
                }
            }
            val barNotes = @Composable { of: Viewer, index: Int, map: BarMap ->
                val score = of.row.noteKey
                BarNotesLayer(
                    index,
                    map,
                    of.barNotes,
                    noteArmed,
                    { bar ->
                        noteArmed = false
                        barEditing = score to bar
                    },
                    { bar -> barEditing = score to bar },
                    { bar -> onAction(Action.DeleteBarNote(score, bar.toUInt())) },
                )
            }
            // The marks on a page, or on a line of a strip, of a piece; those of the piece on screen take the pen.
            val drawings = @Composable { of: Viewer, number: Int, strip: LineSheet? ->
                val drawn = session?.takeIf { of.piece == piece }
                PageDrawings(
                    number,
                    drawn?.overlay() ?: of.overlay,
                    drawn,
                    showDrawings,
                    stylusSeen || stylusReported,
                    stylusTouched,
                    strip,
                    if (strip != null && !whitePaper) c.foreground else Color.Black,
                ) { textRequest = it }
            }
            // A new part is a new set of pages: the pager starts afresh rather than reading the old part's rows.
            if (column) {
                key(kept, choice) {
                    SetColumn(
                        columnState,
                        columnPieces,
                        piece,
                        only = piece.takeIf { session != null },
                        look = ColumnLook(look, linesFor, choice, linesZoom, windowDp, whitePaper, piece.takeIf { session != null }),
                        wholeWidth = linesColumn,
                        open = open,
                        readText = readText,
                        onLinesFailed = { of ->
                            pieceLines = pieceLines + (of.piece to false)
                            showCue(linesFailed)
                        },
                        onShow = { shownPiece -> if (shownPiece != piece && session == null) onAction(Action.ViewerShow(shownPiece)) },
                        onPage = { page = it },
                        onBeyond = turnBeyond,
                        onToggleBars = { bars = !bars },
                        modifier = Modifier.fillMaxSize(),
                        zoom = zoom,
                        keys = pageKeys,
                    ) { of, sheetOf, index ->
                        drawings(of, sheetOf.markPage(index), sheetOf.lines)
                        sheetOf.bars?.takeIf { session == null }?.let { barNotes(of, index, it) }
                    }
                }
            } else if (sheet != null) {
                val drawn = sheet.files.first()
                val pageDp = linePageDp(drawn, sheet.pageWidthPoints(0), windowDp, linesZoom)
                val blankDp = lineBlankDp(drawn, windowDp, linesZoom)
                val linesLook = LINES_LOOK.copy(lineDp = pageDp ?: 0f, blankDp = blankDp, whitePaper = whitePaper)
                val map = barMap?.takeIf { barTools }
                key(sheet, jumps) {
                    PageArea(sheet, linesLook, line, { line = it }, { bars = !bars }, Modifier.fillMaxSize(), zoom, turnBeyond, pageKeys) { index ->
                        drawings(viewer, sheet.markPage(index), sheet)
                        if (map != null) barNotes(viewer, index, map)
                    }
                }
            } else shown?.takeUnless { openAtEnd }?.let { pages ->
                key(pages) {
                    PageArea(
                        pages,
                        look,
                        page,
                        { first -> page = first },
                        { bars = !bars },
                        Modifier.fillMaxSize(),
                        zoom,
                        turnBeyond,
                        pageKeys,
                    ) { index ->
                        drawings(viewer, pdfIndex(index), null)
                    }
                }
            }
            if (viewer.showHint) ViewerHint({ onAction(Action.ViewerHintSeen) }, Modifier.align(Alignment.BottomCenter))
            androidx.compose.animation.AnimatedVisibility(cueShown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) { SetCue(cue) }
        }
        // On a wide window the notes sit beside the score instead of over it.
        AnimatedVisibility(
            wide && notes,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            NotesPanel(stringResource(R.string.viewer_notes), { notes = false }) { NotesContent(viewer) { note -> editing = note } }
        }
        AnimatedVisibility(
            wide && barList,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            NotesPanel(stringResource(R.string.bar_notes_title), { barListOpen = false }) { BarNotesList(viewer.barNotes, goToBar) }
        }
        }
        if (compact && (setId != null || barTools)) {
            AnimatedVisibility(bars || session != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (setId != null) previousButton()
                    if (barTools) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { barButtons() }
                    if (setId != null) nextButton()
                }
            }
        }
        if (drawing != null && compact) drawBar(drawing)
    }
        if (clearing) {
            ConfirmDrawingDialog(stringResource(if (lines != null) R.string.draw_clear_lines_question else R.string.draw_clear_question), stringResource(R.string.draw_clear), { clearing = false }) {
                clearing = false
                // Every page on screen: one, or the two of a landscape spread.
                lines?.let { session?.clearLines(it) } ?: rows.getOrNull(rowOf(page, rows))?.forEach { session?.clearPage(pdfIndex(it)) }
            }
        }
        if (leavingSetOnly) {
            ConfirmDrawingDialog(stringResource(R.string.draw_set_only_off_question), stringResource(R.string.draw_set_only_off), { leavingSetOnly = false }) {
                leavingSetOnly = false
                saveBeforeSwitch()
                pendingSetOnly = false
                if (setId != null && itemId != null) onAction(Action.SetOverlaySetOnly(setId, itemId, false))
            }
        }
    when (val request = textRequest) {
        is TextRequest.Add -> AddTextDialog({ textRequest = null }) { text ->
            textRequest = null
            session?.addText(request.page, request.x, request.y, text)
        }
        is TextRequest.Delete -> ConfirmDrawingDialog(
            stringResource(R.string.draw_delete_text_question),
            stringResource(R.string.draw_delete),
            { textRequest = null },
        ) {
            textRequest = null
            session?.deleteText(request.page, request.index)
        }
        null -> Unit
    }
    CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
        AnimatedOverlay(if (notes && editing == null && !wide) viewer else null) {
            NotesSheet(stringResource(R.string.viewer_notes), { notes = false }) { NotesContent(it) { note -> editing = note } }
        }
        AnimatedOverlay(if (barList && barEditing == null && !wide) viewer.barNotes else null) {
            NotesSheet(stringResource(R.string.bar_notes_title), { barListOpen = false }) { BarNotesList(it, goToBar) }
        }
        AnimatedOverlay(barEditing) { (score, bar) ->
            val note = (near.firstOrNull { it.row.noteKey == score } ?: viewer).barNotes.firstOrNull { it.bar.toInt() == bar }
            BarNoteEditor(bar, note?.text.orEmpty(), note != null, { barEditing = null }) { text ->
                barEditing = null
                onAction(Action.SaveBarNote(score, bar.toUInt(), text))
            }
        }
        AnimatedOverlay(editing) { note ->
            val close = { editing = null }
            val row = viewer.row
            Box(Modifier.closeOnEscape(close)) {
                when (note) {
                    ViewerNote.SCORE -> NoteEditor(stringResource(R.string.score_note), row.scoreNote.orEmpty(), close, allowBlank = true) { text ->
                        close()
                        onAction(Action.SaveScoreNote(row.noteKey, text))
                    }
                    ViewerNote.SET -> NoteEditor(stringResource(R.string.set_note_in, viewer.setName.orEmpty()), row.setNote.orEmpty(), close, allowBlank = true) { text ->
                        close()
                        row.itemId?.let { onAction(Action.SaveSetNote(it, text)) }
                    }
                }
            }
        }
    }
}

/**
 * Opens a score's file with [open], gives it to [onOpen] and holds it until the effect calling this ends, which closes
 * it. A failure goes to [onFail], unless the effect has ended and the file is no longer wanted.
 */
internal suspend fun <T : PageSource> holdOpen(open: suspend () -> T, onOpen: (T) -> Unit, onFail: (Exception) -> Unit) {
    var opened: T? = null
    try {
        // Not cancellable, so a file opened just as the viewer moves on is closed rather than left open.
        withContext(NonCancellable) { opened = open() }
        currentCoroutineContext().ensureActive()
        opened?.let(onOpen)
        awaitCancellation()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        onFail(failure)
    } finally {
        opened?.close()
    }
}

/** Which note the viewer's editor is open on. */
private enum class ViewerNote { SCORE, SET }

/** The score note, then (from a set) the set note labelled with the set's name; a tap opens a note's editor. */
@Composable
private fun NotesContent(viewer: Viewer, onEdit: (ViewerNote) -> Unit) {
    Column {
        NoteBlock(stringResource(R.string.score_note), viewer.row.scoreNote, stringResource(R.string.add_score_note)) { onEdit(ViewerNote.SCORE) }
        viewer.setName?.takeIf { viewer.row.itemId != null }?.let { name ->
            NoteBlock(stringResource(R.string.set_note_in, name), viewer.row.setNote, stringResource(R.string.add_set_note)) { onEdit(ViewerNote.SET) }
        }
    }
}

/** Notes titled [title] as a bottom sheet over the score. */
@Composable
private fun NotesSheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val c = NotaeTheme.colors
    ModalSurface(title, onDismiss = onClose, bottomSheet = true, cardWidth = 560.dp, modifier = Modifier.closeOnEscape(onClose)) {
        Text(
            title,
            Modifier.semantics { heading() },
            color = c.foreground,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
        )
        content()
    }
}

/**
 * Notes titled [title] as a 360 dp panel on the right of the score, with a close button. The notes run edge to edge, so
 * their own 20 dp inset lines their text up under the title.
 */
@Composable
private fun NotesPanel(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val c = NotaeTheme.colors
    Column(
        Modifier
            .width(360.dp)
            .fillMaxHeight()
            .padding(start = 0.dp, end = 12.dp, bottom = 12.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(c.card)
            .padding(vertical = 8.dp),
    ) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                Modifier.weight(1f).semantics { heading() },
                color = c.foreground,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            IconButton(stringResource(R.string.viewer_close_notes), painterResource(R.drawable.ic_close), onClose)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) { content() }
    }
}

/** "Scores now open in Notae. Change it in Settings." with OK, once after updating. */
@Composable
private fun ViewerHint(onDismiss: () -> Unit, modifier: Modifier) {
    val c = NotaeTheme.colors
    Row(
        modifier
            .padding(16.dp)
            .widthIn(max = 560.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(c.card)
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.viewer_hint), Modifier.weight(1f, fill = false), color = c.foreground, fontSize = 15.sp)
        PillButton(stringResource(R.string.viewer_hint_ok), onDismiss, tonal = true)
    }
}

/** How long a pinch rests before the lines take another drawing. */
private const val PINCH_REST_MILLIS = 300L

/** How long a set cue stays. */
private const val CUE_MILLIS = 1800L

/** The pause between two cues in a row. */
private const val CUE_GAP_MILLIS = 400L

/**
 * A cue: the piece and its place, where the set ends, or why the PDF shows, in a pill over the bottom of the pages. A
 * raised card in the app's colours, as the viewer's hint, so it reads on a white page in light and dark.
 */
@Composable
private fun SetCue(text: String) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Text(
        text,
        Modifier
            .padding(24.dp)
            .widthIn(max = 560.dp)
            .shadow(6.dp, shape)
            .background(c.dialog, shape)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        color = c.foreground,
        fontSize = 15.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A session over [overlay] with [tool], and the colours last chosen ([layout]). */
private fun drawSession(overlay: Overlay?, contentKey: String, layout: LayoutPrefs?, tool: DrawTool = DrawTool.PEN) =
    DrawSession(overlay, contentKey).also {
        it.tool = tool
        it.penColor = layout?.penColor ?: DEFAULT_PEN_COLOR
        it.highlighterColor = layout?.highlighterColor ?: DEFAULT_HIGHLIGHTER_COLOR
    }
