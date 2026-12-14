package com.c2yz.notae.platform

import android.Manifest
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.SurfaceHolder
import androidx.annotation.RequiresPermission
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * The back camera for scanning a sync code, through Camera2: a preview on the [Surface] given to [open], and the luma
 * of every third frame, near 1280×720, to [onFrame] (`width * height` bytes, row-major) on the camera's own thread,
 * where it may decode at leisure: frames that arrive meanwhile are dropped. [onError], on that thread too, when the
 * camera cannot open or is lost. Frames never leave the device.
 */
class QrCamera(
    context: Context,
    private val onFrame: (ByteArray, Int, Int) -> Unit,
    private val onError: () -> Unit = {},
) {
    private val manager = context.getSystemService(CameraManager::class.java)

    /** The back camera (any camera on a device without one) and what it can do; `null` without a camera. */
    private val camera: Pair<String, CameraCharacteristics>? = try {
        manager?.cameraIdList?.map { it to manager.getCameraCharacteristics(it) }?.let { cameras ->
            cameras.firstOrNull { it.second.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: cameras.firstOrNull()
        }
    } catch (error: CameraAccessException) {
        Log.w(TAG, "no camera list", error)
        null
    }

    /** The frame size, which the preview surface must have too; `null` without a usable camera. */
    val size: Size? = camera?.second?.let(::frameSize)

    /** How far the sensor's image is turned from the device's natural orientation, clockwise in degrees. */
    val sensorOrientation: Int = camera?.second?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

    private var run: Run? = null

    /** Starts the preview on [preview] and the frames; false when there is no camera to open. */
    @RequiresPermission(Manifest.permission.CAMERA)
    fun open(preview: Surface): Boolean {
        if (run != null) return true
        val (id, characteristics) = camera ?: return false
        val size = size ?: return false
        val run = Run(characteristics, size, preview).also { run = it }
        return try {
            // `camera` is null without a manager.
            manager?.openCamera(id, run, run.handler)
            true
        } catch (error: CameraAccessException) {
            Log.w(TAG, "camera did not open", error)
            run.neverOpened()
            close()
            false
        } catch (error: SecurityException) {
            Log.w(TAG, "no camera permission", error)
            run.neverOpened()
            close()
            false
        }
    }

    /** Stops the preview and the frames; [open] may start them again. */
    fun close() {
        run?.stop()
        run = null
    }

    /**
     * One [open] to [close]: its own thread and frames, and the camera once it opens. Everything but [closed] is used
     * only on [thread].
     */
    private inner class Run(
        private val characteristics: CameraCharacteristics,
        size: Size,
        private val preview: Surface,
    ) : CameraDevice.StateCallback() {
        private val thread = HandlerThread("QrCamera").apply { start() }
        val handler = Handler(thread.looper)
        private val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        private var device: CameraDevice? = null

        /** Until the camera answers [CameraManager.openCamera]: the thread must live to hear it, or the camera stays open. */
        private var opening = true
        private var frames = 0

        @Volatile private var closed = false

        init {
            reader.setOnImageAvailableListener({ source ->
                source.acquireLatestImage()?.use { image ->
                    if (frames++ % EVERY == 0 && !closed) {
                        val luma = image.planes[0]
                        onFrame(lumaOf(luma.buffer, luma.rowStride, image.width, image.height), image.width, image.height)
                    }
                }
            }, handler)
        }

        /** [CameraManager.openCamera] threw: no answer will come. */
        fun neverOpened() {
            handler.post { opening = false }
        }

        fun stop() {
            closed = true
            handler.post {
                device?.close()
                device = null
                if (!opening) finish()
            }
        }

        private fun finish() {
            reader.close()
            thread.quitSafely()
        }

        override fun onOpened(camera: CameraDevice) {
            opening = false
            if (closed) {
                camera.close()
                finish()
                return
            }
            device = camera
            startSession(camera)
        }

        override fun onDisconnected(camera: CameraDevice) = lost(camera)

        override fun onError(camera: CameraDevice, error: Int) {
            Log.w(TAG, "camera error $error")
            lost(camera)
        }

        private fun lost(camera: CameraDevice) {
            val wasOpening = opening
            opening = false
            camera.close()
            device = null
            if (closed) {
                if (wasOpening) finish()
            } else {
                onError()
            }
        }

        @Suppress("DEPRECATION") // SessionConfiguration needs API 28; this one works on every level.
        private fun startSession(camera: CameraDevice) {
            try {
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(preview)
                    addTarget(reader.surface)
                    val focus = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    if (focus?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true) {
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                }.build()
                camera.createCaptureSession(listOf(preview, reader.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (closed) return
                        try {
                            session.setRepeatingRequest(request, null, handler)
                        } catch (error: CameraAccessException) {
                            Log.w(TAG, "preview did not start", error)
                            onError()
                        } catch (_: IllegalStateException) {
                            // The camera closed meanwhile.
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        Log.w(TAG, "camera session failed")
                        if (!closed) onError()
                    }
                }, handler)
            } catch (error: CameraAccessException) {
                Log.w(TAG, "camera session did not start", error)
                onError()
            } catch (error: IllegalArgumentException) {
                // A preview surface already gone.
                Log.w(TAG, "camera session did not start", error)
                if (!closed) onError()
            }
        }
    }

    private companion object {
        const val TAG = "Notae"

        /** One frame in [EVERY] is decoded. */
        const val EVERY = 3

        /** The frame size nearest 1280×720 in pixels that both a preview and the frames can have. */
        fun frameSize(characteristics: CameraCharacteristics): Size? {
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
            val frames = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
            val previews = map.getOutputSizes(SurfaceHolder::class.java)?.toSet().orEmpty()
            val both = frames.filter { it in previews }.ifEmpty { frames }
            return both.minByOrNull { abs(it.width * it.height - 1280 * 720) }
        }
    }
}

/** The Y plane of a camera frame as `width * height` bytes, without the padding at the end of each row. */
internal fun lumaOf(plane: ByteBuffer, rowStride: Int, width: Int, height: Int): ByteArray {
    val luma = ByteArray(width * height)
    val source = plane.duplicate()
    val start = plane.position()
    for (row in 0 until height) {
        source.position(start + row * rowStride)
        source.get(luma, row * width, width)
    }
    return luma
}
