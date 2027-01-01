package com.example.service

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.data.ControlPanelConfigStore

/**
 * Control Panel Tile 1 — Flash + Rec.
 * Single click toggles background video recording WITH flashlight enabled
 * (strictly respecting TorchPolicy and hardware flash availability).
 * Uses the saved Control Panel preset (default: 2K, 30 FPS, Silent, Back camera)
 * and routes video directly into Secret Vault storage.
 */
class FlashRecTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val hasCamera = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCamera) {
            Toast.makeText(
                applicationContext,
                "Camera permission required for background recording.",
                Toast.LENGTH_SHORT
            ).show()
            openAppForPermission()
            return
        }

        val status = RecordingStateHolder.status.value
        if (status.isRecording) {
            BackgroundRecordService.stopRecording(this)
        } else {
            BackgroundRecordService.toggleFromTile(
                context = this,
                tileMode = TILE_MODE_FLASH_REC,
                flashlightEnabled = true
            )
        }
        updateTileState()
    }

    private fun openAppForPermission() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = android.app.PendingIntent.getActivity(
                    this,
                    301,
                    launchIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        } catch (_: Exception) {
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val status = RecordingStateHolder.status.value
        val config = ControlPanelConfigStore.getConfig(this)
        val isActive = status.isRecording && (
            status.activeTileMode == TILE_MODE_FLASH_REC ||
                (status.activeTileMode == null && status.activeFlashlightEnabled)
            )
        tile.state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Flash + Rec"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (isActive) {
                "Recording"
            } else {
                "${config.resolution} • ${config.fps}"
            }
        }
        tile.updateTile()
    }

    companion object {
        const val TILE_MODE_FLASH_REC = "TILE_FLASH_REC"
    }
}
