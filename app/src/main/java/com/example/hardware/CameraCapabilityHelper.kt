package com.example.hardware

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.CamcorderProfile
import android.media.MediaRecorder
import android.os.Build

enum class VideoResolutionOption(
    val label: String,
    val width: Int,
    val height: Int
) {
    P360("360p", 640, 360),
    P480("480p", 720, 480),
    P720("720p", 1280, 720),
    P1080("1080p", 1920, 1080),
    P2K("2K", 2560, 1440),
    P4K("4K", 3840, 2160);

    companion object {
        fun fromLabel(label: String): VideoResolutionOption {
            return entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: P1080
        }
    }
}

data class CameraCapabilitiesProfile(
    val cameraFacing: String,
    val cameraId: String?,
    val hasFlashUnit: Boolean,
    val supportsVideoStabilization: Boolean,
    val supportsOpticalStabilization: Boolean,
    val supportedResolutions: Set<VideoResolutionOption>,
    val supportedFpsByResolution: Map<VideoResolutionOption, List<Int>>,
    val suggestedResolution: VideoResolutionOption,
    val suggestedFps: Int,
    val maxDetectedWidth: Int,
    val maxDetectedHeight: Int
)

object CameraCapabilityHelper {

    private val candidateFps = listOf(24, 30, 60, 120)

    fun inspect(context: Context, cameraFacing: String): CameraCapabilitiesProfile {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return fallbackProfile(cameraFacing)

        val targetLens = if (cameraFacing == "Front") {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        val cameraId = findCameraId(manager, targetLens)
            ?: return fallbackProfile(cameraFacing)

        return try {
            val chars = manager.getCameraCharacteristics(cameraId)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val stabilizationModes = chars.get(
                CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES
            )?.toSet().orEmpty()
            val supportsVideoStab = stabilizationModes.any { mode ->
                mode == CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        mode == CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
            }
            val oisModes = chars.get(
                CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION
            )?.toSet().orEmpty()
            val supportsOis = oisModes.contains(
                CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON
            )

            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val recorderSizes = streamMap?.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
            val aeFpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.toList().orEmpty()

            val maxAeFps = aeFpsRanges.maxOfOrNull { it.upper }?.coerceAtLeast(30) ?: 30
            val supports24Fps = aeFpsRanges.any { it.lower <= 24 && it.upper >= 24 }

            val encoderMaxFpsByQuality = probeEncoderProfiles(cameraId)
            val maxRecorderArea = recorderSizes.maxOfOrNull { it.width * it.height } ?: 0
            val maxRecorderSize = recorderSizes.maxByOrNull { it.width * it.height }

            val supportedRes = linkedSetOf<VideoResolutionOption>()
            val fpsMap = linkedMapOf<VideoResolutionOption, List<Int>>()

            for (res in VideoResolutionOption.entries) {
                val hasSize = recorderSizes.isEmpty() || recorderSizes.any { size ->
                    val longSide = maxOf(size.width, size.height)
                    val shortSide = minOf(size.width, size.height)
                    longSide >= res.width && shortSide >= res.height
                }

                val encoderMaxFps = resolveMaxEncoderFpsFor(res, encoderMaxFpsByQuality, maxRecorderArea)
                val isSupported = when (res) {
                    VideoResolutionOption.P360 -> true
                    VideoResolutionOption.P480 -> hasSize || encoderMaxFpsByQuality.containsKey(CamcorderProfile.QUALITY_480P)
                    VideoResolutionOption.P720 -> (hasSize && encoderMaxFps > 0) || encoderMaxFpsByQuality.containsKey(CamcorderProfile.QUALITY_720P)
                    VideoResolutionOption.P1080 -> (hasSize && encoderMaxFps > 0) || encoderMaxFpsByQuality.containsKey(CamcorderProfile.QUALITY_1080P)
                    VideoResolutionOption.P2K -> hasSize && (
                        encoderMaxFpsByQuality.containsKey(CamcorderProfile.QUALITY_2160P) ||
                            (encoderMaxFpsByQuality[CamcorderProfile.QUALITY_HIGH]?.maxHeight ?: 0) >= 1440
                        )
                    VideoResolutionOption.P4K -> hasSize && (
                        encoderMaxFpsByQuality.containsKey(CamcorderProfile.QUALITY_2160P) ||
                            (encoderMaxFpsByQuality[CamcorderProfile.QUALITY_HIGH]?.maxHeight ?: 0) >= 2160
                        )
                }

                if (isSupported) {
                    supportedRes.add(res)
                    val effectiveMaxFps = minOf(maxAeFps, encoderMaxFps.coerceAtLeast(30))
                    val allowedFps = candidateFps.filter { fps ->
                        when (fps) {
                            24 -> supports24Fps || effectiveMaxFps >= 24
                            30 -> effectiveMaxFps >= 30
                            60 -> effectiveMaxFps >= 60 && res != VideoResolutionOption.P4K ||
                                (res == VideoResolutionOption.P4K && (encoderMaxFpsByQuality[CamcorderProfile.QUALITY_2160P]?.maxFps ?: 0) >= 60 && maxAeFps >= 60)
                            120 -> effectiveMaxFps >= 120 &&
                                (res == VideoResolutionOption.P720 || res == VideoResolutionOption.P1080 || res == VideoResolutionOption.P480)
                            else -> false
                        }
                    }.ifEmpty { listOf(30) }
                    fpsMap[res] = allowedFps
                }
            }

            if (supportedRes.isEmpty()) {
                return fallbackProfile(cameraFacing, cameraId, hasFlash)
            }

            // Suggestion: choose the highest verified safe resolution & max safe FPS (capped at 60 FPS for stability)
            val suggestedRes = listOf(
                VideoResolutionOption.P4K,
                VideoResolutionOption.P2K,
                VideoResolutionOption.P1080,
                VideoResolutionOption.P720,
                VideoResolutionOption.P480,
                VideoResolutionOption.P360
            ).firstOrNull { res ->
                res in supportedRes && isVerifiedByEncoder(res, encoderMaxFpsByQuality)
            } ?: supportedRes.maxByOrNull { it.width * it.height } ?: VideoResolutionOption.P1080

            val availableFpsForSuggestion = fpsMap[suggestedRes].orEmpty().ifEmpty { listOf(30) }
            // Cap suggestion at 60 FPS (or 30 FPS if 60 not supported) so background recording stays stable without thermal lag
            val suggestedFps = availableFpsForSuggestion
                .filter { it <= 60 }
                .maxOrNull() ?: availableFpsForSuggestion.first()

            CameraCapabilitiesProfile(
                cameraFacing = cameraFacing,
                cameraId = cameraId,
                hasFlashUnit = hasFlash,
                supportsVideoStabilization = supportsVideoStab,
                supportsOpticalStabilization = supportsOis,
                supportedResolutions = supportedRes,
                supportedFpsByResolution = fpsMap,
                suggestedResolution = suggestedRes,
                suggestedFps = suggestedFps,
                maxDetectedWidth = maxRecorderSize?.width ?: suggestedRes.width,
                maxDetectedHeight = maxRecorderSize?.height ?: suggestedRes.height
            )
        } catch (_: Exception) {
            fallbackProfile(cameraFacing, cameraId, false)
        }
    }

    fun isStabilizationSafeFor(
        profile: CameraCapabilitiesProfile?,
        resolution: VideoResolutionOption,
        fps: Int
    ): Boolean {
        if (profile == null) return false
        val hasHardwareSupport = profile.supportsVideoStabilization || profile.supportsOpticalStabilization
        if (!hasHardwareSupport) return false
        // Stabilization is commonly dropped/unsupported at 120 FPS or 4K@60fps on mobile encoders
        if (fps >= 120) return false
        if (resolution == VideoResolutionOption.P4K && fps >= 60) return false
        return true
    }

    private fun findCameraId(manager: CameraManager, targetLens: Int): String? {
        return try {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == targetLens
            }
        } catch (_: Exception) {
            null
        }
    }

    private data class EncoderTierInfo(
        val maxWidth: Int,
        val maxHeight: Int,
        val maxFps: Int
    )

    private fun probeEncoderProfiles(cameraId: String): Map<Int, EncoderTierInfo> {
        val result = mutableMapOf<Int, EncoderTierInfo>()
        val qualities = listOf(
            CamcorderProfile.QUALITY_HIGH,
            CamcorderProfile.QUALITY_2160P,
            CamcorderProfile.QUALITY_1080P,
            CamcorderProfile.QUALITY_720P,
            CamcorderProfile.QUALITY_480P,
            CamcorderProfile.QUALITY_QVGA,
            CamcorderProfile.QUALITY_LOW,
            CamcorderProfile.QUALITY_HIGH_SPEED_2160P,
            CamcorderProfile.QUALITY_HIGH_SPEED_1080P,
            CamcorderProfile.QUALITY_HIGH_SPEED_720P,
            CamcorderProfile.QUALITY_HIGH_SPEED_480P
        )

        val idInt = cameraId.toIntOrNull()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for (q in qualities) {
                if (idInt != null && !CamcorderProfile.hasProfile(idInt, q)) {
                    continue
                }
                if (idInt == null && q != CamcorderProfile.QUALITY_HIGH && q != CamcorderProfile.QUALITY_LOW) {
                    continue
                }
                try {
                    val ep = CamcorderProfile.getAll(cameraId, q) ?: continue
                    val videos = ep.videoProfiles
                    if (videos.isNotEmpty()) {
                        val maxW = videos.maxOf { it.width }
                        val maxH = videos.maxOf { it.height }
                        val maxF = videos.maxOf { it.frameRate }
                        result[q] = EncoderTierInfo(maxW, maxH, maxF)
                    }
                } catch (_: Exception) {
                }
            }
        } else if (idInt != null) {
            for (q in qualities) {
                try {
                    @Suppress("DEPRECATION")
                    if (CamcorderProfile.hasProfile(idInt, q)) {
                        @Suppress("DEPRECATION")
                        val cp = CamcorderProfile.get(idInt, q)
                        result[q] = EncoderTierInfo(
                            cp.videoFrameWidth,
                            cp.videoFrameHeight,
                            cp.videoFrameRate
                        )
                    }
                } catch (_: Exception) {
                }
            }
        }
        return result
    }

    private fun resolveMaxEncoderFpsFor(
        res: VideoResolutionOption,
        tiers: Map<Int, EncoderTierInfo>,
        maxRecorderArea: Int
    ): Int {
        val highSpeedFps = when (res) {
            VideoResolutionOption.P4K -> tiers[CamcorderProfile.QUALITY_HIGH_SPEED_2160P]?.maxFps ?: 0
            VideoResolutionOption.P2K -> tiers[CamcorderProfile.QUALITY_HIGH_SPEED_2160P]?.maxFps ?: 0
            VideoResolutionOption.P1080 -> tiers[CamcorderProfile.QUALITY_HIGH_SPEED_1080P]?.maxFps ?: 0
            VideoResolutionOption.P720 -> tiers[CamcorderProfile.QUALITY_HIGH_SPEED_720P]?.maxFps ?: 0
            VideoResolutionOption.P480,
            VideoResolutionOption.P360 -> tiers[CamcorderProfile.QUALITY_HIGH_SPEED_480P]?.maxFps
                ?: tiers[CamcorderProfile.QUALITY_HIGH_SPEED_720P]?.maxFps ?: 0
        }

        val standardFps = when (res) {
            VideoResolutionOption.P4K -> tiers[CamcorderProfile.QUALITY_2160P]?.maxFps
                ?: tiers[CamcorderProfile.QUALITY_HIGH]?.takeIf { it.maxHeight >= 2160 }?.maxFps
                ?: 0
            VideoResolutionOption.P2K -> tiers[CamcorderProfile.QUALITY_2160P]?.maxFps
                ?: tiers[CamcorderProfile.QUALITY_HIGH]?.takeIf { it.maxHeight >= 1440 }?.maxFps
                ?: 0
            VideoResolutionOption.P1080 -> tiers[CamcorderProfile.QUALITY_1080P]?.maxFps
                ?: if (maxRecorderArea >= 1920 * 1080) 30 else 0
            VideoResolutionOption.P720 -> tiers[CamcorderProfile.QUALITY_720P]?.maxFps
                ?: if (maxRecorderArea >= 1280 * 720) 30 else 0
            VideoResolutionOption.P480 -> tiers[CamcorderProfile.QUALITY_480P]?.maxFps ?: 30
            VideoResolutionOption.P360 -> tiers[CamcorderProfile.QUALITY_480P]?.maxFps
                ?: tiers[CamcorderProfile.QUALITY_QVGA]?.maxFps ?: 30
        }

        return maxOf(highSpeedFps, standardFps)
    }

    private fun isVerifiedByEncoder(
        res: VideoResolutionOption,
        tiers: Map<Int, EncoderTierInfo>
    ): Boolean {
        if (tiers.isEmpty()) return res == VideoResolutionOption.P720 || res == VideoResolutionOption.P480 || res == VideoResolutionOption.P360
        return when (res) {
            VideoResolutionOption.P4K -> tiers.containsKey(CamcorderProfile.QUALITY_2160P) ||
                (tiers[CamcorderProfile.QUALITY_HIGH]?.maxHeight ?: 0) >= 2160
            VideoResolutionOption.P2K -> tiers.containsKey(CamcorderProfile.QUALITY_2160P) ||
                (tiers[CamcorderProfile.QUALITY_HIGH]?.maxHeight ?: 0) >= 1440
            VideoResolutionOption.P1080 -> tiers.containsKey(CamcorderProfile.QUALITY_1080P) ||
                (tiers[CamcorderProfile.QUALITY_HIGH]?.maxHeight ?: 0) >= 1080
            VideoResolutionOption.P720 -> tiers.containsKey(CamcorderProfile.QUALITY_720P)
            VideoResolutionOption.P480 -> tiers.containsKey(CamcorderProfile.QUALITY_480P)
            VideoResolutionOption.P360 -> true
        }
    }

    private fun fallbackProfile(
        cameraFacing: String,
        cameraId: String? = null,
        hasFlash: Boolean = cameraFacing != "Front"
    ): CameraCapabilitiesProfile {
        val defaultRes = setOf(
            VideoResolutionOption.P360,
            VideoResolutionOption.P480,
            VideoResolutionOption.P720
        )
        val defaultFps = mapOf(
            VideoResolutionOption.P360 to listOf(24, 30),
            VideoResolutionOption.P480 to listOf(24, 30),
            VideoResolutionOption.P720 to listOf(24, 30)
        )
        return CameraCapabilitiesProfile(
            cameraFacing = cameraFacing,
            cameraId = cameraId,
            hasFlashUnit = hasFlash,
            supportsVideoStabilization = false,
            supportsOpticalStabilization = false,
            supportedResolutions = defaultRes,
            supportedFpsByResolution = defaultFps,
            suggestedResolution = VideoResolutionOption.P720,
            suggestedFps = 30,
            maxDetectedWidth = 1280,
            maxDetectedHeight = 720
        )
    }
}
