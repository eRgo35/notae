package com.c2yz.notae.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot as StateSnapshot
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.c2yz.notae.ui.theme.Tokens
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.c2yz.notae.core.Edited
import com.c2yz.notae.core.LibraryLayout
import com.c2yz.notae.core.LibrarySection
import com.c2yz.notae.core.LibraryView
import com.c2yz.notae.core.SetCard
import com.c2yz.notae.core.SetEntry
import com.c2yz.notae.core.Snapshot
import com.c2yz.notae.ui.library.Fixture
import com.c2yz.notae.ui.library.GRID_TAG
import com.c2yz.notae.ui.library.LIST_TAG
import com.c2yz.notae.ui.library.LibraryScreen
import com.c2yz.notae.ui.library.REORDER_TAG
import com.c2yz.notae.ui.search.SearchScreen
import com.c2yz.notae.ui.settings.AboutInfo
import com.c2yz.notae.ui.settings.LicensesScreen
import com.c2yz.notae.ui.settings.SettingsScreen
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.hasContentDescription
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The thumb's way to the end of every list that has a [Scrollbar], and back up from it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class ScrollbarTest {
    @get:Rule
    val compose = createComposeRule()

    private var shown by mutableStateOf<Pair<Any, @Composable () -> Unit>?>(null)

    private fun show(name: Any, content: @Composable () -> Unit) {
        if (shown == null) compose.setContent { NotaeTheme { shown?.let { (name, content) -> key(name) { content() } } } }
        shown = name to content
        compose.waitForIdle()
    }

    private val thumb get() = compose.onNodeWithContentDescription("Scroll position")

    private fun scroll(area: SemanticsMatcher) =
        compose.onNode(area).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() to it.maxValue() }

    /** Wakes the scrollbar of [area] with a short scroll, then drags its thumb past the window's foot in so many [moves], still down. */
    private fun dragToTheEnd(area: SemanticsMatcher, moves: Int) {
        compose.onNode(area).performTouchInput { swipe(center, center - Offset(0f, 60.dp.toPx()), 1_000) }
        thumb.performTouchInput { down(center) }
        repeat(moves) { thumb.performTouchInput { moveBy(Offset(0f, 1000.dp.toPx() / moves)) } }
        compose.waitForIdle()
    }

    /** A slow drag and one fast one reach the end; from there the thumb goes back up without moving the list down again. */
    private fun assertReachesTheEnd(name: String, area: SemanticsMatcher, last: SemanticsMatcher? = null, content: @Composable () -> Unit) {
        for (moves in listOf(10, 1)) {
            show(name to moves, content)
            dragToTheEnd(area, moves)
            val (value, max) = scroll(area)
            assertEquals("$name, $moves moves: at the end", max, value, 0.5f)
            if (last != null) {
                val item = compose.onNode(last).getUnclippedBoundsInRoot()
                val window = compose.onNode(area).getBoundsInRoot()
                assertTrue("$name, $moves moves: $item in $window", item.top >= window.top && item.bottom <= window.bottom)
            }
            val values = List(30) {
                thumb.performTouchInput { moveBy(Offset(0f, -4.dp.toPx())) }
                compose.waitForIdle()
                scroll(area).first
            }
            val steps = (listOf(value) + values).zipWithNext { from, to -> from - to }
            assertTrue("$name, $moves moves: only up: $value, $values", steps.all { it >= 0f } && values.last() < value)
            // An item is 500 here: never more than a row of five (a tablet's landscape grid) and a heading at once.
            if (last != null) assertTrue("$name, $moves moves: no jump: $value, $values", steps.all { it <= 6 * 500f })
            thumb.performTouchInput { up() }
        }
    }

    private fun library(sizes: List<Int>, headings: Boolean): Snapshot = Fixture.library().copy(
        rows = sizes.flatMapIndexed { section, size -> List(size) { (section + 1) * 100 + it } }
            .mapIndexed { index, number -> Fixture.row(index, "Title $number").copy(number = "$number") },
        libraryLayout = LibraryLayout(1u, sizes.mapIndexed { i, _ -> LibrarySection((i * 100 + 100).toUInt(), (i * 100 + 199).toUInt(), "Dział ${i + 1}") }).takeIf { headings },
    )

    private fun Snapshot.withView(view: LibraryView) = copy(layout = layout.copy(libraryView = view))

    private fun moreActions(title: String) = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("More actions for $title"))

    /** A score's own target, named after its title (", Favorite" may follow): outside a set a tablet's tiles have no ⋮. */
    private fun score(title: String) = SemanticsMatcher("score $title") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == title || it.startsWith("$title, ") } == true
    }

    private fun library(view: LibraryView, tag: String) {
        // Full rows of four in the grid, and short last rows.
        for (sizes in listOf(listOf(12, 12, 12, 12, 12), listOf(13, 11, 14, 10, 13), listOf(5, 5, 5, 5, 5))) {
            for (headings in listOf(true, false)) {
                val snapshot = library(sizes, headings).withView(view)
                assertReachesTheEnd("$view $sizes headings=$headings", hasTestTag(tag), score("Title ${500 + sizes.last() - 1}")) { LibraryScreen(snapshot, {}) }
            }
        }
    }

    @Test
    fun theLibraryGridsThumbReachesTheLastScore() = library(LibraryView.GRID, GRID_TAG)

    @Test
    fun theLibraryListsThumbReachesTheLastScore() = library(LibraryView.LIST, LIST_TAG)

    @Test
    fun aSetsAndTheSetCardsThumbsReachTheEnd() {
        val rows = List(41) { Fixture.row(it, "Title $it").copy(itemId = "item-$it", selectionId = "item-$it", position = (it + 1).toUInt()) }
        val set = Fixture.palmSunday().copy(rows = rows, setEntries = rows.map { SetEntry.Piece(it) })
        val sets = Fixture.sets().copy(setCards = List(41) { SetCard("set-$it", "Set $it", null, 0u, 0u, 0u, Edited.Today, emptyList(), hasDrawings = false) })
        val list = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        for (view in listOf(LibraryView.GRID, LibraryView.LIST)) {
            assertReachesTheEnd("set $view", hasTestTag(if (view == LibraryView.GRID) GRID_TAG else LIST_TAG), moreActions("Title 40")) { LibraryScreen(set.withView(view), {}) }
            assertReachesTheEnd("sets $view", list, moreActions("Set 40")) { LibraryScreen(sets.withView(view), {}) }
        }
        assertReachesTheEnd("reorder", hasTestTag(REORDER_TAG)) { LibraryScreen(set.copy(reordering = true), {}) }
    }

    @Test
    fun theSearchResultsThumbReachesTheEnd() {
        val snapshot = library(listOf(41), headings = true).let { it.copy(search = it.search.copy(query = "title")) }
        assertReachesTheEnd("search", hasScrollToIndexAction()) { SearchScreen(snapshot, {}, voiceAvailable = false) }
    }

    /** Few and tall items, the last of them taller than a phone on its side. */
    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi", fontScale = 1.3f)
    fun theSettingsAndLicensesThumbsReachTheEnd() {
        assertReachesTheEnd("settings", hasScrollToIndexAction()) { SettingsScreen(Fixture.library(), {}, AboutInfo("1.0", "abc")) }
        assertReachesTheEnd("licenses", hasScrollToIndexAction()) { LicensesScreen({}) }
    }

    /** Whether the thumb is drawn: its line, 4 to 8 dp from the track's end, differs from the track's empty start. */
    private fun thumbDrawn(): Boolean {
        val pixels = thumb.captureToImage().toPixelMap()
        val line = pixels.width - with(compose.density) { 6.dp.roundToPx() }
        val y = pixels.height / 2
        return pixels[line, y] != pixels[0, y]
    }

    @Test
    fun scrollbar_hides_after_idle() {
        var scrolling by mutableStateOf(true)
        compose.setContent { NotaeTheme { Scrollbar(0, 10, 50, scrolling, { _, _ -> }) } }
        compose.waitForIdle()
        assertTrue("shown while scrolling", thumbDrawn())
        compose.mainClock.autoAdvance = false
        scrolling = false
        StateSnapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(800)
        assertTrue("still shown just after", thumbDrawn())
        // About a second, then the fade.
        compose.mainClock.advanceTimeBy(200 + Tokens.motionShortMillis.toLong() + 100)
        assertFalse("hidden a second after", thumbDrawn())
    }

    @Test
    fun the_thumb_follows_a_scroll_within_an_item() {
        var scrolled by mutableStateOf(0f)
        compose.setContent { NotaeTheme { Scrollbar(0, 2, 4, scrolling = true, { _, _ -> }, scrolled = { scrolled }) } }
        val top = thumb.getBoundsInRoot().top
        scrolled = 0.5f
        compose.waitForIdle()
        assertTrue("moved from $top", thumb.getBoundsInRoot().top > top)
    }

    /**
     * On a phone every scrollbar's thumb (the track's last 4 to 8 dp) sits in the 12 dp margin past the content's end:
     * the set's rows end 12 dp before the window's edge, the library's and the sets' cards 12 dp before their pane's.
     */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun scrollbar_inside_content_padding() {
        val rows = List(41) { Fixture.row(it, "Title $it").copy(itemId = "item-$it", selectionId = "item-$it", position = (it + 1).toUInt()) }
        val set = Fixture.palmSunday().copy(rows = rows, setEntries = rows.map { SetEntry.Piece(it) })
        val library = Fixture.library().copy(rows = rows.map { it.copy(itemId = null) })
        val sets = Fixture.sets().copy(setCards = List(41) { SetCard("set-$it", "Set $it", null, 0u, 0u, 0u, Edited.Today, emptyList(), hasDrawings = false) })
        val list = hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        val cases: List<Triple<String, SemanticsMatcher, @Composable () -> Unit>> = listOf(
            Triple("set", hasTestTag(REORDER_TAG)) { LibraryScreen(set, {}) },
            Triple("library grid", hasTestTag(GRID_TAG)) { LibraryScreen(library.withView(LibraryView.GRID), {}) },
            Triple("library list", hasTestTag(LIST_TAG)) { LibraryScreen(library.withView(LibraryView.LIST), {}) },
            Triple("sets grid", list) { LibraryScreen(sets.withView(LibraryView.GRID), {}) },
            Triple("sets list", list) { LibraryScreen(sets.withView(LibraryView.LIST), {}) },
        )
        for ((name, area, content) in cases) {
            show(name, content)
            val window = compose.onRoot().getBoundsInRoot()
            val items = compose.onNode(area).getBoundsInRoot()
            // The content's end: the furthest of its cards, rows and buttons.
            val end = compose.onAllNodes(hasClickAction() and hasAnyAncestor(area)).fetchSemanticsNodes()
                .maxOf { node -> with(node.layoutInfo.density) { node.boundsInRoot.right.toDp() } }
            val track = thumb.getBoundsInRoot()
            assertEquals("$name: content ends 12 dp before the track's end", 12f, (track.right - end).value, 0.5f)
            assertTrue("$name: $track inside $window", track.right <= window.right)
            assertTrue("$name: thumb $track below the content's top $items", track.top >= items.top - 0.5.dp)
        }
    }

    /** TalkBack's thumb is the thin line's margin, not the 48 dp track, so touch exploration finds the rows' ⋮ under it. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun the_thumbs_node_stays_clear_of_the_rows_buttons() {
        val rows = List(41) { Fixture.row(it, "Title $it").copy(itemId = "item-$it", selectionId = "item-$it", position = (it + 1).toUInt()) }
        val set = Fixture.palmSunday().copy(rows = rows, setEntries = rows.map { SetEntry.Piece(it) })
        show("set") { LibraryScreen(set, {}) }

        val track = thumb.getBoundsInRoot()
        assertTrue("the thumb's node is ${track.right - track.left} wide", track.right - track.left <= 12.dp)
        val more = compose.onAllNodes(hasContentDescription("More actions", substring = true)).fetchSemanticsNodes()
            .maxOf { node -> with(node.layoutInfo.density) { node.boundsInRoot.right.toDp() } }
        assertTrue("the ⋮ end at $more, the thumb starts at ${track.left}", track.left >= more - 0.5.dp)
    }

    /**
     * A tablet's portrait grid of 223 scores under 13 headings far shorter than its rows of cards, ten of them over a short row each (#209): scrolled by
     * exact pixels, the thumb stands where the grid does, top to end, as long as the window is to the content, and in
     * its own lane at the card's edge, clear of the last column.
     */
    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun aSectionedGridsThumbFollowsItsScroll() {
        val snapshot = library(listOf(1, 2, 1, 3, 1, 2, 1, 1, 2, 1, 50, 60, 98), headings = true).withView(LibraryView.GRID)
        show("sectioned grid") { LibraryScreen(snapshot, {}) }
        val grid = compose.onNodeWithTag(GRID_TAG)
        val step = with(compose.density) { 150.dp.toPx() }
        val scrollBy = { px: Float ->
            grid.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }
            compose.waitForIdle()
        }
        val atEnd = { scroll(hasTestTag(GRID_TAG)).let { (value, max) -> value >= max } }
        val heightOf = { grid.getBoundsInRoot().let { it.bottom - it.top }.value }
        // On a tablet the large title folds first (#202): scroll until the window stops growing, and measure from there.
        val unfolded = heightOf()
        var base = 0
        do {
            val before = heightOf()
            scrollBy(step)
            base++
        } while (heightOf() != before)
        val window = grid.getBoundsInRoot()
        val height = (window.bottom - window.top).value
        val folded = height - unfolded
        val thumbAt = {
            val track = thumb.getBoundsInRoot()
            (track.top - window.top).value to (track.bottom - track.top).value
        }
        val start = thumbAt().first
        // The rest of the scroll in exact steps; the last is cut short at the end.
        var steps = 0
        while (!atEnd()) {
            scrollBy(step)
            steps++
        }
        val (endTop, length) = thumbAt()
        // Back to the top, where the steps are whole, then the same steps down again: the same place, to the pixel.
        repeat(steps + base + 1) { scrollBy(-step) }
        repeat(base) { scrollBy(step) }
        val (top, _) = thumbAt()
        assertEquals("back where it started", start, top, 1f)
        val travel = endTop - top
        // How much of the content the window shows, from the steps the grid itself scrolled (less those the title took): the
        // thumb is as long, or 48 dp.
        val max = with(compose.density) { ((steps + base) * step).toDp() }.value - folded
        assertTrue("the thumb is $length dp long, the window $height, the content about ${height + max}", length >= 48f && length <= maxOf(48f, height / (height + max) * height * 1.25f))
        val points = mutableListOf<Pair<Float, Float>>()
        for (k in 1 until steps) {
            scrollBy(step)
            val fraction = k.toFloat() / steps
            val (at, _) = thumbAt()
            points += fraction to (at - top) / travel
        }
        // The last step is cut short, so a whole one may be up to one step past the true fraction.
        val slack = 0.03f + 1f / steps
        val off = points.filter { (fraction, thumb) -> thumb < fraction - 0.03f || thumb > fraction + slack }
        assertTrue("the thumb follows the scroll within a few %: off at ${off.map { "%.2f→%.2f".format(it.first, it.second) }}", off.isEmpty())
        assertTrue("the thumb only goes down: $points", points.zipWithNext().all { (a, b) -> b.second >= a.second })
        // The lane: right of the last column's cards, inside the card holding the grid.
        val cards = compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(GRID_TAG))).fetchSemanticsNodes()
            .maxOf { node -> with(node.layoutInfo.density) { node.boundsInRoot.right.toDp() } }
        val lane = thumb.getBoundsInRoot()
        assertTrue("the thumb $lane starts after the last column at $cards", lane.left >= cards)
        assertTrue("the thumb $lane ends inside the grid's card $window", lane.right <= window.right)
    }

    /** A flung grid's thumb goes down frame by frame, never back up for a frame as a row leaves the top (#209). */
    @Test
    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    fun aFlungGridsThumbNeverStepsBack() {
        val snapshot = library(listOf(30, 7, 25, 3, 40, 12, 33, 18, 5, 50), headings = true).withView(LibraryView.GRID)
        show("fling") { LibraryScreen(snapshot, {}) }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(GRID_TAG).performTouchInput { swipeUp(bottom - 100f, top + 100f, 120) }
        val tops = List(90) {
            compose.mainClock.advanceTimeByFrame()
            thumb.getBoundsInRoot().top.value
        }
        val back = tops.withIndex().zipWithNext().filter { (a, b) -> b.value < a.value - 0.5f }.map { (a, b) -> "frame ${a.index}: ${a.value} to ${b.value}" }
        assertTrue("the thumb stepped back: $back", back.isEmpty())
        assertTrue("the thumb moved: $tops", tops.last() > tops.first() + 50f)
    }

    /** A scan adds rows while the thumb is held: 50 become 1000. */
    @Test
    fun aDragCoversTheRowsThatArriveDuringIt() {
        var total by mutableStateOf(50)
        var first by mutableStateOf(0)
        compose.setContent { NotaeTheme { Scrollbar(first, 10, total, scrolling = true, { item, _ -> first = item }) } }
        val move = { dp: Int ->
            thumb.performTouchInput { moveBy(Offset(0f, dp.dp.toPx())) }
            compose.waitForIdle()
        }
        thumb.performTouchInput { down(center) }
        move(100)
        total = 1000
        compose.waitForIdle()
        // The track is 800 dp: half of its travel is about half of the 990 rows to scroll, not of the first 40.
        move(276)
        assertEquals(495f, first.toFloat(), 40f)
    }
}
