package com.example.hardware

import android.content.ComponentName
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import com.example.service.OnlyFlashTileService
import com.example.service.RecordingStateHolder
import com.example.widget.FlashlightOnlyWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class QuickFlashMode {
    TORCH,
    SOS,
    STROBE;

    companion object {
        fun fromKey(value: String): QuickFlashMode {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: TORCH
        }
    }
}

class FlashlightController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var patternJob: Job? = null
    private var torchCameraId: String? = null
    private var maxStrengthLevel: Int = 1

    private val _isFlashlightOn = MutableStateFlow(false)
    val isFlashlightOn: StateFlow<Boolean> = _isFlashlightOn.asStateFlow()

    private val _isSosActive = MutableStateFlow(false)
    val isSosActive: StateFlow<Boolean> = _isSosActive.asStateFlow()

    private val _activeMode = MutableStateFlow(QuickFlashMode.TORCH)
    val activeMode: StateFlow<QuickFlashMode> = _activeMode.asStateFlow()

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId && patternJob == null) {
                _isFlashlightOn.value = enabled
                notifyTorchListeners()
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == torchCameraId && patternJob == null) {
                _isFlashlightOn.value = false
                notifyTorchListeners()
            }
        }
    }

    init {
        findTorchCamera()
        try {
            cameraManager.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
        }
    }

    private fun findTorchCamera() {
        try {
            for (id in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
                if (hasFlash && lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
                    torchCameraId = id
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        maxStrengthLevel = chars.get(
                            CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL
                        ) ?: 1
                    }
                    return
                }
            }
            for (id in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                    torchCameraId = id
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        maxStrengthLevel = chars.get(
                            CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL
                        ) ?: 1
                    }
                    return
                }
            }
        } catch (_: Exception) {
        }
    }

    fun hasFlashUnit(): Boolean {
        if (torchCameraId == null) findTorchCamera()
        return torchCameraId != null
    }

    fun toggleFlashlight(brightness: Float, sosMode: Boolean): Boolean {
        return toggleFlashlight(
            brightness = brightness,
            mode = if (sosMode) QuickFlashMode.SOS else QuickFlashMode.TORCH
        )
    }

    fun toggleFlashlight(brightness: Float, mode: QuickFlashMode): Boolean {
        return if (_isFlashlightOn.value || _isSosActive.value) {
            turnOff()
            false
        } else {
            turnOn(brightness, mode)
            true
        }
    }

    fun turnOn(brightness: Float, sosMode: Boolean) {
        turnOn(
            brightness = brightness,
            mode = if (sosMode) QuickFlashMode.SOS else QuickFlashMode.TORCH
        )
    }

    fun turnOn(brightness: Float, mode: QuickFlashMode) {
        if (RecordingStateHolder.status.value.isRecording) return
        if (torchCameraId == null) findTorchCamera()
        if (torchCameraId == null) return

        patternJob?.cancel()
        patternJob = null
        _activeMode.value = mode

        when (mode) {
            QuickFlashMode.SOS -> {
                _isSosActive.value = true
                _isFlashlightOn.value = true
                patternJob = scope.launch {
                    val pattern = longArrayOf(
                        180, 150, 180, 150, 180, 350, // S (...)
                        450, 150, 450, 150, 450, 350, // O (---)
                        180, 150, 180, 150, 180, 800  // S (...)
                    )
                    while (isActive) {
                        for (i in pattern.indices) {
                            if (!isActive) break
                            val on = (i % 2 == 0)
                            setHardwareTorch(on, brightness)
                            delay(pattern[i])
                        }
                    }
                }
            }

            QuickFlashMode.STROBE -> {
                _isSosActive.value = false
                _isFlashlightOn.value = true
                patternJob = scope.launch {
                    var on = true
                    while (isActive) {
                        setHardwareTorch(on, brightness)
                        on = !on
                        delay(90L)
                    }
                }
            }

            QuickFlashMode.TORCH -> {
                _isSosActive.value = false
                setHardwareTorch(true, brightness)
                _isFlashlightOn.value = true
            }
        }
        notifyTorchListeners()
    }

    fun updateBrightness(brightness: Float) {
        if (RecordingStateHolder.status.value.isRecording) return
        if (_isFlashlightOn.value && patternJob == null) {
            setHardwareTorch(true, brightness)
        }
    }

    fun turnOff() {
        patternJob?.cancel()
        patternJob = null
        _isSosActive.value = false
        setHardwareTorch(false, 0.8f)
        _isFlashlightOn.value = false
        notifyTorchListeners()
    }

    private fun notifyTorchListeners() {
        FlashlightOnlyWidgetProvider.updateAllWidgets(appContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, OnlyFlashTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun setHardwareTorch(enabled: Boolean, brightness: Float) {
        val id = torchCameraId ?: return
        if (enabled && RecordingStateHolder.status.value.isRecording) return
        try {
            if (!enabled) {
                cameraManager.setTorchMode(id, false)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && maxStrengthLevel > 1) {
                val level = (brightness.coerceIn(0.05f, 1f) * maxStrengthLevel)
                    .roundToInt()
                    .coerceIn(1, maxStrengthLevel)
                cameraManager.turnOnTorchWithStrengthLevel(id, level)
            } else {
                cameraManager.setTorchMode(id, true)
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: FlashlightController? = null

        fun getInstance(context: Context): FlashlightController {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: FlashlightController(context).also { INSTANCE = it }
            }
        }
    }
}
