package com.c2yz.notae.ui.components

import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected as selectedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * One UI's drawer row: at least 52 high (above the 48 dp target), a full pill (26 radius), 14 padding and spacing, optional
 * 22 dp icon, 16 sp label (semi-bold when selected) on up to two lines, so a long label wraps rather than ends in "…",
 * and an optional 14 sp count. The label and count take [labelAlpha], read while
 * drawing, so a sliding menu fades its text and not its icons.
 */
@Composable
fun SidebarItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Painter? = null,
    count: Int? = null,
    selected: Boolean = false,
    labelAlpha: () -> Float = { 1f },
) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(26.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val ink by animateColorAsState(if (selected) c.onAccentSoft else c.foreground, NotaeMotion.short(), label = "sidebar ink")
    val fill by animateColorAsState(if (selected) c.accentSoft else if (pressed) c.field else c.field.copy(alpha = 0f), NotaeMotion.short(), label = "sidebar fill")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(fill)
            .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
            .semantics { this.selectedState = selected }
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = ink)
        Text(
            label,
            Modifier.weight(1f).graphicsLayer { alpha = labelAlpha() },
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = FontFamily.Default, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
        )
        if (count != null) {
            Text(
                count.toString(),
                Modifier.graphicsLayer { alpha = labelAlpha() },
                color = if (selected) c.onAccentSoft else c.muted,
                style = TextStyle(fontFamily = FontFamily.Default, fontSize = 14.sp),
            )
        }
    }
}
