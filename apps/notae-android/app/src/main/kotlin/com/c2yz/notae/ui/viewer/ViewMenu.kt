package com.c2yz.notae.ui.viewer

import android.graphics.Rect
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.VersionChoice
import com.c2yz.notae.core.VersionName
import com.c2yz.notae.core.ViewerLayout
import com.c2yz.notae.core.ViewerPages
import com.c2yz.notae.core.ViewerScale
import com.c2yz.notae.ui.components.NotaeSwitch
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/** The percentages the View menu offers. */
internal val VIEWER_PERCENTS = listOf(25, 50, 75, 100, 125, 150, 200)

/** The View menu's notation size: the [percent] the notes show at, and the size a step [smaller] or [larger] sets; null at an end. */
data class NotationStepper(val percent: Int, val smaller: Int?, val larger: Int?)

/**
 * Material's gap between a menu and the window's top and bottom edges. A menu taller than the room below its anchor,
 * less this gap, is moved up over the anchor, so the View menu keeps within that room and scrolls instead.
 */
private val MENU_EDGE_MARGIN = 48.dp

/**
 * The viewer's View menu, anchored to its button in this box: Version (a toggle of the score's [versions], by name,
 * then All pages; only for a score with some), Layout (Pages / Scroll), On screen (1 / 2 pages) and Scale (fit
 * page(s), width or height, or a percentage). [look] and [version] (an index into [versions], or null for All pages)
 * mark the current choice; once pinched, [livePercent] heads the scale group and no scale is marked. A Version pick
 * dispatches [onVersion]; any other pick dispatches [onPick] with the picked group changed and the other two as
 * [stored]; either closes the menu.
 *
 * With [lines] set (a score with native notation, or one without any, whose pages it shows as wide as the window) a "Line by line" switch follows the Version group; it calls
 * [onLines] and closes the menu. While it is on, the page groups do not apply and are hidden, and a "White background"
 * switch ([whitePaper], null in the light theme, where it is not offered) follows; it calls [onWhitePaper] and closes the menu. With [notation] (a drawing of a width on
 * screen) a "Notation size" stepper follows: − and + call [onNotationSize] with the next size and leave the menu open.
 * With [drawingsShown] (a phone, whose top bar has no room for the eye button) a "Show drawings" checkbox row ends the
 * menu; ticking it calls [onToggleDrawings] and leaves the menu open.
 * The menu opens below the button and never over the top bar: it is at most as tall as the room below the button,
 * and scrolls inside it with a scrollbar showing.
 */
@Composable
fun BoxScope.ViewMenu(
    look: ViewLook,
    stored: Triple<ViewerLayout, ViewerPages, ViewerScale>,
    livePercent: Int?,
    expanded: Boolean,
    onDismiss: () -> Unit,
    drawingsShown: Boolean?,
    onToggleDrawings: () -> Unit,
    versions: List<String>,
    version: Int?,
    onVersion: (VersionChoice) -> Unit,
    lines: Boolean?,
    onLines: (Boolean) -> Unit,
    whitePaper: Boolean?,
    onWhitePaper: (Boolean) -> Unit,
    onPick: (ViewerLayout, ViewerPages, ViewerScale) -> Unit,
    notation: NotationStepper? = null,
    onNotationSize: (Int) -> Unit = {},
) {
    val c = NotaeTheme.colors
    val (layout, pages, scale) = stored
    val pick = { l: ViewerLayout, p: ViewerPages, s: ViewerScale ->
        onDismiss()
        onPick(l, p, s)
    }
    val shownScale = look.scale.takeIf { livePercent == null }
    // The room below the button, measured as the menu's popup measures it: against the window's visible frame.
    val view = LocalView.current
    val density = LocalDensity.current
    var room by remember { mutableStateOf(Dp.Unspecified) }
    Spacer(
        Modifier.matchParentSize().onGloballyPositioned { anchor ->
            val frame = Rect().also(view::getWindowVisibleDisplayFrame)
            val below = frame.height() - (anchor.positionInWindow().y + anchor.size.height)
            room = with(density) { (below.toDp() - MENU_EDGE_MARGIN - 1.dp).coerceAtLeast(0.dp) }
        },
    )
    val scroll = rememberScrollState()
    val thumbColor = c.muted
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        scrollState = scroll,
        shape = RoundedCornerShape(20.dp),
        containerColor = c.card,
        border = BorderStroke(1.dp, c.divider),
        modifier = Modifier
            .widthIn(min = 260.dp)
            .heightIn(max = room)
            // A thin scrollbar on the right edge while the menu has more to show than fits.
            .drawWithContent {
                drawContent()
                val max = scroll.maxValue
                if (max in 1 until Int.MAX_VALUE) {
                    val inset = 6.dp.toPx()
                    val track = size.height - 2 * inset
                    val thumb = (track * size.height / (size.height + max)).coerceAtLeast(24.dp.toPx())
                    val width = 4.dp.toPx()
                    drawRoundRect(
                        thumbColor.copy(alpha = 0.6f),
                        topLeft = Offset(size.width - width - 4.dp.toPx(), inset + (track - thumb) * scroll.value / max),
                        size = Size(width, thumb),
                        cornerRadius = CornerRadius(width / 2),
                    )
                }
            },
    ) {
        if (versions.isNotEmpty()) {
            VersionToggle(versions, version) { picked ->
                onDismiss()
                onVersion(picked)
            }
        }
        if (lines != null) {
            SwitchRow(stringResource(R.string.viewer_view_lines), lines) { on ->
                onDismiss()
                onLines(on)
            }
        }
        if (lines == true) {
            whitePaper?.let {
                SwitchRow(stringResource(R.string.viewer_view_white_paper), it) { on ->
                    onDismiss()
                    onWhitePaper(on)
                }
            }
            notation?.let { NotationSizeRow(it, onNotationSize) }
        }
        if (lines != true) {
            GroupTitle(stringResource(R.string.viewer_view_layout))
            Column(Modifier.selectableGroup()) {
                Choice(stringResource(R.string.viewer_view_pages), !look.scroll) { pick(ViewerLayout.PAGES, pages, scale) }
                Choice(stringResource(R.string.viewer_view_scroll), look.scroll) { pick(ViewerLayout.SCROLL, pages, scale) }
            }
            GroupTitle(stringResource(R.string.viewer_view_on_screen))
            Column(Modifier.selectableGroup()) {
                Choice(stringResource(R.string.viewer_view_one_page), !look.twoPages) { pick(layout, ViewerPages.ONE, scale) }
                Choice(stringResource(R.string.viewer_view_two_pages), look.twoPages) { pick(layout, ViewerPages.TWO, scale) }
            }
            GroupTitle(livePercent?.let { stringResource(R.string.viewer_view_scale_now, it) } ?: stringResource(R.string.viewer_view_scale))
            Column(Modifier.selectableGroup()) {
                val fitPage = if (look.twoPages) R.string.viewer_view_fit_pages else R.string.viewer_view_fit_page
                Choice(stringResource(fitPage), shownScale == ViewerScale.FitPage) { pick(layout, pages, ViewerScale.FitPage) }
                Choice(stringResource(R.string.viewer_view_fit_width), shownScale == ViewerScale.FitWidth) { pick(layout, pages, ViewerScale.FitWidth) }
                Choice(stringResource(R.string.viewer_view_fit_height), shownScale == ViewerScale.FitHeight) { pick(layout, pages, ViewerScale.FitHeight) }
                FlowRow(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (percent in VIEWER_PERCENTS) {
                        val value = ViewerScale.Percent(percent.toUShort())
                        PercentPill(stringResource(R.string.viewer_view_percent, percent), shownScale == value) { pick(layout, pages, value) }
                    }
                }
            }
        }
        if (drawingsShown != null) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = c.divider)
            DropdownMenuItem(
                text = { Text(stringResource(R.string.drawings_show), fontSize = 16.sp) },
                onClick = onToggleDrawings,
                leadingIcon = { Checkbox(checked = drawingsShown, onCheckedChange = null) },
                colors = MenuDefaults.itemColors(textColor = c.foreground),
                modifier = Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(drawingsShown)
                },
            )
        }
    }
}

@Composable
private fun GroupTitle(text: String, modifier: Modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
    Text(
        text,
        modifier.semantics { heading() },
        color = NotaeTheme.colors.muted,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** A version's name in the View menu and the top bar: the app's word for an old page set, or the library's name. */
@Composable
internal fun versionLabel(name: VersionName): String = when (name) {
    VersionName.Chant -> stringResource(R.string.viewer_version_chant)
    VersionName.Modern -> stringResource(R.string.viewer_version_modern)
    is VersionName.Named -> name.name
}

/**
 * The Version group: its title over a segmented toggle of [versions] then All pages, with [version] (or All pages when
 * null) filled. The segments sit side by side when they all fit on one line, and otherwise stack one per line across
 * the track's width; a name too long for a line ends in an ellipsis.
 */
@Composable
private fun VersionToggle(versions: List<String>, version: Int?, onPick: (VersionChoice) -> Unit) {
    GroupTitle(stringResource(R.string.viewer_view_version))
    Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        // The track sits 4 dp inside the segments' 48 dp touch targets: 40 dp tall on one line.
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).clip(RoundedCornerShape(20.dp)).background(NotaeTheme.colors.field))
        val width = Modifier.widthIn(max = if (windowWidthClass() == WidthClass.COMPACT) 300.dp else 480.dp)
        Layout(
            content = {
                versions.forEachIndexed { index, name -> Segment(name, version == index) { onPick(VersionChoice.Named(name)) } }
                Segment(stringResource(R.string.viewer_version_all), version == null) { onPick(VersionChoice.All) }
            },
            modifier = width.padding(horizontal = 2.dp).selectableGroup(),
        ) { segments, constraints ->
            val widths = segments.map { it.maxIntrinsicWidth(Constraints.Infinity) }
            if (widths.sum() <= constraints.maxWidth) {
                val placed = segments.mapIndexed { index, segment -> segment.measure(Constraints.fixedWidth(widths[index])) }
                layout(widths.sum(), placed.maxOf { it.height }) {
                    var x = 0
                    for (segment in placed) {
                        segment.placeRelative(x, 0)
                        x += segment.width
                    }
                }
            } else {
                val line = Constraints.fixedWidth(constraints.maxWidth)
                val placed = segments.map { it.measure(line) }
                layout(constraints.maxWidth, placed.sumOf { it.height }) {
                    var y = 0
                    for (segment in placed) {
                        segment.placeRelative(0, y)
                        y += segment.height
                    }
                }
            }
        }
    }
}

/** One segment of the Version toggle: a 36 dp pill across a 48 dp target, filled with the accent when [selected]. */
@Composable
private fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val fill by animateColorAsState(
        if (selected) c.accent else if (pressed) c.card else Color.Transparent,
        NotaeMotion.short(),
        label = "segment fill",
    )
    val ink by animateColorAsState(if (selected) c.onAccent else c.foreground, NotaeMotion.short(), label = "segment ink")
    Box(
        Modifier
            .height(48.dp)
            .selectable(selected, source, null, role = Role.Tab, onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(18.dp)).background(fill).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A menu row with a switch. */
@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = NotaeTheme.colors
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = c.foreground, fontSize = 16.sp)
        NotaeSwitch(on)
    }
}

/** "Notation size" with − and + round buttons around the percentage, as One UI's text size stepper. */
@Composable
internal fun NotationSizeRow(stepper: NotationStepper, onSize: (Int) -> Unit, start: Dp = 16.dp) {
    val c = NotaeTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = start, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.viewer_view_notation_size), Modifier.weight(1f), color = c.foreground, fontSize = 16.sp)
        StepButton(R.drawable.ic_remove, stringResource(R.string.viewer_view_notation_smaller), stepper.smaller, onSize)
        Text(
            stringResource(R.string.viewer_view_percent, stepper.percent),
            Modifier.widthIn(min = 52.dp),
            color = c.foreground,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        StepButton(R.drawable.ic_add, stringResource(R.string.viewer_view_notation_larger), stepper.larger, onSize)
    }
}

/** A round 36 dp button on a 48 dp target that sets [size]; greyed out and inert without one. */
@Composable
private fun StepButton(icon: Int, label: String, size: Int?, onSize: (Int) -> Unit) {
    val c = NotaeTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .clickable(enabled = size != null, role = Role.Button, onClickLabel = label) { size?.let(onSize) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(c.field), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (size != null) c.foreground else c.muted.copy(alpha = 0.5f))
        }
    }
}

/** A menu row with a tick when [selected]. */
@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    DropdownMenuItem(
        text = { Text(label, fontSize = 16.sp) },
        onClick = onClick,
        leadingIcon = {
            Box(Modifier.size(24.dp)) {
                if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp), tint = c.accent)
            }
        },
        colors = MenuDefaults.itemColors(textColor = c.foreground),
        modifier = Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
            this.selected = selected
            role = Role.RadioButton
        },
    )
}

/** A percentage as a small pill, filled when [selected]. */
@Composable
private fun PercentPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(16.dp)
    Text(
        label,
        Modifier
            .clip(shape)
            .then(if (selected) Modifier.background(c.accent) else Modifier.border(1.dp, c.divider, shape))
            .semantics(mergeDescendants = true) {
                this.selected = selected
                role = Role.RadioButton
            }
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .wrapContentHeight()
            .padding(horizontal = 14.dp),
        color = if (selected) c.onAccent else c.foreground,
        fontSize = 15.sp,
    )
}
