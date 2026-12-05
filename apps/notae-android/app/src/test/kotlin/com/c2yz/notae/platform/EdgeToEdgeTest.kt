package com.c2yz.notae.platform

import androidx.test.core.app.ActivityScenario
import com.c2yz.notae.MainActivity
import com.c2yz.notae.core.assertOneSandbox
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The navigation bar is left transparent so a dialog's scrim dims it too, not covered by the system's contrast scrim. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp")
class EdgeToEdgeTest {
    @Test
    fun the_navigation_bar_has_no_contrast_scrim() {
        assertOneSandbox()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { assertFalse(it.window.isNavigationBarContrastEnforced) }
        }
    }
}
