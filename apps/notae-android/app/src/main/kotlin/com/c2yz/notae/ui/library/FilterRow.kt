package com.c2yz.notae.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.ScoreSort
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.components.ActionSheet
import com.c2yz.notae.ui.components.AnimatedOverlay
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.SheetHandle
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.components.scrollWithEndFade
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.theme.NotaeTheme

/** The phone library's row of filter chips. */
internal const val FILTER_ROW_TAG = "filter-row"

/** The sheets the filter row opens; the composer's is [ComposerSheet], kept as before. */
internal enum class FilterSheet { SECTION, SORT, LAYOUT }

/** The sort and layout choices, in the order their sheets list them. */
private val SORTS = listOf(ScoreSort.NUMBER, ScoreSort.TITLE)
internal val LAYOUTS = listOf(LibraryView.LIST, LibraryView.GRID, LibraryView.RELAXED)

/** The widest a chip's label grows (a long section name) before it ends in an ellipsis. */
internal val CHIP_LABEL_MAX = 180.dp

/**
 * The phone's filters under the title on All scores and a composer's scores: the library section (when the library has
 * sections), the composer (when it has composers, [onComposers]) and the sort as chips, then the layout button, in a row
 * that scrolls sideways rather than wraps and fades at its end while more lie beyond; nothing is pinned over the chips.
 * A wider window pins the layout button beside the chips instead, so it never scrolls off a row narrowed by the side
 * menu or the details pane. Each opens its sheet ([onSheet]).
 */
@Composable
internal fun FilterRow(snapshot: Snapshot, onComposers: () -> Unit, onSheet: (FilterSheet) -> Unit, modifier: Modifier = Modifier) {
    val sections = snapshot.libraryLayout?.sections.orEmpty()
    val pinLayout = windowWidthClass() != WidthClass.COMPACT
    val view = snapshot.layout.libraryView
    val layoutButton = @Composable { modifier: Modifier ->
        IconButton(stringResource(R.string.library_layout_choice, layoutName(view)), painterResource(layoutIcon(view)), { onSheet(FilterSheet.LAYOUT) }, modifier)
    }
    Row(modifier.fillMaxWidth().testTag(FILTER_ROW_TAG), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f, fill = false).scrollWithEndFade(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sections.isNotEmpty()) {
                val chosen = snapshot.librarySection?.let { sections.getOrNull(it.toInt()) }
                val name = chosen?.name ?: stringResource(R.string.all_sections)
                DropChip(name, stringResource(R.string.choose_section, name), selected = chosen != null, maxLabelWidth = CHIP_LABEL_MAX) { onSheet(FilterSheet.SECTION) }
            }
            if (snapshot.composers.isNotEmpty()) {
                val composer = snapshot.composers.firstOrNull { it.key == snapshot.sectionKey }
                val name = composer?.name ?: stringResource(R.string.all_composers)
                DropChip(name, stringResource(R.string.choose_composer, name), selected = composer != null, maxLabelWidth = CHIP_LABEL_MAX, onClick = onComposers)
            }
            val sort = sortName(snapshot.layout.scoreSort)
            DropChip(sort, stringResource(R.string.sort_by_choice, sort), selected = false) { onSheet(FilterSheet.SORT) }
            if (!pinLayout) layoutButton(Modifier)
        }
        if (pinLayout) layoutButton(Modifier.padding(start = 8.dp))
    }
}

/** Each layout's icon: rows for Compact, a grid of squares (the pages' top halves) for Normal, tall pages for Relaxed. */
internal fun layoutIcon(view: LibraryView): Int = when (view) {
    LibraryView.LIST -> R.drawable.ic_layout_list
    LibraryView.GRID -> R.drawable.ic_layout_grid
    LibraryView.RELAXED -> R.drawable.ic_layout_relaxed
}

/**
 * The layout button of a wider window's header ("Layout, Normal"), dropping down the three layouts as Settings offers
 * them, the current one ticked; a choice goes to [onChoose].
 */
@Composable
internal fun LayoutButton(view: LibraryView, modifier: Modifier = Modifier, onChoose: (LibraryView) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(stringResource(R.string.library_layout_choice, layoutName(view)), painterResource(layoutIcon(view)), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(20.dp), containerColor = NotaeTheme.colors.card) {
            LAYOUTS.forEach { choice ->
                MenuItem(layoutName(choice), painterResource(if (choice == view) R.drawable.ic_check else layoutIcon(choice)), {
                    open = false
                    onChoose(choice)
                })
            }
        }
    }
}

@Composable
private fun sortName(sort: ScoreSort): String = stringResource(if (sort == ScoreSort.TITLE) R.string.sort_title else R.string.sort_number)

@Composable
internal fun layoutName(view: LibraryView): String = stringResource(
    when (view) {
        LibraryView.LIST -> R.string.layout_compact
        LibraryView.GRID -> R.string.layout_normal
        LibraryView.RELAXED -> R.string.layout_relaxed
    },
)

/**
 * The filter row's [sheet] over the whole window while it is set: the sections (All sections first), the sort or the
 * layout, as radio lists. A choice closes the sheet ([onClose]) and goes to the core; Back closes it first.
 */
@Composable
internal fun FilterSheetOverlay(sheet: FilterSheet?, snapshot: Snapshot, onAction: (Action) -> Unit, onClose: () -> Unit) {
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = backState, isBackEnabled = sheet != null, onBackCompleted = onClose)
    ClaimBack(sheet != null)
    val choose = { action: Action ->
        onClose()
        onAction(action)
    }
    CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
        AnimatedOverlay(sheet) { shown ->
            when (shown) {
                FilterSheet.SECTION -> {
                    val sections = snapshot.libraryLayout?.sections.orEmpty()
                    ChoiceSheet(
                        stringResource(R.string.library_sections),
                        listOf(stringResource(R.string.all_sections)) + sections.map { it.name },
                        snapshot.librarySection?.let { it.toInt() + 1 } ?: 0,
                        onClose,
                    ) { choose(Action.SelectLibrarySection(if (it == 0) null else (it - 1).toUInt())) }
                }
                FilterSheet.SORT -> ChoiceSheet(
                    stringResource(R.string.sort_by),
                    SORTS.map { sortName(it) },
                    SORTS.indexOf(snapshot.layout.scoreSort),
                    onClose,
                ) { choose(Action.SetScoreSort(SORTS[it])) }
                FilterSheet.LAYOUT -> ChoiceSheet(
                    stringResource(R.string.library_layout),
                    LAYOUTS.map { layoutName(it) },
                    LAYOUTS.indexOf(snapshot.layout.libraryView),
                    onClose,
                ) { choose(Action.SetLibraryView(LAYOUTS[it])) }
            }
        }
    }
}

/** A bottom sheet with a [title] over [choices] as radio rows, the [chosen] one checked, as the composer sheet. */
@Composable
private fun ChoiceSheet(title: String, choices: List<String>, chosen: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    val c = NotaeTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val listHeight = maxOf(112.dp, maxHeight - 200.dp)
        ActionSheet(title, onDismiss, spacing = 8.dp) {
            SheetHandle()
            Text(title, Modifier.semantics { heading() }, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            LazyColumn(Modifier.heightIn(max = listHeight).selectableGroup()) {
                itemsIndexed(choices) { index, label -> RadioRow(label, null, index == chosen) { onChoose(index) } }
            }
        }
    }
}
