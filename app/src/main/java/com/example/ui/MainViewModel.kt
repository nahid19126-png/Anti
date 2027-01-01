package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppSettings
import com.example.data.SettingsKeys
import com.example.data.SettingsRepository
import com.example.hardware.FlashlightController
import com.example.hardware.QuickFlashMode
import com.example.service.BackgroundRecordService
import com.example.service.RecordingStateHolder
import com.example.service.RecordingStatus
import com.example.service.SavedVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = SettingsRepository(appContext)
    private val flashlightController = FlashlightController.getInstance(appContext)

    val settings: StateFlow<AppSettings> = repository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings()
    )

    val isFlashlightOn: StateFlow<Boolean> = flashlightController.isFlashlightOn
    val recordingStatus: StateFlow<RecordingStatus> = RecordingStateHolder.status

    private val _isAppLocked = MutableStateFlow(false)
    val isAppLocked: StateFlow<Boolean> = _isAppLocked.asStateFlow()

    private val _savedVideos = MutableStateFlow<List<SavedVideoItem>>(emptyList())
    val savedVideos: StateFlow<List<SavedVideoItem>> = _savedVideos.asStateFlow()

    private var hasInitializedLock = false

    init {
        viewModelScope.launch {
            repository.settingsFlow.collect { current ->
                if (!hasInitializedLock) {
                    hasInitializedLock = true
                    if ((current.protectedPasswordEnabled && current.protectedPasswordHash.isNotEmpty()) ||
                        current.unlockWithFingerprint
                    ) {
                        _isAppLocked.value = true
                    }
                }
            }
        }
    }

    fun onCenterButtonTapped() {
        if (recordingStatus.value.isRecording) {
            BackgroundRecordService.stopRecording(appContext)
        } else {
            val current = settings.value
            val mode = QuickFlashMode.fromKey(current.quickFlashMode)
            flashlightController.toggleFlashlight(
                brightness = current.flashlightBrightness,
                mode = mode
            )
        }
    }

    fun startSecretRecording() {
        BackgroundRecordService.startRecording(appContext)
    }

    fun stopSecretRecording() {
        BackgroundRecordService.stopRecording(appContext)
    }

    fun onAppBackgrounded() {
        val current = settings.value
        if ((current.protectedPasswordEnabled && current.protectedPasswordHash.isNotEmpty()) ||
            current.unlockWithFingerprint
        ) {
            _isAppLocked.value = true
        }
    }

    fun verifyPin(pin: String): Boolean {
        val currentHash = settings.value.protectedPasswordHash
        val matches = currentHash.isNotEmpty() && SettingsRepository.hashPin(pin) == currentHash
        if (matches) {
            _isAppLocked.value = false
        }
        return matches
    }

    fun unlockWithBiometricSuccess() {
        _isAppLocked.value = false
    }

    fun setLanguage(language: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.LANGUAGE, language)
        }
    }

    fun setTheme(theme: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.THEME, theme)
        }
    }

    fun updateCustomNotification(title: String, desc: String, icon: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.CUSTOM_NOTIF_TITLE, title.ifBlank { "Flashlight is ON" })
            repository.updateSetting(SettingsKeys.CUSTOM_NOTIF_DESC, desc.ifBlank { "Tap to turn off" })
            repository.updateSetting(SettingsKeys.CUSTOM_NOTIF_ICON, icon)
        }
    }

    fun setVideoCamera(camera: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.VIDEO_CAMERA, camera)
        }
    }

    fun setVideoQuality(quality: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.VIDEO_QUALITY, quality)
        }
    }

    fun setVideoBitrate(bitrate: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.VIDEO_BITRATE, bitrate)
        }
    }

    fun setVideoStabilization(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.VIDEO_STABILIZATION, enabled)
        }
    }

    fun setFlashlightWhileRecording(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.FLASHLIGHT_WHILE_RECORDING, enabled)
        }
    }

    fun setPreviewSize(size: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.PREVIEW_SIZE, size)
        }
    }

    fun setInstantRecord(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.INSTANT_RECORD, enabled)
        }
    }

    fun setFps(fps: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.FPS, fps)
        }
    }

    fun setVideoRatio(ratio: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.VIDEO_RATIO, ratio)
        }
    }

    fun setQuickFlashMode(mode: QuickFlashMode) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.QUICK_FLASH_MODE, mode.name)
            repository.updateSetting(SettingsKeys.SOS_MODE, mode == QuickFlashMode.SOS)
            if (isFlashlightOn.value) {
                flashlightController.turnOn(settings.value.flashlightBrightness, mode)
            }
        }
    }

    fun setSosMode(enabled: Boolean) {
        val mode = if (enabled) QuickFlashMode.SOS else QuickFlashMode.TORCH
        setQuickFlashMode(mode)
    }

    fun setRecordingDuration(duration: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.RECORDING_DURATION, duration)
        }
    }

    fun setVideoSplitSize(size: String) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.VIDEO_SPLIT_SIZE, size)
        }
    }

    fun setRecordWithoutAudio(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.RECORD_WITHOUT_AUDIO, enabled)
        }
    }

    fun setMuteStartRecordSound(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.MUTE_START_RECORD_SOUND, enabled)
        }
    }

    fun setHideVideoInGallery(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.HIDE_VIDEO_IN_GALLERY, enabled)
        }
    }

    fun setCustomVideoPath(uri: Uri) {
        viewModelScope.launch {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                appContext.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: Exception) {
            }
            val docName = DocumentFile.fromTreeUri(appContext, uri)?.name ?: "Custom Folder"
            repository.setVideoPath(uri.toString(), "/$docName")
        }
    }

    fun resetVideoPathToDefault() {
        viewModelScope.launch {
            repository.setVideoPath("", "/Movies/AntiFlashLight")
        }
    }

    fun enablePinProtection(pin: String) {
        viewModelScope.launch {
            repository.setPinProtection(true, pin)
        }
    }

    fun disablePinProtection() {
        viewModelScope.launch {
            repository.setPinProtection(false, null)
            repository.updateSetting(SettingsKeys.UNLOCK_WITH_FINGERPRINT, false)
        }
    }

    fun setUnlockWithFingerprint(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.UNLOCK_WITH_FINGERPRINT, enabled)
        }
    }

    fun setFlashlightBrightness(brightness: Float) {
        val clamped = brightness.coerceIn(0.05f, 1.0f)
        flashlightController.updateBrightness(clamped)
        viewModelScope.launch {
            repository.updateSetting(SettingsKeys.FLASHLIGHT_BRIGHTNESS, clamped)
        }
    }

    fun refreshSavedVideos() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                RecordingStateHolder.loadSavedVideos(appContext)
            }
            _savedVideos.value = list
        }
    }

    fun deleteVideo(item: SavedVideoItem) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                RecordingStateHolder.deleteSavedVideo(appContext, item)
            }
            refreshSavedVideos()
        }
    }
}
