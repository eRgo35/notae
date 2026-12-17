package com.c2yz.notae.ui.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.c2yz.notae.R
import com.c2yz.notae.core.Action
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.toCount
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.roundToInt

/** The side menu's width (T1). */
internal val SIDE_PANEL_WIDTH = 248.dp

/**
 * How far the side menu is open, 0 (the rail) to 1 (the menu). One for the whole window, above the screens, so a section
 * coming in carries on from where the one going was instead of starting at its own end (#201).
 */
internal class MenuMotion {
    var open: Animatable<Float, AnimationVector1D>? = null
}

/** The window's [MenuMotion]; a library shown alone keeps its own. */
internal val LocalMenuMotion = staticCompositionLocalOf<MenuMotion?> { null }

/**
 * How far the side menu is open, moving toward [shown] over Medium when that changes; [drives] is false where the library
 * only reads it (beside an open set), so that screen never turns the menu.
 */
@Composable
internal fun menuOpen(shown: Boolean, drives: Boolean): Animatable<Float, AnimationVector1D> {
    val motion = LocalMenuMotion.current ?: remember { MenuMotion() }
    val target = if (shown) 1f else 0f
    val open = remember(motion) { motion.open ?: Animatable(target).also { motion.open = it } }
    if (drives) LaunchedEffect(open, target) { open.animateTo(target, NotaeMotion.medium()) }
    return open
}

/** Where the rail's icons are across: the middle of the rail, in the menu as on the rail. */
private val ICON_CENTER_X = RAIL_WIDTH / 2

/** A section's icon, down from the top of its row: above its label on the rail, beside it in the menu. */
private val ICON_CENTER_Y = 20.dp

/** The menu's highlight around a row, as One UI's drawer has it: a full pill, inset from the menu's sides. */
private val PILL_INSET = 12.dp
private val PILL_HEIGHT = 52.dp

/** Where the menu's labels start: past the icon. */
private val LABEL_START = ICON_CENTER_X + 12.dp + 14.dp

/**
 * The rail and the side menu as one (T1, T9, #201): ☰, the sections and Settings keep their place, and the menu widens out
 * of the rail as [open] goes from 0 to 1, the labels beside the icons fading in as those under them fade out, and the
 * highlight growing from the icon's pill into the row's. Laid out at the menu's width and clipped to where it has opened,
 * so nothing in it moves or wraps on the way. [onToggle] is ☰, where the menu can unfold; [canUnfold] is false beside the
 * details pane and while selecting, where ☰ stays in its place, dimmed.
 */
@Composable
internal fun NavMenu(
    snapshot: Snapshot,
    onAction: (Action) -> Unit,
    open: () -> Float,
    folded: Boolean,
    onToggle: (() -> Unit)?,
    canUnfold: Boolean,
    modifier: Modifier,
) {
    val c = NotaeTheme.colors
    val labelsBeside by remember { derivedStateOf { open() > 0f } }
    val labelsUnder by remember { derivedStateOf { open() < 1f } }
    Box(
        modifier
            .fillMaxHeight()
            .clipToBounds()
            .layout { measurable, constraints ->
                val full = SIDE_PANEL_WIDTH.roundToPx()
                val placeable = measurable.measure(constraints.copy(minWidth = full, maxWidth = full))
                val width = lerp(RAIL_WIDTH.toPx(), full.toFloat(), open()).roundToInt()
                layout(width, placeable.height) { placeable.placeRelative(0, 0) }
            },
    ) {
        Column(Modifier.fillMaxHeight().background(c.background).padding(vertical = 16.dp)) {
            onToggle?.let { toggle ->
                Box(Modifier.height(48.dp).fillMaxWidth()) {
                    IconButton(
                        stringResource(if (folded) R.string.library_show_sidebar else R.string.library_hide_sidebar),
                        painterResource(R.drawable.ic_menu),
                        toggle,
                        Modifier.padding(start = ICON_CENTER_X - 24.dp),
                        enabled = !folded || canUnfold,
                    )
                    if (labelsBeside) {
                        // Shown as Notæ, read as the word Notae.
                        val spoken = stringResource(R.string.brand_name_spoken)
                        Text(
                            stringResource(R.string.brand_name),
                            Modifier.semantics { contentDescription = spoken }.align(Alignment.CenterStart).padding(start = ICON_CENTER_X + 24.dp + 12.dp).graphicsLayer { alpha = open() },
                            color = c.foreground,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                snapshot.sections.forEach { section ->
                    NavRow(
                        label = sectionTitle(section.title),
                        under = navLabel(section.title),
                        icon = painterResource(sectionIcon(section.key)),
                        selected = navSelected(section.key, snapshot.sectionKey),
                        count = section.count.toCount(),
                        open = open,
                        labelsBeside = labelsBeside,
                        labelsUnder = labelsUnder,
                        onClick = { onAction(Action.SelectSection(section.key)) },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            NavRow(
                label = stringResource(R.string.screen_settings),
                under = null,
                icon = painterResource(R.drawable.ic_settings),
                selected = false,
                count = null,
                open = open,
                labelsBeside = labelsBeside,
                labelsUnder = labelsUnder,
                onClick = { onAction(Action.OpenSettings) },
                iconCenterY = 24.dp,
                minHeight = 48.dp,
            )
        }
    }
}

/**
 * One destination of [NavMenu]: its icon where the rail has it, [under] it on the rail and [label] (with [count]) beside
 * it in the menu, each composed only while it shows. Read as its label, selected or not.
 */
@Composable
private fun NavRow(
    label: String,
    under: String?,
    icon: Painter,
    selected: Boolean,
    count: Int?,
    open: () -> Float,
    labelsBeside: Boolean,
    labelsUnder: Boolean,
    onClick: () -> Unit,
    iconCenterY: Dp = ICON_CENTER_Y,
    minHeight: Dp = 60.dp,
) {
    val c = NotaeTheme.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    // The rail's pill grows out from the icon as the destination is chosen, as One UI's and Material's do.
    val pillWidth by animateDpAsState(if (selected) 56.dp else 32.dp, NotaeMotion.medium(), label = "nav pill width")
    val fill by animateColorAsState(
        when {
            selected -> c.accentSoft
            pressed -> c.field
            else -> c.field.copy(alpha = 0f)
        },
        NotaeMotion.short(),
        label = "nav pill fill",
    )
    val railInk by animateColorAsState(if (selected) c.onAccentSoft else c.muted, NotaeMotion.short(), label = "nav ink")
    val menuInk by animateColorAsState(if (selected) c.onAccentSoft else c.foreground, NotaeMotion.short(), label = "menu ink")
    val focus = c.accent
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .selectable(selected = selected, interactionSource = source, indication = null, role = Role.Tab, onClick = onClick)
            .then(if (labelsBeside) Modifier else Modifier.semantics { contentDescription = label })
            .drawBehind {
                val p = open()
                val y = iconCenterY.toPx()
                val left = lerp((ICON_CENTER_X - pillWidth / 2).toPx(), PILL_INSET.toPx(), p)
                val right = lerp((ICON_CENTER_X + pillWidth / 2).toPx(), size.width - PILL_INSET.toPx(), p)
                val half = lerp(16.dp.toPx(), PILL_HEIGHT.toPx() / 2, p)
                val start = if (layoutDirection == LayoutDirection.Rtl) size.width - right else left
                val radius = CornerRadius(half)
                drawRoundRect(fill, Offset(start, y - half), Size(right - left, half * 2), radius)
                if (focused) drawRoundRect(focus, Offset(start, y - half), Size(right - left, half * 2), radius, style = Stroke(2.dp.toPx()))
            },
    ) {
        Box(
            Modifier
                .padding(start = ICON_CENTER_X - 12.dp, top = iconCenterY - 12.dp)
                .size(24.dp)
                .drawBehind {
                    with(icon) { draw(size, colorFilter = ColorFilter.tint(lerp(railInk, menuInk, open()))) }
                },
        )
        if (labelsUnder && under != null) {
            Text(
                under,
                Modifier
                    .width(RAIL_WIDTH)
                    .padding(top = iconCenterY + 20.dp, start = 4.dp, end = 4.dp)
                    .graphicsLayer { alpha = 1f - open() },
                color = if (selected) c.foreground else c.muted,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (labelsBeside) {
            // Centred on the icon however many lines it takes, as the pill is.
            Row(
                Modifier
                    .padding(start = LABEL_START, end = PILL_INSET + 18.dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minHeight = 0))
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, iconCenterY.roundToPx() - placeable.height / 2)
                        }
                    }
                    .graphicsLayer { alpha = open() },
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    Modifier.weight(1f),
                    color = menuInk,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (count != null) Text(count.toString(), color = if (selected) c.onAccentSoft else c.muted, fontSize = 14.sp)
            }
        }
    }
}
