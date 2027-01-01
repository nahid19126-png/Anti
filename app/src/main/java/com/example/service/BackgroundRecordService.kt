package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.data.AppSettings
import com.example.data.ControlPanelConfigStore
import com.example.data.SettingsRepository
import com.example.hardware.FlashlightController
import com.example.hardware.TorchPolicy
import com.example.widget.FlashlightOnlyWidgetProvider
import com.example.widget.FlashlightRecorderWidgetProvider
import com.example.widget.QuickRecordWidgetProvider
import com.example.widget.WidgetConfigStore
import com.example.widget.WidgetMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BackgroundRecordService : LifecycleService() {

    private lateinit var settingsRepository: SettingsRepository
    private var fallbackRecorder: Camera2FallbackRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var timerJob: Job? = null

    private var currentSettings: AppSettings = AppSettings(flashlightWhileRecording = false)
    private var activeWidgetId: Int? = null
    private var activeTileMode: String? = null
    @Volatile
    private var isSessionActiveOrStarting = false
    private var isStoppingManually = false
    private var currentSegment = 1

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val widgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val widgetModeName = intent?.getStringExtra(EXTRA_WIDGET_MODE)
        val fromControlPanelTile = intent?.getBooleanExtra(EXTRA_FROM_TILE, false) ?: false
        val tileMode = intent?.getStringExtra(EXTRA_TILE_MODE)
        // CRITICAL: Never default EXTRA_FLASHLIGHT_ENABLED to true when reading Intent extras.
        val extraFlashlightEnabled = intent?.getBooleanExtra(EXTRA_FLASHLIGHT_ENABLED, false) ?: false
        val extraRecordAudio = intent?.getBooleanExtra(EXTRA_RECORD_AUDIO, true) ?: true

        when (intent?.action) {
            ACTION_STOP_RECORDING -> {
                stopRecordingAndService()
            }
            ACTION_TOGGLE_RECORDING -> {
                if (RecordingStateHolder.status.value.isRecording || isSessionActiveOrStarting) {
                    stopRecordingAndService()
                } else {
                    beginRecordingFlow(
                        appWidgetId = widgetId,
                        widgetModeName = widgetModeName,
                        extraFlashlightEnabled = extraFlashlightEnabled,
                        extraRecordAudio = extraRecordAudio,
                        fromControlPanelTile = fromControlPanelTile,
                        tileMode = tileMode
                    )
                }
            }
            ACTION_START_RECORDING, null -> {
                if (!RecordingStateHolder.status.value.isRecording && !isSessionActiveOrStarting) {
                    beginRecordingFlow(
                        appWidgetId = widgetId,
                        widgetModeName = widgetModeName,
                        extraFlashlightEnabled = extraFlashlightEnabled,
                        extraRecordAudio = extraRecordAudio,
                        fromControlPanelTile = fromControlPanelTile,
                        tileMode = tileMode
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun beginRecordingFlow(
        appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
        widgetModeName: String? = null,
        extraFlashlightEnabled: Boolean = false,
        extraRecordAudio: Boolean = true,
        fromControlPanelTile: Boolean = false,
        tileMode: String? = null
    ) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            // Satisfy startForegroundService contract briefly if launched via PendingIntent.getForegroundService
            try {
                val fallbackNotif = buildDiscreetNotification(currentSettings)
                ServiceCompat.startForeground(this, NOTIFICATION_ID, fallbackNotif, 0)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
            isSessionActiveOrStarting = false
            RecordingStateHolder.update {
                it.copy(
                    isRecording = false,
                    activeWidgetId = null,
                    activeTileMode = null,
                    activeFlashlightEnabled = false,
                    lastError = "Camera permission required"
                )
            }
            notifyShortcutsUpdated()
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    applicationContext,
                    "Camera permission required for background recording.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            stopSelf()
            return
        }

        isSessionActiveOrStarting = true
        activeWidgetId = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) appWidgetId else null
        activeTileMode = if (fromControlPanelTile) tileMode else null

        // Always turn OFF any active standalone torch (Torch/SOS/Strobe) before opening Camera2
        // so stale torch state NEVER leaks when flashlightEnabled == false.
        FlashlightController.getInstance(this).turnOff()

        lifecycleScope.launch {
            val baseSettings = settingsRepository.settingsFlow.first()
            val hasValidWidgetId = appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID
            val isFromWidget = hasValidWidgetId || !widgetModeName.isNullOrBlank()
            val defaultWidgetMode = when (widgetModeName) {
                WidgetMode.FLASHLIGHT_RECORDER.name -> WidgetMode.FLASHLIGHT_RECORDER
                else -> WidgetMode.BACKGROUND_RECORDER
            }
            currentSettings = if (fromControlPanelTile) {
                val tileConfig = ControlPanelConfigStore.getConfig(applicationContext)
                baseSettings.copy(
                    videoCamera = "Back (Main)",
                    videoQuality = tileConfig.resolution,
                    fps = "${tileConfig.fps} FPS",
                    flashlightWhileRecording = extraFlashlightEnabled,
                    recordWithoutAudio = !tileConfig.recordAudio,
                    hideVideoInGallery = true,
                    videoPathUri = "",
                    instantRecord = true
                )
            } else if (isFromWidget) {
                if (hasValidWidgetId && WidgetConfigStore.hasConfig(applicationContext, appWidgetId)) {
                    val widgetConfig = WidgetConfigStore.getConfig(
                        applicationContext,
                        appWidgetId,
                        defaultWidgetMode
                    )
                    baseSettings.copy(
                        videoCamera = widgetConfig.cameraFacing,
                        videoQuality = widgetConfig.resolution,
                        fps = "${widgetConfig.fps} FPS",
                        flashlightWhileRecording = widgetConfig.flashlightEnabled,
                        recordWithoutAudio = !widgetConfig.recordAudio,
                        videoStabilization = widgetConfig.stabilizationEnabled,
                        instantRecord = true
                    )
                } else {
                    // No saved config found for this widget ID: strictly honor Intent extras
                    // and NEVER default flashlightWhileRecording to true or inherit global settings.
                    baseSettings.copy(
                        flashlightWhileRecording = extraFlashlightEnabled,
                        recordWithoutAudio = !extraRecordAudio,
                        instantRecord = true
                    )
                }
            } else {
                baseSettings
            }

            // Apply single centralized TorchPolicy guard before preparing/starting camera
            val sessionFlashAllowed = TorchPolicy.resolveForSession(
                requestedFlashlightEnabled = currentSettings.flashlightWhileRecording,
                cameraFacing = currentSettings.videoCamera
            )
            currentSettings = currentSettings.copy(flashlightWhileRecording = sessionFlashAllowed)
            if (!sessionFlashAllowed) {
                FlashlightController.getInstance(applicationContext).turnOff()
            }

            // If user opted to record audio, check permission safely; fall back to silent video if missing.
            val hasMicPermission = ContextCompat.checkSelfPermission(
                this@BackgroundRecordService,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!currentSettings.recordWithoutAudio && !hasMicPermission) {
                currentSettings = currentSettings.copy(recordWithoutAudio = true)
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        applicationContext,
                        "Microphone permission denied; recording video without audio.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            promoteToForeground(currentSettings)
            acquireWakeLock()

            if (!currentSettings.muteStartRecordSound) {
                playDiscreetBeep()
            }

            if (!currentSettings.instantRecord) {
                delay(800L)
            }

            setupCameraAndStartRecording(currentSettings)
        }
    }

    private fun promoteToForeground(settings: AppSettings) {
        val notification = buildDiscreetNotification(settings)
        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val serviceTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!settings.recordWithoutAudio && hasMicPermission) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceTypes)
        } catch (e: Exception) {
            RecordingStateHolder.update {
                it.copy(isRecording = false, lastError = e.message ?: "Foreground service failed")
            }
            stopSelf()
        }
    }

    private fun buildDiscreetNotification(settings: AppSettings): Notification {
        val stopIntent = Intent(this, BackgroundRecordService::class.java).apply {
            action = ACTION_STOP_RECORDING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val smallIconRes = when (settings.customNotifIcon) {
            "Lightbulb" -> R.drawable.ic_notif_lightbulb
            "Bolt" -> R.drawable.ic_notif_bolt
            else -> R.drawable.ic_notif_flashlight
        }

        val title = settings.customNotifTitle.ifBlank { "Flashlight is ON" }
        val desc = settings.customNotifDesc.ifBlank { "Tap to turn off" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setContentTitle(title)
            .setContentText(desc)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(stopPendingIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Flashlight Status",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Active flashlight status"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun setupCameraAndStartRecording(settings: AppSettings) {
        try {
            startWithCamera2Fallback(settings)
        } catch (e: Exception) {
            RecordingStateHolder.update {
                it.copy(
                    isRecording = false,
                    lastError = e.message ?: "Unable to start camera recording"
                )
            }
            stopRecordingAndService()
        }
    }

    private fun startTimer(settings: AppSettings) {
        timerJob?.cancel()
        val maxDurationSeconds = when (settings.recordingDuration) {
            "5 min" -> 5 * 60L
            "15 min" -> 15 * 60L
            "30 min" -> 30 * 60L
            "60 min" -> 60 * 60L
            else -> Long.MAX_VALUE
        }
        timerJob = lifecycleScope.launch {
            var seconds = 0L
            while (isActive) {
                delay(1000L)
                seconds += 1L
                RecordingStateHolder.update { it.copy(elapsedSeconds = seconds) }
                if (seconds >= maxDurationSeconds) {
                    stopRecordingAndService()
                    break
                }
            }
        }
    }

    private fun startWithCamera2Fallback(settings: AppSettings) {
        currentSegment = 1
        isStoppingManually = false
        val recorder = Camera2FallbackRecorder(
            context = applicationContext,
            onStarted = {
                lifecycleScope.launch(Dispatchers.Main) {
                    RecordingStateHolder.update {
                        it.copy(
                            isRecording = true,
                            elapsedSeconds = 0L,
                            segmentIndex = currentSegment,
                            activeWidgetId = activeWidgetId,
                            activeTileMode = activeTileMode,
                            activeFlashlightEnabled = settings.flashlightWhileRecording,
                            lastError = null
                        )
                    }
                    startTimer(settings)
                    notifyShortcutsUpdated()
                }
            },
            onFinalized = { savedMsg, errMsg ->
                lifecycleScope.launch(Dispatchers.Main) {
                    RecordingStateHolder.update {
                        it.copy(
                            isRecording = false,
                            activeWidgetId = null,
                            activeTileMode = null,
                            activeFlashlightEnabled = false,
                            lastSavedMessage = savedMsg ?: it.lastSavedMessage,
                            lastError = errMsg
                        )
                    }
                    cleanupAndStop()
                }
            }
        )
        fallbackRecorder = recorder
        recorder.start(settings)
    }

    private fun stopRecordingAndService() {
        isStoppingManually = true
        timerJob?.cancel()
        timerJob = null
        val fb = fallbackRecorder
        fallbackRecorder = null
        if (fb != null) {
            fb.stop()
        } else {
            cleanupAndStop()
        }
    }

    private fun cleanupAndStop() {
        isSessionActiveOrStarting = false
        activeWidgetId = null
        activeTileMode = null
        timerJob?.cancel()
        timerJob = null
        fallbackRecorder = null
        FlashlightController.getInstance(applicationContext).turnOff()
        releaseWakeLock()
        RecordingStateHolder.update {
            it.copy(
                isRecording = false,
                activeWidgetId = null,
                activeTileMode = null,
                activeFlashlightEnabled = false
            )
        }
        notifyShortcutsUpdated()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "AntiFlashLight:BackgroundRecordWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(2 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun playDiscreetBeep() {
        try {
            val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 40)
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            lifecycleScope.launch(Dispatchers.Default) {
                delay(200L)
                try {
                    toneGen.release()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun notifyShortcutsUpdated() {
        try {
            QuickRecordWidgetProvider.updateAllWidgets(applicationContext)
            FlashlightOnlyWidgetProvider.updateAllWidgets(applicationContext)
            FlashlightRecorderWidgetProvider.updateAllWidgets(applicationContext)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                listOf(
                    QuickRecordTileService::class.java,
                    FlashRecTileService::class.java,
                    OnlyRecTileService::class.java,
                    OnlyFlashTileService::class.java
                ).forEach { tileClass ->
                    try {
                        TileService.requestListeningState(
                            applicationContext,
                            ComponentName(applicationContext, tileClass)
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        isSessionActiveOrStarting = false
        activeWidgetId = null
        activeTileMode = null
        timerJob?.cancel()
        fallbackRecorder?.stop()
        fallbackRecorder = null
        FlashlightController.getInstance(applicationContext).turnOff()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "anti_flash_light_status"
        const val NOTIFICATION_ID = 4109
        const val ACTION_START_RECORDING = "com.example.action.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.example.action.STOP_RECORDING"
        const val ACTION_TOGGLE_RECORDING = "com.example.action.TOGGLE_RECORDING"
        const val EXTRA_WIDGET_MODE = "com.example.extra.WIDGET_MODE"
        const val EXTRA_FLASHLIGHT_ENABLED = "com.example.extra.FLASHLIGHT_ENABLED"
        const val EXTRA_RECORD_AUDIO = "com.example.extra.RECORD_AUDIO"
        const val EXTRA_FROM_TILE = "com.example.extra.FROM_TILE"
        const val EXTRA_TILE_MODE = "com.example.extra.TILE_MODE"

        fun toggleFromTile(
            context: Context,
            tileMode: String,
            flashlightEnabled: Boolean
        ) {
            val intent = Intent(context, BackgroundRecordService::class.java).apply {
                action = ACTION_TOGGLE_RECORDING
                putExtra(EXTRA_FROM_TILE, true)
                putExtra(EXTRA_TILE_MODE, tileMode)
                putExtra(EXTRA_FLASHLIGHT_ENABLED, flashlightEnabled)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startRecording(context: Context, appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID) {
            val intent = Intent(context, BackgroundRecordService::class.java).apply {
                action = ACTION_START_RECORDING
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, BackgroundRecordService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            context.startService(intent)
        }

        fun toggleRecording(
            context: Context,
            appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
            widgetMode: WidgetMode? = null
        ) {
            val intent = Intent(context, BackgroundRecordService::class.java).apply {
                action = ACTION_TOGGLE_RECORDING
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                }
                if (widgetMode != null) {
                    putExtra(EXTRA_WIDGET_MODE, widgetMode.name)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
