package com.example.data

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.TileService
import com.example.service.FlashRecTileService
import com.example.service.OnlyRecTileService

/**
 * Default preset used exclusively by the native Control Panel (Quick Settings)
 * recording tiles (Flash + Rec and Only Rec).
 *
 * Stored in its own SharedPreferences file ("control_panel_tiles_prefs") so it
 * never overwrites or conflicts with per-appWidgetId widget settings or global
 * in-app DataStore settings.
 */
data class ControlPanelConfig(
    val resolution: String = DEFAULT_RESOLUTION,
    val fps: Int = DEFAULT_FPS,
    val recordAudio: Boolean = DEFAULT_RECORD_AUDIO
) {
    companion object {
        const val DEFAULT_RESOLUTION = "2K"
        const val DEFAULT_FPS = 30
        const val DEFAULT_RECORD_AUDIO = false
        val RESOLUTION_OPTIONS = listOf("360p", "480p", "720p", "1080p", "2K", "4K")
        val FPS_OPTIONS = listOf(24, 30, 60, 120)
    }
}

object ControlPanelConfigStore {
    private const val PREFS_NAME = "control_panel_tiles_prefs"
    private const val KEY_RESOLUTION = "cp_resolution"
    private const val KEY_FPS = "cp_fps"
    private const val KEY_RECORD_AUDIO = "cp_record_audio"

    fun getConfig(context: Context): ControlPanelConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawRes = prefs.getString(KEY_RESOLUTION, ControlPanelConfig.DEFAULT_RESOLUTION)
            ?: ControlPanelConfig.DEFAULT_RESOLUTION
        val resolution = if (rawRes in ControlPanelConfig.RESOLUTION_OPTIONS) {
            rawRes
        } else {
            ControlPanelConfig.DEFAULT_RESOLUTION
        }
        val rawFps = prefs.getInt(KEY_FPS, ControlPanelConfig.DEFAULT_FPS)
        val fps = if (rawFps in ControlPanelConfig.FPS_OPTIONS) {
            rawFps
        } else {
            ControlPanelConfig.DEFAULT_FPS
        }
        val recordAudio = prefs.getBoolean(KEY_RECORD_AUDIO, ControlPanelConfig.DEFAULT_RECORD_AUDIO)
        return ControlPanelConfig(
            resolution = resolution,
            fps = fps,
            recordAudio = recordAudio
        )
    }

    fun saveConfig(context: Context, config: ControlPanelConfig) {
        val appContext = context.applicationContext
        val safeRes = if (config.resolution in ControlPanelConfig.RESOLUTION_OPTIONS) {
            config.resolution
        } else {
            ControlPanelConfig.DEFAULT_RESOLUTION
        }
        val safeFps = if (config.fps in ControlPanelConfig.FPS_OPTIONS) {
            config.fps
        } else {
            ControlPanelConfig.DEFAULT_FPS
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RESOLUTION, safeRes)
            .putInt(KEY_FPS, safeFps)
            .putBoolean(KEY_RECORD_AUDIO, config.recordAudio)
            .apply()
        requestRecordingTilesUpdate(appContext)
    }

    fun requestRecordingTilesUpdate(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val appContext = context.applicationContext
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, FlashRecTileService::class.java)
                )
            } catch (_: Exception) {
            }
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, OnlyRecTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
