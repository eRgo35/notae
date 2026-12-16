package com.c2yz.notae.ui.setup

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.ui.platform.testTag
import com.c2yz.notae.R
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.HeightClass
import com.c2yz.notae.ui.components.PillButton
import com.c2yz.notae.ui.components.WidthClass
import com.c2yz.notae.ui.components.windowHeightClass
import com.c2yz.notae.ui.components.windowWidthClass
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme

/** The card's picture, for tests (it is hidden from TalkBack). */
internal const val TOUR_PICTURE_TAG = "tour-picture"

/** The tour's cards in order: title, body and the picture drawn above the dots. */
private enum class TourCard(val title: Int, val body: Int) {
    LIBRARY(R.string.tour_library_title, R.string.tour_library_body),
    SELECT(R.string.tour_select_title, R.string.tour_select_body),
    SETS(R.string.tour_sets_title, R.string.tour_sets_body),
    READING(R.string.tour_reading_title, R.string.tour_reading_body),
}

/**
 * The first-run tour (#164): four cards (the library, press and hold to select, sets, reading), the same on a phone and
 * a tablet. Skip on every card and Done on the last call [onFinish]; Back returns a card (none before the first). The
 * system Back returns a card too, and on the first it finishes the tour as Skip does, so it never reaches the screen
 * below. It covers that screen and takes its touches (the shell hides it from TalkBack and focus); the pane is named
 * after the card, so TalkBack announces it opening and each card that comes.
 */
@Composable
fun Tour(onFinish: () -> Unit, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val cards = TourCard.entries
    var index by rememberSaveable { mutableIntStateOf(0) }
    val phone = windowWidthClass() == WidthClass.COMPACT
    // A short window (a phone on its side): the words beside the picture, so the card and its dots fit above the buttons.
    val short = windowHeightClass() == HeightClass.COMPACT
    val pane = stringResource(cards[index].title)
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
            .pointerInput(Unit) { detectTapGestures { } },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = if (phone) 8.dp else 24.dp), horizontalArrangement = Arrangement.End) {
            PillButton(stringResource(R.string.tour_skip), onFinish)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = if (phone || short) 20.dp else 40.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedContent(
                index,
                transitionSpec = {
                    // Next brings the card in from the end, Back from the start.
                    val way = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(NotaeMotion.medium()) { it / 4 * way } + fadeIn(NotaeMotion.medium()))
                        .togetherWith(slideOutHorizontally(NotaeMotion.medium()) { -it / 4 * way } + fadeOut(NotaeMotion.short()))
                },
                label = "tour card",
            ) { shown ->
                if (short) ShortCard(cards[shown]) else Card(cards[shown], phone)
            }
            Dots(index, cards.size, Modifier.padding(top = if (short) 16.dp else if (phone) 24.dp else 40.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(start = if (phone) 16.dp else 40.dp, end = if (phone) 16.dp else 40.dp, top = if (short) 4.dp else 12.dp, bottom = if (phone || short) 16.dp else 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PillButton(stringResource(R.string.tour_back), { if (index > 0) index-- }, tonal = true, enabled = index > 0)
            val last = index == cards.lastIndex
            PillButton(stringResource(if (last) R.string.tour_done else R.string.tour_next), { if (!last) index++ else onFinish() }, primary = true)
        }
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
        Picture(card, Modifier.widthIn(max = 420.dp).fillMaxWidth().height(if (phone) 190.dp else 280.dp))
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
        Picture(card, Modifier.weight(1f).widthIn(max = 360.dp).height(150.dp))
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

/** A drawing of what the card tells, for the eye only: TalkBack reads the title and the body. */
@Composable
private fun Picture(card: TourCard, modifier: Modifier) {
    val c = NotaeTheme.colors
    Column(
        modifier.testTag(TOUR_PICTURE_TAG).clearAndSetSemantics { }.clip(RoundedCornerShape(28.dp)).background(c.card).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (card) {
            TourCard.LIBRARY -> {
                Row(
                    Modifier.fillMaxWidth().height(36.dp).clip(CircleShape).background(c.field).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_search), null, Modifier.size(18.dp), tint = c.muted)
                    Bar(Modifier.padding(start = 10.dp).width(96.dp), c.muted.copy(alpha = 0.4f))
                }
                Thumbs { }
            }
            TourCard.SELECT -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Check(on = true)
                    Bar(Modifier.padding(start = 10.dp).width(80.dp), c.foreground.copy(alpha = 0.7f))
                }
                Thumbs { i ->
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(6.dp)) { Check(on = i == 0 || i == 4) }
                        if (i == 4) {
                            // The finger pressing and holding.
                            Box(
                                Modifier.align(Alignment.Center).size(48.dp).clip(CircleShape)
                                    .background(c.accent.copy(alpha = 0.25f)).border(2.dp, c.accent, CircleShape),
                            )
                        }
                    }
                }
            }
            TourCard.SETS -> repeat(3) { i ->
                Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(c.accentSoft), Alignment.Center) {
                        Text("${i + 1}", color = c.onAccentSoft, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Bar(Modifier.fillMaxWidth(0.7f), c.foreground.copy(alpha = 0.7f))
                        Bar(Modifier.fillMaxWidth(0.4f), c.muted.copy(alpha = 0.4f))
                    }
                    Page(Modifier.fillMaxHeight().aspectRatio(0.75f))
                }
            }
            TourCard.READING -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Edge(R.drawable.ic_chevron_left)
                Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                    Page(Modifier.fillMaxHeight().aspectRatio(0.75f), highlight = 1)
                }
                Edge(R.drawable.ic_chevron_right)
            }
        }
    }
}

/** Six pages in three columns, [content] drawn over each. */
@Composable
private fun ColumnScope.Thumbs(content: @Composable (Int) -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(2) { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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

/** A page of music: paper with a few staves; [highlight] marks one, as Line by line does. */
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
                Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).background(if (on) c.accentSoft else Color.Transparent).padding(vertical = 2.dp),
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
        Modifier.size(20.dp).clip(CircleShape).background(if (on) c.accent else c.paper).border(1.5.dp, if (on) c.accent else c.muted, CircleShape),
        Alignment.Center,
    ) {
        if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = c.onAccent)
    }
}

@Composable
private fun RowScope.Edge(icon: Int) {
    val c = NotaeTheme.colors
    Box(Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(c.accentSoft), Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = c.onAccentSoft)
    }
}

@Composable
private fun Bar(modifier: Modifier, color: Color) {
    Box(modifier.height(8.dp).clip(CircleShape).background(color))
}
