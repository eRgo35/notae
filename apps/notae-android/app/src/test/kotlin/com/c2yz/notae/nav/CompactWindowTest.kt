package com.c2yz.notae.nav

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.c2yz.notae.core.Action
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app tells the core whether the window is under 600 dp wide, for the library's default layout (#207). */
@RunWith(RobolectricTestRunner::class)
class CompactWindowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun sent(): List<Action> {
        val actions = mutableListOf<Action>()
        compose.setContent { ReportCompactWindow { actions += it } }
        compose.waitForIdle()
        return actions
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-xhdpi")
    fun a_phone_is_compact() = assertEquals(listOf(Action.SetCompactWindow(true)), sent())

    @Test
    @Config(qualifiers = "w600dp-h960dp-xhdpi")
    fun a_window_from_600_dp_is_not() = assertEquals(listOf(Action.SetCompactWindow(false)), sent())
}
