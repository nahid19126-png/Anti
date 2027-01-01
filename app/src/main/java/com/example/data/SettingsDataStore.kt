package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.MessageDigest

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "anti_flash_light_settings")

data class AppSettings(
    val language: String = "English",
    val theme: String = "Default",
    val customNotifTitle: String = "Flashlight is ON",
    val customNotifDesc: String = "Tap to turn off",
    val customNotifIcon: String = "Flashlight",
    val videoCamera: String = "Back (Main)",
    val videoQuality: String = "4K",
    val videoBitrate: String = "Standard",
    val videoStabilization: Boolean = false,
    val flashlightWhileRecording: Boolean = true,
    val previewSize: String = "Small",
    val instantRecord: Boolean = true,
    val fps: String = "60 FPS",
    val videoRatio: String = "9:16",
    val sosMode: Boolean = false,
    val quickFlashMode: String = "TORCH",
    val recordingDuration: String = "Unlimited",
    val videoSplitSize: String = "4 GB",
    val recordWithoutAudio: Boolean = false,
    val muteStartRecordSound: Boolean = false,
    val hideVideoInGallery: Boolean = false,
    val videoPathUri: String = "",
    val videoPathDisplay: String = "/Movies/AntiFlashLight",
    val protectedPasswordEnabled: Boolean = false,
    val protectedPasswordHash: String = "",
    val unlockWithFingerprint: Boolean = false,
    val flashlightBrightness: Float = 0.80f
)

object SettingsKeys {
    val LANGUAGE = stringPreferencesKey("language")
    val THEME = stringPreferencesKey("theme")
    val CUSTOM_NOTIF_TITLE = stringPreferencesKey("custom_notif_title")
    val CUSTOM_NOTIF_DESC = stringPreferencesKey("custom_notif_desc")
    val CUSTOM_NOTIF_ICON = stringPreferencesKey("custom_notif_icon")
    val VIDEO_CAMERA = stringPreferencesKey("video_camera")
    val VIDEO_QUALITY = stringPreferencesKey("video_quality")
    val VIDEO_BITRATE = stringPreferencesKey("video_bitrate")
    val VIDEO_STABILIZATION = booleanPreferencesKey("video_stabilization")
    val FLASHLIGHT_WHILE_RECORDING = booleanPreferencesKey("flashlight_while_recording")
    val PREVIEW_SIZE = stringPreferencesKey("preview_size")
    val INSTANT_RECORD = booleanPreferencesKey("instant_record")
    val FPS = stringPreferencesKey("fps")
    val VIDEO_RATIO = stringPreferencesKey("video_ratio")
    val SOS_MODE = booleanPreferencesKey("sos_mode")
    val QUICK_FLASH_MODE = stringPreferencesKey("quick_flash_mode")
    val RECORDING_DURATION = stringPreferencesKey("recording_duration")
    val VIDEO_SPLIT_SIZE = stringPreferencesKey("video_split_size")
    val RECORD_WITHOUT_AUDIO = booleanPreferencesKey("record_without_audio")
    val MUTE_START_RECORD_SOUND = booleanPreferencesKey("mute_start_record_sound")
    val HIDE_VIDEO_IN_GALLERY = booleanPreferencesKey("hide_video_in_gallery")
    val VIDEO_PATH_URI = stringPreferencesKey("video_path_uri")
    val VIDEO_PATH_DISPLAY = stringPreferencesKey("video_path_display")
    val PROTECTED_PASSWORD_ENABLED = booleanPreferencesKey("protected_password_enabled")
    val PROTECTED_PASSWORD_HASH = stringPreferencesKey("protected_password_hash")
    val UNLOCK_WITH_FINGERPRINT = booleanPreferencesKey("unlock_with_fingerprint")
    val FLASHLIGHT_BRIGHTNESS = floatPreferencesKey("flashlight_brightness")
}

class SettingsRepository(private val context: Context) {

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val sosEnabled = prefs[SettingsKeys.SOS_MODE] ?: false
        val savedQuickMode = prefs[SettingsKeys.QUICK_FLASH_MODE]
            ?: if (sosEnabled) "SOS" else "TORCH"
        AppSettings(
            language = prefs[SettingsKeys.LANGUAGE] ?: "English",
            theme = prefs[SettingsKeys.THEME] ?: "Default",
            customNotifTitle = prefs[SettingsKeys.CUSTOM_NOTIF_TITLE] ?: "Flashlight is ON",
            customNotifDesc = prefs[SettingsKeys.CUSTOM_NOTIF_DESC] ?: "Tap to turn off",
            customNotifIcon = prefs[SettingsKeys.CUSTOM_NOTIF_ICON] ?: "Flashlight",
            videoCamera = prefs[SettingsKeys.VIDEO_CAMERA] ?: "Back (Main)",
            videoQuality = prefs[SettingsKeys.VIDEO_QUALITY] ?: "4K",
            videoBitrate = prefs[SettingsKeys.VIDEO_BITRATE] ?: "Standard",
            videoStabilization = prefs[SettingsKeys.VIDEO_STABILIZATION] ?: false,
            flashlightWhileRecording = prefs[SettingsKeys.FLASHLIGHT_WHILE_RECORDING] ?: true,
            previewSize = prefs[SettingsKeys.PREVIEW_SIZE] ?: "Small",
            instantRecord = prefs[SettingsKeys.INSTANT_RECORD] ?: true,
            fps = prefs[SettingsKeys.FPS] ?: "60 FPS",
            videoRatio = prefs[SettingsKeys.VIDEO_RATIO] ?: "9:16",
            sosMode = sosEnabled,
            quickFlashMode = savedQuickMode,
            recordingDuration = prefs[SettingsKeys.RECORDING_DURATION] ?: "Unlimited",
            videoSplitSize = prefs[SettingsKeys.VIDEO_SPLIT_SIZE] ?: "4 GB",
            recordWithoutAudio = prefs[SettingsKeys.RECORD_WITHOUT_AUDIO] ?: false,
            muteStartRecordSound = prefs[SettingsKeys.MUTE_START_RECORD_SOUND] ?: false,
            hideVideoInGallery = prefs[SettingsKeys.HIDE_VIDEO_IN_GALLERY] ?: false,
            videoPathUri = prefs[SettingsKeys.VIDEO_PATH_URI] ?: "",
            videoPathDisplay = prefs[SettingsKeys.VIDEO_PATH_DISPLAY] ?: "/Movies/AntiFlashLight",
            protectedPasswordEnabled = prefs[SettingsKeys.PROTECTED_PASSWORD_ENABLED] ?: false,
            protectedPasswordHash = prefs[SettingsKeys.PROTECTED_PASSWORD_HASH] ?: "",
            unlockWithFingerprint = prefs[SettingsKeys.UNLOCK_WITH_FINGERPRINT] ?: false,
            flashlightBrightness = prefs[SettingsKeys.FLASHLIGHT_BRIGHTNESS] ?: 0.80f
        )
    }

    suspend fun <T> updateSetting(key: Preferences.Key<T>, value: T) {
        context.settingsDataStore.edit { prefs ->
            prefs[key] = value
        }
    }

    suspend fun setVideoPath(uri: String, displayPath: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.VIDEO_PATH_URI] = uri
            prefs[SettingsKeys.VIDEO_PATH_DISPLAY] = displayPath
        }
    }

    suspend fun setPinProtection(enabled: Boolean, rawPin: String? = null) {
        context.settingsDataStore.edit { prefs ->
            prefs[SettingsKeys.PROTECTED_PASSWORD_ENABLED] = enabled
            if (rawPin != null) {
                prefs[SettingsKeys.PROTECTED_PASSWORD_HASH] = hashPin(rawPin)
            } else if (!enabled) {
                prefs[SettingsKeys.PROTECTED_PASSWORD_HASH] = ""
            }
        }
    }

    companion object {
        fun hashPin(pin: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
