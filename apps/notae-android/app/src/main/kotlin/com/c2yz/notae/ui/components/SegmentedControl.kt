package com.c2yz.notae.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/**
 * One UI's segmented control: a pill track in the field colour with one segment per option, the [selected] one filled
 * with the card colour. Each segment is a radio button at least 48 dp tall; a long label wraps between words, never
 * inside one: when a word is wider than its segment (large text, a long Polish word) every label gets smaller, down to
 * 10 sp, until the longest word fits.
 */
@Composable
fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // A segment's room for text: the track less its padding and gaps, shared out, less the segment's own padding.
        val room = with(LocalDensity.current) { ((maxWidth - 6.dp - 2.dp * (options.size - 1)) / options.size - 16.dp).roundToPx() }
        val measurer = rememberTextMeasurer()
        val fontSize = remember(options, room, measurer) {
            val words = options.flatMap { it.split(' ') }
            var size = 14f
            while (size > 10f && words.any { measurer.measure(it, TextStyle(fontSize = size.sp, fontWeight = FontWeight.SemiBold), softWrap = false).size.width > room }) {
                size -= 0.5f
            }
            size.sp
        }
        Track(options, selected, onSelect, fontSize)
    }
}

@Composable
private fun Track(options: List<String>, selected: Int, onSelect: (Int) -> Unit, fontSize: TextUnit) {
    val c = NotaeTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(26.dp))
            .background(c.field)
            .padding(3.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val chosen = index == selected
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            val fill by animateColorAsState(if (chosen) c.card else c.card.copy(alpha = 0f), NotaeMotion.short(), label = "segment fill")
            val shape = RoundedCornerShape(23.dp)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(fill)
                    .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), shape) else Modifier)
                    .selectable(chosen, source, null, role = Role.RadioButton) { if (!chosen) onSelect(index) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (chosen) c.foreground else c.muted,
                    fontSize = fontSize,
                    lineHeight = fontSize * 1.3f,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
