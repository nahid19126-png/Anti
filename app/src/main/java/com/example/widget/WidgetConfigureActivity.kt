package com.example.widget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityWidgetConfigureBinding
import com.example.hardware.CameraCapabilitiesProfile
import com.example.hardware.CameraCapabilityHelper
import com.example.hardware.VideoResolutionOption
import com.google.android.material.textview.MaterialTextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dark-theme XML dialog Activity shown when placing or configuring a 1x1 Home Screen widget.
 * Detects device Camera2/Encoder hardware capabilities asynchronously, disables unsupported
 * resolutions/FPS, supports Suggestion & Random presets, and saves per-appWidgetId settings
 * including flashlightEnabled, recordAudio, and stabilizationEnabled.
 */
class WidgetConfigureActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWidgetConfigureBinding

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var widgetMode: WidgetMode
    private var capabilityProfile: CameraCapabilitiesProfile? = null
    private var isScanning: Boolean = true

    private var cameraFacing: String = "Back (Main)"
    private var selectedResolution: VideoResolutionOption = VideoResolutionOption.P1080
    private var selectedFps: Int = 30
    private var flashlightEnabled: Boolean = false
    private var recordAudio: Boolean = true
    private var stabilizationEnabled: Boolean = false
    private var backgroundOpacity: Int = 100
    private var showTag: Boolean = true
    private var isSyncingSwitches: Boolean = false

    private var pendingSaveConfig: WidgetConfig? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val cameraGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        val config = pendingSaveConfig
        pendingSaveConfig = null

        if (cameraGranted && config != null) {
            if (config.recordAudio && !micGranted) {
                Toast.makeText(
                    this,
                    "Microphone permission denied; widget will record video without audio until enabled.",
                    Toast.LENGTH_LONG
                ).show()
            }
            commitAndFinish(config)
        } else {
            showStatusBanner("Camera permission is required for direct background widget recording.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val appWidgetManager = AppWidgetManager.getInstance(this)
        val providerClassName = appWidgetManager.getAppWidgetInfo(appWidgetId)?.provider?.className
        val detectedMode = when (providerClassName) {
            FlashlightRecorderWidgetProvider::class.java.name -> WidgetMode.FLASHLIGHT_RECORDER
            else -> WidgetMode.BACKGROUND_RECORDER
        }

        val existing = if (WidgetConfigStore.hasConfig(this, appWidgetId)) {
            WidgetConfigStore.getConfig(this, appWidgetId, detectedMode)
        } else {
            null
        }

        widgetMode = existing?.mode ?: detectedMode
        cameraFacing = existing?.cameraFacing ?: "Back (Main)"
        selectedResolution = VideoResolutionOption.fromLabel(existing?.resolution ?: "1080p")
        selectedFps = existing?.fps ?: 30
        flashlightEnabled = existing?.flashlightEnabled ?: (widgetMode == WidgetMode.FLASHLIGHT_RECORDER)
        recordAudio = existing?.recordAudio ?: true
        stabilizationEnabled = existing?.stabilizationEnabled ?: false
        backgroundOpacity = existing?.backgroundOpacity ?: 100
        showTag = existing?.showTag ?: true

        binding = ActivityWidgetConfigureBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyInsets()
        bindHeader()
        bindListeners()
        syncSwitchesToState()
        updateChipVisuals()
        inspectCapabilitiesForCamera(cameraFacing)
    }

    private fun applyInsets() {
        val basePad = (16 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.widgetDialogScrim) { view, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = basePad + sysBars.left,
                top = basePad + sysBars.top,
                right = basePad + sysBars.right,
                bottom = basePad + sysBars.bottom
            )
            insets
        }
    }

    private fun bindHeader() {
        val isFlashMode = widgetMode == WidgetMode.FLASHLIGHT_RECORDER
        binding.tvWidgetDialogTitle.text = if (isFlashMode) {
            "Flashlight + Recorder"
        } else {
            "Background Recorder"
        }
        binding.ivWidgetTypeIcon.setImageResource(
            if (isFlashMode) R.drawable.ic_notif_flashlight else R.drawable.ic_notif_videocam
        )
    }

    private fun bindListeners() {
        binding.widgetDialogScrim.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        // Consume clicks inside the card so tapping the dialog does not dismiss it
        binding.widgetDialogCard.setOnClickListener { }

        binding.btnCancelWidget.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }

        binding.btnSuggestion.setOnClickListener {
            val profile = capabilityProfile ?: return@setOnClickListener
            selectedResolution = profile.suggestedResolution
            selectedFps = profile.suggestedFps
            updateChipVisuals()
            updateStabilizationRowState()
            showStatusBanner(
                "Suggested max safe profile: ${profile.suggestedResolution.label} • ${profile.suggestedFps} FPS"
            )
        }

        binding.btnRandom.setOnClickListener {
            val profile = capabilityProfile ?: return@setOnClickListener
            val validRes = profile.supportedResolutions.toList()
            if (validRes.isNotEmpty()) {
                val randomRes = validRes.random()
                val validFps = profile.supportedFpsByResolution[randomRes].orEmpty().ifEmpty { listOf(30) }
                val randomFps = validFps.random()
                selectedResolution = randomRes
                selectedFps = randomFps
                updateChipVisuals()
                updateStabilizationRowState()
                showStatusBanner("Random safe preset: ${randomRes.label} • $randomFps FPS")
            }
        }

        binding.chipCameraBack.setOnClickListener {
            if (cameraFacing != "Back (Main)") {
                cameraFacing = "Back (Main)"
                hideStatusBanner()
                updateChipVisuals()
                inspectCapabilitiesForCamera(cameraFacing)
            }
        }

        binding.chipCameraFront.setOnClickListener {
            if (cameraFacing != "Front") {
                cameraFacing = "Front"
                hideStatusBanner()
                updateChipVisuals()
                inspectCapabilitiesForCamera(cameraFacing)
            }
        }

        resolutionChipPairs().forEach { (res, chip) ->
            chip.setOnClickListener {
                val supported = capabilityProfile?.supportedResolutions?.contains(res) ?: true
                if (!isScanning && supported) {
                    selectedResolution = res
                    val validFps = capabilityProfile?.supportedFpsByResolution?.get(res).orEmpty()
                    if (validFps.isNotEmpty() && selectedFps !in validFps) {
                        selectedFps = validFps.maxOrNull() ?: 30
                    }
                    hideStatusBanner()
                    updateChipVisuals()
                    updateStabilizationRowState()
                }
            }
        }

        fpsChipPairs().forEach { (fps, chip) ->
            chip.setOnClickListener {
                val allowedFps = capabilityProfile?.supportedFpsByResolution?.get(selectedResolution).orEmpty()
                val supported = capabilityProfile == null || fps in allowedFps
                if (!isScanning && supported) {
                    selectedFps = fps
                    hideStatusBanner()
                    updateChipVisuals()
                    updateStabilizationRowState()
                }
            }
        }

        binding.rowFlashlight.setOnClickListener {
            if (binding.switchFlashlight.isEnabled) {
                binding.switchFlashlight.toggle()
            }
        }
        binding.switchFlashlight.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingSwitches) return@setOnCheckedChangeListener
            val hasFlash = capabilityProfile?.hasFlashUnit ?: (cameraFacing != "Front")
            flashlightEnabled = isChecked && hasFlash
            if (isChecked && !hasFlash) {
                isSyncingSwitches = true
                binding.switchFlashlight.isChecked = false
                isSyncingSwitches = false
            }
            updateFlashlightRowState(hasFlash)
        }

        binding.rowRecordAudio.setOnClickListener {
            binding.switchRecordAudio.toggle()
        }
        binding.switchRecordAudio.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingSwitches) return@setOnCheckedChangeListener
            recordAudio = isChecked
            updateRecordAudioRowState()
        }

        binding.rowStabilization.setOnClickListener {
            binding.switchStabilization.toggle()
        }
        binding.switchStabilization.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingSwitches) return@setOnCheckedChangeListener
            stabilizationEnabled = isChecked
            updateStabilizationRowState()
        }

        binding.seekBgOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (isSyncingSwitches) return
                backgroundOpacity = progress.coerceIn(0, 100)
                updateBgOpacityState()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.rowShowTag.setOnClickListener {
            binding.switchShowTag.toggle()
        }
        binding.switchShowTag.setOnCheckedChangeListener { _, isChecked ->
            if (isSyncingSwitches) return@setOnCheckedChangeListener
            showTag = isChecked
            updateShowTagRowState()
        }

        binding.btnSaveWidget.setOnClickListener {
            if (isScanning) return@setOnClickListener
            val hasFlash = capabilityProfile?.hasFlashUnit ?: (cameraFacing != "Front")
            val finalFlashlight = binding.switchFlashlight.isChecked && flashlightEnabled && hasFlash
            val finalRecordAudio = binding.switchRecordAudio.isChecked && recordAudio
            val finalStabilization = binding.switchStabilization.isChecked && stabilizationEnabled
            val finalBgOpacity = binding.seekBgOpacity.progress.coerceIn(0, 100)
            val finalShowTag = binding.switchShowTag.isChecked && showTag
            val config = WidgetConfig(
                appWidgetId = appWidgetId,
                mode = widgetMode,
                cameraFacing = cameraFacing,
                resolution = selectedResolution.label,
                fps = selectedFps,
                flashlightEnabled = finalFlashlight,
                recordAudio = finalRecordAudio,
                stabilizationEnabled = finalStabilization,
                backgroundOpacity = finalBgOpacity,
                showTag = finalShowTag
            )

            val missingPermissions = buildList {
                if (ContextCompat.checkSelfPermission(
                        this@WidgetConfigureActivity,
                        Manifest.permission.CAMERA
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.CAMERA)
                }
                if (config.recordAudio &&
                    ContextCompat.checkSelfPermission(
                        this@WidgetConfigureActivity,
                        Manifest.permission.RECORD_AUDIO
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.RECORD_AUDIO)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this@WidgetConfigureActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            if (missingPermissions.isEmpty()) {
                commitAndFinish(config)
            } else {
                pendingSaveConfig = config
                permissionLauncher.launch(missingPermissions.toTypedArray())
            }
        }
    }

    private fun inspectCapabilitiesForCamera(facing: String) {
        isScanning = true
        binding.layoutScanning.visibility = View.VISIBLE
        binding.btnSuggestion.isEnabled = false
        binding.btnRandom.isEnabled = false
        binding.btnSaveWidget.isEnabled = false
        updateChipVisuals()

        lifecycleScope.launch {
            val detected = withContext(Dispatchers.IO) {
                CameraCapabilityHelper.inspect(this@WidgetConfigureActivity, facing)
            }
            capabilityProfile = detected
            isScanning = false

            if (selectedResolution !in detected.supportedResolutions) {
                selectedResolution = detected.suggestedResolution
            }
            val allowedFps = detected.supportedFpsByResolution[selectedResolution].orEmpty()
            if (selectedFps !in allowedFps) {
                selectedFps = allowedFps.maxOrNull() ?: detected.suggestedFps
            }
            if (!detected.hasFlashUnit) {
                flashlightEnabled = false
            }

            binding.layoutScanning.visibility = View.GONE
            binding.btnSuggestion.isEnabled = true
            binding.btnRandom.isEnabled = true
            binding.btnSaveWidget.isEnabled = true
            binding.tvMaxHardware.text =
                "Max hardware: ${detected.maxDetectedWidth}x${detected.maxDetectedHeight}"

            syncSwitchesToState()
            updateFlashlightRowState(detected.hasFlashUnit)
            updateStabilizationRowState()
            updateChipVisuals()
        }
    }

    private fun syncSwitchesToState() {
        isSyncingSwitches = true
        binding.switchFlashlight.isChecked = flashlightEnabled
        binding.switchRecordAudio.isChecked = recordAudio
        binding.switchStabilization.isChecked = stabilizationEnabled
        binding.seekBgOpacity.progress = backgroundOpacity.coerceIn(0, 100)
        binding.switchShowTag.isChecked = showTag
        isSyncingSwitches = false
        updateFlashlightRowState(capabilityProfile?.hasFlashUnit ?: (cameraFacing != "Front"))
        updateRecordAudioRowState()
        updateStabilizationRowState()
        updateBgOpacityState()
        updateShowTagRowState()
    }

    private fun updateFlashlightRowState(hasFlash: Boolean) {
        binding.switchFlashlight.isEnabled = hasFlash
        binding.rowFlashlight.alpha = if (hasFlash) 1.0f else 0.45f
        if (!hasFlash) {
            isSyncingSwitches = true
            binding.switchFlashlight.isChecked = false
            isSyncingSwitches = false
            flashlightEnabled = false
            binding.tvFlashlightBadge.text = "UNAVAILABLE"
            binding.tvFlashlightBadge.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            binding.tvFlashlightSubtitle.text = "Not available on selected camera"
        } else {
            val isOn = flashlightEnabled && binding.switchFlashlight.isChecked
            binding.tvFlashlightBadge.text = if (isOn) "ON" else "OFF"
            binding.tvFlashlightBadge.setTextColor(
                ContextCompat.getColor(this, if (isOn) R.color.cyan_accent else R.color.text_secondary)
            )
            binding.tvFlashlightSubtitle.text = if (isOn) {
                "Turn torch ON automatically when widget starts"
            } else {
                "Keep flashlight OFF during recording"
            }
        }
    }

    private fun updateRecordAudioRowState() {
        val isOn = recordAudio && binding.switchRecordAudio.isChecked
        binding.tvRecordAudioBadge.text = if (isOn) "ON" else "OFF"
        binding.tvRecordAudioBadge.setTextColor(
            ContextCompat.getColor(this, if (isOn) R.color.cyan_accent else R.color.text_secondary)
        )
        binding.tvRecordAudioSubtitle.text = if (isOn) {
            "Include microphone audio during background recording"
        } else {
            "Microphone OFF — record silent video without audio"
        }
    }

    private fun updateStabilizationRowState() {
        val profile = capabilityProfile
        val safe = CameraCapabilityHelper.isStabilizationSafeFor(
            profile = profile,
            resolution = selectedResolution,
            fps = selectedFps
        )
        val isOn = stabilizationEnabled && binding.switchStabilization.isChecked
        binding.tvStabilizationBadge.text = if (isOn) "ON" else "OFF"
        binding.tvStabilizationBadge.setTextColor(
            ContextCompat.getColor(this, if (isOn) R.color.cyan_accent else R.color.text_secondary)
        )
        binding.tvStabilizationSubtitle.text = when {
            profile != null && !profile.supportsVideoStabilization && !profile.supportsOpticalStabilization ->
                "Hardware stabilization unavailable; recording will fall back safely"
            isOn && !safe ->
                "May be unsupported at ${selectedResolution.label} ${selectedFps}fps — will fall back safely"
            else ->
                "Reduces motion shake; may crop edges or not be supported on all resolutions/FPS"
        }
    }

    private fun updateBgOpacityState() {
        val pct = backgroundOpacity.coerceIn(0, 100)
        binding.tvBgOpacityValue.text = "$pct%"
        binding.tvBgOpacitySubtitle.text = when {
            pct == 0 -> "Fully transparent background — wallpaper shows through"
            pct == 100 -> "Solid dark widget card (0% = transparent)"
            else -> "Translucent dark background at $pct% opacity"
        }
    }

    private fun updateShowTagRowState() {
        val isOn = showTag && binding.switchShowTag.isChecked
        binding.tvShowTagBadge.text = if (isOn) "ON" else "OFF"
        binding.tvShowTagBadge.setTextColor(
            ContextCompat.getColor(this, if (isOn) R.color.cyan_accent else R.color.text_secondary)
        )
        binding.tvShowTagSubtitle.text = if (isOn) {
            "Show mode and resolution/FPS label on widget"
        } else {
            "Hide text tag on widget (icon only; settings still apply)"
        }
    }

    private fun updateChipVisuals() {
        styleChip(
            chip = binding.chipCameraBack,
            selected = cameraFacing == "Back (Main)",
            enabled = true
        )
        styleChip(
            chip = binding.chipCameraFront,
            selected = cameraFacing == "Front",
            enabled = true
        )

        val supportedRes = capabilityProfile?.supportedResolutions
        resolutionChipPairs().forEach { (res, chip) ->
            val enabled = !isScanning && (supportedRes == null || res in supportedRes)
            styleChip(
                chip = chip,
                selected = selectedResolution == res,
                enabled = enabled
            )
        }

        val allowedFps = capabilityProfile?.supportedFpsByResolution?.get(selectedResolution).orEmpty()
        fpsChipPairs().forEach { (fps, chip) ->
            val enabled = !isScanning && (capabilityProfile == null || fps in allowedFps)
            styleChip(
                chip = chip,
                selected = selectedFps == fps,
                enabled = enabled
            )
        }
    }

    private fun styleChip(chip: MaterialTextView, selected: Boolean, enabled: Boolean) {
        val cyan = ContextCompat.getColor(this, R.color.cyan_accent)
        val white = ContextCompat.getColor(this, R.color.text_primary)
        val muted = ContextCompat.getColor(this, R.color.text_secondary)

        chip.isEnabled = enabled
        chip.alpha = if (enabled) 1.0f else 0.42f
        chip.setBackgroundResource(
            when {
                !enabled -> R.drawable.bg_widget_chip_disabled
                selected -> R.drawable.bg_widget_chip_selected
                else -> R.drawable.bg_widget_chip_unselected
            }
        )
        chip.setTextColor(
            when {
                !enabled -> muted
                selected -> cyan
                else -> white
            }
        )
        chip.setTypeface(
            chip.typeface,
            if (selected) Typeface.BOLD else Typeface.NORMAL
        )
    }

    private fun showStatusBanner(message: String) {
        binding.tvStatusBanner.text = message
        binding.tvStatusBanner.visibility = View.VISIBLE
    }

    private fun hideStatusBanner() {
        binding.tvStatusBanner.visibility = View.GONE
    }

    private fun commitAndFinish(config: WidgetConfig) {
        WidgetConfigStore.saveConfig(this, config)
        val appWidgetManager = AppWidgetManager.getInstance(this)
        if (config.mode == WidgetMode.FLASHLIGHT_RECORDER) {
            FlashlightRecorderWidgetProvider.updateWidget(this, appWidgetManager, appWidgetId)
        } else {
            QuickRecordWidgetProvider.updateWidget(this, appWidgetManager, appWidgetId)
        }
        val resultValue = Intent().apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        setResult(RESULT_OK, resultValue)
        finish()
    }

    private fun resolutionChipPairs(): List<Pair<VideoResolutionOption, MaterialTextView>> {
        return listOf(
            VideoResolutionOption.P360 to binding.chipRes360p,
            VideoResolutionOption.P480 to binding.chipRes480p,
            VideoResolutionOption.P720 to binding.chipRes720p,
            VideoResolutionOption.P1080 to binding.chipRes1080p,
            VideoResolutionOption.P2K to binding.chipRes2k,
            VideoResolutionOption.P4K to binding.chipRes4k
        )
    }

    private fun fpsChipPairs(): List<Pair<Int, MaterialTextView>> {
        return listOf(
            24 to binding.chipFps24,
            30 to binding.chipFps30,
            60 to binding.chipFps60,
            120 to binding.chipFps120
        )
    }
}
