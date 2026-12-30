package com.c2yz.notae.ui.library

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.c2yz.notae.ui.components.ClaimBack
import androidx.compose.animation.Crossfade
import com.c2yz.notae.ui.components.collapsingGaps
import com.c2yz.notae.ui.components.AnimatedPresence
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.AnimatedOverlay
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.nav.screenBackground
import com.c2yz.notae.nav.screenBar
import com.c2yz.notae.nav.screenFade
import com.c2yz.notae.nav.screenContent
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.PdfOpenError
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.SetCard
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.Subtitle
import com.c2yz.notae.ui.components.EXPANDED_WIDTH
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.NotaeCard
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.Chrome
import com.c2yz.notae.ui.components.toCount
import com.c2yz.notae.ui.components.windowChrome
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.sets.SetActionsMenu
import com.c2yz.notae.ui.sets.SetActionsSheet
import com.c2yz.notae.ui.sets.ShareSetButton
import com.c2yz.notae.ui.sets.IncludeDrawingsItem
import com.c2yz.notae.ui.sets.setCanReorder
import com.c2yz.notae.ui.sets.setCanShare
import com.c2yz.notae.ui.sets.setHasDrawings
import com.c2yz.notae.ui.sets.overlayOpen
import com.c2yz.notae.ui.sets.SetsPane
import com.c2yz.notae.ui.sets.setSubtitle
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlinx.coroutines.delay

internal const val SET_PREFIX = "set:"

internal const val SIDE_PANEL_TAG = "side-panel"

internal const val RAIL_TAG = "rail"

/** The large title's area over the filter row on a wider window. */
internal const val LARGE_TITLE_TAG = "large-title"

/** The large title's area on a wider window: about this share of the window's height, shorter than a phone's. */
private const val TITLE_SHARE = 0.15f

/**
 * Whether a tablet's side menu shows: only when the user has not folded it ([collapsedPref]) and
 * no scores are being picked ([selecting]); otherwise the rail stands in.
 */
internal fun sidebarShown(collapsedPref: Boolean, selecting: Boolean): Boolean =
    !collapsedPref && !selecting

/**
 * The score grid's columns on a tablet's [chrome], fixed so that a fold changes them once rather than with the width:
 * three beside the side menu in [portrait] (so a title never breaks mid-word),
 * four on the rail upright and on the narrow rail, five beside the side menu in landscape, six when the rail stands in
 * for it there. [selecting] means the rail stands in: scores being picked, or
 * the menu folded by the user (the library passes both). A phone, upright or on its
 * side, lets its grid fit the window instead; for it this says what the grid mostly finds (two, four).
 */
internal fun gridColumns(chrome: Chrome, selecting: Boolean, portrait: Boolean): Int = when {
    chrome == Chrome.BOTTOM_BAR -> 2
    portrait && !selecting -> 3
    portrait || chrome == Chrome.RAIL || chrome == Chrome.SLIM_RAIL -> 4
    selecting -> 6
    else -> 5
}

/** The narrowest window whose rail leaves room for four cards of 140 dp; a foldable's main screen is under it and shows three. */
private val FOUR_COLUMN_WINDOW = 762.dp

/** The side menu and the gap after it. */
private val PANEL_SPAN = SIDE_PANEL_WIDTH + 16.dp

/**
 * The library: the side menu or the rail ([sidebarShown]), the large title with its header actions, the filter row on
 * All scores and a composer's scores, the PDF launch error, and the scores as a grid or a list, the
 * sets as folder cards or rows, or the section's empty state. Inside a set the header gains Back to sets, the set's
 * subtitle and notes, and Add. The ⋮ sheets are the screen's own state, as in 0.3.0; Back and Escape close them first.
 * A phone's window gets [CompactLibrary] and every wider one [LargeLibrary] around the same content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    modifier: Modifier = Modifier,
    refresh: () -> Unit = {},
    refreshing: Boolean = false,
) {
    val c = NotaeTheme.colors
    var menuFor by remember { mutableStateOf<String?>(null) }
    val menuRow = menuFor?.let { id -> snapshot.rows.firstOrNull { it.selectionId == id } }
    // A tablet drops the score's ⋮ actions down at the ⋮ itself; a phone keeps them in the bottom sheet, within reach.
    val dropdown = windowWidthClass() != WidthClass.COMPACT
    var setMenuFor by remember { mutableStateOf<String?>(null) }
    val menuSet = setMenuFor?.let { id -> snapshot.setCards.firstOrNull { it.id == id } }
    val inSet = snapshot.sectionKey.startsWith(SET_PREFIX)
    // Inside a set, its pieces and text notes in set order; elsewhere the section's scores.
    val entries = remember(inSet, snapshot.rows, snapshot.setEntries) {
        if (inSet) snapshot.setEntries else snapshot.rows.map { SetEntry.Piece(it) }
    }
    // A note's ⋮ sheet and its editor, by item id; they close when the note leaves the set.
    var noteMenuFor by remember { mutableStateOf<String?>(null) }
    var noteEditFor by remember { mutableStateOf<String?>(null) }
    val note = { id: String? -> id?.let { entries.firstOrNull { it is SetEntry.Note && it.itemId == id } as SetEntry.Note? } }
    val menuNote = note(noteMenuFor)
    val editNote = note(noteEditFor)
    // A piece's set note editor, by item id.
    var setNoteFor by remember { mutableStateOf<String?>(null) }
    // The composer sheet stays open when the window turns (the bottom bar's chip and the slim layout's filter open it).
    var composerSheet by rememberSaveable { mutableStateOf(false) }
    val setNoteRow = setNoteFor?.let { id -> snapshot.rows.firstOrNull { it.itemId == id } }
    val reordering = inSet && snapshot.reordering
    // One UI's selection mode on every window (T3 on a tablet): a long press picks a score, and taps then pick or put
    // back. Each section keeps its own picks (another section starts with none); the mode lasts while a picked score is
    // on screen, or from ⋮ › Select, with nothing picked yet, until Back or an action ends it.
    val chrome = windowChrome()
    val phone = chrome == Chrome.BOTTOM_BAR
    // A phone's grid, upright or on its side, fits its columns to the window; a tablet's are fixed.
    val fitsColumns = phone || chrome == Chrome.SLIM_RAIL
    val picks = rememberSaveable(snapshot.sectionKey, saver = SelectionState.Saver) { SelectionState() }
    val pieces = remember(entries) { entries.mapNotNull { (it as? SetEntry.Piece)?.row?.takeUnless { row -> row.missing } } }
    val picked = pieces.filter { it.selectionId in picks.ids }
    // Not inside a set: there a long press drags the row to reorder it.
    val selecting = !reordering && !inSet && (picks.selecting || picked.isNotEmpty())
    var addingToSet by rememberSaveable { mutableStateOf(false) }
    // How many scores the sheet adds, taken when it opens, so it does not drop to 0 while closing.
    var addingCount by rememberSaveable { mutableIntStateOf(0) }
    // A selection that ends another way (its scores gone after a sync) takes the sheet with it.
    LaunchedEffect(selecting) { if (!selecting) addingToSet = false }
    val addToSetOpen = addingToSet && selecting
    val sheetOpen = menuRow != null || menuSet != null || menuNote != null || editNote != null || setNoteRow != null || addToSetOpen
    val closeSheets = {
        menuFor = null
        setMenuFor = null
        noteMenuFor = null
        noteEditFor = null
        setNoteFor = null
        addingToSet = false
    }
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    // A core dialog drawn over the sheet (a set file arriving, say) takes Back first. Then a sheet, then the selection.
    val takesBack = (sheetOpen || selecting) && !overlayOpen(snapshot)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = takesBack,
        onBackCompleted = { if (sheetOpen) closeSheets() else picks.clear() },
    )
    ClaimBack(takesBack)
    // The keys work as soon as the library shows, as 0.3.0 focuses its shortcuts, and again once a sheet,
    // dialog or picker closes. While one is open, 0.3.0 ignored them (Escape closes a ⋮ sheet).
    val overlay = overlayOpen(snapshot)
    // On a wide window the details sit beside the library (NotaeNavDisplay); then they take focus after the library
    // does, and the library passes their keys on when it holds focus itself (after its own ⋮ sheet closes).
    val selection = snapshot.selection
    val keys = remember { FocusRequester() }
    // Also when reorder mode starts or ends (the Reorder or Done button that held focus is gone), and when the last piece
    // is removed in reorder mode (the list holding the focus is gone).
    val reorderEmpty = reordering && entries.isEmpty()
    // Also when a ⋮ sheet opens: in touch mode its actions cannot take focus, which would otherwise stay on the details
    // beside the library, so Escape would close the details instead of the sheet.
    LaunchedEffect(sheetOpen, overlay, snapshot.sectionKey, reordering, reorderEmpty) { if (!overlay) keys.requestFocus() }
    // Only when the details close (beside the library, which stays put); never when they open, since the outgoing
    // library stays composed during the portrait transition and would compete with the details for focus.
    LaunchedEffect(selection == null) { if (selection == null && !sheetOpen && !overlay) keys.requestFocus() }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .screenBackground(c.background)
            .onPreviewKeyEvent { event ->
                val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                when {
                    sheetOpen -> escape.also { if (it) closeSheets() }
                    overlay -> false
                    escape && selecting -> true.also { picks.clear() }
                    escape && selection != null -> true.also { onAction(Action.ClearSelection) }
                    event.isCtrlK() -> true.also { onAction(Action.OpenSearch) }
                    // Escape leaves reorder mode first, as Back does.
                    escape && reordering -> true.also { onAction(Action.ReorderFinished) }
                    // Inside a set, Escape returns to the list of sets.
                    escape && inSet -> true.also { onAction(Action.SelectSection("sets")) }
                    else -> false
                }
            }
            .focusRequester(keys)
            .focusable(),
    ) {
        val expanded = maxWidth >= EXPANDED_WIDTH
        val configuration = LocalConfiguration.current
        val portrait = configuration.screenHeightDp > configuration.screenWidthDp
        val layout = snapshot.layout
        val collapsed = if (portrait) layout.sidebarCollapsedPortrait else layout.sidebarCollapsedLandscape
        // Where the side menu can unfold: a tablet in landscape, and a tablet upright at every width, its narrowest
        // (the 800 dp RAIL chrome) included (T9).
        val menuChrome = chrome == Chrome.SIDE_PANEL || (portrait && chrome == Chrome.RAIL)
        val sidebar = menuChrome && sidebarShown(collapsed, selecting)
        // How far the menu is open, which the rail and the menu, the content's start and the grid's columns follow (#201).
        val open = menuOpen(sidebar, drives = !phone && !fitsColumns)
        val menuHalfOpen by remember(open) { derivedStateOf { open.value >= 0.5f } }
        // A phone's grid (upright or on its side) fits its columns to the window; a tablet's are fixed, so a fold changes
        // them once, half-way, where the grid's width is between the two and the cards change their size least. Folded by
        // the user, the rail stands in for the menu as it does while selecting.
        val railStandsIn = if (menuChrome) !menuHalfOpen else selecting || collapsed
        val columns = if (fitsColumns) null else gridColumns(chrome, selecting = railStandsIn, portrait = portrait)
            .coerceAtMost(if (maxWidth < FOUR_COLUMN_WINDOW) 3 else Int.MAX_VALUE)
        val scoreMenu: @Composable (com.c2yz.notae.core.Row) -> Unit = { row ->
            if (dropdown) {
                ScoreActionsMenu(
                    row,
                    openScoreIcon(snapshot.layout.openScoresIn),
                    expanded = row.selectionId == menuFor,
                    onDismiss = { menuFor = null },
                    onAction = {
                        menuFor = null
                        onAction(it)
                    },
                    onEditSetNote = {
                        menuFor = null
                        setNoteFor = row.itemId
                    },
                )
            }
        }
        val setMenu: @Composable (SetCard) -> Unit = { card ->
            if (dropdown) {
                SetActionsMenu(
                    card,
                    expanded = card.id == setMenuFor,
                    onDismiss = { setMenuFor = null },
                    onAction = {
                        setMenuFor = null
                        onAction(it)
                    },
                )
            }
        }
        // Pulled down (not while picking or reordering, which own the finger): the ring turns until the scan, the link's
        // check and the sync it started are over. Work that starts by itself shows no ring.
        val pullState = rememberPullToRefreshState()
        var pulled by remember { mutableStateOf(false) }
        LaunchedEffect(pulled, refreshing) {
            if (!pulled || refreshing) return@LaunchedEffect
            // The work takes a moment to start.
            delay(REFRESH_MIN_MS)
            pulled = false
        }
        val pull = Modifier.pullToRefresh(pulled, pullState, enabled = !selecting && !reordering) {
            pulled = true
            refresh()
        }.fingerPullOnly()
        val content: @Composable ColumnScope.() -> Unit = {
            Content(
                snapshot,
                entries,
                onAction,
                reordering,
                onMore = { menuFor = it.selectionId },
                onNoteMore = { noteMenuFor = it.itemId },
                onSetMore = { setMenuFor = it.id },
                menu = scoreMenu,
                setMenu = setMenu,
                picks = picks.ids.takeIf { selecting },
                onPick = if (inSet) null else ({ row: com.c2yz.notae.core.Row ->
                    // Starting to pick closes the details.
                    if (!selecting && selection != null) onAction(Action.ClearSelection)
                    picks.toggle(row.selectionId)
                }),
                columns = columns,
                pullIndicator = {
                    PullToRefreshDefaults.Indicator(
                        pullState,
                        pulled,
                        Modifier.align(Alignment.TopCenter),
                        containerColor = NotaeTheme.colors.dialog,
                        color = NotaeTheme.colors.accentText,
                    )
                },
            )
        }
        val selectionChrome = if (!selecting) null else {
            val allFavorite = picked.isNotEmpty() && picked.all { it.favorite }
            val everything = picked.isNotEmpty() && picked.size == pieces.size
            SelectionChrome(
                count = picked.size,
                allSelected = everything,
                // All again picks none: that ends a long press's mode, and keeps Select's.
                onAll = { picks.selectAll(if (everything) emptyList() else pieces.map { it.selectionId }) },
            ) {
                SelectionActions(
                    allFavorite = allFavorite,
                    canAddToSet = snapshot.setCards.isNotEmpty(),
                    single = picked.size == 1,
                    canShare = picked.size <= SHARE_MAX,
                    // Favorite makes every picked score a favorite; when all are already, it takes them out instead.
                    onFavorite = {
                        picked.filter { allFavorite || !it.favorite }.map { it.noteKey }.distinct().forEach { onAction(Action.ToggleFavorite(it)) }
                        picks.clear()
                    },
                    onAddToSet = {
                        addingCount = picked.size
                        addingToSet = true
                    },
                    onShare = {
                        onAction(Action.ShareScores(picked.map { it.noteKey }.distinct()))
                        picks.clear()
                    },
                    onDetails = {
                        picked.firstOrNull()?.let { onAction(Action.SelectScore(it.selectionId)) }
                        picks.clear()
                    },
                    enabled = picked.isNotEmpty(),
                )
            }
        }
        // ⋮ › Select on the score tabs (sets have no selection mode); starting it closes the details pane, as a pick does.
        val menu = LibraryMenu(
            onSelect = if (inSet || snapshot.sectionKey == "sets") null else ({
                if (selection != null) onAction(Action.ClearSelection)
                picks.start()
            }),
            canSelect = pieces.isNotEmpty(),
        )
        // The window decides the chrome: a phone gets the bottom bar; every wider window the large title over the filter
        // row beside the rail, which a tablet in landscape unfolds into the side menu.
        if (phone) {
            CompactLibrary(snapshot, onAction, pull, inSet, reordering, composerSheet, { composerSheet = it }, selectionChrome, menu, content)
        } else {
            LargeLibrary(
                snapshot,
                onAction,
                pull,
                chrome,
                sidebar,
                open,
                // ☰ wherever the menu can unfold; it unfolds it only where it can show: not beside the pane nor while
                // selecting, where it stays in its place, dimmed, so the rail never moves (#201).
                foldable = menuChrome,
                canUnfold = !selecting,
                portrait = portrait,
                wide = expanded,
                inSet = inSet,
                reordering = reordering,
                onComposerSheet = { composerSheet = it },
                selection = selectionChrome,
                menu = menu,
                content = content,
            )
            // Over the whole window, not beside the rail.
            ComposerSheetOverlay(composerSheet, snapshot, onAction) { composerSheet = it }
        }
        CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
            AnimatedOverlay(menuRow.takeUnless { dropdown }) { row ->
                ScoreActionsSheet(
                    row,
                    openScoreIcon(snapshot.layout.openScoresIn),
                    onDismiss = { menuFor = null },
                    onAction = {
                        menuFor = null
                        onAction(it)
                    },
                    onEditSetNote = {
                        menuFor = null
                        setNoteFor = row.itemId
                    },
                )
            }
            AnimatedOverlay(setNoteRow) { row ->
                NoteEditor(
                    stringResource(R.string.set_note_in, (snapshot.title as? SectionTitle.Set)?.name.orEmpty()),
                    row.setNote.orEmpty(),
                    onCancel = { setNoteFor = null },
                    allowBlank = true,
                    onSave = { text ->
                        setNoteFor = null
                        row.itemId?.let { onAction(Action.SaveSetNote(it, text)) }
                    },
                )
            }
            AnimatedOverlay(menuNote) { note ->
                NoteActionsSheet(
                    note,
                    onDismiss = { noteMenuFor = null },
                    onEdit = {
                        noteMenuFor = null
                        noteEditFor = note.itemId
                    },
                    onRemove = {
                        noteMenuFor = null
                        onAction(Action.RemoveSetItem(note.itemId))
                    },
                )
            }
            AnimatedOverlay(editNote) { note ->
                NoteEditor(
                    stringResource(R.string.note_edit),
                    note.text,
                    onCancel = { noteEditFor = null },
                    onSave = {
                        noteEditFor = null
                        onAction(Action.EditNote(note.itemId, it))
                    },
                )
            }
            AnimatedOverlay(snapshot.setCards.takeIf { addToSetOpen }) { sets ->
                AddScoresToSetSheet(sets, addingCount, onDismiss = { addingToSet = false }) { set ->
                    onAction(Action.AddScoresToSet(set.id, picked.map { it.noteKey }.distinct()))
                    addingToSet = false
                    picks.clear()
                }
            }
            AnimatedOverlay(menuSet.takeUnless { dropdown }) { set ->
                SetActionsSheet(
                    set,
                    onDismiss = { setMenuFor = null },
                    onAction = {
                        setMenuFor = null
                        onAction(it)
                    },
                )
            }
        }
    }
}

/**
 * The library on every window wider than a phone's (T1, T9): the rail, or on a tablet the side menu with the sections'
 * counts ([sidebar]) that folds into it ([foldable]); then the large title, the filter row on All scores and a
 * composer's scores, and the scores, with the selection's actions at the foot while selecting. The menu
 * widens out of the rail and folds back into it ([NavMenu]), ☰ and the sections keeping their place, and the rest
 * narrows and widens with it, its start on the menu's edge at every frame, so nothing is cut or drawn twice (#201). Its
 * grid takes its new columns once, as the change starts.
 */
@Composable
private fun LargeLibrary(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    pull: Modifier,
    chrome: Chrome,
    sidebar: Boolean,
    open: Animatable<Float, AnimationVector1D>,
    foldable: Boolean,
    canUnfold: Boolean,
    portrait: Boolean,
    wide: Boolean,
    inSet: Boolean,
    reordering: Boolean,
    onComposerSheet: (Boolean) -> Unit,
    selection: SelectionChrome?,
    menu: LibraryMenu,
    content: @Composable ColumnScope.() -> Unit,
) {
    val slim = chrome == Chrome.SLIM_RAIL
    var filterSheet by rememberSaveable { mutableStateOf<FilterSheet?>(null) }
    val railWidth = if (slim) SLIM_RAIL_WIDTH else RAIL_WIDTH
    // The slim rail keeps its 72 dp to itself: a short window has no width to spare for a gap.
    val railSpan = if (slim) railWidth else railWidth + 8.dp
    // Selecting hides the filters, as One UI's selection mode keeps only what acts on the selection.
    val filters = selection == null && !inSet && filtersApply(snapshot.sectionKey)
    // #202: the large title folds into a bar as the scores scroll up, as the phone's does (TitleCollapse), and unfolds
    // back at the top; a short window's title has no room to give.
    val titleArea = if (slim) 0.dp else (LocalConfiguration.current.screenHeightDp * TITLE_SHARE).dp
    val range = with(LocalDensity.current) { (titleArea - TITLE_BAR).coerceAtLeast(0.dp).toPx() }
    var folded by remember(range) { mutableFloatStateOf(0f) }
    val collapse = remember(range) { TitleCollapse(range, { folded }, { folded = it }) }
    val fold = TitleFold(titleArea, { folded }, { if (range == 0f) 0f else folded / range })
    Box(Modifier.fillMaxSize().clipToBounds()) {
        // One bar for the rail and the menu, which stays put under a screen without it sliding over it (#181).
        if (slim) {
            NavRail(snapshot, onAction, Modifier.width(railWidth).fillMaxHeight().testTag(SLIM_RAIL_TAG).screenBar("nav", still = true), slim = true)
        } else {
            NavMenu(
                snapshot,
                onAction,
                open = { open.value },
                folded = !sidebar,
                onToggle = if (foldable) ({ onAction(Action.SetSidebarCollapsed(portrait = portrait, collapsed = sidebar)) }) else null,
                canUnfold = canUnfold,
                modifier = Modifier.testTag(if (sidebar) SIDE_PANEL_TAG else RAIL_TAG).screenBar("nav", still = true),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .layout { measurable, constraints ->
                    // On the menu's edge at every frame: the rail's and its gap, widening into the menu's and its own.
                    val start = when {
                        slim -> railSpan.roundToPx()
                        else -> lerp(railSpan.toPx(), PANEL_SPAN.toPx(), open.value).roundToInt()
                    }
                    val placeable = measurable.measure(constraints.offset(horizontal = -start))
                    layout(placeable.width + start, placeable.height) { placeable.placeRelative(start, 0) }
                }
                .padding(end = 16.dp, bottom = if (selection != null) 0.dp else 8.dp)
                // The large title unfolds first; only then does the pull refresh.
                .then(pull)
                .nestedScroll(collapse),
            verticalArrangement = collapsingGaps(if (slim) 8.dp else 12.dp),
        ) {
            // Each bar on its own, so the column keeps its children (its gaps count them).
            val filterRow: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier.screenBar("filters")) { FilterRow(snapshot, { onComposerSheet(true) }, { filterSheet = it }) }
            }
            if (slim && filters) {
                // A short window has no height to spare for a row of its own: the filters share the title's.
                Row(verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.weight(1f)) { Header(snapshot, onAction, slim, portrait, wide, inSet, reordering, selection, menu, fold) }
                    filterRow(Modifier.weight(1f))
                }
            } else {
                Header(snapshot, onAction, slim, portrait, wide, inSet, reordering, selection, menu, fold)
                if (filters) filterRow(Modifier)
            }
            // Beside the list of sets, the list shows them once.
            PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
            content()
            // While selecting, the selection's actions at the foot, beside the rail.
            selection?.let { Box(Modifier.screenBar("selectionBar")) { it.actions() } }
        }
        FilterSheetOverlay(filterSheet, snapshot, onAction) { filterSheet = null }
    }
}

/**
 * The large title of a wider window, about [TITLE_SHARE] of its height, its foot in line with the header's actions:
 * Back to sets inside a set, Search, the set's own actions, and ⋮ with Select, View, Sort and on Sets Export sets
 * ([menu], #186, #207), where the actions that do not fit move too. Inside a set ⋮ has View; beside the list
 * of sets and in reorder mode it has only what does not fit. While selecting, "N selected" with All before it, and
 * nothing after.
 */
@Composable
private fun Header(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    slim: Boolean,
    portrait: Boolean,
    expanded: Boolean,
    inSet: Boolean,
    reordering: Boolean,
    selection: SelectionChrome?,
    menu: LibraryMenu,
    fold: TitleFold,
) {
    val c = NotaeTheme.colors
    val setId = snapshot.sectionKey.removePrefix(SET_PREFIX)
    val hasDrawings = setHasDrawings(snapshot, setId)
    var includeDrawings by remember(setId) { mutableStateOf(false) }
    val reorderLabel = stringResource(R.string.set_reorder)
    // An empty set has nothing to order or share; one item has no order to change.
    val canReorder = setCanReorder(snapshot)
    val canShare = setCanShare(snapshot)
    // R2: the actions that do not fit beside the title move into ⋮: Share first, then Reorder;
    // Back and Search stay, and so do New set, Add and Done unless nothing else fits.
    val leading = buildList {
        if (selection != null) {
            add(HeaderItem("selectAll", priority = 9, pinned = true, { SelectAll(selection.allSelected, selection.onAll) }))
        } else if (inSet) {
            add(
                HeaderItem("setBack", priority = 9, pinned = true, {
                    IconButton(stringResource(R.string.set_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.SelectSection("sets")) }, Modifier.screenBar("setBack"))
                }),
            )
        }
    }
    val trailing = if (selection != null) emptyList() else buildList {
        add(
            HeaderItem("search", priority = 9, pinned = true, {
                IconButton(stringResource(R.string.screen_search), painterResource(R.drawable.ic_search), { onAction(Action.OpenSearch) }, Modifier.screenBar("search"))
            }),
        )
        if (reordering) {
            val label = stringResource(R.string.picker_done)
            add(
                HeaderItem("done", priority = 5, pinned = false, {
                    PillButton(label, { onAction(Action.ReorderFinished) }, Modifier.screenBar("done"), icon = painterResource(R.drawable.ic_check), primary = true)
                }) { choose -> MenuItem(label, painterResource(R.drawable.ic_check), { choose(Action.ReorderFinished) }) },
            )
        } else if (inSet) {
            add(
                HeaderItem("reorder", priority = 3, pinned = false, {
                    // Under 840 dp (portrait, or the pane beside the details) the labelled icon leaves room for the set's name.
                    if (expanded) {
                        PillButton(reorderLabel, { onAction(Action.ReorderStarted) }, Modifier.screenBar("reorder"), icon = painterResource(R.drawable.ic_reorder), enabled = canReorder)
                    } else {
                        IconButton(reorderLabel, painterResource(R.drawable.ic_reorder), { onAction(Action.ReorderStarted) }, Modifier.screenBar("reorder"), enabled = canReorder)
                    }
                }) { choose -> MenuItem(reorderLabel, painterResource(R.drawable.ic_reorder), { choose(Action.ReorderStarted) }, enabled = canReorder) },
            )
            add(
                HeaderItem("share", priority = 1, pinned = false, {
                    Box(Modifier.screenBar("share")) { ShareSetButton(setId, hasDrawings, onAction, enabled = canShare) }
                }) { choose ->
                    if (hasDrawings) IncludeDrawingsItem(includeDrawings) { includeDrawings = !includeDrawings }
                    MenuItem(stringResource(R.string.share_set_plain), painterResource(R.drawable.ic_share), { choose(Action.ShareSet(setId, false, hasDrawings && includeDrawings)) }, enabled = canShare)
                    MenuItem(stringResource(R.string.share_set_with_notes), painterResource(R.drawable.ic_note), { choose(Action.ShareSet(setId, true, hasDrawings && includeDrawings)) }, enabled = canShare)
                },
            )
            val label = stringResource(R.string.set_add)
            add(
                HeaderItem("add", priority = 5, pinned = false, {
                    PillButton(label, { onAction(Action.OpenAddPicker) }, Modifier.screenBar("add"), icon = painterResource(R.drawable.ic_add), tonal = true)
                }) { choose -> MenuItem(label, painterResource(R.drawable.ic_add), { choose(Action.OpenAddPicker) }) },
            )
            // T4: Start opens the set's first piece; the set's one accent action, kept the longest.
            val first = firstPiece(snapshot)
            val start = stringResource(R.string.set_start)
            val open = { row: com.c2yz.notae.core.Row -> Action.OpenPdf(row.relativePath, row.noteKey, row.itemId) }
            add(
                HeaderItem("start", priority = 6, pinned = false, {
                    PillButton(start, { first?.let { onAction(open(it)) } }, Modifier.screenBar("start"), icon = painterResource(R.drawable.ic_play), primary = true, enabled = first != null)
                }) { choose -> MenuItem(start, painterResource(R.drawable.ic_play), { first?.let { choose(open(it)) } }, enabled = first != null) },
            )
        }
    }
    // A short window keeps every dp for the scores: its title takes only the room it needs. Folding, the area gives up
    // what the scores have scrolled, down to the bar, its row at the foot. The row is measured as it is at rest and its
    // parts only move, each evenly from its place at rest to its place in the bar (#262).
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(LARGE_TITLE_TAG)
            .layout { measurable, constraints ->
                val row = measurable.measure(constraints.copy(minHeight = 0))
                val rest = maxOf(row.height.toFloat(), fold.area.toPx())
                val height = lerp(rest, TITLE_BAR.toPx().coerceAtMost(rest), fold.fraction()).roundToInt()
                // From the middle of its own height to the middle of the bar's actions.
                val sink = (row.height - TITLE_BAR_INSET.roundToPx()) / 2 - (TITLE_BAR - TITLE_BAR_INSET).roundToPx() / 2
                layout(row.width, height) {
                    row.placeRelativeWithLayer(0, height - row.height) { translationY = sink * fold.fraction() }
                }
            },
    ) {
        // Reorder mode always shows the list: no layout to choose.
        val ownMenu: (@Composable ColumnScope.(LibraryMenuScope) -> Unit)? = if (selection != null || reordering) null else { scope ->
            // In a set the menu shares its place with icon items, so the library's items have icons there too (#228).
            LibraryMenuItems(snapshot, menu, onAction, scope, icons = inSet)
        }
        // An open set's ⋮ ends with Edit set and Delete set, as its card's sheet does (#228).
        val setMenu: (@Composable ColumnScope.((Action) -> Unit) -> Unit)? = if (inSet && selection == null && !reordering) { choose ->
            MenuItem(stringResource(R.string.set_edit), painterResource(R.drawable.ic_edit), { choose(Action.EditSet(setId)) })
            MenuItem(stringResource(R.string.set_delete), painterResource(R.drawable.ic_delete), { choose(Action.DeleteSet(setId)) })
        } else null
        HeaderRow(leading, trailing, onAction, Modifier.fillMaxWidth().padding(top = TITLE_BAR_INSET, start = 8.dp), ownMenu, setMenu) {
            // The title changes with the section, so it fades through; the controls that stay put do not move.
            val fontSize = when {
                slim -> 24f
                portrait -> 34f
                else -> 30f
            }
            val gap = if (slim) 2.dp else 4.dp
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            Layout(
                {
                    LargeTitle(
                        selection?.let { selectionTitle(it.count) } ?: sectionTitle(snapshot.title),
                        selecting = selection != null,
                        fontSize = fontSize.sp,
                        Modifier.fillMaxWidth(),
                    )
                    if (selection == null) Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        val notes = snapshot.setNotes?.takeIf { inSet && it.isNotEmpty() }
                        // A short window has room for one line under the title: the set's notes win over its date and counts, and
                        // the reorder hint wins over the notes.
                        if (reordering || !(slim && notes != null)) {
                            Text(if (reordering) stringResource(R.string.set_reorder_hint) else libraryCaption(snapshot), color = c.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (notes != null && !(slim && reordering)) {
                            Text(notes, color = c.foreground, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                Modifier.screenFade(),
            ) { measurables, constraints ->
                val loose = constraints.copy(minHeight = 0)
                val title = measurables.first().measure(loose)
                val caption = measurables.getOrNull(1)?.measure(loose)
                val under = title.height + gap.roundToPx()
                val height = if (caption == null) title.height else under + caption.height
                // In the bar the title is the bar's size, as the phone's is, its middle level with the actions'.
                val shrunk = TOOLBAR_TITLE_SP / fontSize
                val barY = ((height - title.height * shrunk) / 2).roundToInt()
                layout(title.width, height) {
                    title.placeRelativeWithLayer(0, 0) {
                        val scale = lerp(1f, shrunk, fold.fraction())
                        scaleX = scale
                        scaleY = scale
                        translationY = barY * fold.fraction()
                        transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0f)
                    }
                    // Under the title wherever it is, gone by halfway, so text never draws over text.
                    caption?.placeRelativeWithLayer(0, under) {
                        translationY = (barY - title.height * (1f - shrunk)) * fold.fraction()
                        alpha = (1f - fold.fraction() * 2f).coerceIn(0f, 1f)
                    }
                }
            }
        }
    }
}

/** The large title's bar once folded: the header's actions (48 dp) and the 8 dp over them. */
private val TITLE_BAR = 56.dp
private val TITLE_BAR_INSET = 8.dp

/** The large title's [area] at rest, how far it has [folded] (pixels) and that as a [fraction] of its range, read as it lays out. */
private class TitleFold(val area: Dp, val folded: () -> Float, val fraction: () -> Float)

@Composable
private fun ColumnScope.Content(
    snapshot: Snapshot,
    entries: List<SetEntry>,
    onAction: (Action) -> Unit,
    reordering: Boolean,
    onMore: (com.c2yz.notae.core.Row) -> Unit,
    onNoteMore: (SetEntry.Note) -> Unit,
    onSetMore: (SetCard) -> Unit,
    menu: @Composable (com.c2yz.notae.core.Row) -> Unit,
    setMenu: @Composable (SetCard) -> Unit,
    picks: Set<String>?,
    onPick: ((com.c2yz.notae.core.Row) -> Unit)?,
    columns: Int?,
    pullIndicator: @Composable BoxScope.() -> Unit,
) {
    val area = Modifier.fillMaxSize()
    val openPdf = { row: com.c2yz.notae.core.Row -> onAction(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)) }
    // One tap opens the score on every window; its details are in the ⋮ menu. While selecting ([picks]), a tap picks the
    // score or puts it back instead.
    val open = { row: com.c2yz.notae.core.Row -> if (picks != null && onPick != null) onPick(row) else openPdf(row) }
    // The score whose details show.
    val selected = snapshot.selection?.row?.selectionId
    val list = snapshot.layout.libraryView == LibraryView.LIST
    val sets = snapshot.sectionKey == "sets"
    // A phone's floating Add button covers the foot of an open set's items: they scroll up clear of it.
    val phone = windowChrome() == Chrome.BOTTOM_BAR
    val fabRoom = phone && snapshot.sectionKey.startsWith(SET_PREFIX)
    // All scores and a composer's come sorted by number or by title; Recent and Favorites come newest first, a set in its
    // own order. Only sorted by number across every section do the scores fall under the sections' headings.
    val filtered = snapshot.sectionKey == "all" || snapshot.sectionKey.startsWith(COMPOSER_PREFIX)
    val byTitle = filtered && snapshot.layout.scoreSort == ScoreSort.TITLE
    val sections = snapshot.libraryLayout?.sections?.takeIf { filtered && !byTitle && snapshot.librarySection == null }.orEmpty()
    val step = snapshot.libraryLayout?.scrollbarStep?.toInt() ?: 10
    // Normal shows the top half of each page, on every width, as Settings says; Relaxed the whole page.
    val cropped = snapshot.layout.libraryView != LibraryView.RELAXED
    val mode = when {
        sets && snapshot.setCards.isEmpty() -> ContentMode.EMPTY
        sets -> ContentMode.SETS
        entries.isEmpty() -> ContentMode.EMPTY
        // The numbered rows, which drag, show only while reordering; an open set is otherwise the grid, whatever the layout.
        reordering -> ContentMode.REORDER
        snapshot.sectionKey.startsWith(SET_PREFIX) -> ContentMode.GRID
        list -> ContentMode.LIST
        else -> ContentMode.GRID
    }
    // All scores' empty card says a running scan is looking; the flag rides with the mode, so the card fading out when
    // the scan finishes keeps saying so instead of asking for another scan.
    val scanning = mode == ContentMode.EMPTY && snapshot.sectionKey == "all" && snapshot.banner.busy
    // Grid and list, reorder mode and an emptied section fade into each other instead of swapping in one frame.
    // The part of the library that slides when the section or the screen changes.
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Crossfade(Shown(mode, scanning), Modifier.fillMaxSize().screenContent(NotaeTheme.colors.background), NotaeMotion.short(), label = "library content") { shown ->
            when (shown.mode) {
                ContentMode.EMPTY -> EmptyState(snapshot, shown.scanning, onAction, area)
                ContentMode.SETS -> SetsPane(snapshot.setCards, list, { onAction(Action.OpenSet(it.id)) }, onSetMore, area, menu = setMenu, onNew = if (phone) null else ({ onAction(Action.NewSet) }), relaxed = snapshot.layout.libraryView == LibraryView.RELAXED)
                ContentMode.REORDER -> ReorderList(entries, onAction, area, open, onMore, onNoteMore, reordering = reordering, menu = menu)
                ContentMode.LIST -> ScoreList(entries, open, onMore, onNoteMore, area, selected, menu, fabRoom, sections, step, byTitle, picks, onPick)
                ContentMode.GRID -> ScoreGrid(entries, open, onMore, onNoteMore, area, selected, menu, fabRoom, sections, step, cropped, byTitle, picks, onPick, columns)
            }
        }
        pullIndicator()
    }
}

/**
 * Keeps what is left of a scroll past the top from the pull around it, unless a finger makes it: a screen reader's scroll or
 * a mouse wheel never lets go, and would leave the ring half pulled.
 */
@Composable
private fun Modifier.fingerPullOnly(): Modifier {
    val guard = remember {
        object : NestedScrollConnection {
            var touching = false

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                // A fling is left alone: the pull takes none of it, and it has to stop at the top.
                if (touching || source != NestedScrollSource.UserInput || available.y <= 0f) Offset.Zero else Offset(0f, available.y)
        }
    }
    return pointerInput(guard) {
        awaitPointerEventScope {
            while (true) guard.touching = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
        }
    }.nestedScroll(guard)
}

/** The refresh ring shows at least this long. */
private const val REFRESH_MIN_MS = 600L

private enum class ContentMode { EMPTY, SETS, REORDER, LIST, GRID }

/** The piece Start opens: the set's first that is not missing. */
internal fun firstPiece(snapshot: Snapshot): com.c2yz.notae.core.Row? =
    snapshot.setEntries.firstNotNullOfOrNull { entry -> (entry as? SetEntry.Piece)?.row?.takeUnless { it.missing } }

/** What the library's content area shows: the [mode], and on the empty card whether a scan is [scanning]. */
private data class Shown(val mode: ContentMode, val scanning: Boolean)

/**
 * The section's empty card: glyph, title and detail, and the one action that fills the section: Scan library on All
 * scores, New set on Sets, Add pieces in a set. While a scan runs ([scanning]), All scores says so instead of asking for
 * one. A phone already offers New set and Add as its floating button, so its card does not repeat them. A chosen library
 * section that leaves nothing says so and offers every section again.
 */
@Composable
private fun EmptyState(snapshot: Snapshot, scanning: Boolean, onAction: (Action) -> Unit, modifier: Modifier) {
    val c = NotaeTheme.colors
    val key = snapshot.sectionKey
    val sectionEmpty = !scanning && snapshot.librarySection != null && filtersApply(key)
    val (title, detail) = when {
        scanning -> R.string.library_scanning to R.string.library_scanning_detail
        sectionEmpty -> R.string.library_empty_section to null
        key == "all" -> R.string.library_empty_all to R.string.library_empty_all_detail
        key == "recent" -> R.string.library_empty_recent to R.string.library_empty_recent_detail
        key == "favorites" -> R.string.library_empty_favorites to R.string.library_empty_favorites_detail
        key == "sets" -> R.string.library_empty_sets to R.string.library_empty_sets_detail
        key.startsWith(SET_PREFIX) -> R.string.set_empty to R.string.set_empty_detail
        else -> R.string.library_empty_composer to R.string.library_empty_composer_detail
    }
    val fab = windowChrome() == Chrome.BOTTOM_BAR
    val button: Triple<Int, Int?, Action>? = when {
        scanning -> null
        sectionEmpty -> Triple(R.string.show_all_sections, null, Action.SelectLibrarySection(null))
        fab && (key == "sets" || key.startsWith(SET_PREFIX)) -> null
        key == "all" -> Triple(R.string.library_scan, R.drawable.ic_scan, Action.Rescan)
        key == "sets" -> Triple(R.string.library_new_set, R.drawable.ic_add, Action.NewSet)
        key.startsWith(SET_PREFIX) -> Triple(R.string.set_add_pieces, R.drawable.ic_add, Action.OpenAddPicker)
        else -> null
    }
    NotaeCard(modifier) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(emptyStateIcon(key, scanning)), null, Modifier.size(56.dp), tint = c.muted)
            Text(stringResource(title), color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            detail?.let { Text(stringResource(it), color = c.muted, fontSize = 15.sp, textAlign = TextAlign.Center) }
            button?.let { (label, icon, action) ->
                PillButton(
                    stringResource(label),
                    { onAction(action) },
                    Modifier.padding(top = 8.dp),
                    icon = icon?.let { painterResource(it) },
                    primary = true,
                    enabled = action != Action.Rescan || snapshot.rescanEnabled,
                )
            }
        }
    }
}

/** The library filters (section, composer, sort) apply to All scores, a composer's scores, Recent and Favorites (#205). */
internal fun filtersApply(key: String): Boolean = key == "all" || key == "recent" || key == "favorites" || key.startsWith(COMPOSER_PREFIX)

/** The empty card's glyph: the scan's while one runs, else the section's own, as beside it in the side panel. */
internal fun emptyStateIcon(key: String, scanning: Boolean): Int = if (scanning) R.drawable.ic_scan else sectionIcon(key)

/** Ctrl K, which opens search from the library and the details (0.3.0's root shortcut scope). */
internal fun KeyEvent.isCtrlK(): Boolean = type == KeyEventType.KeyDown && isCtrlPressed && key == Key.K

/** A side-panel row is selected for its own section; the Sets row also inside a set. */
internal fun sectionIcon(key: String): Int = when (key) {
    "all" -> R.drawable.ic_library
    "recent" -> R.drawable.ic_schedule
    "favorites" -> R.drawable.ic_star
    else -> R.drawable.ic_folder
}

/** A section's title or side-panel label (texts.rs `section_title`). */
@Composable
internal fun sectionTitle(title: SectionTitle): String = when (title) {
    SectionTitle.All -> stringResource(R.string.section_all)
    SectionTitle.Recent -> stringResource(R.string.section_recent)
    SectionTitle.Favorites -> stringResource(R.string.section_favorites)
    SectionTitle.Sets -> stringResource(R.string.section_sets)
    is SectionTitle.Composer -> title.name
    is SectionTitle.Set -> title.name
}

/** "N scores", "N sets" (the sort chip says their order), or the open set's date and counts. */
@Composable
internal fun subtitleText(subtitle: Subtitle): String = when (subtitle) {
    is Subtitle.Scores -> pluralStringResource(R.plurals.library_scores, subtitle.count.toCount(), subtitle.count.toLong())
    is Subtitle.Sets -> pluralStringResource(R.plurals.library_sets, subtitle.count.toCount(), subtitle.count.toLong())
    is Subtitle.Set -> setSubtitle(subtitle)
}

/** The subtitle, with the chosen library section after the count ("223 scores · Pieśni"), so the filter always shows. */
@Composable
internal fun libraryCaption(snapshot: Snapshot): String {
    val section = snapshot.librarySection?.takeIf { filtersApply(snapshot.sectionKey) }
        ?.let { snapshot.libraryLayout?.sections?.getOrNull(it.toInt())?.name }
    return listOfNotNull(subtitleText(snapshot.subtitle), section).joinToString(" · ")
}

/** The PDF launch error, opening and closing in place. */
@Composable
internal fun PdfError(error: PdfOpenError?, modifier: Modifier = Modifier) {
    AnimatedPresence(
        error,
        expandVertically(NotaeMotion.medium()) + fadeIn(NotaeMotion.medium()),
        shrinkVertically(NotaeMotion.medium()) + fadeOut(NotaeMotion.short()),
        modifier,
    ) { Text(pdfErrorText(it), color = NotaeTheme.colors.error, fontSize = 15.sp) }
}

/** Why the PDF could not be opened, in plain words (#238). */
@Composable
internal fun pdfErrorText(error: PdfOpenError): String = when (error) {
    PdfOpenError.InvalidContentUri -> stringResource(R.string.viewer_error_invalid_uri)
    PdfOpenError.NoCompatibleViewer -> stringResource(R.string.viewer_error_no_viewer)
    is PdfOpenError.Platform -> stringResource(R.string.viewer_error_platform, error.detail)
}
