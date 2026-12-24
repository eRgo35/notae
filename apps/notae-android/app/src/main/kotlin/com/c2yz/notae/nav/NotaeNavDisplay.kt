package com.c2yz.notae.nav

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.contains
import androidx.navigation3.runtime.get
import androidx.navigation3.runtime.metadata
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.BuildConfig
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.QrMatrix
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.core.Subtitle
import com.c2yz.notae.core.SyncPhase
import com.c2yz.notae.core.Viewer
import com.c2yz.notae.ui.components.AnimatedOverlay
import com.c2yz.notae.ui.components.AnimatedPresence
import com.c2yz.notae.ui.components.BackClaims
import com.c2yz.notae.ui.components.LocalBackClaims
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.components.closed
import com.c2yz.notae.ui.details.DetailsPages
import com.c2yz.notae.ui.details.DetailsScreen
import com.c2yz.notae.ui.details.DetailsSheetOverlay
import com.c2yz.notae.ui.details.MetadataEditor
import com.c2yz.notae.ui.details.sheetSelection
import com.c2yz.notae.ui.library.LocalMenuMotion
import com.c2yz.notae.ui.library.MenuMotion
import com.c2yz.notae.ui.library.LibraryScreen
import com.c2yz.notae.ui.library.SET_PREFIX
import com.c2yz.notae.ui.search.SearchScreen
import com.c2yz.notae.ui.sets.SetOverlays
import com.c2yz.notae.ui.sets.overlayOpen
import com.c2yz.notae.ui.settings.AboutInfo
import com.c2yz.notae.ui.components.FloatingBanner
import com.c2yz.notae.ui.settings.ImportConfirmationDialog
import com.c2yz.notae.ui.settings.LicensesScreen
import com.c2yz.notae.ui.settings.SettingsScreen
import com.c2yz.notae.ui.settings.SyncActions
import com.c2yz.notae.ui.setup.Tour
import com.c2yz.notae.ui.setup.WelcomeScreen
import com.c2yz.notae.ui.setup.ZipImportStatus
import com.c2yz.notae.ui.setup.ZipImports
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme
import com.c2yz.notae.ui.theme.Tokens
import com.c2yz.notae.ui.viewer.ViewerScreen

/**
 * The app's screens, as the snapshot's back stack ([backStackFor]). The core owns navigation: every
 * back, gesture or key, goes to [onBack], which asks the core and sends the app to the background when it has
 * nothing left to close. Navigation 3 animates the change when the next snapshot arrives ([ScreenMotion]).
 */
@Composable
fun NotaeNavDisplay(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    voiceAvailable: Boolean = false,
    zip: ZipImports = ZipImports.None,
    systemSendsHome: Boolean = false,
    // Settings → Sync: MainActivity passes the view model's; the defaults do nothing (previews, tests).
    syncActions: SyncActions = SyncActions.None,
    syncWords: () -> String? = { null },
    syncQr: () -> QrMatrix? = { null },
    // The details pane's pages (#160); MainActivity opens them from the library, the default shows the first page only.
    detailsPages: DetailsPages? = null,
    // Settings → About: this build's; tests pass a fixed one so their screenshots do not change with each release.
    about: AboutInfo = ABOUT,
) {
    // Spec goal 11 and #163: a phone, a tablet under two panes and a short window show the details as a sheet over the
    // screen below; from two panes they are the pane beside the library.
    val asSheet = windowDetailsAsSheet()
    val backStack = backStackFor(snapshot, detailsAsSheet = asSheet)
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    val claims = remember { BackClaims() }
    Box(modifier.shellFrame()) {
        // #160: two panes from TWO_PANE_WIDTH on a landscape window that is not short (#211), the same rule the library's grid follows
        // (windowDetailsAsSheet). The window's size, not this box's: it shrinks with the keyboard, which would drop the
        // library pane behind an editor while it is typed in.
        val twoPane = !asSheet
        val strategy = remember(twoPane) { ListDetailSceneStrategy(twoPane) }
        // The details beside a list leave the PDF error to the list's pane, which shows them once.
        val besideList = twoPane && isListRoute(backStack.getOrNull(backStack.size - 2))
        // Navigation 3 remembers the entries until the back stack changes, so they read the newest snapshot from
        // here instead of keeping the one they were built with (a banner, a star or new rows change no key).
        val shown = rememberUpdatedState(Shown(snapshot, onAction, voiceAvailable, besideList, backStack, zip, syncActions, syncWords, syncQr, detailsPages, about))
        val order = rememberUpdatedState(snapshot.sections.map { it.key } + snapshot.composers.map { it.key })
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val dropPixels = with(LocalDensity.current) { DROP.roundToPx() }
        val motion = remember(rtl, dropPixels) { ScreenMotion(rtl, order, dropPixels) }
        // A screen claims Back while it has something of its own to close (a ⋮ sheet, a note editor).
        // The first-run tour (#164), over the library only: Settings' "Show the tour" leaves it for the way back there.
        // While it is up, what lies under it is gone for TalkBack, the keyboard and touch.
        val touring = snapshot.showTour && snapshot.screen == Screen.Library && snapshot.viewer == null
        val under = if (touring) Modifier.closed() else Modifier
        // How far the side menu is open, one for every screen, so a section coming in carries on from the one going (#201).
        val menuMotion = remember { MenuMotion() }
        CompositionLocalProvider(LocalBackClaims provides claims, LocalMenuMotion provides menuMotion) {
            NavDisplay(
                backStack = backStack,
                modifier = Modifier.fillMaxSize().then(under),
                onBack = onBack,
                sceneStrategies = listOf(strategy),
                transitionSpec = { motion.forward(initialState, targetState) },
                popTransitionSpec = { motion.back(initialState, targetState) },
                predictivePopTransitionSpec = { motion.predictiveBack(initialState, targetState) },
                entryProvider = { key -> entryFor(key, shown, motion) },
            )
        }
        // Composed right after NavDisplay, in the same composition, so it registers after NavDisplay's own handler and
        // wins while enabled, also after the activity is recreated: a dialog or sheet of the snapshot closes before any
        // screen, without the predictive animation of the screen below, and on a single screen (where NavDisplay handles
        // nothing) it takes Back only when the core has something to close there ([rootBackHandled]), leaving the rest to
        // the system and its back-to-home preview. It stands aside while a screen claims Back for
        // something of its own, which then closes first whatever the order the handlers registered in.
        NavigationBackHandler(
            state = backState,
            // Reorder mode is not an entry: Back ends it without previewing the list of sets below the set. Search on top
            // closes here too: Navigation 3 draws the screen below over it when Back starts and ends at once (the Back key
            // with 3-button navigation on Android 16 starts a back gesture), so Search would vanish instead of rising out.
            // A result's details over Search go back to it as any screen does.
            isBackEnabled = !claims.any &&
                ((backStack.size == 1 && rootBackHandled(snapshot, systemSendsHome)) || overlayOpen(snapshot) || snapshot.reordering || backStack.last() == Route.Search),
            onBackCompleted = onBack,
        )
        Box(Modifier.fillMaxSize().then(under)) { FloatingBanner(snapshot, onAction) }
        // Snapshot fields, not navigation entries: drawn over whichever screen opened it, and gone when it closes.
        CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
            Box(under) {
                // Under the dialogs it opens (Edit details, Add to set), with its own back handling.
                DetailsSheetOverlay(sheetSelection(snapshot, asSheet), snapshot, onAction)
                AnimatedOverlay(snapshot.metadataEditor) { MetadataEditor(it, onAction) }
                SetOverlays(snapshot, onAction)
                AnimatedOverlay(snapshot.importConfirmation) { ImportConfirmationDialog(it, onAction) }
            }
        }
        AnimatedPresence(
            Unit.takeIf { touring },
            fadeIn(NotaeMotion.medium()),
            fadeOut(NotaeMotion.short()),
        ) { Tour(onFinish = { onAction(Action.TourFinished) }) }
        // A ZIP import's question, progress or failure, over every screen and every other overlay.
        ZipImportStatus(zip)
    }
}

/**
 * The frame every screen sits in: the background runs edge to edge behind the system bars (the
 * activity draws edge to edge), and the content keeps clear of the bars, the cutout and the keyboard.
 */
@Composable
internal fun Modifier.shellFrame(): Modifier =
    background(NotaeTheme.colors.background).windowInsetsPadding(WindowInsets.safeDrawing)

internal const val LIST_PANE_TAG = "list-pane"

internal const val DETAIL_PANE_TAG = "detail-pane"

private const val DETAILS_CONTENT_KEY = "details"
private const val VIEWER_CONTENT_KEY = "viewer"

/**
 * How screens change, toward the end of the line (flipped in a right-to-left language): only content moves. Navigation 3
 * holds both screens still while each moves its own parts ([ScreenFrame]): a deeper screen's content slides in from the
 * end over the content it covers, which stays still, and Back and the back gesture run it in reverse with both contents
 * moving, the screen's leaving to the end and the one below coming back from the start; switching sections ([lateral])
 * slides both contents together in the rail's [order]. The content slides for the whole change; the bars fade through
 * in place, the going screen's out over the first half and the coming one's in over the second, and a bar both screens
 * have stays put ([screenBar]). Search fades in over the screen it opens from, dropping a little from the top, and out
 * rising; Setup and Loading fade through as whole screens.
 */
internal class ScreenMotion(
    rtl: Boolean,
    private val order: State<List<String>>,
    /** [DROP] in pixels. */
    private val dropPixels: Int,
) {
    /** The change starting, set as Navigation 3 starts it; each screen records it as its own ([ScreenPart.start]). */
    var change: Change = Change.Fade
        private set

    /** The end of the line: 1 to the right, -1 to the left. */
    val end: Float = if (rtl) -1f else 1f

    /** The bars of the screens on show, by key ([screenBar]). */
    val bars = SharedBars()

    private fun start(change: Change, popping: Boolean = false): ContentTransform {
        this.change = change
        if (change == Change.Fade) return fadeThrough()
        if (change == Change.Drop) return if (popping) rise() else drop()
        // The screen Back takes away stays on top while its content leaves.
        return ContentTransform(EnterTransition.None, ExitTransition.None, targetContentZIndex = if (popping) -1f else 0f)
    }

    private fun lateralChange(from: Scene<NavKey>, to: Scene<NavKey>): Change? =
        when (lateral(from, to, order.value)) {
            Lateral.Fade -> Change.Fade
            Lateral.Forward -> Change.Forward
            Lateral.Backward -> Change.Backward
            null -> null
        }

    /**
     * Navigation 3 asks this one, not [predictiveBack], for the back gesture's preview, and for Back started as one (the
     * Back key with 3-button navigation on Android 16 is), so a change back to the screen below runs as Back.
     */
    fun forward(from: Scene<NavKey>, to: Scene<NavKey>): ContentTransform =
        if (goesBack(from, to)) back(from, to) else start(lateralChange(from, to) ?: if (isSearch(to)) Change.Drop else Change.Push)

    /**
     * Whether [to] is a screen below [from] on the stack: its stack is a strict prefix of [from]'s. A result's details
     * moving from under Search to over it share their content key, but go forward.
     */
    private fun goesBack(from: Scene<NavKey>, to: Scene<NavKey>): Boolean {
        val above = stackOf(from)
        val below = stackOf(to)
        return from.key != to.key && below.size < above.size && above.take(below.size) == below
    }

    /** The content keys of the stack [scene] shows, from the root to its top. */
    private fun stackOf(scene: Scene<NavKey>): List<Any> =
        scene.previousEntries.map { it.contentKey } + listOfNotNull(scene.entries.lastOrNull()?.contentKey)

    fun back(from: Scene<NavKey>, to: Scene<NavKey>): ContentTransform =
        lateralChange(from, to)?.let { start(it) } ?: start(if (isSearch(from)) Change.Drop else Change.Pop, popping = true)

    fun predictiveBack(from: Scene<NavKey>, to: Scene<NavKey>): ContentTransform =
        lateralChange(from, to)?.let { start(it) } ?: start(if (isSearch(from)) Change.Drop else Change.PredictivePop, popping = true)

    private fun isSearch(scene: Scene<NavKey>): Boolean = scene.entries.lastOrNull()?.metadata?.contains(SearchPage) == true

    /** Search coming in: it fades in dropping [DROP] from the top, over the screen it opens from, which stays. */
    private fun drop(): ContentTransform = ContentTransform(
        fadeIn(tween(DROP_MILLIS, easing = NotaeMotion.emphasized)) +
            slideInVertically(tween(DROP_MILLIS, easing = NotaeMotion.emphasized)) { -dropPixels },
        ExitTransition.None,
    )

    /** Search going: it fades out rising [DROP], over the screen it goes back to, which is already in place. */
    private fun rise(): ContentTransform = ContentTransform(
        EnterTransition.None,
        fadeOut(tween(DROP_MILLIS, easing = NotaeMotion.emphasized)) +
            slideOutVertically(tween(DROP_MILLIS, easing = NotaeMotion.emphasized)) { -dropPixels },
        targetContentZIndex = -1f,
    )

    private fun fadeThrough(): ContentTransform =
        fadeIn(tween(Tokens.motionMediumMillis, delayMillis = FADE_OUT_MILLIS)) togetherWith fadeOut(tween(FADE_OUT_MILLIS))
}

private const val FADE_OUT_MILLIS = 90

/** Search's fade: about the 200 ms of a small surface. */
internal const val DROP_MILLIS = 200

/** How far Search drops in, and rises out. */
internal val DROP = 20.dp

/** How a change of the stack's root moves: [Fade] through (Setup, Loading), or a section [Forward] or [Backward] in the rail. */
internal enum class Lateral { Fade, Forward, Backward }

/**
 * A change of the stack's root (a section switch, Setup to the library, the first screen after Loading) moves sideways,
 * or `null` when the root is kept and a screen opens or closes above it. Sections are ordered by [order], and one
 * missing from it counts as past the end.
 */
internal fun lateral(from: Scene<*>, to: Scene<*>, order: List<String>): Lateral? {
    val a = rootEntry(from)
    val b = rootEntry(to)
    if (a?.contentKey == b?.contentKey) return null
    val sectionA = a?.metadata?.get(SectionKey)
    val sectionB = b?.metadata?.get(SectionKey)
    if (sectionA == null || sectionB == null) return Lateral.Fade
    fun index(section: String) = order.indexOf(section).let { if (it < 0) order.size else it }
    return if (index(sectionB) > index(sectionA)) Lateral.Forward else Lateral.Backward
}

private fun rootEntry(scene: Scene<*>): NavEntry<*>? = scene.previousEntries.firstOrNull() ?: scene.entries.firstOrNull()

/** The library section a [Route.Library] entry shows, which orders the sections for [lateral]. */
internal data object SectionKey : NavMetadataKey<String>

private val ABOUT = AboutInfo(version = BuildConfig.VERSION_NAME, build = BuildConfig.BUILD_IDENTITY)

/** What the entries show: the newest snapshot, how to act on it, and the stack it makes. */
private data class Shown(
    val snapshot: Snapshot,
    val onAction: (Action) -> Unit,
    val voiceAvailable: Boolean,
    val besideList: Boolean,
    val stack: List<NavKey>,
    val zip: ZipImports = ZipImports.None,
    val syncActions: SyncActions = SyncActions.None,
    val syncWords: () -> String? = { null },
    val syncQr: () -> QrMatrix? = { null },
    val detailsPages: DetailsPages? = null,
    val about: AboutInfo = ABOUT,
)

/**
 * What the entry for [key] draws: the newest [Shown] while the entry is on screen (on top, or the list beside the
 * details), and the last one it was on screen with once it is not, so a screen sliding away keeps its own content
 * instead of drawing the screen it leaves for.
 */
@Composable
private fun shownFor(key: NavKey, shown: State<Shown>): Shown {
    val held = remember { Held(shown.value) }
    val stack = shown.value.stack
    val top = stack.lastOrNull()
    // The list beside the details, and on two panes ([Shown.besideList]) the list of sets beside the open set (T4).
    val below = stack.getOrNull(stack.size - 2) == key
    val visible = key == top || (key is Route.Details && top is Route.Details) ||
        (top is Route.Details && below) || (top is Route.Set && shown.value.besideList && below)
    if (visible) held.value = shown.value
    return held.value
}

/** Not state: a new value always comes with a recomposition. */
private class Held(var value: Shown)

private fun entryFor(key: NavKey, shown: State<Shown>, motion: ScreenMotion): NavEntry<NavKey> = when (key) {
    Route.Loading -> placeholder(key, R.string.screen_loading)
    Route.Setup -> NavEntry(key) {
        val it = shownFor(key, shown)
        val setup = (it.snapshot.screen as? Screen.Setup)?.setup
        if (setup != null) {
            WelcomeScreen(
                setup,
                it.snapshot.importAvailable,
                it.onAction,
                importStatus = it.snapshot.settings.importStatus,
                zip = it.zip,
                syncOn = it.snapshot.sync.phase != SyncPhase.OFF,
                joinSync = it.syncActions.scan,
            )
        }
    }
    // The set view is the library screen inside the set (0.3.0 drew it in the same chrome).
    // ListPane comes from isListRoute, which also decides besideList, so the scene and the details agree.
    is Route.Library, is Route.Set -> NavEntry(key, metadata = metadata {
        if (isListRoute(key)) put(ListPane, true)
        if (key is Route.Library) put(SectionKey, key.section)
        if (key == SETS) put(SetsList, true)
        if (key is Route.Set) put(SetPane, true)
    }) {
        val (snapshot, onAction) = shownFor(key, shown)
        // Under an open set the snapshot is the set's; the list of sets beside it (T4) shows the sets, the open one marked.
        val openSet = snapshot.sectionKey.takeIf { key == SETS && it.startsWith(SET_PREFIX) }?.removePrefix(SET_PREFIX)
        val shownSnapshot = if (key == SETS) snapshot.asSetsList() else snapshot
        ScreenFrame(motion) { LibraryScreen(shownSnapshot, onAction, openSet = openSet) }
    }
    // One content key for every score: previous and next (and another score chosen in the list beside it) swap the
    // content in place, and the details slide between the scores themselves.
    is Route.Details -> NavEntry(key, contentKey = DETAILS_CONTENT_KEY, metadata = metadata { put(DetailPane, true) }) {
        val it = shownFor(key, shown)
        ScreenFrame(motion) { DetailsScreen(it.snapshot, it.onAction, besideList = it.besideList, pages = it.detailsPages) }
    }
    Route.Search -> NavEntry(key, metadata = metadata { put(SearchPage, true) }) {
        val it = shownFor(key, shown)
        // Not on top while a back gesture from a result's details over it previews it.
        val onTop = shown.value.stack.lastOrNull() == key
        ScreenFrame(motion) { SearchScreen(it.snapshot, it.onAction, it.voiceAvailable, onTop = onTop) }
    }
    Route.Settings -> NavEntry(key) {
        val it = shownFor(key, shown)
        ScreenFrame(motion) { SettingsScreen(it.snapshot, it.onAction, it.about, zip = it.zip, syncActions = it.syncActions, syncWords = it.syncWords, syncQr = it.syncQr) }
    }
    Route.Licenses -> NavEntry(key) {
        val (_, onAction) = shownFor(key, shown)
        ScreenFrame(motion) { LicensesScreen(onAction) }
    }
    // One content key for every score: Previous and Next swap the score in place instead of sliding a new screen in.
    is Route.Viewer -> NavEntry(key, contentKey = VIEWER_CONTENT_KEY) {
        val (snapshot, onAction) = shownFor(key, shown)
        // Closed, the score leaves the snapshot at once: the last one is kept while the screen slides out (#248).
        val last = remember { arrayOfNulls<Pair<Viewer, List<Viewer>>>(1) }
        snapshot.viewer?.let { last[0] = it to snapshot.viewerNear }
        last[0]?.let { (viewer, near) -> ScreenFrame(motion) { ViewerScreen(viewer, onAction, layout = snapshot.layout, near = near) } }
    }
    // backStackFor puts only routes on the stack.
    else -> placeholder(key, R.string.screen_loading)
}

/** Shows only the screen's name until the screen itself arrives. */
private fun placeholder(key: NavKey, @StringRes name: Int) =
    NavEntry(key) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(name))
        }
    }

private fun isListRoute(key: NavKey?): Boolean = key is Route.Library || key is Route.Set

private val SETS = Route.Library("sets")

/**
 * The list of sets as the Sets section shows it, from a snapshot taken inside a set: the core sends the set cards in
 * every section. It keeps the banner and the PDF error, which the set beside it leaves to it, as the details do.
 */
private fun Snapshot.asSetsList(): Snapshot {
    if (!sectionKey.startsWith(SET_PREFIX)) return this
    return copy(
        sectionKey = "sets",
        title = SectionTitle.Sets,
        subtitle = Subtitle.Sets(setCards.size.toUInt()),
        selection = null,
        setNotes = null,
        setEntries = emptyList(),
        reordering = false,
    )
}

/** The list of sets, which on two panes stands beside the open set (T4). */
private data object SetsList : NavMetadataKey<Boolean>

/** An open set, shown beside the list of sets on two panes (T4). */
private data object SetPane : NavMetadataKey<Boolean>

private data object ListPane : NavMetadataKey<Boolean>

private data object DetailPane : NavMetadataKey<Boolean>

/** The search page, which drops in and rises out instead of sliding ([ScreenMotion]). */
private data object SearchPage : NavMetadataKey<Boolean>

/**
 * Library (or a set) and Details side by side on a wide window, as the details pane the app had beside the library
 * before 0.2.0 (`ScoreList` + `ScoreDetails`): when the details are on top of a list. A list on top is
 * the same scene without its detail pane, so the details open and close beside the library without moving it, and
 * the library keeps its state and focus. Below two panes ([detailsAsSheet]) the details are a sheet, and over Search or Settings they stay a
 * screen of their own.
 */
private class ListDetailSceneStrategy(private val twoPane: Boolean) : SceneStrategy<NavKey> {
    override fun SceneStrategyScope<NavKey>.calculateScene(entries: List<NavEntry<NavKey>>): Scene<NavKey>? {
        if (!twoPane) return null
        val top = entries.lastOrNull() ?: return null
        // T4: the open set is the detail beside the list of sets.
        val below = entries.getOrNull(entries.size - 2)
        if (SetPane in top.metadata && below != null && SetsList in below.metadata) {
            return ListDetailScene(below, top, previousEntries = entries.dropLast(1))
        }
        if (ListPane in top.metadata) return ListDetailScene(top, detail = null, previousEntries = entries.dropLast(1))
        if (DetailPane !in top.metadata) return null
        val list = entries.getOrNull(entries.size - 2)?.takeIf { ListPane in it.metadata } ?: return null
        return ListDetailScene(list, top, previousEntries = entries.dropLast(1))
    }
}

/**
 * Keyed by the stack's root, so choosing another score, or opening and closing the details, changes the detail pane, not
 * the scene; a score tapped in the set beside the sets too (#208): the set takes the list's place at once and the details
 * slide in over the pane, and Back slides them out over the set back beside the sets, one motion each way. The library
 * takes 38 % of the width (two columns) and the details 62 % (#160, T2); without details the library has the whole
 * width, with no placeholder in the pane's place.
 */
private class ListDetailScene(
    private val list: NavEntry<NavKey>,
    private val detail: NavEntry<NavKey>?,
    override val previousEntries: List<NavEntry<NavKey>>,
) : Scene<NavKey> {
    override val key: Any = previousEntries.firstOrNull()?.contentKey ?: list.contentKey
    override val entries: List<NavEntry<NavKey>> = listOfNotNull(list, detail)
    override val content: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Only the detail pane moves: it slides in from the end of the line, full width, over Medium, and Back slides it
            // out again; another score chosen keeps the pane where it is.
            val pane = updateTransition(detail != null, label = "detail pane")
            // The details last shown, which the pane keeps drawing while it slides away.
            val last = remember { LastDetail() }
            if (detail != null) last.entry = detail
            val end = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
            // The list takes its layout for where the change goes as it starts, opening or closing, and the pane slides
            // over it. Not animated: a grid re-flowing its columns at each step of a moving width loses its place.
            // Opening, it narrows on the frame the pane starts to move, not the one that composes it: the pane's slide
            // only starts two frames later, and the narrow list stood beside nothing until then (#179).
            val beside by remember(pane) { derivedStateOf { pane.targetState && (pane.currentState || pane.playTimeNanos > 0L) } }
            val sideWidth = maxWidth * LIST_SHARE
            val listWidth = if (beside) sideWidth else maxWidth
            val paneWidth = maxWidth - sideWidth
            val paneShows = pane.currentState || pane.targetState
            // #208: whether the pane shows a score's details over it, sliding them in over the set beside the sets and
            // out again; made anew as the pane opens, so details it opens with are in place at once.
            val overState = remember(paneShows) { MutableTransitionState(isDetails(detail ?: last.entry)) }
            if (detail != null) overState.targetState = isDetails(detail)
            val over = rememberTransition(overState, label = "details over the set")
            // As the list narrowing above: the list's place and the pane keep what they show until the details start to
            // move, two frames after the change is composed, so neither stands empty until then.
            val waiting by remember(over) { derivedStateOf { over.currentState != over.targetState && over.playTimeNanos == 0L } }
            val lastList = remember { LastDetail() }
            val shownList = lastList.entry?.takeIf { waiting } ?: list
            lastList.entry = shownList
            // The set beside the sets, drawn in the pane under the details while the list's place shows the sets.
            val set = listOf(detail, list, last.entry).firstOrNull { it != null && SetPane in it.metadata }
                ?.takeIf { SetsList in shownList.metadata }
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.testTag(LIST_PANE_TAG).width(listWidth).fillMaxHeight()) {
                    CompositionLocalProvider(LocalBesidePane provides beside) { shownList.Content() }
                }
                if (paneShows) {
                    Box(Modifier.align(Alignment.TopEnd).testTag(DETAIL_PANE_TAG).width(paneWidth).fillMaxHeight().clipToBounds()) {
                        pane.AnimatedVisibility(
                            visible = { it },
                            enter = slideInHorizontally(NotaeMotion.medium()) { it * end },
                            exit = slideOutHorizontally(NotaeMotion.medium()) { it * end },
                        ) {
                            CompositionLocalProvider(LocalInDetailPane provides true) { PaneLayers(set, over, last) }
                        }
                    }
                }
            }
        }
    }

    // Equal for the same entries, as Navigation 3's own scenes are: Back pops the stack while the back gesture's
    // preview (the Back key's too) runs toward this scene, and a new instance would restart the change mid-way.
    override fun equals(other: Any?): Boolean =
        other is ListDetailScene && list == other.list && detail == other.detail && previousEntries == other.previousEntries

    override fun hashCode(): Int = (list.hashCode() * 31 + detail.hashCode()) * 31 + previousEntries.hashCode()

    private companion object {
        const val LIST_SHARE = 0.38f
    }
}

/**
 * Whether the list is drawn beside the details pane, as the scene lays it out: the library sizes its grid and folds its
 * menu by it, so they change in the same frame as the list's width even while the scene catches up with a new
 * selection. Null outside the scene, where the library goes by the selection and [windowDetailsAsSheet].
 */
internal val LocalBesidePane = compositionLocalOf<Boolean?> { null }

/** Whether a screen is drawn in the detail pane beside a list: an open set has no rail nor Back to sets there (T4). */
internal val LocalInDetailPane = compositionLocalOf { false }

/** Not state: a new detail always comes with a recomposition. */
private class LastDetail(var entry: NavEntry<NavKey>? = null, var details: NavEntry<NavKey>? = null)

/** Whether [entry] is a score's details, which slide over the set in the pane. */
private fun isDetails(entry: NavEntry<NavKey>?): Boolean = entry != null && DetailPane in entry.metadata

/**
 * What the detail pane draws while it shows: the [set] beside the sets, under a score's details. Between the two (a score
 * tapped in the set, and Back to it) only the details move, sliding in from the end of the line over the pane and out
 * again over the set, as [over] goes; the set is drawn once, here or in the list's place, never in both (#208). The pane
 * opening or closing with either moves as a whole, so the layers stand still in it.
 */
@Composable
private fun PaneLayers(set: NavEntry<NavKey>?, over: Transition<Boolean>, last: LastDetail) {
    last.entry?.takeIf { isDetails(it) }?.let { last.details = it }
    val end = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    Box(Modifier.fillMaxSize()) {
        set?.Content()
        over.AnimatedVisibility(
            visible = { it },
            enter = slideInHorizontally(NotaeMotion.medium()) { it * end },
            exit = slideOutHorizontally(NotaeMotion.medium()) { it * end },
        ) {
            last.details?.Content()
        }
    }
}
