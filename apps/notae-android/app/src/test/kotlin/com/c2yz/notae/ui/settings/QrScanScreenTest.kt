package com.c2yz.notae.ui.settings

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import com.c2yz.notae.core.QrPayload
import com.c2yz.notae.ui.assertAllClickablesLabelled
import com.c2yz.notae.ui.assertClickTargetsAtLeast48dp
import com.c2yz.notae.ui.theme.NotaeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Scanning a sync code: the camera permission, a decoded frame, Back. The camera itself is a stand-in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class QrScanScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val payloads = mutableListOf<QrPayload>()
    private var cancelled = 0
    private var denied = 0
    private val requested = mutableListOf<Any?>()
    private var cameraShown = false

    /** Answers the permission request with [granted] at once, as the system's dialog would. */
    private fun answering(granted: Boolean) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                requested += input
                dispatchResult(requestCode, granted)
            }
        }
    }

    private fun show(
        granted: Boolean,
        decode: (ByteArray, Int, Int) -> QrPayload? = { _, _, _ -> null },
        camera: @Composable (onFrame: (ByteArray, Int, Int) -> Unit, onFailed: () -> Unit) -> Unit = { _, _ -> cameraShown = true },
    ) {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides answering(granted)) {
                NotaeTheme {
                    QrScan(
                        onPayload = { payloads += it },
                        onCancel = { cancelled++ },
                        onDenied = { denied++ },
                        decode = decode,
                        camera = camera,
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.assertAllClickablesLabelled()
        compose.assertClickTargetsAtLeast48dp(density)
    }

    @Test
    fun denied_permission_returns_with_the_denied_message() {
        show(granted = false)

        assertEquals(listOf<Any?>(Manifest.permission.CAMERA), requested)
        assertEquals(1, denied)
        assertEquals(false, cameraShown)
        assertEquals(0, cancelled)
        assertEquals(emptyList<QrPayload>(), payloads)
    }

    @Test
    fun granted_permission_starts_the_camera() {
        show(granted = true)

        assertEquals(listOf<Any?>(Manifest.permission.CAMERA), requested)
        assertEquals(true, cameraShown)
        assertEquals(0, denied)
        compose.onNodeWithText("Scan QR code").assertIsDisplayed()
        compose.onNodeWithText("Point the camera at the QR code on your other device").assertIsDisplayed()
    }

    @Test
    fun payload_fills_address_and_words() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
        val code = QrPayload("https://sync.example.com", "abandon ability able")
        val frame = byteArrayOf(0, 1, 2, 3, 4, 5)

        show(
            granted = false,
            // Only the frame the camera sends decodes, and only at its size.
            decode = { gray, width, height -> code.takeIf { gray.contentEquals(frame) && width == 3 && height == 2 } },
            // Two frames with the code: the payload goes out once.
            camera = { onFrame, _ -> LaunchedEffect(Unit) { repeat(2) { onFrame(frame, 3, 2) } } },
        )

        // Already granted: nothing is asked.
        assertEquals(emptyList<Any?>(), requested)
        assertEquals(listOf(code), payloads)
        assertEquals(0, denied)
    }

    @Test
    fun a_camera_that_does_not_open_falls_back_to_the_words() {
        show(granted = true, camera = { _, onFailed -> LaunchedEffect(Unit) { onFailed() } })

        assertEquals(1, denied)
        assertEquals(emptyList<QrPayload>(), payloads)
    }

    @Test
    fun back_arrow_cancels() {
        show(granted = true)

        compose.onNodeWithContentDescription("Back to settings").performClick()

        assertEquals(1, cancelled)
        assertEquals(0, denied)
    }
}
