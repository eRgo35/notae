package com.c2yz.notae.ui.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.c2yz.notae.R
import com.c2yz.notae.platform.LinkResult
import com.c2yz.notae.platform.LinkStatus
import com.c2yz.notae.ui.components.PillShape
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.NotaeTheme
import kotlin.math.roundToInt

/** The refresh indicator, for tests. */
internal const val PULL_TAG = "pull indicator"

/** How long the refresh says what came of it before it leaves. */
internal const val PULL_RESULT_MS = 1_800L

/** How long the pill takes to leave, at most. */
internal const val PULL_LEAVES_MS = 400L

private val PILL_HEIGHT = 40.dp

/** How far down the pill stands while it works. */
private val PILL_REACH = 72.dp

/** What a refresh came to, for the words and the glyph at its end. */
internal enum class PullResult(val text: Int, val icon: Int) {
    UP_TO_DATE(R.string.pull_up_to_date, R.drawable.ic_check),
    UPDATED(R.string.pull_updated, R.drawable.ic_check),
    OFFLINE(R.string.pull_offline, R.drawable.ic_warning),
    FAILED(R.string.pull_failed, R.drawable.ic_warning),
    LATER(R.string.pull_later, R.drawable.ic_warning),
}

/** What the refresh came to; a library without a link was only scanned and synced. */
internal fun pullResult(link: LinkStatus?): PullResult = when (link?.result) {
    LinkResult.UPDATED, LinkResult.WAITING -> PullResult.UPDATED
    LinkResult.OFFLINE -> PullResult.OFFLINE
    LinkResult.FAILED -> PullResult.FAILED
    LinkResult.LATER -> PullResult.LATER
    LinkResult.UP_TO_DATE, LinkResult.CHECKING, null -> PullResult.UP_TO_DATE
}

/** How much of the new scores is here, or null while nothing downloads or the server did not say how much there is. */
internal fun downloaded(link: LinkStatus?): Float? =
    link?.takeIf { it.result == LinkResult.CHECKING && it.read > 0 && it.total > 0 }?.let { (it.read.toFloat() / it.total).coerceIn(0f, 1f) }

/**
 * Pull to refresh, one pill from start to end: a ring that fills as the finger pulls and turns while the refresh
 * runs; when new scores download, the same ring fills with them and their percentage stands beside it; and at the end
 * a glyph and words say what came of it ([result]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullIndicator(state: PullToRefreshState, running: Boolean, download: Float?, result: PullResult?, modifier: Modifier = Modifier) {
    val c = NotaeTheme.colors
    val share by animateFloatAsState(download ?: 0f, NotaeMotion.medium(), label = "download")
    Box(
        // Above the list's top the pill is out of sight.
        modifier.drawWithContent { clipRect(left = -size.width, top = 0f, right = size.width * 2, bottom = size.height + PILL_REACH.toPx() * 2) { this@drawWithContent.drawContent() } },
    ) {
        if (!running && state.distanceFraction <= 0f) return@Box
        Box(
            Modifier
                .testTag(PULL_TAG)
                .offset { IntOffset(0, (PILL_REACH.toPx() * state.distanceFraction - PILL_HEIGHT.toPx() - 8.dp.toPx()).roundToInt()) }
                .shadow(6.dp, PillShape)
                .background(c.dialog, PillShape)
                .height(PILL_HEIGHT),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                result to (download != null),
                transitionSpec = {
                    fadeIn(NotaeMotion.medium()).togetherWith(fadeOut(NotaeMotion.short())).using(SizeTransform(clip = false) { _, _ -> NotaeMotion.medium() })
                },
                contentAlignment = Alignment.Center,
                label = "refresh",
            ) { (done, downloading) ->
                Row(
                    Modifier.padding(horizontal = if (done == null && !downloading) 8.dp else 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val words = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    when {
                        done != null -> {
                            Icon(painterResource(done.icon), null, Modifier.size(20.dp), tint = c.accentText)
                            Text(stringResource(done.text), words, color = c.foreground, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        downloading -> {
                            CircularProgressIndicator({ share }, Modifier.size(24.dp), color = c.accentText, trackColor = c.divider, strokeWidth = 3.dp, gapSize = 0.dp)
                            Text(stringResource(R.string.pull_percent, (share * 100).roundToInt()), color = c.foreground, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        running -> CircularProgressIndicator(Modifier.size(24.dp), color = c.accentText, strokeWidth = 3.dp)
                        else -> CircularProgressIndicator(
                            { state.distanceFraction.coerceIn(0f, 1f) },
                            Modifier.size(24.dp).alpha(state.distanceFraction.coerceIn(0.3f, 1f)),
                            color = c.accentText,
                            trackColor = c.dialog,
                            strokeWidth = 3.dp,
                        )
                    }
                }
            }
        }
    }
}
