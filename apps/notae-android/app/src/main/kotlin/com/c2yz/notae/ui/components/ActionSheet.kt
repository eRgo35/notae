package com.c2yz.notae.ui.components

import com.c2yz.notae.ui.theme.NotaeMotion
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * 0.3.0's `SetModal` in its bottom-sheet form: a card on the bottom edge, at most 640 wide, 28 radius on the top corners,
 * 28 padding, over the same scrim. A tap on the scrim calls [onDismiss]. The library's actions sheet passes its own
 * tighter [padding] and no [spacing].
 */
@Composable
fun ActionSheet(
    dialogLabel: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(28.dp),
    spacing: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) = ModalSurface(dialogLabel, onDismiss, bottomSheet = true, cardWidth = 640.dp, modifier = modifier, padding = padding, spacing = spacing, content = content)

/** A bottom sheet's drag handle: a 32 by 4 dp bar in the muted colour, 3:1 or better against the sheet in light and dark. */
@Composable
fun SheetHandle(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), Alignment.Center) {
        Box(Modifier.size(32.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(NotaeTheme.colors.muted))
    }
}

/** 0.3.0's `SheetAction`: a 56 dp row (above the 48 dp target) with a 24 dp icon, 20 spacing and a 16 sp label. */
@Composable
fun SheetAction(label: String, icon: Painter, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val shape = RoundedCornerShape(16.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(animateColorAsState(if (pressed) c.field else c.field.copy(alpha = 0f), NotaeMotion.short(), label = "sheet action fill").value)
            .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = c.foreground)
        Text(label, color = c.foreground, style = TextStyle(fontFamily = FontFamily.Default, fontSize = 16.sp))
    }
}
