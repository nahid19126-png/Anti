package com.example.ui.screens

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.AppSettings
import com.example.data.ControlPanelConfig
import com.example.data.ControlPanelConfigStore
import com.example.data.StringsLocalization
import com.example.hardware.CameraCapabilitiesProfile
import com.example.hardware.CameraCapabilityHelper
import com.example.hardware.VideoResolutionOption
import com.example.service.FlashRecTileService
import com.example.service.OnlyFlashTileService
import com.example.service.OnlyRecTileService
import com.example.service.SavedVideoItem
import com.example.ui.components.AppRatingDialog
import com.example.ui.components.CustomNotificationDialog
import com.example.ui.components.SetPinDialog
import com.example.ui.components.VideoPathAndVaultDialog
import com.example.ui.theme.AccentBlue
import com.example.ui.theme.DividerSubtle
import com.example.ui.theme.SectionBlue
import com.example.ui.theme.SwitchThumb
import com.example.ui.theme.SwitchTrackChecked
import com.example.ui.theme.SwitchTrackUnchecked
import com.example.ui.theme.TextSecondary
import com.example.widget.FlashlightRecorderWidgetProvider
import com.example.widget.QuickRecordWidgetProvider
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    savedVideos: List<SavedVideoItem>,
    onBack: () -> Unit,
    onSetLanguage: (String) -> Unit,
    onSetTheme: (String) -> Unit,
    onUpdateCustomNotification: (String, String, String) -> Unit,
    onSetVideoCamera: (String) -> Unit,
    onSetVideoQuality: (String) -> Unit,
    onSetVideoBitrate: (String) -> Unit,
    onSetVideoStabilization: (Boolean) -> Unit,
    onSetFlashlightWhileRecording: (Boolean) -> Unit,
    onSetPreviewSize: (String) -> Unit,
    onSetInstantRecord: (Boolean) -> Unit,
    onSetFps: (String) -> Unit,
    onSetVideoRatio: (String) -> Unit,
    onSetSosMode: (Boolean) -> Unit,
    onSetRecordingDuration: (String) -> Unit,
    onSetVideoSplitSize: (String) -> Unit,
    onSetRecordWithoutAudio: (Boolean) -> Unit,
    onSetMuteStartRecordSound: (Boolean) -> Unit,
    onSetHideVideoInGallery: (Boolean) -> Unit,
    onSetCustomVideoPath: (Uri) -> Unit,
    onResetDefaultVideoPath: () -> Unit,
    onRefreshSavedVideos: () -> Unit,
    onDeleteSavedVideo: (SavedVideoItem) -> Unit,
    onEnablePin: (String) -> Unit,
    onDisablePin: () -> Unit,
    onSetUnlockWithFingerprint: (Boolean) -> Unit,
    onSetFlashlightBrightness: (Float) -> Unit,
    onAuthenticateBiometric: (onSuccess: () -> Unit, onFailure: (String) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val strings = remember(settings.language) {
        StringsLocalization.forLanguage(settings.language)
    }

    var expandedKey by remember { mutableStateOf<String?>(null) }
    var showCustomNotifDialog by remember { mutableStateOf(false) }
    var showSetPinDialog by remember { mutableStateOf(false) }
    var showVideoPathDialog by remember { mutableStateOf(false) }
    var showAppRatingDialog by remember { mutableStateOf(false) }
    var showWidgetPickerDialog by remember { mutableStateOf(false) }
    var showControlPanelTilePicker by remember { mutableStateOf(false) }

    var cpConfig by remember { mutableStateOf(ControlPanelConfigStore.getConfig(context)) }
    var cpHardwareProfile by remember { mutableStateOf<CameraCapabilitiesProfile?>(null) }

    LaunchedEffect(Unit) {
        val detected = withContext(Dispatchers.IO) {
            CameraCapabilityHelper.inspect(context, "Back (Main)")
        }
        cpHardwareProfile = detected
    }

    val unsupportedCpResolutions = remember(cpHardwareProfile) {
        val profile = cpHardwareProfile ?: return@remember emptySet<String>()
        ControlPanelConfig.RESOLUTION_OPTIONS.filter { label ->
            VideoResolutionOption.fromLabel(label) !in profile.supportedResolutions
        }.toSet()
    }

    val unsupportedCpFps = remember(cpHardwareProfile, cpConfig.resolution) {
        val profile = cpHardwareProfile ?: return@remember emptySet<String>()
        val resOption = VideoResolutionOption.fromLabel(cpConfig.resolution)
        val effectiveRes = if (resOption in profile.supportedResolutions) {
            resOption
        } else {
            profile.suggestedResolution
        }
        val allowed = profile.supportedFpsByResolution[effectiveRes].orEmpty()
        if (allowed.isEmpty()) {
            emptySet()
        } else {
            ControlPanelConfig.FPS_OPTIONS
                .filter { it !in allowed }
                .map { "$it FPS" }
                .toSet()
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onSetCustomVideoPath(uri)
        }
    }

    fun toggleDropdown(key: String) {
        expandedKey = if (expandedKey == key) null else key
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
        ) {
            // Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = strings.settingsTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 36.dp)
            ) {
                // SECTION: LANGUAGE
                item {
                    SectionHeader(
                        icon = Icons.Outlined.Language,
                        title = strings.sectionLanguage
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.changeLanguage,
                        selectedValue = settings.language,
                        options = listOf("English", "Bangla", "Hindi"),
                        isExpanded = expandedKey == "language",
                        onToggleExpand = { toggleDropdown("language") },
                        onSelectOption = {
                            onSetLanguage(it)
                            expandedKey = null
                        },
                        testTag = "setting_language"
                    )
                }

                // SECTION: SHORTCUTS & THEME
                item {
                    SectionHeader(
                        icon = Icons.Outlined.DashboardCustomize,
                        title = strings.sectionShortcutsTheme
                    )
                }
                item {
                    ActionSettingRow(
                        title = strings.quickRecord,
                        subtitle = strings.quickRecordSub,
                        onClick = { showWidgetPickerDialog = true },
                        testTag = "setting_quick_record"
                    )
                }
                item {
                    ActionSettingRow(
                        title = strings.quickSettingsShortcut,
                        subtitle = strings.quickSettingsShortcutSub,
                        onClick = { showControlPanelTilePicker = true },
                        testTag = "setting_quick_settings"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.themeTitle,
                        selectedValue = settings.theme,
                        options = listOf("Default", "Pure Black", "Midnight"),
                        isExpanded = expandedKey == "theme",
                        onToggleExpand = { toggleDropdown("theme") },
                        onSelectOption = {
                            onSetTheme(it)
                            expandedKey = null
                        },
                        testTag = "setting_theme"
                    )
                }
                item {
                    ActionSettingRow(
                        title = strings.customNotification,
                        subtitle = strings.customNotificationSub,
                        onClick = { showCustomNotifDialog = true },
                        showDivider = false,
                        testTag = "setting_custom_notification"
                    )
                }

                // SECTION: CONTROL PANEL TILES
                item {
                    SectionHeader(
                        icon = Icons.Outlined.Tune,
                        title = "CONTROL PANEL"
                    )
                }
                item {
                    val resSubtitle = if (cpConfig.resolution in unsupportedCpResolutions) {
                        "${cpConfig.resolution} (safe fallback on this device)"
                    } else {
                        cpConfig.resolution
                    }
                    DropdownSettingRow(
                        title = "Resolution",
                        selectedValue = resSubtitle,
                        rawSelectedValue = cpConfig.resolution,
                        options = ControlPanelConfig.RESOLUTION_OPTIONS,
                        disabledOptions = unsupportedCpResolutions,
                        isExpanded = expandedKey == "cp_resolution",
                        onToggleExpand = { toggleDropdown("cp_resolution") },
                        onSelectOption = { chosenRes ->
                            val profile = cpHardwareProfile
                            val chosenOption = VideoResolutionOption.fromLabel(chosenRes)
                            val allowedFps = profile?.supportedFpsByResolution?.get(chosenOption).orEmpty()
                            val safeFps = if (allowedFps.isNotEmpty() && cpConfig.fps !in allowedFps) {
                                allowedFps.filter { it <= 30 }.maxOrNull() ?: allowedFps.first()
                            } else {
                                cpConfig.fps
                            }
                            val updated = cpConfig.copy(
                                resolution = chosenRes,
                                fps = safeFps
                            )
                            cpConfig = updated
                            ControlPanelConfigStore.saveConfig(context, updated)
                            expandedKey = null
                        },
                        testTag = "setting_cp_resolution"
                    )
                }
                item {
                    val fpsLabel = "${cpConfig.fps} FPS"
                    val fpsOptions = ControlPanelConfig.FPS_OPTIONS.map { "$it FPS" }
                    val fpsSubtitle = if (fpsLabel in unsupportedCpFps) {
                        "$fpsLabel (safe fallback on this device)"
                    } else {
                        fpsLabel
                    }
                    DropdownSettingRow(
                        title = "FPS",
                        selectedValue = fpsSubtitle,
                        rawSelectedValue = fpsLabel,
                        options = fpsOptions,
                        disabledOptions = unsupportedCpFps,
                        isExpanded = expandedKey == "cp_fps",
                        onToggleExpand = { toggleDropdown("cp_fps") },
                        onSelectOption = { chosenLabel ->
                            val parsedFps = chosenLabel.substringBefore(" ").toIntOrNull()
                                ?: ControlPanelConfig.DEFAULT_FPS
                            val updated = cpConfig.copy(fps = parsedFps)
                            cpConfig = updated
                            ControlPanelConfigStore.saveConfig(context, updated)
                            expandedKey = null
                        },
                        testTag = "setting_cp_fps"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = "Silent Recording",
                        subtitle = if (!cpConfig.recordAudio) {
                            "Silent ON (default) — Control Panel tiles record video only"
                        } else {
                            "Microphone audio ON for Flash + Rec and Only Rec tiles"
                        },
                        checked = !cpConfig.recordAudio,
                        onCheckedChange = { silent ->
                            val updated = cpConfig.copy(recordAudio = !silent)
                            cpConfig = updated
                            ControlPanelConfigStore.saveConfig(context, updated)
                        },
                        showDivider = false,
                        testTag = "setting_cp_silent"
                    )
                }

                // SECTION: CAMERA & VIDEO
                item {
                    SectionHeader(
                        icon = Icons.Outlined.Videocam,
                        title = strings.sectionCameraVideo
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.videoCamera,
                        selectedValue = settings.videoCamera,
                        options = listOf("Back (Main)", "Front"),
                        isExpanded = expandedKey == "camera",
                        onToggleExpand = { toggleDropdown("camera") },
                        onSelectOption = {
                            onSetVideoCamera(it)
                            expandedKey = null
                        },
                        testTag = "setting_video_camera"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.videoQuality,
                        selectedValue = settings.videoQuality,
                        options = listOf("4K", "2K", "1080p"),
                        isExpanded = expandedKey == "quality",
                        onToggleExpand = { toggleDropdown("quality") },
                        onSelectOption = {
                            onSetVideoQuality(it)
                            expandedKey = null
                        },
                        testTag = "setting_video_quality"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.videoBitrate,
                        selectedValue = settings.videoBitrate,
                        options = listOf("Low", "Standard", "High"),
                        isExpanded = expandedKey == "bitrate",
                        onToggleExpand = { toggleDropdown("bitrate") },
                        onSelectOption = {
                            onSetVideoBitrate(it)
                            expandedKey = null
                        },
                        testTag = "setting_video_bitrate"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.videoStabilization,
                        subtitle = strings.videoStabilizationSub,
                        checked = settings.videoStabilization,
                        onCheckedChange = onSetVideoStabilization,
                        testTag = "setting_stabilization"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.flashlightWhileRecording,
                        subtitle = strings.flashlightWhileRecordingSub,
                        checked = settings.flashlightWhileRecording,
                        onCheckedChange = onSetFlashlightWhileRecording,
                        testTag = "setting_flash_while_recording"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.previewSize,
                        selectedValue = settings.previewSize,
                        options = listOf("Hidden", "Small", "Medium"),
                        isExpanded = expandedKey == "preview",
                        onToggleExpand = { toggleDropdown("preview") },
                        onSelectOption = {
                            onSetPreviewSize(it)
                            expandedKey = null
                        },
                        showDivider = false,
                        testTag = "setting_preview_size"
                    )
                }

                // SECTION: RECORDING & AUDIO
                item {
                    SectionHeader(
                        icon = Icons.Outlined.Mic,
                        title = strings.sectionRecordingAudio
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.instantRecord,
                        subtitle = strings.instantRecordSub,
                        checked = settings.instantRecord,
                        onCheckedChange = onSetInstantRecord,
                        testTag = "setting_instant_record"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.fpsTitle,
                        selectedValue = settings.fps,
                        options = listOf("30 FPS", "60 FPS", "120 FPS"),
                        isExpanded = expandedKey == "fps",
                        onToggleExpand = { toggleDropdown("fps") },
                        onSelectOption = {
                            onSetFps(it)
                            expandedKey = null
                        },
                        testTag = "setting_fps"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.videoRatio,
                        selectedValue = settings.videoRatio,
                        options = listOf("9:16", "16:9"),
                        isExpanded = expandedKey == "ratio",
                        onToggleExpand = { toggleDropdown("ratio") },
                        onSelectOption = {
                            onSetVideoRatio(it)
                            expandedKey = null
                        },
                        testTag = "setting_ratio"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.sosMode,
                        subtitle = strings.sosModeSub,
                        checked = settings.sosMode,
                        onCheckedChange = onSetSosMode,
                        testTag = "setting_sos_mode"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.recordingDuration,
                        selectedValue = settings.recordingDuration,
                        options = listOf("Unlimited", "5 min", "15 min", "30 min", "60 min"),
                        isExpanded = expandedKey == "duration",
                        onToggleExpand = { toggleDropdown("duration") },
                        onSelectOption = {
                            onSetRecordingDuration(it)
                            expandedKey = null
                        },
                        testTag = "setting_duration"
                    )
                }
                item {
                    DropdownSettingRow(
                        title = strings.videoSplitSize,
                        selectedValue = settings.videoSplitSize,
                        options = listOf("1 GB", "2 GB", "4 GB"),
                        isExpanded = expandedKey == "split",
                        onToggleExpand = { toggleDropdown("split") },
                        onSelectOption = {
                            onSetVideoSplitSize(it)
                            expandedKey = null
                        },
                        testTag = "setting_split_size"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.recordWithoutAudio,
                        subtitle = strings.recordWithoutAudioSub,
                        checked = settings.recordWithoutAudio,
                        onCheckedChange = onSetRecordWithoutAudio,
                        testTag = "setting_without_audio"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.muteStartRecordSound,
                        subtitle = strings.muteStartRecordSoundSub,
                        checked = settings.muteStartRecordSound,
                        onCheckedChange = onSetMuteStartRecordSound,
                        showDivider = false,
                        testTag = "setting_mute_start_sound"
                    )
                }

                // SECTION: STORAGE & SECURITY
                item {
                    SectionHeader(
                        icon = Icons.Outlined.Shield,
                        title = strings.sectionStorageSecurity
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.hideVideoInGallery,
                        subtitle = strings.hideVideoInGallerySub,
                        checked = settings.hideVideoInGallery,
                        onCheckedChange = onSetHideVideoInGallery,
                        testTag = "setting_hide_gallery"
                    )
                }
                item {
                    ActionSettingRow(
                        title = strings.videoPath,
                        subtitle = if (settings.hideVideoInGallery) {
                            "Hidden Vault (.nomedia)"
                        } else {
                            settings.videoPathDisplay
                        },
                        onClick = {
                            onRefreshSavedVideos()
                            showVideoPathDialog = true
                        },
                        testTag = "setting_video_path"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.protectedPassword,
                        subtitle = strings.protectedPasswordSub,
                        checked = settings.protectedPasswordEnabled,
                        onCheckedChange = { enable ->
                            if (enable) {
                                showSetPinDialog = true
                            } else {
                                onDisablePin()
                            }
                        },
                        testTag = "setting_protected_password"
                    )
                }
                item {
                    ToggleSettingRow(
                        title = strings.unlockWithFingerprint,
                        subtitle = strings.unlockWithFingerprintSub,
                        checked = settings.unlockWithFingerprint,
                        onCheckedChange = { enable ->
                            if (!enable) {
                                onSetUnlockWithFingerprint(false)
                            } else {
                                val bioManager = BiometricManager.from(context)
                                val canAuth = bioManager.canAuthenticate(
                                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                        BiometricManager.Authenticators.BIOMETRIC_WEAK
                                )
                                if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                                    onAuthenticateBiometric(
                                        { onSetUnlockWithFingerprint(true) },
                                        { err ->
                                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                } else {
                                    Toast.makeText(
                                        context,
                                        "No biometric fingerprint enrolled on this device",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        showDivider = false,
                        testTag = "setting_fingerprint"
                    )
                }

                // SECTION: OTHER
                item {
                    SectionHeader(
                        icon = Icons.Outlined.Settings,
                        title = strings.sectionOther
                    )
                }
                item {
                    FlashlightBrightnessRow(
                        title = strings.flashlightBrightness,
                        subtitle = strings.flashlightBrightnessSub,
                        value = settings.flashlightBrightness,
                        onValueChange = onSetFlashlightBrightness
                    )
                }
                item {
                    ActionSettingRow(
                        title = strings.moreApp,
                        subtitle = strings.moreAppSub,
                        onClick = { openStoreLink(context, isRating = false) },
                        testTag = "setting_more_app"
                    )
                }
                item {
                    ActionSettingRow(
                        title = strings.appRating,
                        subtitle = strings.appRatingSub,
                        onClick = { showAppRatingDialog = true },
                        showDivider = false,
                        testTag = "setting_app_rating"
                    )
                }
            }
        }
    }

    if (showCustomNotifDialog) {
        CustomNotificationDialog(
            initialTitle = settings.customNotifTitle,
            initialDesc = settings.customNotifDesc,
            initialIcon = settings.customNotifIcon,
            onDismiss = { showCustomNotifDialog = false },
            onSave = { title, desc, icon ->
                onUpdateCustomNotification(title, desc, icon)
                showCustomNotifDialog = false
            }
        )
    }

    if (showSetPinDialog) {
        SetPinDialog(
            onDismiss = { showSetPinDialog = false },
            onPinConfirmed = { pin ->
                onEnablePin(pin)
                showSetPinDialog = false
            }
        )
    }

    if (showVideoPathDialog) {
        VideoPathAndVaultDialog(
            currentPath = settings.videoPathDisplay,
            hideInGallery = settings.hideVideoInGallery,
            videos = savedVideos,
            onPickFolder = { folderPickerLauncher.launch(null) },
            onResetDefaultFolder = { onResetDefaultVideoPath() },
            onDeleteVideo = onDeleteSavedVideo,
            onDismiss = { showVideoPathDialog = false }
        )
    }

    if (showAppRatingDialog) {
        AppRatingDialog(
            onDismiss = { showAppRatingDialog = false },
            onOpenStore = {
                showAppRatingDialog = false
                openStoreLink(context, isRating = true)
            }
        )
    }

    if (showWidgetPickerDialog) {
        AlertDialog(
            onDismissRequest = { showWidgetPickerDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "Pin 1x1 Widget",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                showWidgetPickerDialog = false
                                pinWidgetProvider(
                                    context,
                                    ComponentName(context, QuickRecordWidgetProvider::class.java),
                                    "Background Recorder"
                                )
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Videocam,
                            contentDescription = null,
                            tint = AccentBlue
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Background Recorder",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "1x1 discreet recording widget",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                showWidgetPickerDialog = false
                                pinWidgetProvider(
                                    context,
                                    ComponentName(
                                        context,
                                        FlashlightRecorderWidgetProvider::class.java
                                    ),
                                    "Flashlight + Recorder"
                                )
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FlashlightOn,
                            contentDescription = null,
                            tint = AccentBlue
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Flashlight + Recorder",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "1x1 widget with torch enabled",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showWidgetPickerDialog = false }) {
                    Text("Close", color = TextSecondary)
                }
            }
        )
    }

    if (showControlPanelTilePicker) {
        AlertDialog(
            onDismissRequest = { showControlPanelTilePicker = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "Add Control Panel Tiles",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ControlPanelTileOptionRow(
                        icon = Icons.Outlined.FlashlightOn,
                        title = "Flash + Rec",
                        subtitle = "Record with flashlight ON (${cpConfig.resolution} • ${cpConfig.fps} FPS)",
                        onClick = {
                            showControlPanelTilePicker = false
                            requestSpecificQuickSettingsTile(
                                context = context,
                                serviceClass = FlashRecTileService::class.java,
                                labelRes = R.string.tile_flash_rec_label,
                                iconRes = R.drawable.ic_notif_flashlight
                            )
                        }
                    )
                    ControlPanelTileOptionRow(
                        icon = Icons.Outlined.Videocam,
                        title = "Only Rec",
                        subtitle = "Record with flashlight OFF (${cpConfig.resolution} • ${cpConfig.fps} FPS)",
                        onClick = {
                            showControlPanelTilePicker = false
                            requestSpecificQuickSettingsTile(
                                context = context,
                                serviceClass = OnlyRecTileService::class.java,
                                labelRes = R.string.tile_only_rec_label,
                                iconRes = R.drawable.ic_notif_videocam
                            )
                        }
                    )
                    ControlPanelTileOptionRow(
                        icon = Icons.Outlined.WbSunny,
                        title = "Only Flash",
                        subtitle = "Toggle flashlight only (no recording)",
                        onClick = {
                            showControlPanelTilePicker = false
                            requestSpecificQuickSettingsTile(
                                context = context,
                                serviceClass = OnlyFlashTileService::class.java,
                                labelRes = R.string.tile_only_flash_label,
                                iconRes = R.drawable.ic_notif_lightbulb
                            )
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showControlPanelTilePicker = false }) {
                    Text("Close", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun ControlPanelTileOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = AccentBlue
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Text(
                text = subtitle,
                color = TextSecondary,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun SectionHeader(
    icon: ImageVector,
    title: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = SectionBlue,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = SectionBlue,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            letterSpacing = 0.8.sp
        )
    }
}

@Composable
private fun ActionSettingRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    showDivider: Boolean = true,
    testTag: String = ""
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.5.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
        if (showDivider) {
            HorizontalDivider(
                color = DividerSubtle,
                thickness = 1.dp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

@Composable
private fun DropdownSettingRow(
    title: String,
    selectedValue: String,
    options: List<String>,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelectOption: (String) -> Unit,
    showDivider: Boolean = true,
    testTag: String = "",
    rawSelectedValue: String = selectedValue,
    disabledOptions: Set<String> = emptySet()
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpand)
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = selectedValue,
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.5.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                imageVector = if (isExpanded) {
                    Icons.Rounded.KeyboardArrowDown
                } else {
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight
                },
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                options.forEachIndexed { idx, option ->
                    val isSelected = option == rawSelectedValue
                    val isDisabled = option in disabledOptions
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (isDisabled) 0.45f else 1.0f)
                            .clickable {
                                if (isDisabled) {
                                    Toast.makeText(
                                        context,
                                        "$option is not supported by this device's camera.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    onSelectOption(option)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isDisabled) "$option (Unsupported)" else option,
                            color = if (isSelected) AccentBlue else Color.White,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 15.sp
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = "Selected",
                                tint = AccentBlue,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (idx < options.lastIndex) {
                        HorizontalDivider(color = DividerSubtle, thickness = 0.8.dp)
                    }
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                color = DividerSubtle,
                thickness = 1.dp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showDivider: Boolean = true,
    testTag: String = ""
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 20.dp, vertical = 13.dp)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.5.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = SwitchThumb,
                    checkedTrackColor = SwitchTrackChecked,
                    uncheckedThumbColor = SwitchThumb,
                    uncheckedTrackColor = SwitchTrackUnchecked,
                    uncheckedBorderColor = Color.Transparent
                )
            )
        }
        if (showDivider) {
            HorizontalDivider(
                color = DividerSubtle,
                thickness = 1.dp,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

@Composable
private fun FlashlightBrightnessRow(
    title: String,
    subtitle: String,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.5.sp
                )
            }
            Text(
                text = "${(value * 100).roundToInt()}%",
                color = AccentBlue,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.WbSunny,
                contentDescription = "Dim brightness",
                tint = TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = 0.05f..1.0f,
                colors = SliderDefaults.colors(
                    thumbColor = SwitchTrackChecked,
                    activeTrackColor = SwitchTrackChecked,
                    inactiveTrackColor = SwitchTrackUnchecked
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp)
                    .testTag("brightness_slider")
            )
            Icon(
                imageVector = Icons.Filled.WbSunny,
                contentDescription = "Bright brightness",
                tint = SwitchTrackChecked,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = DividerSubtle, thickness = 1.dp)
    }
}

private fun pinWidgetProvider(
    context: Context,
    provider: ComponentName,
    widgetLabel: String
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val manager = AppWidgetManager.getInstance(context)
        if (manager.isRequestPinAppWidgetSupported) {
            val success = manager.requestPinAppWidget(provider, null, null)
            if (!success) {
                Toast.makeText(
                    context,
                    "Add '$widgetLabel' from your launcher's widget menu.",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            Toast.makeText(
                context,
                "Launcher does not support pinning widgets automatically.",
                Toast.LENGTH_LONG
            ).show()
        }
    } else {
        Toast.makeText(
            context,
            "Add '$widgetLabel' from your home screen widgets menu.",
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun requestSpecificQuickSettingsTile(
    context: Context,
    serviceClass: Class<*>,
    labelRes: Int,
    iconRes: Int
) {
    val tileLabel = context.getString(labelRes)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val statusBarManager = context.getSystemService(StatusBarManager::class.java)
        statusBarManager?.requestAddTileService(
            ComponentName(context, serviceClass),
            tileLabel,
            Icon.createWithResource(context, iconRes),
            ContextCompat.getMainExecutor(context)
        ) { result ->
            val msg = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    "'$tileLabel' tile is already added."
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    "'$tileLabel' tile added to Control Panel!"
                else -> "Open Control Panel edit menu to add '$tileLabel'."
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    } else {
        Toast.makeText(
            context,
            "Swipe down Control Panel, tap Edit, and drag '$tileLabel'.",
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun openStoreLink(context: Context, isRating: Boolean) {
    val uri = if (isRating) {
        Uri.parse("market://details?id=${context.packageName}")
    } else {
        Uri.parse("https://play.google.com/store/apps")
    }
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(
            context,
            if (isRating) "Thank you for rating Anti Flash Light!" else "Play Store not available on this device",
            Toast.LENGTH_SHORT
        ).show()
    }
}
