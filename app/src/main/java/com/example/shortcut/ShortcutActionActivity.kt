package com.example.shortcut

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.service.BackgroundRecordService
import com.example.service.FlashRecTileService
import com.example.service.OnlyRecTileService
import java.util.concurrent.atomic.AtomicLong

/**
 * Translucent, no-history trampoline Activity for Infinix Action/One-Tap Button shortcuts.
 * - Guards against rapid double-triggers.
 * - Enforces InfinixOnlyGate before executing any action.
 * - Dispatches directly into the existing BackgroundRecordService (defaulting to
 *   2K / 30 FPS / Silent / Back camera via ControlPanelConfigStore, respecting TorchPolicy
 *   and Vault-First storage) and immediately finishes.
 */
class ShortcutActionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            handleShortcutIntent()
        } catch (_: Exception) {
            // Never crash on unexpected system/shortcut launch errors
        } finally {
            finishSafely()
        }
    }

    private fun handleShortcutIntent() {
        val action = intent?.action ?: return

        val allowed = InfinixOnlyGate.allowOrBlock {
            Toast.makeText(
                applicationContext,
                "This shortcut is enabled for Infinix devices only.",
                Toast.LENGTH_SHORT
            ).show()
        }
        if (!allowed) return

        // Guard against rapid double-triggers from hardware key bounce / repeated taps
        val now = SystemClock.elapsedRealtime()
        val previous = lastTriggerElapsedMs.get()
        if (now - previous in 0L until DEBOUNCE_WINDOW_MS) {
            return
        }
        if (!lastTriggerElapsedMs.compareAndSet(previous, now)) {
            return
        }

        val hasCamera = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCamera) {
            Toast.makeText(
                applicationContext,
                "Camera permission required. Open Anti Flash Light to grant access.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        when (action) {
            ACTION_FLASH_RECORDER -> {
                BackgroundRecordService.toggleFromTile(
                    context = applicationContext,
                    tileMode = FlashRecTileService.TILE_MODE_FLASH_REC,
                    flashlightEnabled = true
                )
            }
            ACTION_RECORDER_ONLY -> {
                BackgroundRecordService.toggleFromTile(
                    context = applicationContext,
                    tileMode = OnlyRecTileService.TILE_MODE_ONLY_REC,
                    flashlightEnabled = false
                )
            }
            else -> return
        }
    }

    private fun finishSafely() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val ACTION_FLASH_RECORDER = "com.example.shortcut.ACTION_FLASH_RECORDER"
        const val ACTION_RECORDER_ONLY = "com.example.shortcut.ACTION_RECORDER_ONLY"

        private const val DEBOUNCE_WINDOW_MS = 750L
        private val lastTriggerElapsedMs = AtomicLong(-DEBOUNCE_WINDOW_MS)
    }
}
