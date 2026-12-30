package com.c2yz.notae.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.ui.theme.NotaeTheme

private val CHOICES_WIDTH = 220.dp

/**
 * A settings row that drops down its choices: the [label], the current [value] under it in the accent colour and a ▾
 * at the end. Tapping it opens a menu of [options] at the ▾, the one equal to [value] ticked; a choice goes to [onSelect] by
 * its index, and choosing the current one again only closes the menu.
 */
@Composable
fun DropdownRow(label: String, value: String, options: List<String>, onSelect: (Int) -> Unit) {
    val c = NotaeTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.DropdownList) { open = true }
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = c.foreground, fontSize = 16.sp)
                Text(value, color = c.accentText, fontSize = 14.sp)
            }
            Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(20.dp), tint = c.muted)
        }
        // The menu's anchor: as wide as the menu and at the row's end, so it opens under the ▾ and not over the labels.
        Box(Modifier.matchParentSize().wrapContentWidth(Alignment.End).width(CHOICES_WIDTH)) {
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(20.dp), containerColor = c.card, modifier = Modifier.width(CHOICES_WIDTH)) {
                options.forEachIndexed { index, option ->
                    val chosen = option == value
                    DropdownMenuItem(
                        text = { Text(option, fontSize = 16.sp) },
                        onClick = {
                            open = false
                            if (!chosen) onSelect(index)
                        },
                        trailingIcon = if (chosen) ({ Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp)) }) else null,
                        colors = MenuDefaults.itemColors(textColor = c.foreground, trailingIconColor = c.accent),
                        modifier = Modifier.heightIn(min = 52.dp).semantics { selected = chosen },
                    )
                }
            }
        }
    }
}
