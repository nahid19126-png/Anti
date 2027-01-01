package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.Context

enum class WidgetMode {
    BACKGROUND_RECORDER,
    FLASHLIGHT_ONLY,
    FLASHLIGHT_RECORDER
}

/**
 * Per-appWidgetId configuration model stored independently for every placed 1x1 widget.
 * Note: flashlightEnabled always defaults to false so torch is never turned on unintentionally.
 */
data class WidgetConfig(
    val appWidgetId: Int,
    val mode: WidgetMode,
    val cameraFacing: String = "Back (Main)",
    val resolution: String = "1080p",
    val fps: Int = 30,
    val flashlightEnabled: Boolean = false,
    val recordAudio: Boolean = true,
    val stabilizationEnabled: Boolean = false,
    val backgroundOpacity: Int = 100,
    val showTag: Boolean = true
)

object WidgetConfigStore {
    private const val PREFS_NAME = "widget_configs_prefs"
    private const val KEY_EXISTS_PREFIX = "exists_"
    private const val KEY_MODE_PREFIX = "mode_"
    private const val KEY_CAMERA_PREFIX = "camera_"
    private const val KEY_RESOLUTION_PREFIX = "resolution_"
    private const val KEY_FPS_PREFIX = "fps_"
    private const val KEY_FLASH_PREFIX = "flash_"
    private const val KEY_RECORD_AUDIO_PREFIX = "record_audio_"
    private const val KEY_STABILIZATION_PREFIX = "stabilization_"
    private const val KEY_BG_OPACITY_PREFIX = "bg_opacity_"
    private const val KEY_SHOW_TAG_PREFIX = "show_tag_"

    fun saveConfig(context: Context, config: WidgetConfig) {
        if (config.appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("$KEY_EXISTS_PREFIX${config.appWidgetId}", true)
            .putString("$KEY_MODE_PREFIX${config.appWidgetId}", config.mode.name)
            .putString("$KEY_CAMERA_PREFIX${config.appWidgetId}", config.cameraFacing)
            .putString("$KEY_RESOLUTION_PREFIX${config.appWidgetId}", config.resolution)
            .putInt("$KEY_FPS_PREFIX${config.appWidgetId}", config.fps)
            .putBoolean("$KEY_FLASH_PREFIX${config.appWidgetId}", config.flashlightEnabled)
            .putBoolean("$KEY_RECORD_AUDIO_PREFIX${config.appWidgetId}", config.recordAudio)
            .putBoolean("$KEY_STABILIZATION_PREFIX${config.appWidgetId}", config.stabilizationEnabled)
            .putInt("$KEY_BG_OPACITY_PREFIX${config.appWidgetId}", config.backgroundOpacity.coerceIn(0, 100))
            .putBoolean("$KEY_SHOW_TAG_PREFIX${config.appWidgetId}", config.showTag)
            .commit()
    }

    fun hasConfig(context: Context, appWidgetId: Int): Boolean {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("$KEY_EXISTS_PREFIX$appWidgetId", false)
    }

    fun getConfig(context: Context, appWidgetId: Int, defaultMode: WidgetMode): WidgetConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val modeName = prefs.getString("$KEY_MODE_PREFIX$appWidgetId", defaultMode.name)
        val mode = try {
            WidgetMode.valueOf(modeName ?: defaultMode.name)
        } catch (_: Exception) {
            defaultMode
        }
        // CRITICAL: Never default flashlightEnabled to true when reading saved widget settings.
        // Legacy/existing widgets default to 100% background opacity and Tag ON.
        return WidgetConfig(
            appWidgetId = appWidgetId,
            mode = mode,
            cameraFacing = prefs.getString("$KEY_CAMERA_PREFIX$appWidgetId", "Back (Main)") ?: "Back (Main)",
            resolution = prefs.getString("$KEY_RESOLUTION_PREFIX$appWidgetId", "1080p") ?: "1080p",
            fps = prefs.getInt("$KEY_FPS_PREFIX$appWidgetId", 30),
            flashlightEnabled = prefs.getBoolean("$KEY_FLASH_PREFIX$appWidgetId", false),
            recordAudio = prefs.getBoolean("$KEY_RECORD_AUDIO_PREFIX$appWidgetId", true),
            stabilizationEnabled = prefs.getBoolean("$KEY_STABILIZATION_PREFIX$appWidgetId", false),
            backgroundOpacity = prefs.getInt("$KEY_BG_OPACITY_PREFIX$appWidgetId", 100).coerceIn(0, 100),
            showTag = prefs.getBoolean("$KEY_SHOW_TAG_PREFIX$appWidgetId", true)
        )
    }

    fun deleteConfig(context: Context, appWidgetId: Int) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove("$KEY_EXISTS_PREFIX$appWidgetId")
            .remove("$KEY_MODE_PREFIX$appWidgetId")
            .remove("$KEY_CAMERA_PREFIX$appWidgetId")
            .remove("$KEY_RESOLUTION_PREFIX$appWidgetId")
            .remove("$KEY_FPS_PREFIX$appWidgetId")
            .remove("$KEY_FLASH_PREFIX$appWidgetId")
            .remove("$KEY_RECORD_AUDIO_PREFIX$appWidgetId")
            .remove("$KEY_STABILIZATION_PREFIX$appWidgetId")
            .remove("$KEY_BG_OPACITY_PREFIX$appWidgetId")
            .remove("$KEY_SHOW_TAG_PREFIX$appWidgetId")
            .commit()
    }
}
