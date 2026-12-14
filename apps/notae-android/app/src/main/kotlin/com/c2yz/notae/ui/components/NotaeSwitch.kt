package com.c2yz.notae.ui.components

import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * The app's switch, for a row that toggles it: an accent track when on, and when off a muted thumb and edge on the
 * field colour (Material's own are near invisible on the app's cards).
 */
@Composable
fun NotaeSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val colors = SwitchDefaults.colors(
        checkedTrackColor = c.accent,
        uncheckedThumbColor = c.muted,
        uncheckedTrackColor = c.field,
        uncheckedBorderColor = c.muted,
    )
    Switch(checked, onCheckedChange = null, modifier = modifier, colors = colors)
}
