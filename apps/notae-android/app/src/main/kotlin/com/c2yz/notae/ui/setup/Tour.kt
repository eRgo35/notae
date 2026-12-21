package com.c2yz.notae.ui.setup

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.PILL_MIN_HEIGHT
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.PillShape
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.sets.setDetail
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/** Each card's picture, in order, for tests (the pictures are hidden from TalkBack). */
internal val TOUR_PICTURE_TAGS = listOf("tour-picture-library", "tour-picture-select", "tour-picture-sets", "tour-picture-reading")

/** The tour's cards in order: title, body and the picture drawn under them. */
private enum class TourCard(val title: Int, val body: Int) {
    LIBRARY(R.string.tour_library_title, R.string.tour_library_body),
    SELECT(R.string.tour_select_title, R.string.tour_select_body),
    SETS(R.string.tour_sets_title, R.string.tour_sets_body),
    READING(R.string.tour_reading_title, R.string.tour_reading_body),
}

/**
 * The first-run tour (#164, #189): four cards (the library, selecting several, sets, reading), the same on a phone and
 * a tablet, with One UI's buttons: a flat Skip, the dots and a flat Next › in one bar at the bottom, and on the last card
 * the dots over one full-width Done; both call [onFinish]. There is no Back button: a swipe towards the end, or the
 * system Back, returns a card; the system Back on the first finishes the tour as Skip does, so it never reaches the
 * screen below. A swipe towards the start is Next, but never past the last card. It covers that screen and takes its
 * touches (the shell hides it from TalkBack and focus); the pane is named after the card, so TalkBack announces it
 * opening and each card that comes.
 */
@Composable
fun Tour(onFinish: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val cards = TourCard.entries
    var index by rememberSaveable { mutableIntStateOf(0) }
    val phone = windowWidthClass() == WidthClass.COMPACT
    // A short window (a phone on its side): the words beside the picture, so the card fits above the buttons.
    val short = windowHeightClass() == HeightClass.COMPACT
    val pane = stringResource(cards[index].title)
    val last = index == cards.lastIndex
    // A swipe towards the start of the line reads on: to the left, or to the right in a right-to-left language.
    val forward by rememberUpdatedState(if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f)
    ClaimBack(true)
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        onBackCompleted = { if (index > 0) index-- else onFinish() },
    )
    Column(
        modifier
            .fillMaxSize()
            .background(c.background)
            .semantics { paneTitle = pane }
            .pointerInput(Unit) { detectTapGestures { } }
            .pointerInput(Unit) {
                val far = 48.dp.toPx()
                var dragged = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = {
                        val along = dragged * forward
                        if (along > far && index < cards.lastIndex) index++
                        if (along < -far && index > 0) index--
                    },
                ) { change, amount ->
                    change.consume()
                    dragged += amount
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = if (phone || short) 20.dp else 40.dp)
                .padding(top = if (short) 16.dp else 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedContent(
                index,
                transitionSpec = {
                    // Next brings the card in from the end, a step back from the start.
                    val way = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(NotaeMotion.medium()) { it / 4 * way } + fadeIn(NotaeMotion.medium()))
                        .togetherWith(slideOutHorizontally(NotaeMotion.medium()) { -it / 4 * way } + fadeOut(NotaeMotion.short()))
                },
                label = "tour card",
            ) { shown ->
                if (short) ShortCard(cards[shown]) else Card(cards[shown], phone)
            }
        }
        val edges = Modifier.fillMaxWidth().padding(
            start = if (phone || short) 8.dp else 24.dp,
            end = if (phone || short) 8.dp else 24.dp,
            top = if (short) 4.dp else 12.dp,
            bottom = if (phone || short) 12.dp else 24.dp,
        )
        AnimatedContent(
            last,
            transitionSpec = { fadeIn(NotaeMotion.short()).togetherWith(fadeOut(NotaeMotion.short())) },
            label = "tour buttons",
        ) { end ->
            if (!end) {
                Box(edges) {
                    PillButton(stringResource(R.string.tour_skip), onFinish, Modifier.align(Alignment.CenterStart))
                    Dots(index, cards.size, Modifier.align(Alignment.Center))
                    NextButton({ if (index < cards.lastIndex) index++ }, Modifier.align(Alignment.CenterEnd))
                }
            } else {
                Column(edges.padding(horizontal = if (phone || short) 8.dp else 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Dots(index, cards.size)
                    PillButton(
                        stringResource(R.string.tour_done),
                        onFinish,
                        Modifier.padding(top = if (short) 8.dp else 16.dp).widthIn(max = 560.dp).fillMaxWidth(),
                        primary = true,
                    )
                }
            }
        }
    }
}

/** One UI's flat Next ›: the accent label and a chevron after it, no fill. */
@Composable
private fun NextButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        modifier
            .defaultMinSize(minWidth = PILL_MIN_HEIGHT, minHeight = PILL_MIN_HEIGHT)
            .clip(PillShape)
            .then(if (focused) Modifier.border(BorderStroke(2.dp, c.accent), PillShape) else Modifier)
            .clickable(source, ripple(color = c.accent), role = Role.Button, onClick = onClick)
            .padding(start = 24.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.tour_next), color = c.accentText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.accentText)
    }
}

@Composable
private fun Card(card: TourCard, phone: Boolean) {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(card.title),
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
            color = c.foreground,
            fontSize = if (phone) 28.sp else 32.sp,
            lineHeight = if (phone) 34.sp else 38.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(card.body),
            Modifier.widthIn(max = 520.dp).padding(top = 10.dp, bottom = if (phone) 24.dp else 36.dp),
            color = c.muted,
            fontSize = 16.sp,
            lineHeight = 23.sp,
            textAlign = TextAlign.Center,
        )
        Picture(card, Modifier.widthIn(max = 420.dp).fillMaxWidth().height(if (phone) 200.dp else 280.dp), small = phone)
    }
}

/** A card in a short window: the title and the body beside a smaller picture. */
@Composable
private fun ShortCard(card: TourCard) {
    val c = NotaeTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(card.title),
                Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
                color = c.foreground,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(stringResource(card.body), Modifier.padding(top = 8.dp), color = c.muted, fontSize = 16.sp, lineHeight = 23.sp)
        }
        Picture(card, Modifier.weight(1f).widthIn(max = 360.dp).height(200.dp), small = true)
    }
}

/** Where the tour is: the current card a longer bar, read as "Card 2 of 4". */
@Composable
private fun Dots(index: Int, count: Int, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val position = stringResource(R.string.tour_position, index + 1, count)
    Row(modifier.clearAndSetSemantics { contentDescription = position }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { dot ->
            val width by animateDpAsState(if (dot == index) 22.dp else 8.dp, NotaeMotion.short(), label = "tour dot")
            Box(Modifier.size(width, 8.dp).clip(CircleShape).background(if (dot == index) c.accent else c.muted.copy(alpha = 0.4f)))
        }
    }
}

/** The library's own words in the pictures: a section, a set and its pieces, as a choir's library has them. */
private const val PICTURE_SECTION = "Pieśni"
private const val PICTURE_SET = "Pasterka"
private const val PICTURE_SET_DATE = "2026-12-24"
private val PICTURE_PIECES = listOf(
    "Wśród nocnej ciszy" to "Pieśni · 12",
    "Adeste Fideles" to "Pieśni · 1",
    "Transeamus" to "119 · Schola",
)

/**
 * A small copy of the screen the card tells of (#189), in the app's own words, for the eye only: TalkBack reads the title
 * and the body. [small] on a phone: fewer thumbnails, so the words keep their size.
 */
@Composable
private fun Picture(card: TourCard, modifier: Modifier, small: Boolean) {
    val c = NotaeTheme.colors
    Box(
        modifier.testTag(TOUR_PICTURE_TAGS[card.ordinal]).clearAndSetSemantics { }.clip(RoundedCornerShape(28.dp)).background(c.card)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        when (card) {
            TourCard.LIBRARY -> LibraryPicture()
            TourCard.SELECT -> SelectPicture(small)
            TourCard.SETS -> SetsPicture()
            TourCard.READING -> ReadingPicture()
        }
    }
}

/** The library: the large title with its count, search and ⋮ in the bar, the filters, a section and its thumbnails, the ⋮ menu open. */
@Composable
private fun LibraryPicture() {
    val c = NotaeTheme.colors
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Line(stringResource(R.string.section_all), 18.sp, c.foreground, FontWeight.SemiBold)
                    Line(pluralStringResource(R.plurals.library_scores, 223, 223), 11.sp, c.muted)
                }
                Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), tint = c.foreground)
                Icon(painterResource(R.drawable.ic_more_vertical), null, Modifier.padding(start = 10.dp).size(18.dp), tint = c.foreground)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(stringResource(R.string.all_sections))
                Chip(stringResource(R.string.all_composers))
                Chip(stringResource(R.string.sort_number))
            }
            Line(PICTURE_SECTION, 11.sp, c.accentText, FontWeight.SemiBold)
            Thumbs(rows = 1) { }
        }
        // The ⋮ menu, open under its button: text only, as One UI draws it, the layout chosen at the end of its row.
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 22.dp).width(150.dp)
                .shadow(8.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(c.dialog)
                .padding(vertical = 4.dp),
        ) {
            MenuLine(stringResource(R.string.selection_select))
            MenuLine(stringResource(R.string.library_layout), stringResource(R.string.layout_relaxed))
            MenuLine(stringResource(R.string.screen_settings))
        }
    }
}

/** Selecting: "2 selected", All, the check circles on the thumbnails and the Favorite · Add to set · Share · Details bar. */
@Composable
private fun SelectPicture(small: Boolean) {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Line(pluralStringResource(R.plurals.selection_count, 2, 2), 18.sp, c.foreground, FontWeight.SemiBold)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Check(on = false)
            Line(stringResource(R.string.selection_all), 9.sp, c.foreground)
        }
        Thumbs(rows = if (small) 1 else 2) { i ->
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { Check(on = i == 0 || i == 2) }
        }
        Row(Modifier.fillMaxWidth()) {
            BarAction(stringResource(R.string.selection_favorite), R.drawable.ic_star)
            BarAction(stringResource(R.string.selection_add_to_set), R.drawable.ic_folder)
            BarAction(stringResource(R.string.selection_share), R.drawable.ic_share)
            // One score's details only: with two picked it waits, as on the real bar.
            BarAction(stringResource(R.string.selection_details), R.drawable.ic_info, enabled = false)
        }
    }
}

/** An open set: its name, its date and count, and its pieces numbered in order. */
@Composable
private fun SetsPicture() {
    val c = NotaeTheme.colors
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column {
            Line(PICTURE_SET, 18.sp, c.foreground, FontWeight.SemiBold)
            Line(setDetail(PICTURE_SET_DATE, PICTURE_PIECES.size.toUInt(), 0u), 11.sp, c.muted)
        }
        PICTURE_PIECES.forEachIndexed { i, (title, detail) ->
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(c.accentSoft), Alignment.Center) {
                    Text("${i + 1}", color = c.onAccentSoft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Line(title, 13.sp, c.foreground, FontWeight.Medium)
                    Line(detail, 10.sp, c.muted)
                }
                Page(Modifier.fillMaxHeight().aspectRatio(0.75f))
            }
        }
    }
}

/** Reading: no chevrons (the viewer has none), the page's tap edges marked, a staff picked out as Widok nut shows it, and the page counter. */
@Composable
private fun ReadingPicture() {
    val c = NotaeTheme.colors
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TapEdge(touched = false)
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                Page(Modifier.fillMaxHeight().aspectRatio(0.75f), highlight = 1)
            }
            TapEdge(touched = true)
        }
        Line(stringResource(R.string.viewer_page_of, 2, 4), 10.sp, c.muted, modifier = Modifier.align(Alignment.TopEnd))
    }
}

/** A strip of the page's edge that turns it: dashed in the accent, with a finger's touch on the [touched] one. */
@Composable
private fun RowScope.TapEdge(touched: Boolean) {
    val c = NotaeTheme.colors
    Box(
        Modifier.weight(0.3f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(c.accentSoft.copy(alpha = 0.6f)).drawBehind {
            val stroke = 1.5.dp.toPx()
            drawRoundRect(
                c.accent,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
            )
        },
        Alignment.Center,
    ) {
        if (touched) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.25f)).border(2.dp, c.accent, CircleShape))
        }
    }
}

/** One line of a picture's words, never wrapped. */
@Composable
private fun Line(text: String, size: TextUnit, color: Color, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier) {
    Text(text, modifier, color = color, fontSize = size, lineHeight = size * 1.25f, fontWeight = weight, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
}

/** A filter chip of the library's row: its value and a chevron. */
@Composable
private fun Chip(text: String) {
    val c = NotaeTheme.colors
    Row(
        Modifier.clip(CircleShape).background(c.background).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Line(text, 10.sp, c.foreground)
        Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(10.dp), tint = c.foreground)
    }
}

/** A row of the ⋮ menu, its [value] at the end in the accent colour. */
@Composable
private fun MenuLine(label: String, value: String? = null) {
    val c = NotaeTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Line(label, 11.sp, c.foreground, modifier = Modifier.weight(1f))
        if (value != null) Line(value, 10.sp, c.accentText)
    }
}

/** An action of the selection bar: its icon over its label. */
@Composable
private fun RowScope.BarAction(label: String, icon: Int, enabled: Boolean = true) {
    val c = NotaeTheme.colors
    val ink = if (enabled) c.foreground else c.muted
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = ink)
        Line(label, 8.sp, ink)
    }
}

/** Thumbnails three to a row, [content] drawn over each. */
@Composable
private fun ColumnScope.Thumbs(rows: Int, content: @Composable BoxScope.(Int) -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(rows) { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) { column ->
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        Page(Modifier.fillMaxSize())
                        content(row * 3 + column)
                    }
                }
            }
        }
    }
}

/** A page of music: paper with a few staves; [highlight] marks one, as Widok nut (Line by line) does. */
@Composable
private fun Page(modifier: Modifier, highlight: Int? = null) {
    val c = NotaeTheme.colors
    Column(
        modifier.clip(RoundedCornerShape(6.dp)).background(c.paper).border(1.dp, c.paperEdge, RoundedCornerShape(6.dp)).padding(6.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        repeat(4) { staff ->
            val on = staff == highlight
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).background(if (on) c.accentSoft else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, c.accent, RoundedCornerShape(3.dp)) else Modifier).padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                repeat(3) { Box(Modifier.fillMaxWidth().height(1.dp).background(if (on) c.accent else c.muted.copy(alpha = 0.5f))) }
            }
        }
    }
}

@Composable
private fun Check(on: Boolean) {
    val c = NotaeTheme.colors
    Box(
        Modifier.size(16.dp).clip(CircleShape).background(if (on) c.accent else Color.Transparent).border(1.5.dp, if (on) c.accent else c.muted, CircleShape),
        Alignment.Center,
    ) {
        if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(11.dp), tint = c.onAccent)
    }
}
