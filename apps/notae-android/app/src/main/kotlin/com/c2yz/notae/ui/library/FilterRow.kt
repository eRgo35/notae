package com.c2yz.notae.ui.library

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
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
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.theme.NotaeTheme

/** The phone library's row of filter chips. */
internal const val FILTER_ROW_TAG = "filter-row"

/** The sheets the filter row opens; the composer's is [ComposerSheet], kept as before. */
internal enum class FilterSheet { SECTION, SORT, LAYOUT }

/** The sort and layout choices, in the order their sheets list them. */
private val SORTS = listOf(ScoreSort.NUMBER, ScoreSort.TITLE)
private val LAYOUTS = listOf(LibraryView.LIST, LibraryView.GRID, LibraryView.RELAXED)

/**
 * The phone's filters under the title on All scores and a composer's scores: the library section (when the library has
 * sections), the composer (when it has composers, [onComposers]) and the sort as chips that scroll sideways rather than
 * wrap, then the layout button at the end. Each opens its sheet ([onSheet]).
 */
@Composable
internal fun FilterRow(snapshot: Snapshot, onComposers: () -> Unit, onSheet: (FilterSheet) -> Unit, modifier: Modifier = Modifier) {
    val sections = snapshot.libraryLayout?.sections.orEmpty()
    Row(modifier.fillMaxWidth().testTag(FILTER_ROW_TAG), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sections.isNotEmpty()) {
                val chosen = snapshot.librarySection?.let { sections.getOrNull(it.toInt()) }
                val name = chosen?.name ?: stringResource(R.string.all_sections)
                DropChip(name, stringResource(R.string.choose_section, name), selected = chosen != null) { onSheet(FilterSheet.SECTION) }
            }
            if (snapshot.composers.isNotEmpty()) {
                val composer = snapshot.composers.firstOrNull { it.key == snapshot.sectionKey }
                val name = composer?.name ?: stringResource(R.string.all_composers)
                DropChip(name, stringResource(R.string.choose_composer, name), selected = composer != null, onClick = onComposers)
            }
            val sort = sortName(snapshot.layout.scoreSort)
            DropChip(sort, stringResource(R.string.sort_by_choice, sort), selected = false) { onSheet(FilterSheet.SORT) }
        }
        val view = snapshot.layout.libraryView
        IconButton(
            stringResource(R.string.library_layout_choice, layoutName(view)),
            painterResource(if (view == LibraryView.LIST) R.drawable.ic_layout_list else R.drawable.ic_layout_grid),
            { onSheet(FilterSheet.LAYOUT) },
        )
    }
}

@Composable
private fun sortName(sort: ScoreSort): String = stringResource(if (sort == ScoreSort.TITLE) R.string.sort_title else R.string.sort_number)

@Composable
private fun layoutName(view: LibraryView): String = stringResource(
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
