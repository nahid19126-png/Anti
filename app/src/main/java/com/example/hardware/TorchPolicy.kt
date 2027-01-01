package com.example.hardware

/**
 * Single centralized torch policy shared by BackgroundRecordService,
 * Camera2FallbackRecorder, and FlashlightController.
 *
 * Rule: If flashlightEnabled == false, torch is strictly FORBIDDEN under all
 * circumstances (before start, during start, inside Camera2 session callbacks,
 * on segment rotation, and on fallback retries).
 */
object TorchPolicy {

    fun resolveForSession(
        requestedFlashlightEnabled: Boolean,
        cameraFacing: String
    ): Boolean {
        if (!requestedFlashlightEnabled) return false
        if (cameraFacing.equals("Front", ignoreCase = true)) return false
        return true
    }

    fun canEnableHardwareTorch(
        requestedFlashlightEnabled: Boolean,
        cameraFacing: String,
        hasFlashUnit: Boolean
    ): Boolean {
        if (!hasFlashUnit) return false
        return resolveForSession(requestedFlashlightEnabled, cameraFacing)
    }
}
