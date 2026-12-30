package com.c2yz.notae.ui.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.util.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.nav.screenBar
import com.c2yz.notae.nav.screenFade
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.AnimatedOverlay
import com.c2yz.notae.ui.components.AnimatedPresence
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.NotaeDialog
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.components.collapsingGaps
import com.c2yz.notae.ui.components.toCount
import com.c2yz.notae.ui.sets.SETS_SORTS
import com.c2yz.notae.ui.sets.SetMenu
import com.c2yz.notae.ui.sets.setCanReorder
import com.c2yz.notae.ui.sets.setCanShare
import com.c2yz.notae.ui.sets.setHasDrawings
import com.c2yz.notae.ui.sets.setsSortName
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/** The bottom navigation bar's height, which the floating button keeps clear of. */
private val BOTTOM_BAR = 72.dp

/** The floating button's size, and its margin from the edge and the bar: the library's own 12 dp. */
private val FAB_SIZE = 56.dp
private val FAB_MARGIN = 12.dp

/** The content's margin from the window's sides, and its foot above the bar (the 12 dp gap and the 4 dp spacer). */
private val PANE_MARGIN = 12.dp
private val PANE_FOOT = 16.dp

/** The floating button and its margin inside the content: the foot a list under it leaves free. */
internal val FAB_CLEARANCE = FAB_SIZE + FAB_MARGIN

internal const val COMPOSER_PREFIX = "composer:"

/** The slim rail of a short window. */
internal const val SLIM_RAIL_TAG = "slimRail"

/**
 * The library on a phone, in One UI's shape: a large title over the top of a tall screen that moves into the toolbar as
 * the scores scroll, the toolbar (Back to sets inside a set, Search, and ⋮: Settings, or the set's own menu inside a set),
 * the filter row on All scores and a composer's scores, and the scores; the sections in a bottom bar, or
 * Done at the bottom while reordering; New set or Add as a floating button.
 */
@Composable
internal fun CompactLibrary(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    pull: Modifier,
    inSet: Boolean,
    reordering: Boolean,
    composerSheet: Boolean,
    onComposerSheet: (Boolean) -> Unit,
    selection: SelectionChrome?,
    menu: LibraryMenu,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = NotaeTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A short window (a phone on its side, a split screen) has no room for the large title.
        val titleSpace = if (maxHeight >= 560.dp) (maxHeight * 0.24f).coerceIn(140.dp, 220.dp) else 0.dp
        val density = LocalDensity.current
        val range = with(density) { titleSpace.toPx() }
        var folded by remember(range) { mutableFloatStateOf(0f) }
        val collapse = remember(range) { TitleCollapse(range, { folded }, { folded = it }) }
        val fraction = if (range == 0f) 1f else folded / range
        var filterSheet by rememberSaveable { mutableStateOf<FilterSheet?>(null) }
        // The sort the set's ⋮ asked for, waiting for the user to confirm it replaces the set's order.
        var sortSet by rememberSaveable { mutableStateOf<ScoreSort?>(null) }
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().then(pull).nestedScroll(collapse)) {
                TitleBar(snapshot, onAction, inSet, reordering, titleSpace - with(density) { folded.toDp() }, fraction, selection, menu) { sortSet = it }
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = PANE_MARGIN),
                    verticalArrangement = collapsingGaps(12.dp),
                ) {
                    // Selecting hides the filters, as One UI's selection mode keeps only what acts on the selection.
                    if (selection == null && !inSet && filtersApply(snapshot.sectionKey)) {
                        Box(Modifier.screenBar("filters")) { FilterRow(snapshot, { onComposerSheet(true) }, { filterSheet = it }) }
                    }
                    PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
                    content()
                    Spacer(Modifier.height(PANE_FOOT - 12.dp))
                }
            }
            // While selecting, the selection's actions take the bottom bar's place.
            Box(Modifier.screenBar(if (selection != null) "selectionBar" else if (reordering) "doneBar" else "bottomNav")) {
                when {
                    selection != null -> selection.actions()
                    reordering -> DoneBar(onAction)
                    else -> BottomNav(snapshot, onAction)
                }
            }
        }
        val fab = when {
            selection != null -> null
            snapshot.sectionKey == "sets" -> Triple(R.string.library_new_set, R.drawable.ic_add, Action.NewSet)
            inSet && !reordering -> Triple(R.string.set_add, R.drawable.ic_add, Action.OpenAddPicker)
            else -> null
        }
        // The button grows in where it is needed and shrinks away where it is not (reorder mode, another section).
        AnimatedPresence(
            fab,
            scaleIn(NotaeMotion.medium(), initialScale = 0.8f) + fadeIn(NotaeMotion.medium()),
            scaleOut(NotaeMotion.short(), targetScale = 0.8f) + fadeOut(NotaeMotion.short()),
            // Inside the content's corner, 12 dp in from its edges, so it never straddles the pane's edge.
            Modifier.align(Alignment.BottomEnd).padding(end = PANE_MARGIN + FAB_MARGIN, bottom = BOTTOM_BAR + PANE_FOOT + FAB_MARGIN).screenBar("fab"),
        ) { (label, icon, action) -> Fab(stringResource(label), painterResource(icon)) { onAction(action) } }
        ComposerSheetOverlay(composerSheet, snapshot, onAction, onComposerSheet)
        FilterSheetOverlay(filterSheet, snapshot, onAction) { filterSheet = null }
        SetSortConfirm(sortSet.takeIf { inSet }, { sortSet = null }) { by ->
            sortSet = null
            onAction(Action.SortSet(snapshot.sectionKey.removePrefix(SET_PREFIX), by))
        }
    }
}

/**
 * "Replace this set's order?" before Sort by number or by title, as the set's hand-made order cannot be had back: Cancel,
 * or Sort. At the bottom on a phone, as every confirmation; Back cancels it.
 */
@Composable
private fun SetSortConfirm(by: ScoreSort?, onCancel: () -> Unit, onConfirm: (ScoreSort) -> Unit) {
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = backState, isBackEnabled = by != null, onBackCompleted = onCancel)
    ClaimBack(by != null)
    CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
        AnimatedOverlay(by) { sort ->
            val c = NotaeTheme.colors
            val title = stringResource(R.string.set_sort_confirm_title)
            NotaeDialog(title, onDismiss = onCancel, question = true) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.set_sort_confirm_body), color = c.muted, fontSize = 15.sp)
                }
                DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.set_sort_confirm), { onConfirm(sort) })
            }
        }
    }
}

/** One UI's floating button: a round 56 dp accent button with its icon, read as [label]. */
@Composable
private fun Fab(label: String, icon: Painter, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    Box(
        Modifier
            .size(FAB_SIZE)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(c.accent)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = c.onAccent)
    }
}

/**
 * The composer sheet over the whole window while [open]. Back closes it before it reaches the core, which would
 * otherwise leave the app under it.
 */
@Composable
internal fun ComposerSheetOverlay(open: Boolean, snapshot: Snapshot, onAction: (Action) -> Unit, onOpen: (Boolean) -> Unit) {
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = backState, isBackEnabled = open, onBackCompleted = { onOpen(false) })
    ClaimBack(open)
    CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
        AnimatedOverlay(if (open) Unit else null) {
            ComposerSheet(snapshot, { onOpen(false) }) {
                onOpen(false)
                onAction(Action.SelectComposerFilter(it))
            }
        }
    }
}

/** The navigation rail's width, on a small tablet and beside the details on a tablet. */
internal val RAIL_WIDTH = 88.dp

/** The slim rail's width, in a short window. */
internal val SLIM_RAIL_WIDTH = 72.dp

/** A bottom bar or rail section is selected for its own section; All scores also for a composer's, Sets inside a set. */
internal fun navSelected(key: String, current: String): Boolean =
    key == current || (key == "sets" && current.startsWith("set:")) || (key == "all" && current.startsWith(COMPOSER_PREFIX))

/**
 * Folds the large title as the content scrolls up, before the list moves, and unfolds it once the list is back at its
 * top, as One UI's collapsing app bar does. When the finger lifts (after any fling) a half-folded title finishes the
 * way it was nearer to.
 */
internal class TitleCollapse(
    private val range: Float,
    private val folded: () -> Float,
    private val setFolded: (Float) -> Unit,
) : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y >= 0f) return Offset.Zero
        return Offset(0f, fold(available.y))
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y <= 0f) return Offset.Zero
        return Offset(0f, fold(available.y))
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        val now = folded()
        if (now > 0f && now < range) {
            animate(now, if (now > range / 2) range else 0f, animationSpec = NotaeMotion.medium()) { value, _ -> setFolded(value) }
        }
        return Velocity.Zero
    }

    /** Moves the title by [delta] (negative folds it) within its range and returns what it took. */
    private fun fold(delta: Float): Float {
        val before = folded()
        val after = (before - delta).coerceIn(0f, range)
        setFolded(after)
        return before - after
    }
}

/** The toolbar's height, under the large-title space. */
private val TOOLBAR = 64.dp

/** The large title's size; it shrinks to [TOOLBAR_TITLE] in the toolbar. */
private const val LARGE_TITLE_SP = 34f
internal const val TOOLBAR_TITLE_SP = 20f

/**
 * One UI's large title over the phone's toolbar, as one title that moves and shrinks from the [large] space above the
 * toolbar (its subtitle under it) into the toolbar's row as the list scrolls ([fraction] 0 to 1); the subtitle moves with
 * it, always under it, and fades out on the way, so text never draws over text. The toolbar: Back to sets inside a set; Search, and ⋮ (the set's own inside a set).
 */
@Composable
private fun TitleBar(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    inSet: Boolean,
    reordering: Boolean,
    large: Dp,
    fraction: Float,
    selection: SelectionChrome?,
    menu: LibraryMenu,
    onSortSet: (ScoreSort) -> Unit,
) {
    val c = NotaeTheme.colors
    val title: @Composable () -> Unit = {
        LargeTitle(
            // While selecting, "N selected" takes the title's place.
            selection?.let { selectionTitle(it.count) } ?: sectionTitle(snapshot.title),
            selecting = selection != null,
            fontSize = LARGE_TITLE_SP.sp,
            Modifier.screenFade(),
            // Up to two lines, the same in the toolbar, so the text never snaps from two lines to one as it lands there.
            maxLines = 2,
            lineHeight = 40.sp,
        )
    }
    val caption: @Composable () -> Unit = caption@{
        // An empty slot while selecting, so the layout still finds one.
        if (selection != null) return@caption Box {}
        Column(Modifier.screenFade(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (reordering) stringResource(R.string.set_reorder_hint_phone) else libraryCaption(snapshot), color = c.muted, fontSize = 15.sp)
            val notes = snapshot.setNotes
            if (inSet && !notes.isNullOrEmpty()) {
                Text(notes, color = c.foreground, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val leading: @Composable () -> Unit = {
        if (selection != null) {
            SelectAll(selection.allSelected, selection.onAll)
        } else if (inSet) {
            IconButton(stringResource(R.string.set_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.SelectSection("sets")) }, Modifier.screenBar("setBack"))
        }
    }
    val trailing: @Composable () -> Unit = trailing@{
        // An empty slot while selecting, so the layout still finds one.
        if (selection != null) return@trailing Box {}
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(stringResource(R.string.screen_search), painterResource(R.drawable.ic_search), { onAction(Action.OpenSearch) }, Modifier.screenBar("search"))
            // Inside a set Reorder, which shows its rows to drag, and its own ⋮: the sorts, Edit set and Share.
            if (inSet && !reordering) {
                IconButton(stringResource(R.string.set_reorder), painterResource(R.drawable.ic_reorder), { onAction(Action.ReorderStarted) }, Modifier.screenBar("reorder"), enabled = setCanReorder(snapshot))
            }
            Box(Modifier.screenBar("more")) {
                if (inSet) {
                    val setId = snapshot.sectionKey.removePrefix(SET_PREFIX)
                    SetMenu(setId, setHasDrawings(snapshot, setId), canSort = setCanReorder(snapshot), canShare = setCanShare(snapshot), onAction, onSortSet)
                } else {
                    OverflowMenu(snapshot, menu, onAction)
                }
            }
        }
    }
    Layout(
        listOf(title, caption, leading, trailing),
        Modifier.fillMaxWidth().height(large + TOOLBAR).clipToBounds(),
    ) { (titles, captions, leadings, trailings), constraints ->
        val width = constraints.maxWidth
        val bar = TOOLBAR.roundToPx()
        val top = constraints.maxHeight - bar
        val edge = 8.dp.roundToPx()
        val loose = Constraints(maxWidth = width)
        val back = leadings.firstOrNull()?.measure(loose)
        val actions = trailings.first().measure(loose)
        val shrunk = TOOLBAR_TITLE_SP / LARGE_TITLE_SP
        val scale = 1f - (1f - shrunk) * fraction
        // Large: 24 dp in, over the subtitle. In the toolbar: after Back (4 dp on) or 24 dp in, clear of the actions.
        val largeX = 24.dp.roundToPx()
        val barX = edge + (back?.let { it.width + 4.dp.roundToPx() } ?: 16.dp.roundToPx())
        val largeWidth = (width - 2 * largeX).coerceAtLeast(0)
        val barWidth = minOf(largeWidth, ((width - barX - actions.width - edge - edge) / shrunk).toInt().coerceAtLeast(0))
        val titleWidth = (largeWidth + (barWidth - largeWidth) * fraction).toInt()
        val text = titles.first().measure(Constraints(maxWidth = titleWidth))
        val under = captions.first().measure(Constraints(maxWidth = largeWidth))
        val captionY = top - 12.dp.roundToPx() - under.height
        val largeY = captionY - 4.dp.roundToPx() - text.height
        val barY = top + (bar - text.height * shrunk) / 2f
        val rtl = layoutDirection == LayoutDirection.Rtl
        layout(width, constraints.maxHeight) {
            back?.placeRelative(edge, top + (bar - back.height) / 2)
            actions.placeRelative(width - edge - actions.width, top + (bar - actions.height) / 2)
            // Moved in the layers, not in whole pixels, so neither steps on its way.
            val titleX = lerp(largeX.toFloat(), barX.toFloat(), fraction) * if (rtl) -1f else 1f
            val titleY = lerp(largeY.toFloat(), barY.toInt().toFloat(), fraction)
            // Under the title wherever it is, gone by halfway.
            under.placeRelativeWithLayer(0, 0) {
                translationX = titleX
                translationY = titleY + text.height * scale + 4.dp.roundToPx()
                alpha = (1f - fraction * 2f).coerceIn(0f, 1f)
            }
            text.placeRelativeWithLayer(0, 0) {
                translationX = titleX
                translationY = titleY
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0f)
            }
        }
    }
}

/**
 * The library's large title, on a phone and on wider windows: the section's name, or "N selected" while [selecting],
 * which TalkBack says as it changes; a heading, on up to [maxLines] lines.
 */
@Composable
internal fun LargeTitle(
    text: String,
    selecting: Boolean,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    Text(
        text,
        modifier.semantics {
            heading()
            if (selecting) liveRegion = LiveRegionMode.Polite
        },
        color = NotaeTheme.colors.foreground,
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        lineHeight = lineHeight,
    )
}

/** ⋮: the library's own items ([LibraryMenuItems]), then Settings. Scan library lives in Settings › Library. */
@Composable
private fun OverflowMenu(snapshot: Snapshot, menu: LibraryMenu, onAction: (Action) -> Unit) {
    LibraryMenuButton { scope ->
        LibraryMenuItems(snapshot, menu, onAction, scope)
        if (scope.page == null) {
            MenuTextItem(stringResource(R.string.screen_settings), {
                scope.close()
                onAction(Action.OpenSettings)
            })
        }
    }
}

/**
 * What the library's ⋮ offers besides View and Sort (#186): Select ([onSelect]; null where there is nothing of the kind
 * to pick, as on Sets), disabled while no score is shown ([canSelect] false).
 */
internal class LibraryMenu(val onSelect: (() -> Unit)?, val canSelect: Boolean)

/** The library ⋮'s popup, for tests. */
internal const val LIBRARY_MENU_TAG = "library-menu"

/** The second menus the library's ⋮ opens in its place (#207). */
internal enum class LibraryMenuPage { VIEW, SORT }

/**
 * The open library ⋮: [page] is the second menu shown in its place, or null for its own items; [turnTo] shows one,
 * [close] closes the menu.
 */
internal class LibraryMenuScope(val page: LibraryMenuPage?, val turnTo: (LibraryMenuPage) -> Unit, val close: () -> Unit)

/** The menu's edge from the window's, as Samsung Notes' (#207). */
private val MENU_EDGE = 10.dp

/** The menu's width, as Samsung Notes' (#207). */
internal val MENU_WIDTH = 220.dp

/**
 * The library's ⋮ (#186, #207) as Samsung Notes draws its menu: [MENU_WIDTH] wide, rounded 24 dp with a soft shadow, its
 * top under the bar and its end edge [MENU_EDGE] from the window's, whatever the ⋮'s own margin. Its [content] draws the
 * items for the [LibraryMenuScope]; a second menu replaces them, and closing the menu brings them back.
 */
@Composable
internal fun LibraryMenuButton(buttonModifier: Modifier = Modifier, content: @Composable ColumnScope.(LibraryMenuScope) -> Unit) {
    val c = NotaeTheme.colors
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<LibraryMenuPage?>(null) }
    // The ⋮'s start and end in the window, to move the menu's end edge out to MENU_EDGE from the window's.
    var anchor by remember { mutableStateOf(0f to 0f) }
    val window = LocalWindowInfo.current.containerSize.width
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val close = {
        open = false
        page = null
    }
    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow().let { bounds -> bounds.left to bounds.right } }) {
        IconButton(stringResource(R.string.more_options), painterResource(R.drawable.ic_more_vertical), {
            page = null
            open = true
        }, buttonModifier)
        val reach = with(density) { (if (rtl) anchor.first else window - anchor.second).toDp() } - MENU_EDGE
        DropdownMenu(
            expanded = open,
            onDismissRequest = close,
            modifier = Modifier.width(MENU_WIDTH).testTag(LIBRARY_MENU_TAG),
            offset = DpOffset(reach.coerceAtLeast(0.dp), 0.dp),
            shape = RoundedCornerShape(24.dp),
            containerColor = c.card,
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
        ) {
            content(LibraryMenuScope(page, { page = it }, close))
        }
    }
}

/**
 * The library's own ⋮ items, on a phone and a tablet (#186, #207), plain labels as Samsung Notes': Select, View, Sort
 * (where the view sorts: not on Recent, which keeps the order of opening, nor in a set) and on Sets Export sets. View and
 * Sort turn to their second menu ([LibraryMenuChoices]); the others close the menu as they act. With [icons] (the menu
 * of an open set, which shares it with icon items, #228) each has its icon, so they read as entries, not headings.
 */
@Composable
internal fun ColumnScope.LibraryMenuItems(
    snapshot: Snapshot,
    menu: LibraryMenu,
    onAction: (Action) -> Unit,
    scope: LibraryMenuScope,
    icons: Boolean = false,
) {
    scope.page?.let { page ->
        LibraryMenuChoices(snapshot, page, onAction, scope.close)
        return
    }
    menu.onSelect?.let { select ->
        MenuTextItem(stringResource(R.string.selection_select), {
            scope.close()
            select()
        }, enabled = menu.canSelect, icon = if (icons) R.drawable.ic_check else null)
    }
    MenuTextItem(stringResource(R.string.library_view), { scope.turnTo(LibraryMenuPage.VIEW) }, icon = if (icons) R.drawable.ic_layout_grid else null)
    if (sorts(snapshot.sectionKey)) {
        MenuTextItem(stringResource(R.string.library_sort), { scope.turnTo(LibraryMenuPage.SORT) }, icon = if (icons) R.drawable.ic_reorder else null)
    }
    if (snapshot.sectionKey == "sets") {
        MenuTextItem(stringResource(R.string.settings_export), {
            scope.close()
            onAction(Action.ExportSets)
        }, icon = if (icons) R.drawable.ic_external_link else null)
    }
}

/** Whether the view at [key] has a Sort in ⋮: All scores, a composer's, Favorites and Sets (#207). */
internal fun sorts(key: String): Boolean = key == "all" || key == "favorites" || key == "sets" || key.startsWith(COMPOSER_PREFIX)

/**
 * A second menu of the library's ⋮ (#207): its name, small and muted, over its choices, the current one in the accent
 * with a tick. View offers the layouts; Sort the sets' orders on Sets, the scores' elsewhere. A choice closes it ([close]).
 */
@Composable
private fun LibraryMenuChoices(snapshot: Snapshot, page: LibraryMenuPage, onAction: (Action) -> Unit, close: () -> Unit) {
    val choices: List<Triple<String, Boolean, Action>> = when {
        page == LibraryMenuPage.VIEW -> {
            // An open set is always the grid, so there the list is not offered, and chosen elsewhere it reads as Normal.
            val inSet = snapshot.sectionKey.startsWith(SET_PREFIX)
            val current = snapshot.layout.libraryView.let { if (inSet && it == LibraryView.LIST) LibraryView.GRID else it }
            LAYOUTS.filter { !inSet || it != LibraryView.LIST }.map { Triple(layoutName(it), it == current, Action.SetLibraryView(it)) }
        }
        snapshot.sectionKey == "sets" -> SETS_SORTS.map { Triple(setsSortName(it), it == snapshot.layout.setsSort, Action.SetSetsSort(it)) }
        else -> SCORE_SORTS.map { Triple(sortName(it), it == snapshot.layout.scoreSort, Action.SetScoreSort(it)) }
    }
    val c = NotaeTheme.colors
    Text(
        stringResource(if (page == LibraryMenuPage.VIEW) R.string.library_view else R.string.library_sort),
        Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 4.dp).semantics { heading() },
        color = c.muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Column(Modifier.selectableGroup()) {
        choices.forEach { (label, chosen, action) ->
            DropdownMenuItem(
                text = { Text(label, color = if (chosen) c.accent else c.foreground, fontSize = 15.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal) },
                onClick = {
                    close()
                    onAction(action)
                },
                trailingIcon = if (chosen) ({ Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp)) }) else null,
                colors = MenuDefaults.itemColors(trailingIconColor = c.accent),
                contentPadding = PaddingValues(horizontal = 22.dp),
                modifier = Modifier.heightIn(min = 52.dp).semantics {
                    selected = chosen
                    role = Role.RadioButton
                },
            )
        }
    }
}

/**
 * A text-only row of the library's ⋮, as Samsung Notes draws them: a 15 sp label in a 52 dp row, 22 dp in. With an
 * [icon] (a menu that also holds icon rows) it is a [MenuItem].
 */
@Composable
internal fun MenuTextItem(label: String, onClick: () -> Unit, enabled: Boolean = true, icon: Int? = null) {
    if (icon != null) return MenuItem(label, painterResource(icon), onClick, enabled)
    val c = NotaeTheme.colors
    DropdownMenuItem(
        text = { Text(label, fontSize = 15.sp) },
        onClick = onClick,
        enabled = enabled,
        colors = MenuDefaults.itemColors(textColor = c.foreground, disabledTextColor = c.muted),
        contentPadding = PaddingValues(horizontal = 22.dp),
        modifier = Modifier.heightIn(min = 52.dp),
    )
}

/** A row of the toolbar's drop-down menus: a 24 dp icon and a 16 sp label, at least 52 dp tall. */
@Composable
internal fun MenuItem(label: String, icon: Painter, onClick: () -> Unit, enabled: Boolean = true) {
    val c = NotaeTheme.colors
    DropdownMenuItem(
        text = { Text(label, fontSize = 16.sp) },
        onClick = onClick,
        leadingIcon = { Icon(icon, null, Modifier.size(24.dp)) },
        enabled = enabled,
        colors = MenuDefaults.itemColors(
            textColor = c.foreground,
            leadingIconColor = c.foreground,
            disabledTextColor = c.muted,
            disabledLeadingIconColor = c.muted,
        ),
        modifier = Modifier.heightIn(min = 52.dp),
    )
}

/** The composer filter: a [DropChip] with the composer shown (or All composers), opening [ComposerSheet]. */
@Composable
internal fun ComposerChip(name: String, onClick: () -> Unit) =
    DropChip(name, stringResource(R.string.choose_composer, name), selected = false, onClick = onClick)

/**
 * A filter chip: a pill with the [label] shown (up to [maxLabelWidth], then ellipsized) and its [icon] (a chevron, or ✕
 * for a chip that clears its filter), read as [description]; the field fill while pressed, as
 * [com.c2yz.notae.ui.components.Chip]. A [selected] chip (a filter that narrows the scores) is accent-soft.
 */
@Composable
internal fun DropChip(
    label: String,
    description: String,
    selected: Boolean,
    icon: Int = R.drawable.ic_chevron_down,
    maxLabelWidth: Dp = Dp.Unspecified,
    onClick: () -> Unit,
) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(20.dp)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val rest = if (selected) c.accentSoft else c.card
    val fill by animateColorAsState(if (pressed) c.field else rest, NotaeMotion.short(), label = "chip fill")
    val ink = if (selected) c.onAccentSoft else c.foreground
    Box(
        Modifier
            .height(48.dp)
            .semantics { contentDescription = description }
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier
                .height(40.dp)
                .clip(shape)
                .background(fill)
                .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
                .padding(start = 18.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                Modifier.widthIn(max = maxLabelWidth).clearAndSetSemantics { },
                color = ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (selected) c.onAccentSoft else c.muted)
        }
    }
}

/**
 * The view's composers as a radio list in a bottom sheet: All composers first (null to [onSelect]), then each composer
 * with their count.
 */
@Composable
private fun ComposerSheet(snapshot: Snapshot, onDismiss: () -> Unit, onSelect: (String?) -> Unit) {
    val c = NotaeTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val listHeight = maxOf(112.dp, maxHeight - 200.dp)
        ActionSheet(stringResource(R.string.library_composers), onDismiss, spacing = 8.dp) {
            SheetHandle()
            Text(stringResource(R.string.library_composers), Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            LazyColumn(Modifier.heightIn(max = listHeight).selectableGroup()) {
                item { RadioRow(stringResource(R.string.all_composers), null, snapshot.composerFilter == null) { onSelect(null) } }
                items(snapshot.filterComposers, key = { it.key }) { composer ->
                    RadioRow(composer.name, composer.count.toCount(), composer.name == snapshot.composerFilter) { onSelect(composer.name) }
                }
            }
        }
    }
}

/** A 56 dp radio row: the name, its count and the check when it is the one shown. */
@Composable
internal fun RadioRow(label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            color = if (selected) c.accentText else c.foreground,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        count?.let { Text(it.toString(), color = c.muted, fontSize = 14.sp) }
        Box(Modifier.size(24.dp), Alignment.Center) {
            if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp), tint = c.accent)
        }
    }
}

/** The sections as One UI's bottom navigation: an icon in a pill over a short label, the current one highlighted. */
@Composable
private fun BottomNav(snapshot: Snapshot, onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxWidth().background(c.background)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider))
        Row(Modifier.fillMaxWidth().height(BOTTOM_BAR - 1.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            snapshot.sections.forEach { section ->
                NavItem(
                    navLabel(section.title),
                    painterResource(sectionIcon(section.key)),
                    navSelected(section.key, snapshot.sectionKey),
                    { onAction(Action.SelectSection(section.key)) },
                    Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

/** Done at the bottom of the screen while reordering, where the thumb is. */
@Composable
private fun DoneBar(onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    Box(Modifier.fillMaxWidth().height(BOTTOM_BAR).background(c.background).padding(horizontal = 16.dp, vertical = 8.dp), Alignment.Center) {
        PillButton(
            stringResource(R.string.picker_done),
            { onAction(Action.ReorderFinished) },
            Modifier.fillMaxWidth(),
            icon = painterResource(R.drawable.ic_check),
            primary = true,
        )
    }
}

/**
 * The sections down the side of a short window, with Settings at the foot ([slim]; wider windows have [NavMenu]): icons
 * only, each read as its label, in 56 dp rows: 4 × 56 + 3 × 4 + 16 + 48 = 300 dp of 360.
 */
@Composable
internal fun NavRail(snapshot: Snapshot, onAction: (Action) -> Unit, modifier: Modifier, slim: Boolean = false) {
    Column(modifier.padding(vertical = if (slim) 8.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            snapshot.sections.forEach { section ->
                NavItem(
                    // A slim rail's icon is read as the full title.
                    if (slim) sectionTitle(section.title) else navLabel(section.title),
                    painterResource(sectionIcon(section.key)),
                    navSelected(section.key, snapshot.sectionKey),
                    { onAction(Action.SelectSection(section.key)) },
                    if (slim) Modifier.width(64.dp).height(56.dp) else Modifier.width(80.dp).height(68.dp),
                    showLabel = !slim,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(stringResource(R.string.screen_settings), painterResource(R.drawable.ic_settings), { onAction(Action.OpenSettings) })
    }
}

/** A section's label under its icon: All scores is shortened, so the label fits at large text in every language. */
@Composable
internal fun navLabel(title: SectionTitle): String =
    if (title == SectionTitle.All) stringResource(R.string.nav_all) else sectionTitle(title)

/** One destination of the bottom bar or the rail; read as its label, selected or not. */
@Composable
private fun NavItem(label: String, icon: Painter, selected: Boolean, onClick: () -> Unit, modifier: Modifier, showLabel: Boolean = true) {
    val c = NotaeTheme.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(
        modifier
            .selectable(selected = selected, interactionSource = source, indication = ripple(bounded = false, radius = 36.dp), role = Role.Tab, onClick = onClick)
            .then(if (showLabel) Modifier else Modifier.semantics { contentDescription = label })
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val pill = RoundedCornerShape(16.dp)
        // The pill grows out from the icon as the destination is chosen, as One UI's and Material's do.
        val pillWidth by animateDpAsState(if (selected) 56.dp else 32.dp, NotaeMotion.medium(), label = "nav pill width")
        val fill by animateColorAsState(if (selected) c.accentSoft else c.accentSoft.copy(alpha = 0f), NotaeMotion.short(), label = "nav pill fill")
        val ink by animateColorAsState(if (selected) c.onAccentSoft else c.muted, NotaeMotion.short(), label = "nav ink")
        Box(
            Modifier
                .size(56.dp, 32.dp)
                .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), pill) else Modifier),
            Alignment.Center,
        ) {
            Box(Modifier.size(pillWidth, 32.dp).clip(pill).background(fill))
            Icon(icon, null, Modifier.size(24.dp), tint = ink)
        }
        if (showLabel) Text(
            label,
            color = if (selected) c.foreground else c.muted,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
