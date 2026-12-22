package com.c2yz.notae.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.core.Tool
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.NotaeSwitch
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.library.MenuItem
import com.c2yz.notae.ui.theme.NotaeTheme

private const val OPAQUE = 0xFF000000u

/** A highlighter colour's opacity: the notes show through it. */
private const val TRANSLUCENT = 0x66000000u
private const val RGB = 0x00FFFFFFu

/** The pen's six colours, by name: drawn opaque. */
private val PEN_COLORS = listOf(
    0x000000u to R.string.draw_color_black,
    0xD32F2Fu to R.string.draw_color_red,
    0x1E5FD8u to R.string.draw_color_blue,
    0x2E8B45u to R.string.draw_color_green,
    0xEF7D00u to R.string.draw_color_orange,
    0x7B3FC4u to R.string.draw_color_purple,
)

/** The highlighter's six colours, by name: drawn translucent. */
private val HIGHLIGHTER_COLORS = listOf(
    0xFFEB3Bu to R.string.draw_color_yellow,
    0x8BE28Fu to R.string.draw_color_green,
    0x8CCBFFu to R.string.draw_color_blue,
    0xFF9EC7u to R.string.draw_color_pink,
    0xFFC078u to R.string.draw_color_orange,
    0xCDB0FFu to R.string.draw_color_purple,
)

/** "More colors", for the pen and the highlighter: rows of six. */
private val MORE_COLORS = listOf(
    0x000000u, 0x4A4A4Fu, 0x8A8A90u, 0xC4C4C9u, 0x7A4A21u, 0xB07A45u,
    0x7F1717u, 0xD32F2Fu, 0xF0625Du, 0xFF9EC7u, 0xD81B7Au, 0x8E1457u,
    0xA84300u, 0xEF7D00u, 0xFFB04Du, 0xFFD400u, 0xA08A00u, 0x5C5200u,
    0x14532Du, 0x2E8B45u, 0x63C26Fu, 0x00897Bu, 0x4DB6ACu, 0x0B4F4Au,
    0x0D2F7Au, 0x1E5FD8u, 0x6AA5FFu, 0x0288B8u, 0x7B3FC4u, 0xB48CF0u,
)
private const val COLORS_IN_ROW = 6

/** The eight buttons of a phone's bar. */
private val PHONE_ROW = 384.dp

/** From here the colours stand in the bar: the tools, seven colours, Undo, Redo, ⋮ and ✓ fit. */
private val COLORS_WIDTH = 760.dp

/** From here nothing is in the ⋮ and Done is a word; the words grow with the font. */
private val FULL_WIDTH = 1080.dp

/**
 * The drawing tools as one row of icons, as Samsung Notes has them (#247): Pen and Highlighter, each with a line in its
 * colour, Eraser and Text, then Undo, Redo and Done. On a phone a tap on the chosen pen opens its colours, and Clear page
 * and the "In this set only" switch (when [setOnly] is given: a set item) are in the ⋮ (Redo too under [PHONE_ROW]); from [COLORS_WIDTH] the colours
 * stand in the row, and from [FULL_WIDTH] the rest does too. A colour chosen is the pen's from then on ([onColor]).
 */
@Composable
fun DrawToolBar(
    session: DrawSession,
    onColor: (Tool, UInt) -> Unit,
    onClearPage: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    setOnly: Boolean? = null,
    onSetOnly: (Boolean) -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val full = maxWidth >= FULL_WIDTH * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val colorsInRow = maxWidth >= COLORS_WIDTH
        // Eight buttons of 48 dp: a phone narrower than that has Redo in the ⋮.
        val redoInRow = maxWidth >= PHONE_ROW
        val edge = ((maxWidth - PHONE_ROW) / 2).coerceIn(0.dp, 8.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PenButton(session, DrawTool.PEN, R.string.draw_pen, R.drawable.ic_edit, opensColors = !colorsInRow, onColor)
            PenButton(session, DrawTool.HIGHLIGHTER, R.string.draw_highlighter, R.drawable.ic_highlighter, opensColors = !colorsInRow, onColor)
            ToolButton(session, DrawTool.ERASER, R.string.draw_eraser, R.drawable.ic_eraser)
            ToolButton(session, DrawTool.TEXT, R.string.draw_text, R.drawable.ic_text)
            if (colorsInRow && (session.tool == DrawTool.PEN || session.tool == DrawTool.HIGHLIGHTER)) {
                Box(Modifier.padding(horizontal = 6.dp).size(1.dp, 28.dp).background(NotaeTheme.colors.divider))
                var more by remember { mutableStateOf(false) }
                NamedColors(session, onColor, menu = { ColorMenu(more, { more = false }) { MoreColors(session, onColor) { more = false } } }) { more = true }
            }
            Spacer(Modifier.weight(1f))
            IconButton(stringResource(R.string.draw_undo), painterResource(R.drawable.ic_undo), session::undo, enabled = session.canUndo)
            if (redoInRow) IconButton(stringResource(R.string.draw_redo), painterResource(R.drawable.ic_redo), session::redo, enabled = session.canRedo)
            if (full) {
                IconButton(stringResource(R.string.draw_clear_page), painterResource(R.drawable.ic_delete), onClearPage)
                setOnly?.let { SetOnlySwitch(it, onSetOnly) }
                PillButton(stringResource(R.string.draw_done), onDone, Modifier.padding(start = 8.dp), primary = true)
            } else {
                MoreButton(session.takeIf { !redoInRow }, onClearPage, setOnly, onSetOnly)
                DoneButton(onDone)
            }
        }
    }
}

@Composable
private fun ToolButton(session: DrawSession, tool: DrawTool, label: Int, icon: Int, modifier: Modifier = Modifier, onChosen: () -> Unit = {}) {
    val chosen = session.tool == tool
    IconButton(
        stringResource(label),
        painterResource(icon),
        { if (chosen) onChosen() else session.tool = tool },
        modifier.semantics { selected = chosen },
        selected = chosen,
    )
}

/** Pen or Highlighter, with a line in its colour; tapped again while chosen, it opens its colours when it [opensColors]. */
@Composable
private fun PenButton(session: DrawSession, tool: DrawTool, label: Int, icon: Int, opensColors: Boolean, onColor: (Tool, UInt) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val color = session.colorOf(tool)
    val name = colorName(color)
    Box {
        ToolButton(session, tool, label, icon, Modifier.semantics { stateDescription = name }) {
            if (opensColors) {
                more = false
                open = true
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 5.dp)
                .size(18.dp, 4.dp)
                .clip(CircleShape)
                .background(swatch(color))
                .border(BorderStroke(0.5.dp, NotaeTheme.colors.muted), CircleShape),
        )
        ColorMenu(open, { open = false }) {
            if (more) {
                MoreColors(session, onColor) { open = false }
            } else {
                Row { NamedColors(session, onColor, onChosen = { open = false }) { more = true } }
            }
        }
    }
}

@Composable
private fun ColorMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    DropdownMenu(
        expanded = open,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = NotaeTheme.colors.card,
        border = BorderStroke(1.dp, NotaeTheme.colors.divider),
    ) { Box(Modifier.padding(horizontal = 8.dp)) { content() } }
}

/** The chosen pen's six colours, then "More colors" with its [menu], marked when the colour is none of the six. */
@Composable
private fun NamedColors(
    session: DrawSession,
    onColor: (Tool, UInt) -> Unit,
    onChosen: () -> Unit = {},
    menu: @Composable () -> Unit = {},
    onMore: () -> Unit,
) {
    val colors = if (session.tool == DrawTool.HIGHLIGHTER) HIGHLIGHTER_COLORS else PEN_COLORS
    val current = session.colorOf(session.tool) and RGB
    colors.forEach { (rgb, _) -> Swatch(rgb, rgb == current) { session.choose(rgb, onColor); onChosen() } }
    Box {
        IconButton(stringResource(R.string.draw_more_colors), painterResource(R.drawable.ic_add), onMore, selected = colors.none { it.first == current })
        menu()
    }
}

@Composable
private fun MoreColors(session: DrawSession, onColor: (Tool, UInt) -> Unit, onChosen: () -> Unit) {
    val current = session.colorOf(session.tool) and RGB
    Column {
        MORE_COLORS.chunked(COLORS_IN_ROW).forEach { row ->
            Row { row.forEach { rgb -> Swatch(rgb, rgb == current) { session.choose(rgb, onColor); onChosen() } } }
        }
    }
}

/** A colour to choose: a dot in a 48 dp target, ringed when it is the [chosen] one. */
@Composable
private fun Swatch(rgb: UInt, chosen: Boolean, onClick: () -> Unit) {
    val c = NotaeTheme.colors
    val name = colorName(rgb)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics {
                contentDescription = name
                selected = chosen
            }
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (chosen) Box(Modifier.size(38.dp).border(BorderStroke(3.dp, c.accent), CircleShape))
        Box(Modifier.size(28.dp).clip(CircleShape).background(swatch(rgb)).border(BorderStroke(1.dp, c.divider), CircleShape))
    }
}

/** Clear page and the "In this set only" switch, and Redo of [redo] when given: what the bar has no room for. */
@Composable
private fun MoreButton(redo: DrawSession?, onClearPage: () -> Unit, setOnly: Boolean?, onSetOnly: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(stringResource(R.string.more_options), painterResource(R.drawable.ic_more_vertical), { open = true })
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = NotaeTheme.colors.card,
            border = BorderStroke(1.dp, NotaeTheme.colors.divider),
        ) {
            redo?.let {
                MenuItem(stringResource(R.string.draw_redo), painterResource(R.drawable.ic_redo), {
                    open = false
                    it.redo()
                }, enabled = it.canRedo)
            }
            MenuItem(stringResource(R.string.draw_clear_page), painterResource(R.drawable.ic_delete), {
                open = false
                onClearPage()
            })
            setOnly?.let { on ->
                SetOnlySwitch(on) {
                    open = false
                    onSetOnly(it)
                }
            }
        }
    }
}

@Composable
private fun SetOnlySwitch(on: Boolean, onSetOnly: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(on, role = Role.Switch, onValueChange = onSetOnly).heightIn(min = 52.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.draw_set_only), color = NotaeTheme.colors.foreground, fontSize = 16.sp, maxLines = 1)
        NotaeSwitch(on)
    }
}

/** Done as a ✓ on the accent. */
@Composable
private fun DoneButton(onDone: () -> Unit) {
    val c = NotaeTheme.colors
    val label = stringResource(R.string.draw_done)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(c.accent)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onDone),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(24.dp), tint = c.onAccent) }
}

private fun DrawSession.colorOf(tool: DrawTool): UInt = if (tool == DrawTool.HIGHLIGHTER) highlighterColor else penColor

/** Makes [rgb] the chosen pen's colour, translucent for the highlighter. */
private fun DrawSession.choose(rgb: UInt, onColor: (Tool, UInt) -> Unit) {
    if (tool == DrawTool.HIGHLIGHTER) {
        highlighterColor = rgb or TRANSLUCENT
        onColor(Tool.HIGHLIGHTER, highlighterColor)
    } else {
        penColor = rgb or OPAQUE
        onColor(Tool.PEN, penColor)
    }
}

/** [color] as its swatch shows it: opaque, so a highlighter's stands out on any theme. */
private fun swatch(color: UInt): Color = Color((color or OPAQUE).toInt())

@Composable
private fun colorName(color: UInt): String {
    val rgb = color and RGB
    val named = (PEN_COLORS + HIGHLIGHTER_COLORS).firstOrNull { it.first == rgb }
    return if (named != null) stringResource(named.second) else stringResource(R.string.draw_color_number, MORE_COLORS.indexOf(rgb) + 1)
}
