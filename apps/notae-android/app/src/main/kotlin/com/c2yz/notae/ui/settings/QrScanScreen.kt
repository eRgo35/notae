package com.c2yz.notae.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.c2yz.notae.R
import com.c2yz.notae.core.QrPayload
import com.c2yz.notae.platform.QrCamera
import com.c2yz.notae.ui.components.ClaimBack
import com.c2yz.notae.ui.components.IconButton
import com.c2yz.notae.ui.components.screenTitleSize
import com.c2yz.notae.ui.theme.NotaeTheme
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scanning the sync code another device shows, opened by the Sync card's Scan QR code: asks for the camera when it
 * opens, then shows the back camera with a hint. The first frame [decode] reads goes to [onPayload] (the card fills
 * the address and the words from it); no camera permission, or no camera that opens, calls [onDenied] (the card shows
 * `sync_camera_denied` and the words field). Back, Escape and the back arrow call [onCancel]; [backLabel] names the
 * screen the arrow goes back to.
 */
@Composable
fun QrScanScreen(
    onPayload: (QrPayload) -> Unit,
    onCancel: () -> Unit,
    onDenied: () -> Unit,
    decode: (ByteArray, Int, Int) -> QrPayload?,
    modifier: Modifier = Modifier,
    backLabel: String = stringResource(R.string.sync_scan_back),
) = QrScan(onPayload, onCancel, onDenied, decode, modifier, backLabel) { onFrame, onFailed -> CameraPreview(onFrame, onFailed) }

/** [QrScanScreen] with the [camera] it draws once the permission is granted, which tests stand in for. */
@Composable
internal fun QrScan(
    onPayload: (QrPayload) -> Unit,
    onCancel: () -> Unit,
    onDenied: () -> Unit,
    decode: (ByteArray, Int, Int) -> QrPayload?,
    modifier: Modifier = Modifier,
    backLabel: String = stringResource(R.string.sync_scan_back),
    camera: @Composable (onFrame: (ByteArray, Int, Int) -> Unit, onFailed: () -> Unit) -> Unit,
) {
    val c = NotaeTheme.colors
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val currentPayload by rememberUpdatedState(onPayload)
    val currentDenied by rememberUpdatedState(onDenied)
    val currentDecode by rememberUpdatedState(decode)
    // Results come from the camera's thread; they reach the card on the main thread, and only while this screen shows.
    val main = remember { Handler(Looper.getMainLooper()) }
    val shown = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { shown.set(false) } }
    val found = remember { AtomicBoolean(false) }
    val onFrame: (ByteArray, Int, Int) -> Unit = remember {
        { gray, width, height ->
            if (!found.get()) {
                currentDecode(gray, width, height)?.let { payload ->
                    if (found.compareAndSet(false, true)) main.post { if (shown.get()) currentPayload(payload) }
                }
            }
        }
    }
    val onFailed: () -> Unit = remember { { main.post { if (shown.get() && !found.get()) currentDenied() } } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) granted = true else currentDenied()
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = true, onBackCompleted = onCancel)
    ClaimBack(true)
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) { keys.requestFocus() }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(c.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .onPreviewKeyEvent { event ->
                val close = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                if (close) onCancel()
                close
            }
            .focusRequester(keys)
            .focusable(),
    ) {
        val narrow = maxWidth < 420.dp
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(backLabel, painterResource(R.drawable.ic_arrow_back), onCancel)
                Text(
                    stringResource(R.string.sync_scan_title),
                    Modifier.semantics { heading() },
                    color = c.foreground,
                    fontSize = screenTitleSize(narrow),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (granted) camera(onFrame, onFailed)
                Viewfinder(Modifier.fillMaxSize())
            }
            Text(
                stringResource(R.string.sync_scan_hint),
                Modifier.fillMaxWidth(),
                color = c.muted,
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A rounded square in the middle of the preview, where the code goes. */
@Composable
private fun Viewfinder(modifier: Modifier) {
    Canvas(modifier) {
        val side = minOf(size.width, size.height) * 0.6f
        val stroke = 3.dp.toPx()
        drawRoundRect(
            color = Color.White,
            topLeft = Offset((size.width - side) / 2, (size.height - side) / 2),
            size = Size(side, side),
            cornerRadius = CornerRadius(20.dp.toPx()),
            style = Stroke(stroke),
        )
    }
}

/**
 * The back camera's preview on a [SurfaceView], which Camera2 turns upright itself; its shape follows the frames,
 * turned with the display. Opens with the surface and closes with it, or when the screen goes.
 */
@Composable
private fun CameraPreview(onFrame: (ByteArray, Int, Int) -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val camera = remember { QrCamera(context, onFrame, onFailed) }
    DisposableEffect(camera) { onDispose { camera.close() } }
    val size = camera.size
    if (size == null) {
        LaunchedEffect(Unit) { onFailed() }
        return
    }
    val view = LocalView.current
    val orientation = LocalConfiguration.current.orientation
    val rotation = remember(orientation) {
        when (view.display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }
    val turned = (camera.sensorOrientation - rotation + 360) % 180 != 0
    val aspect = if (turned) size.height.toFloat() / size.width else size.width.toFloat() / size.height
    AndroidView(
        factory = { viewContext ->
            SurfaceView(viewContext).apply {
                holder.setFixedSize(size.width, size.height)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        val allowed = ContextCompat.checkSelfPermission(viewContext, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                        if (!allowed || !camera.open(holder.surface)) onFailed()
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                    override fun surfaceDestroyed(holder: SurfaceHolder) = camera.close()
                })
            }
        },
        modifier = Modifier.aspectRatio(aspect),
    )
}
