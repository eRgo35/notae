package com.c2yz.notae.ui.details

import androidx.compose.ui.text.style.TextOverflow
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.nav.screenBackground
import com.c2yz.notae.nav.screenBar
import com.c2yz.notae.nav.screenFade
import com.c2yz.notae.nav.screenContent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.collapsingGaps
import com.c2yz.notae.ui.components.screenTitleSize
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.Tokens
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.SectionTitle
import com.c2yz.notae.core.Origin
import com.c2yz.notae.core.Row as ScoreRowData
import com.c2yz.notae.core.RowStatus
import com.c2yz.notae.core.Selection
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.components.NotaeCard
import com.c2yz.notae.ui.components.OperationBanner
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.library.PagePreview
import com.c2yz.notae.ui.library.NoteEditor
import com.c2yz.notae.ui.components.AnimatedOverlay
import com.c2yz.notae.ui.components.LocalBackProgress
import com.c2yz.notae.ui.components.backProgress
import com.c2yz.notae.ui.sets.closeOnEscape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.ui.library.isCtrlK
import com.c2yz.notae.ui.library.openScoreIcon
import com.c2yz.notae.ui.library.PdfError
import com.c2yz.notae.ui.sets.overlayOpen
import com.c2yz.notae.ui.theme.NotaeTheme

internal const val DETAILS_BODY_TAG = "details-body"

/**
 * 0.3.0's `ScoreDetails`: full screen on a narrow window ([CompactDetails] on a phone), and the detail pane beside the library or a set on a wide one
 * ([besideList]). Alone, the operation banner and the PDF launch error stay above the card; beside a list, the list's
 * pane shows them. The header has back, "X of Y", the star, previous and next. The body scrolls and puts the page
 * beside the headline and the info card when the card is at least 720 dp wide; under that, it stacks them centred.
 * Neighbours and the position are the core's ([Selection]): each is a selection id, so every copy of a repeated piece
 * in a set is its own step. The screen takes focus, so Left and Right move to them and Escape goes back without a tap
 * first. Under the info card the notes card shows the score note and, inside a set, the set note; each opens its
 * [NoteEditor] over the screen, which Back and Escape close first.
 */
@Composable
fun DetailsScreen(snapshot: Snapshot, onAction: (Action) -> Unit, modifier: Modifier = Modifier, besideList: Boolean = false) {
    val selection = snapshot.selection ?: return
    val row = selection.row
    // Inside a set the details show its set note too, labelled with the set's name.
    val setName = (snapshot.title as? SectionTitle.Set)?.name?.takeIf { row.itemId != null }
    // The note being edited, the screen's own state as the library's ⋮ sheets are; it closes when the score changes.
    var editing by remember(row.selectionId) { mutableStateOf<NoteKind?>(null) }
    // 0.3.0 focused its shortcut scope when the details open and when a dialog closes, so the keys work at once.
    val keys = remember { FocusRequester() }
    val overlay = overlayOpen(snapshot)
    LaunchedEffect(overlay, editing) { if (!overlay && editing == null) keys.requestFocus() }
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(state = backState, isBackEnabled = editing != null, onBackCompleted = { editing = null })
    ClaimBack(editing != null)
    val notes = NotesProps(setName) { editing = it }
    Box(modifier) {
        if (!besideList && windowWidthClass() == WidthClass.COMPACT) {
            CompactDetails(snapshot, selection, onAction, notes, Modifier.focusRequester(keys))
        } else {
            WideDetails(snapshot, selection, onAction, notes, besideList, keys)
        }
        CompositionLocalProvider(LocalBackProgress provides remember(backState) { backProgress(backState) }) {
            AnimatedOverlay(editing) { kind ->
                val close = { editing = null }
                Box(Modifier.closeOnEscape(close)) {
                    when (kind) {
                        NoteKind.SCORE -> NoteEditor(stringResource(R.string.score_note), row.scoreNote.orEmpty(), close, allowBlank = true) { text ->
                            close()
                            onAction(Action.SaveScoreNote(row.noteKey, text))
                        }
                        NoteKind.SET -> NoteEditor(stringResource(R.string.set_note_in, setName.orEmpty()), row.setNote.orEmpty(), close, allowBlank = true) { text ->
                            close()
                            row.itemId?.let { onAction(Action.SaveSetNote(it, text)) }
                        }
                    }
                }
            }
        }
    }
}

/** The details on a tablet, alone or beside a list: the banner and PDF error when alone, then the header and body in a card. */
@Composable
private fun WideDetails(
    snapshot: Snapshot,
    selection: Selection,
    onAction: (Action) -> Unit,
    notes: NotesProps,
    besideList: Boolean,
    keys: FocusRequester,
) {
    val c = NotaeTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .screenBackground(c.background)
            .padding(16.dp)
            .onPreviewKeyEvent { event -> detailsKeyAction(event, selection)?.also(onAction) != null }
            .focusRequester(keys)
            .focusable(),
        verticalArrangement = collapsingGaps(12.dp),
    ) {
        if (!besideList) {
            OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner"))
            PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
        }
        // The card, its header with it, is the details' content: it slides as the pane beside a list does.
        NotaeCard(Modifier.weight(1f).fillMaxWidth().screenContent(c.background)) {
            Column(Modifier.fillMaxSize().padding(8.dp)) {
                Header(selection, onAction)
                Stepping(selection, Modifier.weight(1f)) { shown, scroll -> Body(shown.row, scroll, onAction, notes) }
            }
        }
    }
}

/**
 * The details on a phone, in One UI's shape: back, "X of Y" and the star at the top; the page, the headline with Edit
 * details and Add to set as tonal buttons, and the info with each label above its value, scrolling; then a bottom bar
 * with Previous, Open score and Next, where the thumb is.
 */
@Composable
private fun CompactDetails(snapshot: Snapshot, selection: Selection, onAction: (Action) -> Unit, notes: NotesProps, modifier: Modifier) {
    val c = NotaeTheme.colors
    val row = selection.row
    Column(
        modifier
            .fillMaxSize()
            .screenBackground(c.background)
            .onPreviewKeyEvent { event -> detailsKeyAction(event, selection)?.also(onAction) != null }
            .focusable(),
    ) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp).screenFade(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(stringResource(R.string.details_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.ClearSelection) })
            Position(selection, Modifier.weight(1f))
            FavoriteButton(row, onAction)
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = collapsingGaps(12.dp)) {
            OperationBanner(snapshot.banner, onAction, Modifier.screenBar("banner"))
            PdfError(snapshot.pdfOpenError, Modifier.screenBar("pdfError"))
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().screenContent(c.background)) {
            val preview = maxOf(120.dp, minOf(220.dp, maxWidth * 0.55f, maxHeight * 0.4f / 1.3f))
            Stepping(selection, Modifier.fillMaxSize()) { shown, scroll -> CompactBody(shown.row, scroll, preview, onAction, notes) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.divider).screenFade())
        Row(
            Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 12.dp).screenFade(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepButton(selection, previous = true, onAction)
            PillButton(
                stringResource(R.string.score_open),
                { onAction(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)) },
                Modifier.weight(1f),
                // At large text the label needs the icon's room on a narrow phone.
                icon = if (LocalDensity.current.fontScale >= 1.5f) null else painterResource(openScoreIcon(snapshot.layout.openScoresIn)),
                primary = true,
            )
            StepButton(selection, previous = false, onAction)
        }
    }
}

/**
 * The details' body moving with the score: Next slides it in from the end, Previous from the start, by
 * [Tokens.motionShift], and a score picked without a place in a list fades in; the score leaving keeps drawing its own row as it goes. Another change to the same score (its
 * star, say) redraws it in place. The score arriving starts where the last one was scrolled to, so stepping through a
 * set keeps the same part of the details in view.
 */
@Composable
private fun Stepping(selection: Selection, modifier: Modifier, content: @Composable (Selection, ScrollState) -> Unit) {
    val carried = remember { mutableIntStateOf(0) }
    val shift = with(LocalDensity.current) { Tokens.motionShift.roundToPx() } * if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    AnimatedContent(
        selection,
        modifier,
        transitionSpec = {
            val by = shift * stepDirection(initialState.position?.position, targetState.position?.position)
            if (by == 0) {
                fadeIn(NotaeMotion.medium()) togetherWith fadeOut(NotaeMotion.short())
            } else {
                slideInHorizontally(NotaeMotion.medium()) { by } togetherWith slideOutHorizontally(NotaeMotion.medium()) { -by }
            }
        },
        contentKey = { it.row.selectionId },
        label = "details step",
    ) { shown ->
        val scroll = rememberScrollState(androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { carried.intValue })
        LaunchedEffect(scroll) { snapshotFlow { scroll.value }.collect { carried.intValue = it } }
        content(shown, scroll)
    }
}

/** The phone's scrolling body: the page, the headline, Edit details and Add to set, the info and the notes. */
@Composable
private fun CompactBody(row: ScoreRowData, scroll: ScrollState, preview: Dp, onAction: (Action) -> Unit, notes: NotesProps) {
    val c = NotaeTheme.colors
    Column(
        Modifier.testTag(DETAILS_BODY_TAG).fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            PagePreview(row.thumbnail, Modifier.size(preview, preview * 1.3f), radius = 16.dp)
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            row.number?.let { Text(stringResource(R.string.details_number, it), color = c.accentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            Text(row.title, Modifier.semantics { heading() }, color = c.foreground, fontSize = screenTitleSize(narrow = true), fontWeight = FontWeight.SemiBold, lineHeight = 32.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            row.composer?.takeIf { it.isNotEmpty() }?.let { Text(it, color = c.muted, fontSize = 17.sp) }
        }
        HalvesOrStacked(8.dp) {
            PillButton(
                stringResource(R.string.score_edit_details),
                { onAction(Action.EditMetadata(row.noteKey)) },
                icon = painterResource(R.drawable.ic_edit),
                tonal = true,
            )
            PillButton(
                stringResource(R.string.score_add_to_set),
                { onAction(Action.AddToSet(row.noteKey)) },
                icon = painterResource(R.drawable.ic_folder),
                tonal = true,
            )
        }
        InfoCard(row, stretch = false, stacked = true, background = c.card)
        NotesCard(row, notes, background = c.card)
    }
}

/**
 * Its children side by side in equal halves [gap] apart, or, when a child's whole content does not fit its half (large
 * text, a longer translation), one under the other at full width, so no label is cut short.
 */
@Composable
private fun HalvesOrStacked(gap: Dp, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val space = gap.roundToPx()
        val half = (width - space * (measurables.size - 1)) / measurables.size.coerceAtLeast(1)
        if (measurables.all { it.maxIntrinsicWidth(constraints.maxHeight) <= half }) {
            val placeables = measurables.map { it.measure(constraints.copy(minWidth = half, maxWidth = half, minHeight = 0)) }
            layout(width, placeables.maxOfOrNull { it.height } ?: 0) {
                placeables.forEachIndexed { i, p -> p.placeRelative(i * (half + space), 0) }
            }
        } else {
            val placeables = measurables.map { it.measure(constraints.copy(minWidth = width, minHeight = 0)) }
            layout(width, placeables.sumOf { it.height } + space * (placeables.size - 1).coerceAtLeast(0)) {
                var y = 0
                placeables.forEach { p ->
                    p.placeRelative(0, y)
                    y += p.height + space
                }
            }
        }
    }
}

/** "X of Y" in a set or a list, read as "Score X of Y". */
@Composable
private fun Position(selection: Selection, modifier: Modifier) {
    val position = selection.position?.let { stringResource(R.string.details_position, it.position.toLong(), it.total.toLong()) }
    val positionLabel = position?.let { stringResource(R.string.details_position_label, it) }
    Text(
        position.orEmpty(),
        modifier.then(if (positionLabel != null) Modifier.semantics { contentDescription = positionLabel } else Modifier),
        color = NotaeTheme.colors.muted,
        fontSize = 15.sp,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun FavoriteButton(row: ScoreRowData, onAction: (Action) -> Unit) {
    // The star pops when it turns on; not when the screen opens on a favorite, nor when it turns off.
    val pop = remember { Animatable(1f) }
    var was by remember { mutableStateOf(row.favorite) }
    LaunchedEffect(row.favorite) {
        if (row.favorite && !was) {
            pop.animateTo(1.2f, NotaeMotion.short())
            pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
        }
        was = row.favorite
    }
    val haptics = LocalHapticFeedback.current
    IconButton(
        stringResource(if (row.favorite) R.string.score_remove_favorite else R.string.score_add_favorite),
        painterResource(if (row.favorite) R.drawable.ic_star_filled else R.drawable.ic_star),
        {
            haptics.performHapticFeedback(if (row.favorite) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
            onAction(Action.ToggleFavorite(row.noteKey))
        },
        Modifier.graphicsLayer {
            scaleX = pop.value
            scaleY = pop.value
        },
        selected = row.favorite,
    )
}

/** Previous or Next score, disabled at the ends. */
@Composable
private fun StepButton(selection: Selection, previous: Boolean, onAction: (Action) -> Unit) {
    val target = if (previous) selection.previous else selection.next
    IconButton(
        stringResource(if (previous) R.string.details_previous else R.string.details_next),
        painterResource(if (previous) R.drawable.ic_chevron_left else R.drawable.ic_chevron_right),
        { target?.let { onAction(Action.SelectScore(it)) } },
        enabled = target != null,
    )
}

/**
 * The details' keys: Left and Right to the core's neighbours, Escape back, Ctrl K to search. The library pane beside
 * the details uses them too, so the keys step whichever pane holds focus.
 */
internal fun detailsKeyAction(event: KeyEvent, selection: Selection): Action? = when {
    event.type != KeyEventType.KeyDown -> null
    event.isCtrlK() -> Action.OpenSearch
    event.key == Key.DirectionLeft -> selection.previous?.let { Action.SelectScore(it) }
    event.key == Key.DirectionRight -> selection.next?.let { Action.SelectScore(it) }
    event.key == Key.Escape -> Action.ClearSelection
    else -> null
}

@Composable
private fun Header(selection: Selection, onAction: (Action) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(stringResource(R.string.details_back), painterResource(R.drawable.ic_arrow_back), { onAction(Action.ClearSelection) })
        Position(selection, Modifier.weight(1f))
        FavoriteButton(selection.row, onAction)
        StepButton(selection, previous = true, onAction)
        StepButton(selection, previous = false, onAction)
    }
}

/** The scrolling body; its layout follows the card's own width, as 0.3.0's `wide` does. */
@Composable
private fun Body(row: ScoreRowData, scroll: ScrollState, onAction: (Action) -> Unit, notes: NotesProps) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The card's size: this box plus the card's 8 dp padding, and the 48 dp header above it.
        val cardWidth = maxWidth + 16.dp
        val cardHeight = maxHeight + 64.dp
        // Side by side only on a landscape card: on a portrait tablet that left the bottom half of the card empty. A
        // short window (a phone on its side) goes side by side from 560 dp, so the title and actions stay in view.
        val short = windowHeightClass() == HeightClass.COMPACT
        val wide = cardWidth > cardHeight && cardWidth >= (if (short) 560.dp else 720.dp)
        val preview = if (wide) {
            maxOf(if (short) 96.dp else 160.dp, minOf(380.dp, cardWidth * 0.4f, (cardHeight - 112.dp) / 1.3f))
        } else {
            // As before in a narrow pane; larger on a portrait tablet, up to 45% of the card's height. The page leaves
            // 256 dp of the card for the header (64 dp) and the headline below it (title, composer, Open score and the
            // bottom padding, about 190 dp), down to 96 dp, so a short card keeps them in view.
            val fit = maxOf(140.dp, minOf(300.dp, cardWidth - 64.dp), minOf(420.dp, cardWidth * 0.5f, cardHeight * 0.45f / 1.3f))
            maxOf(96.dp, minOf(fit, (cardHeight - 256.dp) / 1.3f))
        }
        Column(Modifier.testTag(DETAILS_BODY_TAG).fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            if (wide) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = preview * 1.3f),
                    horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
                ) {
                    PagePreview(row.thumbnail, Modifier.size(preview, preview * 1.3f), radius = 16.dp)
                    // Reading width: the details stay beside the page instead of stretching across a tablet.
                    // At least as tall as the page; taller when the headline, card and notes need it.
                    Stretch(Modifier.weight(1f, fill = false).widthIn(max = 560.dp).heightIn(min = preview * 1.3f), spacing = 24.dp) {
                        Headline(row, centered = false, onAction)
                        InfoCard(row, stretch = true, Modifier.grows())
                        NotesCard(row, notes)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    PagePreview(row.thumbnail, Modifier.size(preview, preview * 1.3f), radius = 16.dp)
                    Headline(row, centered = true, onAction)
                    // Reading width, as beside the page.
                    InfoCard(row, stretch = false, Modifier.widthIn(max = 640.dp))
                    NotesCard(row, notes, Modifier.widthIn(max = 640.dp))
                }
            }
        }
    }
}

private const val GROWS = "grows"

/** Marks a child of [Stretch] that takes the height the others leave over. */
private fun Modifier.grows() = layoutId(GROWS)

/**
 * A column of full-width children, each as tall as its content. When the column has a minimum height, the children
 * marked [grows] share what the others leave over, but none gets less than its content needs: a line is never cut.
 * (A weight would hand a child its share even when its content is taller; the buttons' `FlowRow` also has no
 * intrinsic height to build on.)
 */
@Composable
private fun Stretch(modifier: Modifier = Modifier, spacing: Dp = 0.dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = spacing.roundToPx()
        val whole = Constraints(minWidth = width, maxWidth = width)
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        measurables.forEachIndexed { i, m -> if (m.layoutId != GROWS) placeables[i] = m.measure(whole) }
        val growing = measurables.count { it.layoutId == GROWS }
        val free = constraints.minHeight - placeables.sumOf { it?.height ?: 0 } - gap * (measurables.size - 1)
        val share = if (growing == 0) 0 else free / growing
        measurables.forEachIndexed { i, m ->
            if (m.layoutId == GROWS) placeables[i] = m.measure(whole.copy(minHeight = maxOf(share, m.minIntrinsicHeight(width))))
        }
        val height = maxOf(constraints.minHeight, placeables.sumOf { it?.height ?: 0 } + gap * (placeables.size - 1))
        layout(width, height) {
            var y = 0
            for (placeable in placeables) {
                placeable ?: continue
                placeable.placeRelative(0, y)
                y += placeable.height + gap
            }
        }
    }
}

/** 0.3.0's `ScoreHeadline`: "No. N", the title (a heading), the composer, then Open score, Edit details and Add to set…, as on the phone. */
@Composable
private fun Headline(row: ScoreRowData, centered: Boolean, onAction: (Action) -> Unit) {
    val c = NotaeTheme.colors
    val align = if (centered) TextAlign.Center else TextAlign.Start
    val width = Modifier.fillMaxWidth()
    Column(width, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        row.number?.let {
            Text(stringResource(R.string.details_number, it), width, color = c.accentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = align)
        }
        Text(row.title, width.semantics { heading() }, color = c.foreground, fontSize = screenTitleSize(narrow = centered), fontWeight = FontWeight.SemiBold, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
        row.composer?.takeIf { it.isNotEmpty() }?.let { Text(it, width, color = c.muted, fontSize = 17.sp, textAlign = align) }
        // The buttons wrap to the next line as whole pills at large text or in a longer language.
        FlowRow(
            width.padding(top = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, if (centered) Alignment.CenterHorizontally else Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PillButton(stringResource(R.string.score_open), { onAction(Action.OpenPdf(row.relativePath, row.noteKey, row.itemId)) }, primary = true)
            PillButton(
                stringResource(R.string.score_edit_details),
                { onAction(Action.EditMetadata(row.noteKey)) },
                icon = painterResource(R.drawable.ic_edit),
                tonal = true,
            )
            PillButton(
                stringResource(R.string.score_add_to_set),
                { onAction(Action.AddToSet(row.noteKey)) },
                icon = painterResource(R.drawable.ic_folder),
                tonal = true,
            )
        }
    }
}

/**
 * 0.3.0's `InfoCard`: Title, Composer, Tags and File, each with where it came from or its status. Beside the page it is
 * as tall as the page allows ([stretch]) and its rows share the extra height.
 */
@Composable
private fun InfoCard(
    row: ScoreRowData,
    stretch: Boolean,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    background: Color = NotaeTheme.colors.well,
) {
    // An image-only PDF shows no status: the library does not nag about it (0.3.0's `rows.rs`).
    val status = if (row.textPending) null else statusText(row.status)
    Stretch(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(background).padding(horizontal = 20.dp, vertical = 4.dp)) {
        val share = if (stretch) Modifier.grows() else Modifier
        InfoRow(stringResource(R.string.details_title), row.title, originText(row.titleOrigin), share, stacked)
        Divider()
        InfoRow(stringResource(R.string.details_composer), row.composer.orEmpty(), originText(row.composerOrigin), share, stacked)
        Divider()
        InfoRow(stringResource(R.string.details_tags), row.tags.joinToString(", "), null, share, stacked)
        Divider()
        InfoRow(stringResource(R.string.details_file), row.relativePath, status, share, stacked)
    }
}

/** Which note the details' editor is open on. */
private enum class NoteKind { SCORE, SET }

/** What the notes card needs beyond the row: the open set's name (inside a set) and how to open a note's editor. */
private class NotesProps(val setName: String?, val onEdit: (NoteKind) -> Unit)

/**
 * The score's notes under the info card: the score note, then, inside a set, the set note labelled with the set's
 * name. Each shows its text, or "Add …" when empty; a tap opens its editor.
 */
@Composable
private fun NotesCard(row: ScoreRowData, notes: NotesProps, modifier: Modifier = Modifier, background: Color = NotaeTheme.colors.well) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(background).padding(vertical = 4.dp)) {
        NoteBlock(stringResource(R.string.score_note), row.scoreNote, stringResource(R.string.add_score_note)) { notes.onEdit(NoteKind.SCORE) }
        notes.setName?.let { name ->
            Divider(Modifier.padding(horizontal = 20.dp))
            NoteBlock(stringResource(R.string.set_note_in, name), row.setNote, stringResource(R.string.add_set_note)) { notes.onEdit(NoteKind.SET) }
        }
    }
}

/** One note in [NotesCard]: its label, then its text or the accent "Add …" line; the whole block is the button. */
@Composable
internal fun NoteBlock(label: String, text: String?, add: String, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    Column(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = c.muted, fontSize = 13.sp)
        if (text.isNullOrBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(20.dp), tint = c.accentText)
                Text(add, color = c.accentText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Text(text, color = c.foreground, fontSize = 16.sp)
        }
    }
}

@Composable
internal fun InfoRow(label: String, value: String, note: String?, modifier: Modifier, stacked: Boolean) {
    val c = NotaeTheme.colors
    if (stacked) {
        // A phone puts the label above its value, so a long file path keeps the whole width.
        Column(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = c.muted, fontSize = 13.sp)
            Text(value.ifEmpty { "—" }, color = c.foreground, fontSize = 16.sp)
            note?.takeIf { it.isNotEmpty() }?.let { Text(it, color = c.muted, fontSize = 13.sp) }
        }
        return
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(96.dp * LocalDensity.current.fontScale), color = c.muted, fontSize = 15.sp)
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value.ifEmpty { "—" }, color = c.foreground, fontSize = 16.sp)
            note?.takeIf { it.isNotEmpty() }?.let { Text(it, color = c.muted, fontSize = 13.sp) }
        }
    }
}

@Composable
internal fun Divider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(NotaeTheme.colors.divider))
}

/** Where a value came from (texts.rs `origin`); nothing when unknown. */
@Composable
private fun originText(origin: Origin): String? = when (origin) {
    Origin.FILENAME_DERIVED -> stringResource(R.string.origin_filename)
    Origin.PC_IMPORTED -> stringResource(R.string.origin_desktop)
    Origin.MANUAL -> stringResource(R.string.origin_manual)
    Origin.UNSET -> null
}

/** A row's status (texts.rs `row_status`) as a plain sentence; a ready score and text pending show none. */
@Composable
internal fun statusText(status: RowStatus): String? = when (status) {
    RowStatus.READY -> null
    RowStatus.TEXT_PENDING -> null
    RowStatus.MISSING_FROM_LIBRARY -> stringResource(R.string.status_missing)
    RowStatus.UNREADABLE -> stringResource(R.string.status_unreadable)
    RowStatus.INVALID_PDF -> stringResource(R.string.status_invalid_pdf)
    RowStatus.DISCOVERED -> stringResource(R.string.status_discovered)
    RowStatus.INDEXING -> stringResource(R.string.status_indexing)
    RowStatus.STALE -> stringResource(R.string.status_stale)
    RowStatus.ID_CONFLICT -> stringResource(R.string.status_id_conflict)
    RowStatus.IMPORT_MISMATCH -> stringResource(R.string.status_import_mismatch)
}

/** Toward the end (1) for a later place in the list, the start (-1) for an earlier one, and 0 without both places. */
internal fun stepDirection(from: UInt?, to: UInt?): Int = when {
    from == null || to == null -> 0
    to < from -> -1
    else -> 1
}
