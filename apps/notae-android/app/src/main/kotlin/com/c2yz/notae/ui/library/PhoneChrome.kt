package com.c2yz.notae.ui.library

import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.collapsingGaps
import com.c2yz.notae.ui.components.AnimatedPresence
import androidx.compose.ui.unit.Velocity
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.animation.animateColorAsState
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.AnimatedOverlay
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.NavigationEventInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.nav.screenBar
import com.c2yz.notae.nav.screenFade
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.OperationBanner
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.toCount
import com.c2yz.notae.ui.sets.ShareSetButton
import com.c2yz.notae.ui.sets.setCanReorder
import com.c2yz.notae.ui.sets.setCanShare
import com.c2yz.notae.ui.sets.setHasDrawings
import com.c2yz.notae.ui.theme.NotaeTheme

/** The bottom navigation bar's height, which the floating button keeps clear of. */
private val BOTTOM_BAR = 72.dp

private const val COMPOSER_PREFIX = "composer:"

/** The slim rail of a short window. */
internal const val SLIM_RAIL_TAG = "slimRail"

/** The slim layout's composer filter, which opens the composer sheet. */
internal const val FILTER_TAG = "filter"

/**
 * The library on a phone, in One UI's shape: a large title over the top of a tall screen that folds into the toolbar as
 * the scores scroll, the toolbar (Back to sets inside a set, Search, Reorder inside a set and ⋮ with Scan library, the
 * grid or list choice and Settings), the composer filter, the banner and the scores; the sections in a bottom bar, or
 * Done at the bottom while reordering; New set or Add as a floating button.
 */
@Composable
internal fun CompactLibrary(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    inSet: Boolean,
    reordering: Boolean,
    composerSheet: Boolean,
    onComposerSheet: (Boolean) -> Unit,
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
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().nestedScroll(collapse)) {
                Column {
                    if (titleSpace > 0.dp) {
                        LargeTitle(
                            snapshot,
                            inSet,
                            reordering,
                            Modifier
                                .height(titleSpace - with(density) { folded.toDp() })
                                .alpha((1f - fraction * 1.6f).coerceIn(0f, 1f)),
                        )
                    }
                    Toolbar(snapshot, onAction, inSet, reordering, showTitle = fraction > 0.6f)
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = collapsingGaps(12.dp),
                ) {
                    if (showsComposers(snapshot, inSet)) {
                        Box(Modifier.screenBar("composers")) { ComposerChip(composerName(snapshot), { onComposerSheet(true) }) }
                    }
                    OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner"))
                    PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
                    content()
                    Spacer(Modifier.height(4.dp))
                }
            }
            Box(Modifier.screenBar(if (reordering) "doneBar" else "bottomNav")) {
                if (reordering) DoneBar(onAction) else BottomNav(snapshot, onAction)
            }
        }
        val fab = when {
            snapshot.sectionKey == "sets" -> Triple(R.string.library_new_set, R.drawable.ic_add, Action.NewSet)
            inSet && !reordering -> Triple(R.string.set_add, R.drawable.ic_add, Action.OpenAddPicker)
            else -> null
        }
        // The button grows in where it is needed and shrinks away where it is not (reorder mode, another section).
        AnimatedPresence(
            fab,
            scaleIn(NotaeMotion.medium(), initialScale = 0.8f) + fadeIn(NotaeMotion.medium()),
            scaleOut(NotaeMotion.short(), targetScale = 0.8f) + fadeOut(NotaeMotion.short()),
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = BOTTOM_BAR + 16.dp).screenBar("fab"),
        ) { (label, icon, action) ->
            PillButton(
                stringResource(label),
                { onAction(action) },
                Modifier.shadow(6.dp, RoundedCornerShape(26.dp)),
                icon = painterResource(icon),
                primary = true,
            )
        }
        ComposerSheetOverlay(composerSheet, snapshot, onAction, onComposerSheet)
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
                onAction(Action.SelectSection(it))
            }
        }
    }
}

/**
 * The library in a short window (a phone on its side, height under 480 dp): an icon-only rail with the sections and
 * Settings that fits 360 dp, the header, and the composers behind a filter button that opens the composer sheet
 * instead of a row of chips. Never the side panel, at any width.
 */
@Composable
internal fun SlimLibrary(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    header: @Composable () -> Unit,
    inSet: Boolean,
    composerSheet: Boolean,
    onComposerSheet: (Boolean) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            NavRail(snapshot, onAction, Modifier.width(72.dp).fillMaxHeight().testTag(SLIM_RAIL_TAG).screenBar("rail"), slim = true)
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = collapsingGaps(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { header() }
                    if (showsComposers(snapshot, inSet)) {
                        IconButton(
                            stringResource(R.string.library_composers),
                            painterResource(R.drawable.ic_filter),
                            { onComposerSheet(true) },
                            Modifier.testTag(FILTER_TAG),
                        )
                    }
                }
                OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner"))
                PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
                content()
            }
        }
        ComposerSheetOverlay(composerSheet, snapshot, onAction, onComposerSheet)
    }
}

/**
 * The library on a small tablet or a phone on its side: a navigation rail with the sections and Settings, then the
 * tablet's header (without the side-panel toggle) and the composer filter, which opens the composer sheet.
 */
@Composable
internal fun MediumLibrary(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    header: @Composable () -> Unit,
    inSet: Boolean,
    composerSheet: Boolean,
    onComposerSheet: (Boolean) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize()) {
        NavRail(snapshot, onAction, Modifier.width(RAIL_WIDTH).fillMaxHeight().screenBar("rail"))
        Column(
            Modifier.weight(1f).fillMaxHeight().padding(top = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = collapsingGaps(12.dp),
        ) {
            header()
            if (showsComposers(snapshot, inSet)) {
                Box(Modifier.screenBar("composers")) { ComposerChip(composerName(snapshot), { onComposerSheet(true) }) }
            }
            OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner"))
            PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
            content()
        }
    }
    ComposerSheetOverlay(composerSheet, snapshot, onAction, onComposerSheet)
    }
}

/** The navigation rail's width, on a small tablet and beside the details on a tablet. */
internal val RAIL_WIDTH = 88.dp

/** The composer filter shows on All scores and on a composer's scores, when the library has composers. */
internal fun showsComposers(snapshot: Snapshot, inSet: Boolean): Boolean =
    !inSet && snapshot.composers.isNotEmpty() && (snapshot.sectionKey == "all" || snapshot.sectionKey.startsWith(COMPOSER_PREFIX))

@Composable
internal fun composerName(snapshot: Snapshot): String =
    snapshot.composers.firstOrNull { it.key == snapshot.sectionKey }?.name ?: stringResource(R.string.all_composers)

/** A bottom bar or rail section is selected for its own section; All scores also for a composer's, Sets inside a set. */
internal fun navSelected(key: String, current: String): Boolean =
    key == current || (key == "sets" && current.startsWith("set:")) || (key == "all" && current.startsWith(COMPOSER_PREFIX))

/**
 * Folds the large title as the content scrolls up, before the list moves, and unfolds it once the list is back at its
 * top, as One UI's collapsing app bar does. When the finger lifts (after any fling) a half-folded title finishes the
 * way it was nearer to.
 */
private class TitleCollapse(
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

/** One UI's large title: the section's name and its subtitle at the bottom left of the space above the toolbar. */
@Composable
private fun LargeTitle(snapshot: Snapshot, inSet: Boolean, reordering: Boolean, modifier: Modifier) {
    val c = NotaeTheme.colors
    Box(modifier.fillMaxWidth().clipToBounds().padding(start = 24.dp, end = 24.dp, bottom = 12.dp).screenFade(), Alignment.BottomStart) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                sectionTitle(snapshot.title),
                Modifier.semantics { heading() },
                color = c.foreground,
                fontSize = 34.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 40.sp,
            )
            Text(if (reordering) stringResource(R.string.set_reorder_hint_phone) else subtitleText(snapshot.subtitle), color = c.muted, fontSize = 15.sp)
            val notes = snapshot.setNotes
            if (inSet && !notes.isNullOrEmpty()) {
                Text(notes, color = c.foreground, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The phone's toolbar; the section's name shows in it once the large title has folded away. */
@Composable
private fun Toolbar(snapshot: Snapshot, onAction: (Action) -> Unit, inSet: Boolean, reordering: Boolean, showTitle: Boolean) {
    val c = NotaeTheme.colors
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (inSet) {
            IconButton(stringResource(R.string.set_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.SelectSection("sets")) }, Modifier.screenBar("setBack"))
        }
        Box(Modifier.weight(1f).padding(start = if (inSet) 4.dp else 16.dp).screenFade()) {
            // Qualified: the toolbar Row's scope would otherwise pick its own overload.
            androidx.compose.animation.AnimatedVisibility(showTitle, enter = fadeIn(NotaeMotion.short()), exit = fadeOut(NotaeMotion.short())) {
                Text(
                    sectionTitle(snapshot.title),
                    Modifier.semantics { heading() },
                    color = c.foreground,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(stringResource(R.string.screen_search), painterResource(R.drawable.ic_search), { onAction(Action.OpenSearch) }, Modifier.screenBar("search"))
        if (inSet && !reordering) {
            IconButton(stringResource(R.string.set_reorder), painterResource(R.drawable.ic_reorder), { onAction(Action.ReorderStarted) }, Modifier.screenBar("reorder"), enabled = setCanReorder(snapshot))
            Box(Modifier.screenBar("share")) {
                val setId = snapshot.sectionKey.removePrefix(SET_PREFIX)
                ShareSetButton(setId, setHasDrawings(snapshot, setId), onAction, enabled = setCanShare(snapshot))
            }
        }
        Box(Modifier.screenBar("more")) { OverflowMenu(snapshot, onAction, reordering) }
    }
}

/** ⋮: Scan library, the grid or list choice (not while reordering, which always shows the list) and Settings. */
@Composable
private fun OverflowMenu(snapshot: Snapshot, onAction: (Action) -> Unit, reordering: Boolean) {
    val c = NotaeTheme.colors
    var open by remember { mutableStateOf(false) }
    val list = snapshot.layout.libraryView == LibraryView.LIST
    val choose = { action: Action ->
        open = false
        onAction(action)
    }
    Box {
        IconButton(stringResource(R.string.more_options), painterResource(R.drawable.ic_more_vertical), { open = true })
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = c.card,
        ) {
            MenuItem(stringResource(R.string.library_scan), painterResource(R.drawable.ic_scan), { choose(Action.Rescan) }, enabled = snapshot.rescanEnabled)
            if (!reordering) {
                MenuItem(
                    stringResource(if (list) R.string.library_grid_view else R.string.library_list_view),
                    painterResource(if (list) R.drawable.ic_layout_grid else R.drawable.ic_layout_list),
                    { choose(Action.SetLibraryView(if (list) LibraryView.GRID else LibraryView.LIST)) },
                )
            }
            MenuItem(stringResource(R.string.screen_settings), painterResource(R.drawable.ic_settings), { choose(Action.OpenSettings) })
        }
    }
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

/** The composer filter: a pill with the composer shown (or All composers) and a chevron, opening [ComposerSheet]. */
@Composable
internal fun ComposerChip(name: String, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    val label = stringResource(R.string.choose_composer, name)
    val shape = RoundedCornerShape(20.dp)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(
        Modifier
            .height(48.dp)
            .semantics { contentDescription = label }
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier
                .height(40.dp)
                .clip(shape)
                .background(c.card)
                .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
                .padding(start = 18.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, Modifier.clearAndSetSemantics { }, color = c.foreground, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(20.dp), tint = c.muted)
        }
    }
}

/** The composers as a radio list in a bottom sheet: All composers first, then each composer with their count. */
@Composable
private fun ComposerSheet(snapshot: Snapshot, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val c = NotaeTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val listHeight = maxOf(112.dp, maxHeight - 200.dp)
        // The shell keeps the screens clear of the system bars and the cutout; the scrim dims those strips too, so it
        // covers the whole window as on the tablet, while the card stays clear of them.
        ActionSheet(
            stringResource(R.string.library_composers),
            onDismiss,
            spacing = 8.dp,
            scrimModifier = Modifier.outset(WindowInsets.safeDrawing),
        ) {
            Box(Modifier.fillMaxWidth(), Alignment.Center) {
                Box(Modifier.size(32.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(c.divider))
            }
            Text(stringResource(R.string.library_composers), color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            LazyColumn(Modifier.heightIn(max = listHeight).selectableGroup()) {
                item { RadioRow(stringResource(R.string.all_composers), null, snapshot.sectionKey == "all") { onSelect("all") } }
                items(snapshot.composers, key = { it.key }) { composer ->
                    RadioRow(composer.name, composer.count.toCount(), composer.key == snapshot.sectionKey) { onSelect(composer.key) }
                }
            }
        }
    }
}

/** A 56 dp radio row: the name, its count and the check when it is the one shown. */
@Composable
private fun RadioRow(label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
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
                    sectionTitle(section.title),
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
 * The sections down the side, with Settings at the foot, for a window between a phone's and a tablet's. A [slim] rail
 * (a short window) shows icons only, each read as its label, in 56 dp rows: 4 × 56 + 3 × 4 + 16 + 48 = 300 dp of 360.
 */
@Composable
internal fun NavRail(snapshot: Snapshot, onAction: (Action) -> Unit, modifier: Modifier, slim: Boolean = false) {
    Column(modifier.padding(vertical = if (slim) 8.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            snapshot.sections.forEach { section ->
                NavItem(
                    sectionTitle(section.title),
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

/** Lays the element out larger than its place by [insets] on each side, so it runs out under them. */
private fun Modifier.outset(insets: WindowInsets): Modifier = layout { measurable, constraints ->
    val left = insets.getLeft(this, layoutDirection)
    val top = insets.getTop(this)
    val right = insets.getRight(this, layoutDirection)
    val bottom = insets.getBottom(this)
    val placeable = measurable.measure(
        Constraints.fixed(constraints.maxWidth + left + right, constraints.maxHeight + top + bottom),
    )
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-left, -top) }
}
