package com.example.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.data.SettingsRepository
import com.example.hardware.FlashlightController
import com.example.hardware.QuickFlashMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Control Panel Tile 3 — Only Flash.
 * Single click toggles flashlight ON/OFF only. Never starts video or audio recording.
 */
class OnlyFlashTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val controller = FlashlightController.getInstance(this)
        if (!controller.hasFlashUnit()) {
            Toast.makeText(
                applicationContext,
                "No flashlight hardware available.",
                Toast.LENGTH_SHORT
            ).show()
            updateTileState()
            return
        }
        if (RecordingStateHolder.status.value.isRecording) {
            Toast.makeText(
                applicationContext,
                "Camera is busy recording; stop recording to toggle flashlight.",
                Toast.LENGTH_SHORT
            ).show()
            updateTileState()
            return
        }
        val brightness = try {
            runBlocking {
                SettingsRepository(applicationContext).settingsFlow.first().flashlightBrightness
            }
        } catch (_: Exception) {
            0.80f
        }
        controller.toggleFlashlight(brightness = brightness, mode = QuickFlashMode.TORCH)
        updateTileState()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val controller = FlashlightController.getInstance(this)
        val hasFlash = controller.hasFlashUnit()
        val isRecording = RecordingStateHolder.status.value.isRecording
        val isOn = controller.isFlashlightOn.value && !isRecording
        tile.state = when {
            !hasFlash -> Tile.STATE_UNAVAILABLE
            isOn -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = "Only Flash"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !hasFlash -> "Unavailable"
                isRecording -> "Camera busy"
                isOn -> "Torch ON"
                else -> "Torch OFF"
            }
        }
        tile.updateTile()
    }
}
