package com.c2yz.notae.ui.settings

import android.content.res.Resources
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.ExportStatus
import com.c2yz.notae.core.ImportConfirmation
import com.c2yz.notae.core.ImportError
import com.c2yz.notae.core.ImportStatus
import com.c2yz.notae.core.LayoutPrefs
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.OpenScoresIn
import com.c2yz.notae.core.QrMatrix
import com.c2yz.notae.core.SettingsInfo
import com.c2yz.notae.core.SharedSetReview
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.SyncInfo
import com.c2yz.notae.core.SyncPhase
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.nav.screenBackground
import com.c2yz.notae.nav.screenBar
import com.c2yz.notae.nav.screenContent
import com.c2yz.notae.nav.screenFade
import com.c2yz.notae.platform.appLanguage
import com.c2yz.notae.platform.setAppLanguage
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.DropdownRow
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.TWO_PANE_WIDTH
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.ModalSurface
import com.c2yz.notae.ui.components.NotaeSwitch
import com.c2yz.notae.ui.components.OperationBanner
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.SegmentedControl
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.collapsingGaps
import com.c2yz.notae.ui.components.screenTitleSize
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.library.ListScrollbar
import com.c2yz.notae.ui.library.isCtrlK
import com.c2yz.notae.ui.sets.closeOnEscape
import com.c2yz.notae.ui.sets.overlayOpen
import com.c2yz.notae.ui.setup.ZipImportDialog
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.viewer.VIEWER_PERCENTS

/** The build's version name and git identity, for the About page. */
data class AboutInfo(val version: String, val build: String)

/**
 * Settings in One UI's way: back and the page's title, the operation banner, then the page's cards in a list (at most
 * 720 dp, centred, 12 dp from the window's edges on a phone, its scrollbar in that margin). The main page: Library
 * (source and status) and Sync (state, with its switch), Opening scores, Library view and General (Language, Sets and
 * favorites, About Notae). The Library, Library status, Sync and About pages are Kotlin's own ([SettingsPage]): Back,
 * the back arrow and Escape go from a page to its parent, and only from the main page leave Settings.
 * On a tablet's two panes (a window [TWO_PANE_WIDTH] wide and not short) the main page is a list of six entries with
 * their values on the left ([listItems]) and the chosen entry's page is on the right, Library first. Choosing an entry
 * swaps the page in place; Back leaves Settings at once, except from Library status, which goes back to Library. A
 * medium window keeps the phone's pages.
 * The language is Android's per-app language (AppCompat); a choice is also dispatched to the core, so sync carries it.
 * [syncActions], [syncWords] and [syncQr] are the Sync page's ([syncItems]); its Delete on server asks first
 * ([SyncDeleteDialog]). The screen has the keys as soon as it shows, and again when the import confirmation closes:
 * Escape goes back, Ctrl K asks for search, as 0.3.0's root shortcuts do.
 */
@Composable
fun SettingsScreen(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    about: AboutInfo,
    modifier: Modifier = Modifier,
    zip: ZipImports = ZipImports.None,
    syncActions: SyncActions = SyncActions.None,
    syncWords: () -> String? = { null },
    syncQr: () -> QrMatrix? = { null },
) {
    val c = NotaeTheme.colors
    var zipDialog by remember { mutableStateOf(false) }
    var deleteSync by remember { mutableStateOf(false) }
    var turnOffSync by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    var syncInfo by rememberSaveable { mutableStateOf(false) }
    // The source the Library page shows chosen: the library's own until the user picks another to set it up.
    var source by rememberSaveable(zip.source()) { mutableStateOf(zip.source()) }
    val twoPane = LocalConfiguration.current.screenWidthDp >= TWO_PANE_WIDTH.value && windowHeightClass() == HeightClass.REGULAR
    // The page shown: two panes always show one beside the list, Library first; one pane shows the main page in place
    // of a page only two panes have, when the window narrows.
    val shown = when {
        twoPane && page == SettingsPage.MAIN -> SettingsPage.LIBRARY
        !twoPane && page in TWO_PANE_PAGES -> SettingsPage.MAIN
        else -> page
    }
    // Where Back goes inside Settings: the page's parent, but never the list beside it on two panes.
    val backTo = shown.parent?.takeUnless { twoPane && it == SettingsPage.MAIN }
    // A choice not set up by the time the user leaves the Library pages is dropped.
    LaunchedEffect(shown) { if (shown != SettingsPage.LIBRARY && shown != SettingsPage.LIBRARY_STATUS) source = zip.source() }
    val keys = remember { FocusRequester() }
    // The import confirmation over Settings keeps the focus while open, and hands it back when it closes; a page that
    // opens takes it too, as the row that opened it is gone.
    val overlay = overlayOpen(snapshot)
    LaunchedEffect(overlay, shown) { if (!overlay) keys.requestFocus() }
    val goBack: () -> Unit = { backTo?.let { page = it } }
    val takesBack = backTo != null && !overlay
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = takesBack, onBackCompleted = { goBack() })
    ClaimBack(takesBack)
    val sync = syncActions.copy(deleteOnServer = { deleteSync = true }, turnOff = { turnOffSync = true })
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .screenBackground(c.background)
            .onPreviewKeyEvent { event ->
                val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                when {
                    deleteSync && escape -> deleteSync = false
                    turnOffSync && escape -> turnOffSync = false
                    event.isCtrlK() -> onAction(Action.OpenSearch)
                    escape && backTo != null -> goBack()
                    escape -> onAction(Action.CloseSettings)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusRequester(keys)
            .focusable(),
    ) {
        // A page's cards; the main page's open their pages.
        val pageItems: LazyListScope.(SettingsPage) -> Unit = { shownPage ->
            when (shownPage) {
                SettingsPage.MAIN -> mainItems(snapshot, onAction, about, zip, sync) { page = it }
                SettingsPage.LIBRARY -> libraryItems(
                    snapshot.settings.libraryName.orEmpty(),
                    snapshot.settings,
                    zip,
                    source,
                    { source = it },
                    onAction,
                    { zipDialog = true },
                ) { page = SettingsPage.LIBRARY_STATUS }
                SettingsPage.LIBRARY_STATUS -> libraryStatusItems(snapshot.settings, snapshot.rescanEnabled, onAction)
                SettingsPage.SYNC -> syncItems(snapshot.sync, syncWords, syncQr, sync, syncInfo)
                SettingsPage.ABOUT -> aboutItems(about, onAction)
                SettingsPage.OPENING_SCORES -> item { OpeningScoresCard(snapshot.layout, onAction, layoutLabels()) }
                SettingsPage.LIBRARY_VIEW -> item { LayoutCard(snapshot.layout.libraryView, onAction, openingLabels()) }
                SettingsPage.GENERAL -> item { GeneralCard(snapshot.settings, onAction) }
            }
        }
        if (twoPane) {
            TwoPanes(snapshot, onAction, about, zip, sync, shown, backTo, syncInfo, { syncInfo = !syncInfo }, { page = it }, goBack, pageItems)
        } else {
            val narrow = maxWidth < 420.dp
            // A phone's one margin; the scrollbar runs in it, beside the cards.
            val margin = if (windowWidthClass() == WidthClass.COMPACT) 12.dp else 16.dp
            Column(Modifier.fillMaxSize().padding(top = 16.dp), verticalArrangement = collapsingGaps(12.dp)) {
                Row(Modifier.screenFade().padding(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val onPage = shown != SettingsPage.MAIN
                    IconButton(
                        stringResource(if (onPage) R.string.settings_page_back else R.string.details_back),
                        painterResource(R.drawable.ic_arrow_back),
                        { if (onPage) goBack() else onAction(Action.CloseSettings) },
                    )
                    Text(
                        shown.title(),
                        Modifier.weight(1f).semantics { heading() },
                        color = c.foreground,
                        fontSize = screenTitleSize(narrow),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (shown == SettingsPage.SYNC) {
                        IconButton(stringResource(R.string.settings_sync_about), painterResource(R.drawable.ic_info), { syncInfo = !syncInfo }, selected = syncInfo)
                    }
                }
                OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner").padding(horizontal = margin))
                Box(Modifier.weight(1f).fillMaxWidth().screenContent(c.background)) {
                    val mainState = rememberLazyListState()
                    AnimatedContent(
                        shown,
                        transitionSpec = {
                            // Deeper pages come in from the end, Back brings the parent in from the start.
                            val way = if (targetState.ordinal > initialState.ordinal) 1 else -1
                            (slideInHorizontally(NotaeMotion.medium()) { it / 4 * way } + fadeIn(NotaeMotion.medium()))
                                .togetherWith(slideOutHorizontally(NotaeMotion.medium()) { -it / 4 * way } + fadeOut(NotaeMotion.short()))
                        },
                        label = "settings page",
                    ) { current ->
                        val state = if (current == SettingsPage.MAIN) mainState else rememberLazyListState()
                        Box(Modifier.fillMaxSize()) {
                            LazyColumn(
                                Modifier.align(Alignment.TopCenter).fillMaxHeight().widthIn(max = 720.dp + margin * 2).fillMaxWidth(),
                                state = state,
                                contentPadding = PaddingValues(start = margin, end = margin, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                pageItems(current)
                            }
                            ListScrollbar(state, Modifier.align(Alignment.TopEnd))
                        }
                    }
                }
            }
        }
        if (zipDialog) ZipImportDialog(zip) { zipDialog = false }
        if (deleteSync) {
            SyncDeleteDialog({ deleteSync = false }) {
                deleteSync = false
                syncActions.deleteOnServer()
            }
        }
        if (turnOffSync) {
            SyncTurnOffDialog({ turnOffSync = false }) {
                turnOffSync = false
                syncActions.turnOff()
            }
        }
    }
}

/** The main page's cards: Library and Sync, Opening scores, Library view, General. [open] goes to a page. */
private fun LazyListScope.mainItems(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    about: AboutInfo,
    zip: ZipImports,
    sync: SyncActions,
    open: (SettingsPage) -> Unit,
) {
    item {
        SettingsCard {
            LibraryRow(snapshot.settings, zip) { open(SettingsPage.LIBRARY) }
            RowDivider()
            SyncRow(snapshot.sync, sync.turnOff) { open(SettingsPage.SYNC) }
        }
    }
    item { GroupLabel(stringResource(R.string.settings_opening_scores)) }
    item { OpeningScoresCard(snapshot.layout, onAction, layoutLabels()) }
    item { GroupLabel(stringResource(R.string.settings_library_view)) }
    item { LayoutCard(snapshot.layout.libraryView, onAction, openingLabels()) }
    item { GroupLabel(stringResource(R.string.settings_general)) }
    item {
        SettingsCard {
            LanguageRow(onAction)
            RowDivider()
            SetsRow(snapshot.settings, onAction)
            RowDivider()
            ShowTourRow(onAction)
            RowDivider()
            PageRow(stringResource(R.string.settings_about), stringResource(R.string.settings_version_value, about.version)) { open(SettingsPage.ABOUT) }
        }
    }
}

/**
 * Two panes: Settings' title and the list of entries on the left ([LIST_SHARE] of the width), the [shown] page with its
 * title on the right, swapped in place when [choose] picks another entry. The back arrow beside Settings leaves it; the
 * page's own back arrow shows only where Back has a page to go to ([backTo], Library from Library status).
 */
@Composable
private fun TwoPanes(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    about: AboutInfo,
    zip: ZipImports,
    sync: SyncActions,
    shown: SettingsPage,
    backTo: SettingsPage?,
    syncInfo: Boolean,
    toggleSyncInfo: () -> Unit,
    choose: (SettingsPage) -> Unit,
    goBack: () -> Unit,
    pageItems: LazyListScope.(SettingsPage) -> Unit,
) {
    val c = NotaeTheme.colors
    // One screen on the move: the titles, the list and the page slide in together over the library (and the rail or the
    // side menu staying put under it), and out again, so no part of it stands over the library on its own (#203).
    Row(Modifier.fillMaxSize().screenContent(c.background).padding(top = 8.dp)) {
        Column(Modifier.weight(LIST_SHARE).fillMaxHeight()) {
            Row(
                Modifier.heightIn(min = 64.dp).padding(start = 12.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(stringResource(R.string.details_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.CloseSettings) })
                Text(
                    stringResource(R.string.screen_settings),
                    Modifier.weight(1f).semantics { heading() },
                    color = c.foreground,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner").padding(start = 20.dp, end = 12.dp, bottom = 8.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val state = rememberLazyListState()
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = state,
                    contentPadding = PaddingValues(start = 20.dp, end = 12.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    listItems(snapshot, about, zip, sync, shown, choose)
                }
                ListScrollbar(state, Modifier.align(Alignment.TopEnd))
            }
        }
        Column(Modifier.weight(1f - LIST_SHARE).fillMaxHeight()) {
            Row(
                Modifier.heightIn(min = 64.dp).padding(start = 16.dp, end = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (backTo != null) IconButton(stringResource(R.string.settings_page_back), painterResource(R.drawable.ic_arrow_back), goBack)
                Text(
                    shown.title(),
                    Modifier.weight(1f).padding(start = if (backTo == null) 8.dp else 0.dp).semantics { heading() },
                    color = c.foreground,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (shown == SettingsPage.SYNC) {
                    IconButton(stringResource(R.string.settings_sync_about), painterResource(R.drawable.ic_info), toggleSyncInfo, selected = syncInfo)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    shown,
                    transitionSpec = { fadeIn(NotaeMotion.medium()).togetherWith(fadeOut(NotaeMotion.short())) },
                    label = "settings pane",
                ) { current ->
                    val state = rememberLazyListState()
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            Modifier.align(Alignment.TopCenter).fillMaxHeight().widthIn(max = 720.dp + 48.dp).fillMaxWidth(),
                            state = state,
                            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pageItems(current)
                        }
                        ListScrollbar(state, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
    }
}

/**
 * The two panes' list: Library and Sync (with its switch), then Opening scores, Library view and General, then About
 * Notae, each with its value under its name; the [shown] page's entry is chosen.
 */
private fun LazyListScope.listItems(
    snapshot: Snapshot,
    about: AboutInfo,
    zip: ZipImports,
    sync: SyncActions,
    shown: SettingsPage,
    choose: (SettingsPage) -> Unit,
) {
    // Library status is the Library entry's page too.
    val chosen = if (shown == SettingsPage.LIBRARY_STATUS) SettingsPage.LIBRARY else shown
    item {
        EntryCard {
            Entry(stringResource(R.string.settings_library), libraryValue(snapshot.settings, zip), chosen == SettingsPage.LIBRARY) { choose(SettingsPage.LIBRARY) }
            SyncRow(snapshot.sync, sync.turnOff, chosen == SettingsPage.SYNC) { choose(SettingsPage.SYNC) }
        }
    }
    item {
        EntryCard {
            val layout = snapshot.layout
            val opening = openingLabels()[openingChoice(layout)]
            Entry(stringResource(R.string.settings_opening_scores), stringResource(R.string.settings_pair, opening, scaleName(layout.viewerScale)), chosen == SettingsPage.OPENING_SCORES) {
                choose(SettingsPage.OPENING_SCORES)
            }
            val views = listOf(LibraryView.LIST, LibraryView.GRID, LibraryView.RELAXED)
            Entry(stringResource(R.string.settings_library_view), layoutLabels()[views.indexOf(layout.libraryView).coerceAtLeast(0)], chosen == SettingsPage.LIBRARY_VIEW) {
                choose(SettingsPage.LIBRARY_VIEW)
            }
            Entry(
                stringResource(R.string.settings_general),
                stringResource(R.string.settings_pair, languageName(), stringResource(R.string.settings_sets)),
                chosen == SettingsPage.GENERAL,
            ) { choose(SettingsPage.GENERAL) }
        }
    }
    item {
        EntryCard {
            Entry(stringResource(R.string.settings_about), stringResource(R.string.settings_version_value, about.version), chosen == SettingsPage.ABOUT) {
                choose(SettingsPage.ABOUT)
            }
        }
    }
}

/** A card of the list's entries: the chosen one's tint stays inside the card's corners. */
@Composable
private fun EntryCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCard { Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), content = content) }
}

/** An entry of the list: its name and value; the chosen one is tinted. */
@Composable
private fun Entry(title: String, value: String, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .entryShape(chosen)
            .selectable(chosen, role = Role.Button, onClick = onClick)
            .padding(horizontal = ENTRY_INSET, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, value, null, Modifier.weight(1f))
    }
}

/** An entry's rounded shape, tinted when [chosen]. */
@Composable
private fun Modifier.entryShape(chosen: Boolean): Modifier =
    clip(RoundedCornerShape(18.dp)).then(if (chosen) Modifier.background(NotaeTheme.colors.accentSoft) else Modifier)

/** An entry's text inset inside its tint, which sits 8 dp in from the card's edge. */
private val ENTRY_INSET = 12.dp

/** The list's share of the two panes' width. */
private const val LIST_SHARE = 0.38f

/** General on its own page: Language, Sets and favorites, then Show the tour. */
@Composable
private fun GeneralCard(settings: SettingsInfo, onAction: (Action) -> Unit) {
    SettingsCard {
        LanguageRow(onAction)
        RowDivider()
        SetsRow(settings, onAction)
        RowDivider()
        ShowTourRow(onAction)
    }
}

/** The tour shows over the library, so Settings closes as it starts. */
@Composable
private fun ShowTourRow(onAction: (Action) -> Unit) {
    PageRow(stringResource(R.string.settings_show_tour), null) {
        onAction(Action.ShowTour)
        onAction(Action.CloseSettings)
    }
}

/** "Folder · NotaeRef" (or Link with its address, ZIP with its name), then the link's last check or the score count. */
@Composable
private fun LibraryRow(settings: SettingsInfo, zip: ZipImports, onClick: () -> Unit) {
    val count = settings.indexedCount.toInt()
    val detail = zip.link?.let { linkStatus(it) } ?: pluralStringResource(R.plurals.library_scores, count, count)
    PageRow(stringResource(R.string.settings_library), libraryValue(settings, zip), detail, onClick)
}

/** The library's source and what it is: "Folder · NotaeRef", "Link · czyz.icu/nutki", "ZIP file · name". */
@Composable
private fun libraryValue(settings: SettingsInfo, zip: ZipImports): String {
    val name = settings.libraryName.orEmpty()
    val (kind, what) = when (zip.source()) {
        LibrarySource.LINK -> R.string.settings_source_link to (zip.link?.url.orEmpty().substringAfter("://"))
        LibrarySource.ZIP -> R.string.settings_source_zip to name
        LibrarySource.FOLDER -> R.string.settings_source_folder to name
    }
    return stringResource(R.string.settings_pair, stringResource(kind), what)
}

/**
 * Sync's state ("On · Last synced 5 minutes ago", or "Off") opening the Sync page, and its switch after a divider: on,
 * it turns sync off (the caller asks first); off, it is a button to the page ("Set up sync"), where sync starts with a
 * server and a code.
 */
@Composable
private fun SyncRow(sync: SyncInfo, turnOff: () -> Unit, chosen: Boolean? = null, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    val on = sync.phase != SyncPhase.OFF
    val label = stringResource(R.string.settings_sync)
    val value = if (on) stringResource(R.string.settings_pair, stringResource(R.string.sync_on), syncStatus(sync)) else stringResource(R.string.sync_off)
    // In the two panes' list it is an entry: chosen or not, inset as the list's entries are.
    val inset = if (chosen == null) ROW_INSET else ENTRY_INSET
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).then(if (chosen == null) Modifier else Modifier.entryShape(chosen)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .then(if (chosen == null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.selectable(chosen, role = Role.Button, onClick = onClick))
                .padding(start = inset, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowText(label, value, null)
        }
        Box(Modifier.width(1.dp).height(32.dp).background(c.divider))
        val setUp = stringResource(R.string.sync_set_up)
        Box(
            Modifier
                .fillMaxHeight()
                .semantics { contentDescription = label }
                .then(if (on) Modifier.toggleable(true, role = Role.Switch) { turnOff() } else Modifier.clickable(onClickLabel = setUp, role = Role.Button, onClick = onClick))
                .padding(start = 16.dp, end = inset),
            contentAlignment = Alignment.Center,
        ) {
            NotaeSwitch(on)
        }
    }
}

/**
 * Opening scores: Notae / Line by line / Other app (Notae's viewer without or with native notation, or the system's
 * PDF app), White page, and the viewer's Default scale, which keeps the viewer's layout and pages.
 */
@Composable
private fun OpeningScoresCard(layout: LayoutPrefs, onAction: (Action) -> Unit, sizeWith: List<String>) {
    val selected = openingChoice(layout)
    SettingsCard {
        SegmentedControl(
            openingLabels(),
            selected,
            { choice ->
                if (choice == 2) {
                    onAction(Action.SetOpenScoresIn(OpenScoresIn.SYSTEM_APP))
                } else {
                    onAction(Action.SetOpenScoresIn(OpenScoresIn.NOTAE))
                    onAction(Action.SetNativeNotation(choice == 1))
                }
            },
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            label = stringResource(R.string.settings_opening_scores),
            sizeWith = sizeWith,
        )
        SwitchRow(stringResource(R.string.settings_white_page), layout.whitePaper, stringResource(R.string.settings_white_page_hint)) {
            onAction(Action.SetWhitePaper(it))
        }
        RowDivider()
        val scales = listOf(ViewerScale.Auto, ViewerScale.FitPage, ViewerScale.FitWidth, ViewerScale.FitHeight) + VIEWER_PERCENTS.map { ViewerScale.Percent(it.toUShort()) }
        val names = scales.map { scaleName(it) }
        Box(Modifier.padding(horizontal = ROW_INSET)) {
            DropdownRow(stringResource(R.string.settings_default_scale), scaleName(layout.viewerScale), names) {
                onAction(Action.SetViewerLook(layout.viewerLayout, layout.viewerPages, scales[it]))
            }
        }
    }
}

/** Which of Notae, Line by line and Other app opens scores. */
private fun openingChoice(layout: LayoutPrefs): Int = when {
    layout.openScoresIn == OpenScoresIn.SYSTEM_APP -> 2
    layout.nativeNotation -> 1
    else -> 0
}

@Composable
private fun scaleName(scale: ViewerScale): String = when (scale) {
    ViewerScale.Auto -> stringResource(R.string.settings_scale_auto)
    ViewerScale.FitPage -> stringResource(R.string.viewer_view_fit_page)
    ViewerScale.FitWidth -> stringResource(R.string.viewer_view_fit_width)
    ViewerScale.FitHeight -> stringResource(R.string.viewer_view_fit_height)
    is ViewerScale.Percent -> stringResource(R.string.viewer_view_percent, scale.value.toInt())
}

/** The Opening scores control's labels; the page's two controls share one label size, so each sizes with the other's. */
@Composable
private fun openingLabels() =
    listOf(stringResource(R.string.settings_open_in_notae), stringResource(R.string.settings_open_line_by_line), stringResource(R.string.settings_open_other_app))

/** The Layout control's labels. */
@Composable
private fun layoutLabels() = listOf(stringResource(R.string.layout_compact), stringResource(R.string.layout_normal), stringResource(R.string.layout_relaxed))

/** Library view: Layout as Compact / Normal / Relaxed, and what each shows. */
@Composable
private fun LayoutCard(view: LibraryView, onAction: (Action) -> Unit, sizeWith: List<String>) {
    val views = listOf(LibraryView.LIST, LibraryView.GRID, LibraryView.RELAXED)
    SettingsCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.viewer_view_layout), Modifier.padding(horizontal = 4.dp), color = NotaeTheme.colors.foreground, fontSize = 16.sp)
            val title = stringResource(R.string.viewer_view_layout)
            SegmentedControl(
                layoutLabels(),
                views.indexOf(view),
                { onAction(Action.SetLibraryView(views[it])) },
                label = title,
                sizeWith = sizeWith,
            )
            Text(stringResource(R.string.settings_layout_hint), Modifier.padding(horizontal = 4.dp), color = NotaeTheme.colors.muted, fontSize = 14.sp)
        }
    }
}

/**
 * Language: System default, English or Polski. A choice goes straight to AppCompat, which switches the whole UI and
 * keeps it (on API 33+ as Android's per-app language). The value follows the configuration, so a change made in
 * Android's own settings shows too.
 */
/** The language's name as Language shows it: System default, English or Polski. */
@Composable
private fun languageName(): String {
    val current = remember(LocalConfiguration.current) { appLanguage().substringBefore('-') }
    return stringResource((LANGUAGES.firstOrNull { it.first == current } ?: LANGUAGES[0]).second)
}

@Composable
private fun LanguageRow(onAction: (Action) -> Unit) {
    var current by remember(LocalConfiguration.current) { mutableStateOf(appLanguage().substringBefore('-')) }
    val labels = LANGUAGES.map { stringResource(it.second) }
    val shown = LANGUAGES.indexOfFirst { it.first == current }.takeIf { it >= 0 } ?: 0
    Box(Modifier.padding(horizontal = ROW_INSET)) {
        DropdownRow(stringResource(R.string.settings_language), labels[shown], labels) { index ->
            val tag = LANGUAGES[index].first
            setAppLanguage(tag)
            current = tag
            // The core keeps it too, so sync can carry it to the other devices.
            onAction(Action.SetLanguage(tag, chosen = true))
        }
    }
}

/** Sets and favorites: Export and Import on one row, then how the last of them went. */
@Composable
private fun SetsRow(settings: SettingsInfo, onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = ROW_INSET, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RowText(stringResource(R.string.settings_sets), null, stringResource(R.string.settings_sets_hint))
        // Each button keeps its whole label; at large text the second goes under the first.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.settings_export_short), { onAction(Action.ExportSets) }, tonal = true)
            PillButton(stringResource(R.string.settings_import_short), { onAction(Action.ImportRequested) }, tonal = true)
        }
        val status = when (val export = settings.export) {
            null -> null
            ExportStatus.Exported -> stringResource(R.string.settings_exported)
            is ExportStatus.Failed -> stringResource(R.string.settings_export_failed, export.detail)
        }
        status?.let { Text(it, color = c.muted, fontSize = 14.sp) }
        settings.importStatus?.let { Text(importStatusText(it), color = c.muted, fontSize = 14.sp) }
    }
}

/** "Favorites and sets imported", or "Could not import sets: …" with why; shown in Settings and on the setup screen. */
@Composable
fun importStatusText(status: ImportStatus): String = importStatusText(LocalResources.current, status)

/** [importStatusText] outside composition: the toast for a file opened with or shared to Notae that fails. */
fun importStatusText(resources: Resources, status: ImportStatus): String = when (status) {
    ImportStatus.Imported -> resources.getString(R.string.settings_imported)
    is ImportStatus.Failed -> resources.getString(
        R.string.settings_import_failed,
        when (val error = status.error) {
            ImportError.NotNotae -> resources.getString(R.string.import_error_not_notae)
            ImportError.UnsupportedVersion -> resources.getString(R.string.import_error_version)
            ImportError.Invalid -> resources.getString(R.string.import_error_invalid)
            is ImportError.Unreadable -> error.detail
        },
    )
}

/**
 * The import confirmation, drawn by the shell over Settings or the setup screen. For a backup: "Import N sets?", the
 * current names of the sets the file replaces (when it replaces any), then Cancel and Import. For a shared set, the
 * review: "Import “name”?", how many of its scores matched, the unmatched ones by number and title, then Cancel and
 * Import, or, when a set with its id exists, its current name and Cancel, Replace and Keep both. The dialog takes the focus when it opens, so
 * Escape cancels at once, as Back does through the core (buttons cannot hold focus in touch mode); Tab reaches Cancel.
 */
@Composable
fun ImportConfirmationDialog(confirmation: ImportConfirmation, onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) { keys.requestFocus() }
    val cancel = { onAction(Action.ImportCancelled) }
    val shared = confirmation.shared
    ModalSurface(
        stringResource(R.string.import_dialog),
        onDismiss = null,
        bottomSheet = false,
        cardWidth = 480.dp,
        modifier = Modifier.closeOnEscape(cancel).focusRequester(keys).focusable(),
    ) {
        if (shared != null) {
            SharedSetSummary(shared, confirmation.replaced.firstOrNull())
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val sets = confirmation.sets.toInt()
                Text(pluralStringResource(R.plurals.import_title, sets, sets), color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                if (confirmation.replaced.isNotEmpty()) {
                    Text(stringResource(R.string.import_replaced, confirmation.replaced.joinToString(", ")), color = c.muted, fontSize = 14.sp)
                }
            }
        }
        val confirm = { onAction(Action.ImportConfirmed) }
        if (shared?.exists == true) {
            DialogButtons(
                stringResource(R.string.set_cancel),
                cancel,
                stringResource(R.string.keep_both),
                { onAction(Action.ImportKeepBoth) },
                middle = stringResource(R.string.replace),
                onMiddle = confirm,
            )
        } else {
            DialogButtons(stringResource(R.string.set_cancel), cancel, stringResource(R.string.import_confirm), confirm)
        }
    }
}

/**
 * The shared-set review's text: the title, "N of M scores matched", the name of the set Replace would change (when one
 * exists), and the unmatched pieces in a list that scrolls.
 */
@Composable
private fun SharedSetSummary(shared: SharedSetReview, replaced: String?) {
    val c = NotaeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val matched = shared.matched.toInt()
        val total = matched + shared.unmatched.size
        Text(stringResource(R.string.shared_set_review_title, shared.name), color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(pluralStringResource(R.plurals.shared_set_matched, total, matched, total), color = c.muted, fontSize = 14.sp)
        if (replaced != null) {
            Text(stringResource(R.string.shared_set_exists, replaced), color = c.muted, fontSize = 14.sp)
        }
        if (shared.unmatched.isNotEmpty()) {
            Text(
                stringResource(R.string.shared_set_unmatched),
                Modifier.padding(top = 10.dp),
                color = c.foreground,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                shared.unmatched.forEach { piece ->
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        piece.number?.let { Text(it, color = c.muted, fontSize = 15.sp) }
                        Text(piece.title, Modifier.weight(1f), color = c.foreground, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

/** 0.3.0's order, with the AppCompat tag each sets: `""` follows the system. */
private val LANGUAGES = listOf(
    "" to R.string.settings_language_system,
    "en" to R.string.settings_language_english,
    "pl" to R.string.settings_language_polish,
)
