package com.example

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.databinding.ActivityMainBinding
import com.example.hardware.QuickFlashMode
import com.example.ui.MainViewModel
import com.example.ui.components.AppLockOverlay
import com.example.ui.components.QuickWidgetPickerDialog
import com.example.ui.components.VideoPathAndVaultDialog
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AntiFlashLightTheme
import com.example.vault.VaultActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private enum class HomeOverlay {
        NONE,
        SETTINGS,
        QUICK_WIDGET,
        SECURE_VAULT
    }

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()

    private val activeOverlay = MutableStateFlow(HomeOverlay.NONE)
    private var batteryPercent: Int = -1
    private var isDraggingBrightness: Boolean = false
    private var lastToastError: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val cameraGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

        if (cameraGranted) {
            viewModel.startSecretRecording()
        } else {
            Toast.makeText(
                this,
                "Camera permission is required.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private val vaultFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.setCustomVideoPath(uri)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                batteryPercent = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
                updateBottomStatusLine()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeToEdgeInsets()
        setupClickListeners()
        setupBackNavigation()
        setupComposeOverlay()
        observeUiState()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(batteryReceiver, filter)
        }
        if (sticky != null) {
            val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                batteryPercent = ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
                updateBottomStatusLine()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        if (!isChangingConfigurations) {
            viewModel.onAppBackgrounded()
        }
    }

    private fun applyEdgeToEdgeInsets() {
        val baseStart = binding.mainContent.paddingStart
        val baseTop = binding.mainContent.paddingTop
        val baseEnd = binding.mainContent.paddingEnd
        val baseBottom = binding.mainContent.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.mainContent.updatePadding(
                left = baseStart + sysBars.left,
                top = baseTop + sysBars.top,
                right = baseEnd + sysBars.right,
                bottom = baseBottom + sysBars.bottom
            )
            insets
        }
    }

    private fun setupClickListeners() {
        binding.btnSettings.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            activeOverlay.value = HomeOverlay.SETTINGS
        }

        binding.btnTorchContainer.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            viewModel.onCenterButtonTapped()
        }

        binding.btnTorchContainer.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            requestRecordingWithPermissions()
            true
        }

        binding.seekBrightness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val percent = (progress + 5).coerceIn(5, 100)
                binding.torchGaugeView.setBrightnessPercent(percent)
                binding.tvBrightnessValue.text = getString(R.string.brightness_value, percent)
                viewModel.setFlashlightBrightness(percent / 100f)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isDraggingBrightness = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isDraggingBrightness = false
            }
        })

        binding.btnModeTorch.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            viewModel.setQuickFlashMode(QuickFlashMode.TORCH)
        }

        binding.btnModeSos.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            viewModel.setQuickFlashMode(QuickFlashMode.SOS)
        }

        binding.btnModeStrobe.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            viewModel.setQuickFlashMode(QuickFlashMode.STROBE)
        }

        binding.btnQuickWidget.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            activeOverlay.value = HomeOverlay.QUICK_WIDGET
        }

        binding.btnSecureVault.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            startActivity(Intent(this, VaultActivity::class.java))
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (viewModel.isAppLocked.value) {
                        finish()
                    } else if (activeOverlay.value != HomeOverlay.NONE) {
                        activeOverlay.value = HomeOverlay.NONE
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        )
    }

    private fun setupComposeOverlay() {
        binding.composeOverlay.setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val isAppLocked by viewModel.isAppLocked.collectAsStateWithLifecycle()
            val savedVideos by viewModel.savedVideos.collectAsStateWithLifecycle()
            val overlay by activeOverlay.collectAsStateWithLifecycle()

            AntiFlashLightTheme(themeVariant = settings.theme) {
                when {
                    isAppLocked -> {
                        AppLockOverlay(
                            hasPin = settings.protectedPasswordEnabled && settings.protectedPasswordHash.isNotEmpty(),
                            fingerprintEnabled = settings.unlockWithFingerprint,
                            onVerifyPin = { pin -> viewModel.verifyPin(pin) },
                            onRequestBiometric = {
                                launchBiometricPrompt(
                                    title = "Unlock Anti Flash Light",
                                    subtitle = "Verify your fingerprint",
                                    onSuccess = { viewModel.unlockWithBiometricSuccess() },
                                    onFailure = { msg ->
                                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        )
                    }

                    overlay == HomeOverlay.SETTINGS -> {
                        SettingsScreen(
                            settings = settings,
                            savedVideos = savedVideos,
                            onBack = { activeOverlay.value = HomeOverlay.NONE },
                            onSetLanguage = viewModel::setLanguage,
                            onSetTheme = viewModel::setTheme,
                            onUpdateCustomNotification = viewModel::updateCustomNotification,
                            onSetVideoCamera = viewModel::setVideoCamera,
                            onSetVideoQuality = viewModel::setVideoQuality,
                            onSetVideoBitrate = viewModel::setVideoBitrate,
                            onSetVideoStabilization = viewModel::setVideoStabilization,
                            onSetFlashlightWhileRecording = viewModel::setFlashlightWhileRecording,
                            onSetPreviewSize = viewModel::setPreviewSize,
                            onSetInstantRecord = viewModel::setInstantRecord,
                            onSetFps = viewModel::setFps,
                            onSetVideoRatio = viewModel::setVideoRatio,
                            onSetSosMode = viewModel::setSosMode,
                            onSetRecordingDuration = viewModel::setRecordingDuration,
                            onSetVideoSplitSize = viewModel::setVideoSplitSize,
                            onSetRecordWithoutAudio = viewModel::setRecordWithoutAudio,
                            onSetMuteStartRecordSound = viewModel::setMuteStartRecordSound,
                            onSetHideVideoInGallery = viewModel::setHideVideoInGallery,
                            onSetCustomVideoPath = viewModel::setCustomVideoPath,
                            onResetDefaultVideoPath = viewModel::resetVideoPathToDefault,
                            onRefreshSavedVideos = viewModel::refreshSavedVideos,
                            onDeleteSavedVideo = viewModel::deleteVideo,
                            onEnablePin = viewModel::enablePinProtection,
                            onDisablePin = viewModel::disablePinProtection,
                            onSetUnlockWithFingerprint = viewModel::setUnlockWithFingerprint,
                            onSetFlashlightBrightness = viewModel::setFlashlightBrightness,
                            onAuthenticateBiometric = { onSuccess, onFailure ->
                                launchBiometricPrompt(
                                    title = "Enable Fingerprint Unlock",
                                    subtitle = "Confirm your fingerprint",
                                    onSuccess = onSuccess,
                                    onFailure = onFailure
                                )
                            }
                        )
                    }

                    overlay == HomeOverlay.QUICK_WIDGET -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.55f))
                        ) {
                            QuickWidgetPickerDialog(
                                onDismiss = { activeOverlay.value = HomeOverlay.NONE }
                            )
                        }
                    }

                    overlay == HomeOverlay.SECURE_VAULT -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.55f))
                        ) {
                            VideoPathAndVaultDialog(
                                currentPath = settings.videoPathDisplay,
                                hideInGallery = settings.hideVideoInGallery,
                                videos = savedVideos,
                                onPickFolder = { vaultFolderLauncher.launch(null) },
                                onResetDefaultFolder = { viewModel.resetVideoPathToDefault() },
                                onDeleteVideo = viewModel::deleteVideo,
                                onDismiss = { activeOverlay.value = HomeOverlay.NONE }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        viewModel.settings,
                        viewModel.isFlashlightOn,
                        viewModel.recordingStatus
                    ) { settings, isTorchOn, recStatus ->
                        Triple(settings, isTorchOn, recStatus)
                    }.collect { (settings, isTorchOn, recStatus) ->
                        val percent = (settings.flashlightBrightness * 100).roundToInt().coerceIn(5, 100)
                        if (!isDraggingBrightness) {
                            val targetProgress = (percent - 5).coerceIn(0, 95)
                            if (binding.seekBrightness.progress != targetProgress) {
                                binding.seekBrightness.progress = targetProgress
                            }
                            binding.torchGaugeView.setBrightnessPercent(percent)
                            binding.tvBrightnessValue.text =
                                getString(R.string.brightness_value, percent)
                        }

                        binding.torchGaugeView.setTorchActive(isTorchOn)
                        binding.torchGaugeView.setRecording(recStatus.isRecording)

                        val cyan = ContextCompat.getColor(this@MainActivity, R.color.cyan_accent)
                        val white = ContextCompat.getColor(this@MainActivity, R.color.text_primary)
                        val red = ContextCompat.getColor(this@MainActivity, R.color.recording_red)
                        val muted = ContextCompat.getColor(this@MainActivity, R.color.text_secondary)

                        when {
                            recStatus.isRecording -> {
                                binding.tvTorchPrimary.text = getString(R.string.tap_to_stop_record)
                                binding.tvTorchSecondary.text = getString(R.string.recording_in_background)
                                binding.tvTorchSecondary.setTextColor(red)
                                ImageViewCompat.setImageTintList(
                                    binding.ivTorchIcon,
                                    ColorStateList.valueOf(red)
                                )
                            }

                            isTorchOn -> {
                                binding.tvTorchPrimary.text = getString(R.string.tap_to_turn_off)
                                binding.tvTorchSecondary.text = getString(R.string.hold_for_quick_record)
                                binding.tvTorchSecondary.setTextColor(cyan)
                                ImageViewCompat.setImageTintList(
                                    binding.ivTorchIcon,
                                    ColorStateList.valueOf(cyan)
                                )
                            }

                            else -> {
                                binding.tvTorchPrimary.text = getString(R.string.tap_to_turn_on)
                                binding.tvTorchSecondary.text = getString(R.string.hold_for_quick_record)
                                binding.tvTorchSecondary.setTextColor(muted)
                                ImageViewCompat.setImageTintList(
                                    binding.ivTorchIcon,
                                    ColorStateList.valueOf(white)
                                )
                            }
                        }

                        val mode = QuickFlashMode.fromKey(settings.quickFlashMode)
                        updateQuickModeSelection(mode)
                        updateBottomStatusLine(isTorchOn = isTorchOn, isRecording = recStatus.isRecording, mode = mode)

                        val err = recStatus.lastError
                        if (err != null && err != lastToastError) {
                            lastToastError = err
                            Toast.makeText(this@MainActivity, err, Toast.LENGTH_SHORT).show()
                        } else if (err == null) {
                            lastToastError = null
                        }
                    }
                }

                launch {
                    combine(viewModel.isAppLocked, activeOverlay) { locked, overlay ->
                        locked || overlay != HomeOverlay.NONE
                    }.collect { showOverlay ->
                        binding.composeOverlay.visibility = if (showOverlay) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun updateQuickModeSelection(selectedMode: QuickFlashMode) {
        val cyan = ContextCompat.getColor(this, R.color.cyan_accent)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        val muted = ContextCompat.getColor(this, R.color.text_secondary)

        val entries = listOf(
            Triple(QuickFlashMode.TORCH, binding.btnModeTorch, Pair(binding.ivModeTorch, binding.tvModeTorch)),
            Triple(QuickFlashMode.SOS, binding.btnModeSos, Pair(binding.ivModeSos, binding.tvModeSos)),
            Triple(QuickFlashMode.STROBE, binding.btnModeStrobe, Pair(binding.ivModeStrobe, binding.tvModeStrobe))
        )

        for ((mode, container, views) in entries) {
            val isSelected = mode == selectedMode
            container.setBackgroundResource(
                if (isSelected) R.drawable.bg_quick_control_selected
                else R.drawable.bg_quick_control_unselected
            )
            ImageViewCompat.setImageTintList(
                views.first,
                ColorStateList.valueOf(if (isSelected) cyan else muted)
            )
            views.second.setTextColor(if (isSelected) white else muted)
            views.second.setTypeface(
                views.second.typeface,
                if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
        }
    }

    private fun updateBottomStatusLine(
        isTorchOn: Boolean = viewModel.isFlashlightOn.value,
        isRecording: Boolean = viewModel.recordingStatus.value.isRecording,
        mode: QuickFlashMode = QuickFlashMode.fromKey(viewModel.settings.value.quickFlashMode)
    ) {
        val statusLabel = when {
            isRecording -> "Recording"
            isTorchOn && mode == QuickFlashMode.SOS -> "SOS Active"
            isTorchOn && mode == QuickFlashMode.STROBE -> "Strobe Active"
            isTorchOn -> "Torch ON"
            else -> "Ready"
        }
        val batteryLabel = if (batteryPercent >= 0) "$batteryPercent%" else "--%"
        binding.tvBottomStatus.text = "$statusLabel • Battery: $batteryLabel"
    }

    private fun requestRecordingWithPermissions() {
        if (viewModel.recordingStatus.value.isRecording) {
            viewModel.stopSecretRecording()
            return
        }
        val settings = viewModel.settings.value
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (!settings.recordWithoutAudio &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (needed.isEmpty()) {
            viewModel.startSecretRecording()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun launchBiometricPrompt(
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        onFailure(errString.toString())
                    }
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onFailure("Fingerprint not recognized")
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .build()

        prompt.authenticate(promptInfo)
    }
}
