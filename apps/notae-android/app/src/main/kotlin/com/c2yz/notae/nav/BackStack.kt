package com.c2yz.notae.nav

import androidx.navigation3.runtime.NavKey
import com.c2yz.notae.core.Screen
import com.c2yz.notae.core.Snapshot
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.TWO_PANE_WIDTH
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.components.windowWidthClass

/** A destination of the Navigation 3 shell. The core decides which are open; Kotlin never pushes one. */
sealed interface Route : NavKey {
    /** The saved library is being restored. */
    data object Loading : Route

    /** No library is open. */
    data object Setup : Route

    /** A library section, by its key (`all`, `recent`, `favorites`, `sets`, `composer:<name>`). */
    data class Library(val section: String) : Route

    /** An open set, above the list of sets. */
    data class Set(val id: String) : Route

    /** The details of a score, by its row's selection id. */
    data class Details(val selectionId: String) : Route

    data object Search : Route

    data object Settings : Route

    /** The open-source licenses, above Settings. */
    data object Licenses : Route

    /** Notae's viewer on a score (and, from a set, its item), above the screen that opened it. */
    data class Viewer(val noteKey: String, val itemId: String?) : Route
}

private const val SET_PREFIX = "set:"

/**
 * The back stack the snapshot shows (design spec §4.4). It mirrors `NotaeCore.back`: what the core
 * closes first is last: the viewer above everything, a chosen search result's details above Search (issue #76),
 * search or settings above the details opened before them (ruling R45), which sit above the open set. On a phone
 * ([detailsAsSheet]) the details are a sheet over the screen below instead (spec goal 11), and no route stands for them.
 */
fun backStackFor(snapshot: Snapshot, detailsAsSheet: Boolean = false): List<NavKey> {
    val section = when (snapshot.screen) {
        Screen.Loading -> return listOf(Route.Loading)
        is Screen.Setup -> return listOf(Route.Setup)
        Screen.Library, Screen.Search, Screen.Settings, Screen.Licenses -> snapshot.sectionKey
    }
    val stack = mutableListOf<NavKey>()
    if (section.startsWith(SET_PREFIX)) {
        stack += Route.Library("sets")
        stack += Route.Set(section.removePrefix(SET_PREFIX))
    } else {
        stack += Route.Library(section)
    }
    val details = snapshot.selection?.takeUnless { detailsAsSheet }?.let { Route.Details(it.row.selectionId) }
    if (!snapshot.detailsOverSearch) details?.let { stack += it }
    when (snapshot.screen) {
        Screen.Search -> stack += Route.Search
        Screen.Settings -> stack += Route.Settings
        Screen.Licenses -> stack += listOf(Route.Settings, Route.Licenses)
        else -> Unit
    }
    if (snapshot.detailsOverSearch) details?.let { stack += it }
    // The core closes the viewer first, so it sits on top of whatever opened it.
    snapshot.viewer?.let { stack += Route.Viewer(it.row.noteKey, it.row.itemId) }
    return stack
}

/**
 * Whether Notae takes Back on a screen with nothing above it: when the core has something to close there (a section
 * other than All scores goes back to it), and always unless [systemSendsHome], since the system would otherwise finish
 * the activity (R19). Otherwise the system sends the app to the background with its back-to-home preview.
 */
fun rootBackHandled(snapshot: Snapshot, systemSendsHome: Boolean): Boolean =
    !systemSendsHome || (snapshot.screen == Screen.Library && snapshot.sectionKey != "all")

/**
 * Whether a score's details are a sheet over the screen below rather than a pane or screen of their own: on a phone
 * ([WidthClass.COMPACT]), on a tablet under [TWO_PANE_WIDTH] (portrait, or a narrow window) and in a short window
 * (#163, spec goal 4), and in any portrait window, however wide (#211). From [TWO_PANE_WIDTH] in landscape they are
 * the pane beside the library.
 */
fun detailsAsSheet(widthClass: WidthClass, widthDp: Int, heightDp: Int, height: HeightClass): Boolean =
    widthClass == WidthClass.COMPACT || widthDp < TWO_PANE_WIDTH.value || height == HeightClass.COMPACT || heightDp > widthDp

/** [detailsAsSheet] for this window: the shell's two panes and the library's grid both ask it, so they never disagree. */
@Composable
fun windowDetailsAsSheet(): Boolean {
    val configuration = LocalConfiguration.current
    return detailsAsSheet(windowWidthClass(), configuration.screenWidthDp, configuration.screenHeightDp, windowHeightClass())
}
