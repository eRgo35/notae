package com.c2yz.notae.ui.library

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The refresh pill: a ring, then the download's share, then what came of it, all in one place. */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class PullIndicatorTest {
    @get:Rule
    val compose = createComposeRule()

    private var download by mutableStateOf<Float?>(null)
    private var result by mutableStateOf<PullResult?>(null)

    private object Pulled : PullToRefreshState {
        override val distanceFraction = 1f
        override val isAnimating = false
        override suspend fun animateToThreshold() = Unit
        override suspend fun animateToHidden() = Unit
        override suspend fun snapTo(targetValue: Float) = Unit
    }

    @Test
    fun the_ring_becomes_the_download_and_then_its_result() {
        compose.setContent { NotaeTheme { PullIndicator(Pulled, running = true, download, result) } }
        compose.waitForIdle()

        download = 0.57f
        compose.waitForIdle()
        compose.onNodeWithText("57%").assertIsDisplayed()

        download = null
        result = PullResult.UPDATED
        compose.waitForIdle()
        compose.onNodeWithText("Scores updated").assertIsDisplayed()
        compose.onNodeWithText("57%").assertDoesNotExist()
    }
}
