package com.c2yz.notae.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Constraints
import com.c2yz.notae.core.Overlay
import com.c2yz.notae.core.PageOverlay
import com.c2yz.notae.core.Stroke
import com.c2yz.notae.core.TextBox
import com.c2yz.notae.core.Tool
import kotlin.math.hypot
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.c2yz.notae.R
import com.c2yz.notae.ui.components.DialogButtons
import com.c2yz.notae.ui.components.ModalSurface
import com.c2yz.notae.ui.components.NotaeDialog
import com.c2yz.notae.ui.components.TextField
import com.c2yz.notae.ui.sets.closeOnEscape
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.roundToInt

/** The drawing tools. */
enum class DrawTool { PEN, HIGHLIGHTER, ERASER, TEXT }

/** Where a touch in the viewer goes. */
enum class TouchRoute { DRAW, ERASE, MOVE_PAGE }

private const val PEN_WIDTH = 0.003f
private const val HIGHLIGHTER_WIDTH = 0.02f
private const val ERASER_RADIUS = 0.01f
private const val TEXT_SIZE = 0.025f

/** The height of an A4 page divided by its width. */
private const val A4_ASPECT = 1.414f

/** How far past a strip of lines its marks still show, in line widths. */
private const val MARKS_BEYOND = 1f

/** The pen's colour until another is chosen: black. */
internal const val DEFAULT_PEN_COLOR = 0xFF000000u

/** The highlighter's colour until another is chosen: translucent yellow. */
internal const val DEFAULT_HIGHLIGHTER_COLOR = 0x66FFEB3Bu

/**
 * Where a touch goes: outside drawing mode it moves the page; in it the pen draws and its eraser end erases. A finger
 * moves the page once a stylus has been seen (so a resting palm never draws); before that one finger draws and two
 * move the page.
 */
fun routeTouch(type: PointerType, stylusSeen: Boolean, pointers: Int, drawing: Boolean): TouchRoute = when {
    !drawing -> TouchRoute.MOVE_PAGE
    type == PointerType.Eraser -> TouchRoute.ERASE
    type == PointerType.Stylus -> TouchRoute.DRAW
    stylusSeen || pointers > 1 -> TouchRoute.MOVE_PAGE
    else -> TouchRoute.DRAW
}

/** The point at page fractions ([x], [y]) inside [box]. */
fun pagePoint(x: Float, y: Float, box: Rect): Offset = Offset(box.left + x * box.width, box.top + y * box.height)

/** [point] inside [box] as page fractions. */
fun pageFraction(point: Offset, box: Rect): Offset =
    Offset((point.x - box.left) / box.width.coerceAtLeast(1f), (point.y - box.top) / box.height.coerceAtLeast(1f))

/**
 * One drawing session on a score's marks, or a set item's own: the chosen tool and the pens' ARGB colours, the stroke being drawn, and undo/redo over every
 * change. Each change makes a new immutable [Overlay]; [overlay] is the current one, which the viewer saves when the
 * session [changed].
 */
class DrawSession(initial: Overlay?, private val contentKey: String) {
    var tool by mutableStateOf(DrawTool.PEN)
    var penColor by mutableStateOf(DEFAULT_PEN_COLOR)
    var highlighterColor by mutableStateOf(DEFAULT_HIGHLIGHTER_COLOR)

    private val history = mutableListOf(initial?.copy(contentKey = contentKey) ?: Overlay(contentKey, emptyList()))
    private var index by mutableIntStateOf(0)

    /** The line being drawn, and its page; not yet in [history]. */
    var active by mutableStateOf<Pair<Int, Stroke>?>(null)
        private set
    private var erasing by mutableStateOf<Overlay?>(null)
    private var erasePage = 0

    /**
     * The strip of lines drawn on, or null for the PDF's pages. A line is much wider than it is high and the ones beside it
     * touch it, so there the eraser and the text's size go by its shape, and the eraser takes marks of the lines near too.
     */
    internal var lines: LineSheet? = null

    val canUndo: Boolean get() = index > 0
    val canRedo: Boolean get() = index < history.size - 1

    /** Whether the drawings differ from what the session started with. */
    val changed: Boolean get() = index > 0

    /** The current drawings, the line being drawn not included. */
    fun overlay(): Overlay = erasing ?: history[index]

    fun begin(page: Int, x: Float, y: Float) {
        when (tool) {
            DrawTool.ERASER -> {
                erasing = history[index]
                erasePage = page
                erase(x, y)
            }
            DrawTool.TEXT -> Unit
            else -> active = page to Stroke(strokeTool(), strokeColor(), strokeWidth(), listOf(x, y))
        }
    }

    fun extend(x: Float, y: Float) {
        if (erasing != null) return erase(x, y)
        active = active?.let { (page, stroke) -> page to stroke.copy(points = stroke.points + listOf(x, y)) }
    }

    fun end() {
        erasing?.let { erased ->
            erasing = null
            if (erased != history[index]) commit(erased)
        }
        active?.let { (page, stroke) ->
            active = null
            commit(edit(history[index], page) { it.copy(strokes = it.strokes + stroke) })
        }
    }

    /** Drops the line or erasing in progress (a second finger turned it into a pinch). */
    fun cancel() {
        active = null
        erasing = null
    }

    fun addText(page: Int, x: Float, y: Float, text: String) {
        if (text.isBlank()) return
        commit(edit(history[index], page) { it.copy(texts = it.texts + TextBox(x, y, text, textSize(page))) })
    }

    fun moveText(page: Int, textIndex: Int, x: Float, y: Float) =
        commit(edit(history[index], page) { it.copy(texts = it.texts.mapIndexed { i, box -> if (i == textIndex) box.copy(x = x, y = y) else box }) })

    fun deleteText(page: Int, textIndex: Int) =
        commit(edit(history[index], page) { it.copy(texts = it.texts.filterIndexed { i, _ -> i != textIndex }) })

    /** A new text box's size, a part of the height of [page]: on a line, what it is on an A4 page as wide. */
    private fun textSize(page: Int): Float = lines?.let { sheet -> sheet.lineOf(page)?.let { TEXT_SIZE * A4_ASPECT / sheet.pageAspect(it) } } ?: TEXT_SIZE

    /** Drops the marks on the lines of [sheet]. */
    internal fun clearLines(sheet: LineSheet) = commit(history[index].let { all -> all.copy(pages = all.pages.filter { sheet.lineOf(it.page.toInt()) == null }) })

    fun clearPage(page: Int) = commit(edit(history[index], page) { it.copy(strokes = emptyList(), texts = emptyList()) })

    fun undo() {
        if (canUndo) index--
    }

    fun redo() {
        if (canRedo) index++
    }

    private fun commit(next: Overlay) {
        if (next == history[index]) return
        while (history.size > index + 1) history.removeAt(history.size - 1)
        history += next
        index = history.size - 1
    }

    private fun erase(x: Float, y: Float) {
        val current = erasing ?: return
        val near = lines?.near(erasePage).orEmpty()
        val here = near.firstOrNull { it.page == erasePage }
        var next = current
        if (here == null) {
            next = edit(next, erasePage) { page -> page.copy(strokes = page.strokes.filterNot { touches(it, x, y, 1f) }) }
        } else {
            for (line in near) {
                // The point as that line sees it.
                val at = (y * here.aspect - line.top) / line.aspect
                next = edit(next, line.page) { page -> page.copy(strokes = page.strokes.filterNot { touches(it, x, at, line.aspect) }) }
            }
        }
        erasing = next
    }

    private fun strokeTool() = if (tool == DrawTool.HIGHLIGHTER) Tool.HIGHLIGHTER else Tool.PEN

    private fun strokeColor() = if (tool == DrawTool.HIGHLIGHTER) highlighterColor else penColor

    private fun strokeWidth() = if (tool == DrawTool.HIGHLIGHTER) HIGHLIGHTER_WIDTH else PEN_WIDTH
}

/** [overlay] with page [page] changed by [change]; a page left empty is dropped. */
private fun edit(overlay: Overlay, page: Int, change: (PageOverlay) -> PageOverlay): Overlay {
    val number = page.toUInt()
    val old = overlay.pages.firstOrNull { it.page == number } ?: PageOverlay(number, emptyList(), emptyList())
    val new = change(old)
    val others = overlay.pages.filter { it.page != number }
    val pages = if (new.strokes.isEmpty() && new.texts.isEmpty()) others else (others + new).sortedBy { it.page }
    return overlay.copy(pages = pages)
}

/** Whether the eraser at ([x], [y]) is within its radius of any segment of [stroke]; [tall] stretches what goes down. */
private fun touches(stroke: Stroke, x: Float, y: Float, tall: Float): Boolean {
    val points = stroke.points.chunked(2).filter { it.size == 2 }.map { Offset(it[0], it[1] * tall) }
    if (points.size == 1) return distance(points[0], points[0], x, y * tall) <= ERASER_RADIUS
    return points.zipWithNext().any { (a, b) -> distance(a, b, x, y * tall) <= ERASER_RADIUS }
}

/** The distance from ([x], [y]) to the segment [a]–[b]. */
private fun distance(a: Offset, b: Offset, x: Float, y: Float): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val length = dx * dx + dy * dy
    val t = if (length == 0f) 0f else (((x - a.x) * dx + (y - a.y) * dy) / length).coerceIn(0f, 1f)
    return hypot(x - (a.x + t * dx), y - (a.y + t * dy))
}

/** The first pen (or eraser) touch while fingers are down; null once every pointer is up. */
private suspend fun AwaitPointerEventScope.awaitPen(): PointerInputChange? {
    while (true) {
        val event = awaitPointerEvent()
        event.changes.firstOrNull { it.changedToDown() && (it.type == PointerType.Stylus || it.type == PointerType.Eraser) }?.let { return it }
        if (event.changes.none { it.pressed }) return null
    }
}

/** What the page layer asks the viewer to do with text: add a box at a point, or delete one. */
sealed interface TextRequest {
    data class Add(val page: Int, val x: Float, val y: Float) : TextRequest

    data class Delete(val page: Int, val index: Int) : TextRequest
}

/**
 * The drawings over page [page] ([overlay], tagged `drawings-<page>` while [visible]), and, while [session] is set, the
 * input that draws on it. [routeTouch] decides each touch: a stroke, an erasing, or (not consumed) a page move left to
 * the page area. The Text tool taps to add a box, drags a box to move it, and taps one to delete it. [onStylus] is
 * called on every pen touch. Black marks show in [black], the notes' colour where the page is in the app's colours; on a
 * strip of [lines] a mark may go over the lines beside it.
 */
@Composable
internal fun PageDrawings(
    page: Int,
    overlay: Overlay?,
    session: DrawSession?,
    visible: Boolean,
    stylusSeen: Boolean,
    onStylus: () -> Unit,
    lines: LineSheet? = null,
    black: Color = Color.Black,
    onText: (TextRequest) -> Unit,
) {
    val seen by rememberUpdatedState(stylusSeen)
    val stylus by rememberUpdatedState(onStylus)
    val text by rememberUpdatedState(onText)
    val measurer = rememberTextMeasurer()
    val input = if (session == null) {
        Modifier
    } else {
        Modifier.pointerInput(page, session, lines) {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                // Once a pen has been seen a finger only moves the page, but a resting palm must not keep the pen
                // from drawing: wait, while fingers are down, for a pen to touch.
                val down = if (first.type == PointerType.Touch && seen) awaitPen() ?: return@awaitEachGesture else first
                if (down.type == PointerType.Stylus || down.type == PointerType.Eraser) stylus()
                val pointers = currentEvent.changes.count { it.pressed }
                val route = routeTouch(down.type, seen, pointers, drawing = true)
                if (route == TouchRoute.MOVE_PAGE) return@awaitEachGesture
                session.lines = lines
                val box = Rect(Offset.Zero, size.toSize())
                if (route == TouchRoute.DRAW && session.tool == DrawTool.TEXT) {
                    down.consume()
                    val at = pageFraction(down.position, box)
                    val hit = textAt(session.overlay(), page, down.position, box, measurer)
                    var last = down.position
                    var moved = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        last = change.position
                    }
                    when {
                        hit != null && moved -> {
                            // The box may be gone (Undo during the drag).
                            val start = session.overlay().pages.firstOrNull { it.page == page.toUInt() }?.texts?.getOrNull(hit)
                            val delta = pageFraction(last, box) - at
                            if (start != null) session.moveText(page, hit, start.x + delta.x, start.y + delta.y)
                        }
                        hit != null -> text(TextRequest.Delete(page, hit))
                        !moved -> text(TextRequest.Add(page, at.x, at.y))
                    }
                    return@awaitEachGesture
                }
                val tool = session.tool
                if (route == TouchRoute.ERASE) session.tool = DrawTool.ERASER
                val start = pageFraction(down.position, box)
                session.begin(page, start.x, start.y)
                down.consume()
                while (true) {
                    val event = awaitPointerEvent()
                    if (down.type == PointerType.Touch && event.changes.count { it.pressed } > 1) {
                        // A second finger: a pinch, not a line.
                        session.cancel()
                        break
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: run { session.end(); null } ?: break
                    // While the pen draws, a resting palm moves nothing either.
                    if (down.type == PointerType.Touch) change.consume() else event.changes.forEach { it.consume() }
                    if (!change.pressed) {
                        session.end()
                        break
                    }
                    val point = pageFraction(change.position, box)
                    session.extend(point.x, point.y)
                }
                session.tool = tool
            }
        }
    }
    Box(Modifier.fillMaxSize().testTag("page-$page").then(input)) {
        val marksOn = { number: Int ->
            val drawn = overlay?.pages?.firstOrNull { it.page == number.toUInt() }
            val active = session?.active?.takeIf { it.first == number }?.second
            if (drawn == null && active == null) null else (drawn?.strokes.orEmpty() + listOfNotNull(active)) to drawn?.texts.orEmpty()
        }
        if (visible && lines == null) {
            marksOn(page)?.let { (strokes, texts) ->
                Canvas(Modifier.fillMaxSize().testTag("drawings-$page")) {
                    strokes.forEach { drawStroke(it, black) }
                    texts.forEach { box ->
                        drawText(measurer, box.text, pagePoint(box.x, box.y, Rect(Offset.Zero, size)), textStyle(box, size.height / fontScale / density).copy(color = black))
                    }
                }
            }
        } else if (visible && lines != null) {
            // Each line shows what of the marks near it falls on it, so a mark over several lines stays whole while they
            // scroll in and out.
            val near = remember(lines, page) { lines.near(page) }
            val marks = near.mapNotNull { line -> marksOn(line.page)?.let { line to it } }
            if (marks.isNotEmpty()) {
                val at = lines.lineOf(page)
                Canvas(Modifier.fillMaxSize().testTag("drawings-$page")) {
                    val far = size.width * MARKS_BEYOND
                    clipRect(-far, if (at == 0) -far else 0f, size.width + far, if (at == lines.pageCount - 1) size.height + far else size.height) {
                        for ((line, drawn) in marks) {
                            val height = line.aspect * size.width
                            inset(0f, line.top * size.width, 0f, size.height - line.top * size.width - height) {
                                drawn.first.forEach { drawStroke(it, black) }
                                drawn.second.forEach { box ->
                                    val point = pagePoint(box.x, box.y, Rect(Offset.Zero, size))
                                    val room = Constraints(maxWidth = (size.width - point.x).roundToInt().coerceAtLeast(1))
                                    drawText(measurer.measure(box.text, textStyle(box, size.height / fontScale / density).copy(color = black), constraints = room), topLeft = point)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A text box's style on a page [pageHeightSp] tall: its size is a fraction of the page height. */
private fun textStyle(box: TextBox, pageHeightSp: Float) =
    TextStyle(color = Color.Black, fontSize = TextUnit(box.size * pageHeightSp, TextUnitType.Sp), fontWeight = FontWeight.Medium)

/** The index of the text box on [page] under [point], if any. */
private fun Density.textAt(overlay: Overlay, page: Int, point: Offset, box: Rect, measurer: TextMeasurer): Int? {
    val texts = overlay.pages.firstOrNull { it.page == page.toUInt() }?.texts ?: return null
    return texts.indices.lastOrNull { index ->
        val text = texts[index]
        val style = textStyle(text, box.height / fontScale / density)
        val measured = measurer.measure(text.text, style, density = this)
        Rect(pagePoint(text.x, text.y, box), measured.size.toSize()).inflate(8.dp.toPx()).contains(point)
    }
}

private fun DrawScope.drawStroke(stroke: Stroke, black: Color) {
    val points = stroke.points.chunked(2).filter { it.size == 2 }
    if (points.isEmpty()) return
    val path = Path()
    points.forEachIndexed { i, (x, y) ->
        if (i == 0) path.moveTo(x * size.width, y * size.height) else path.lineTo(x * size.width, y * size.height)
    }
    if (points.size == 1) path.lineTo(points[0][0] * size.width + 0.1f, points[0][1] * size.height)
    drawPath(
        path,
        if (stroke.color == DEFAULT_PEN_COLOR) black else Color(stroke.color.toInt()),
        style = DrawStroke(stroke.width * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/** "Add text": a field, Cancel and Add (disabled while blank). */
@Composable
fun AddTextDialog(onCancel: () -> Unit, onAdd: (String) -> Unit) {
    val c = NotaeTheme.colors
    var text by remember { mutableStateOf("") }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    NotaeDialog(stringResource(R.string.draw_add_text), Modifier.closeOnEscape(onCancel)) {
        Text(stringResource(R.string.draw_add_text), color = c.foreground, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        TextField(text, { text = it }, stringResource(R.string.draw_text), Modifier.focusRequester(field))
        DialogButtons(stringResource(R.string.set_cancel), onCancel, stringResource(R.string.draw_add), { onAdd(text) }, confirmEnabled = text.isNotBlank())
    }
}

/** A yes/no question before a destructive drawing change: [question], Cancel and [confirm]. */
@Composable
fun ConfirmDrawingDialog(question: String, confirm: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val c = NotaeTheme.colors
    ModalSurface(question, onDismiss = onCancel, bottomSheet = false, cardWidth = 480.dp, modifier = Modifier.closeOnEscape(onCancel)) {
        Text(question, color = c.foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        DialogButtons(stringResource(R.string.set_cancel), onCancel, confirm, onConfirm, destructive = true)
    }
}
