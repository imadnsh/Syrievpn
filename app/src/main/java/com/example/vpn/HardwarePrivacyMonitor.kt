package com.example.vpn

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display

/**
 * Zero-permission hardware privacy watchdog active only when Full Protection is ON.
 *
 * Uses official Android callbacks (no CAMERA permission required):
 * - CameraManager.AvailabilityCallback detects when ANY app opens the front/back camera.
 * - DisplayManager.DisplayListener detects newly attached virtual/presentation displays
 *   often associated with screen recording or mirroring.
 */
class HardwarePrivacyMonitor(
    context: Context,
    private val onCameraStateChanged: (inUse: Boolean, label: String) -> Unit,
    private val onScreenCaptureRiskChanged: (riskActive: Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    private val unavailableCameras = mutableSetOf<String>()
    private var started = false

    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            unavailableCameras.add(cameraId)
            emitCameraState()
        }

        override fun onCameraAvailable(cameraId: String) {
            unavailableCameras.remove(cameraId)
            emitCameraState()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = emitDisplayState()
        override fun onDisplayRemoved(displayId: Int) = emitDisplayState()
        override fun onDisplayChanged(displayId: Int) = emitDisplayState()
    }

    fun start() {
        if (started) return
        started = true
        unavailableCameras.clear()
        runCatching { cameraManager?.registerAvailabilityCallback(cameraCallback, handler) }
        runCatching { displayManager?.registerDisplayListener(displayListener, handler) }
        emitCameraState()
        emitDisplayState()
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { cameraManager?.unregisterAvailabilityCallback(cameraCallback) }
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        unavailableCameras.clear()
        onCameraStateChanged(false, "")
        onScreenCaptureRiskChanged(false)
    }

    private fun emitCameraState() {
        if (unavailableCameras.isEmpty()) {
            onCameraStateChanged(false, "")
            return
        }
        val labels = unavailableCameras.map { id -> resolveCameraLabel(id) }.distinct()
        onCameraStateChanged(true, labels.joinToString(" + "))
    }

    private fun resolveCameraLabel(cameraId: String): String {
        return runCatching {
            val facing = cameraManager
                ?.getCameraCharacteristics(cameraId)
                ?.get(CameraCharacteristics.LENS_FACING)
            when (facing) {
                CameraCharacteristics.LENS_FACING_FRONT -> "Front Cam"
                CameraCharacteristics.LENS_FACING_BACK -> "Rear Cam"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "Ext Cam"
                else -> "Camera #$cameraId"
            }
        }.getOrDefault("Camera #$cameraId")
    }

    private fun emitDisplayState() {
        val displays = runCatching { displayManager?.displays ?: emptyArray() }.getOrDefault(emptyArray())
        val risk = displays.any { d ->
            d.displayId != Display.DEFAULT_DISPLAY &&
                ((d.flags and Display.FLAG_PRESENTATION) != 0 || (d.flags and Display.FLAG_PRIVATE) != 0)
        }
        onScreenCaptureRiskChanged(risk)
    }
}
