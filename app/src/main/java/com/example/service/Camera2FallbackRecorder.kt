package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.example.data.AppSettings
import com.example.hardware.FlashlightController
import com.example.hardware.TorchPolicy
import com.example.hardware.VideoResolutionOption
import com.example.vault.VaultStorageHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Primary Camera2 + MediaRecorder background video recorder.
 * Avoids CameraX CapabilitiesByQuality encoder-profile crashes/log errors while supporting:
 * - Strict conditional flashlight control (only ON when enabled and flash unit exists)
 * - Runtime microphone permission + active audio-input probe with video-only fallback
 * - Hardware stabilization support detection with graceful fallback
 * - MediaCodecList validation for resolution, frame rate, and bitrate
 * - Safe MPEG4Writer teardown (never calling stop() if no video frames were captured)
 */
class Camera2FallbackRecorder(
    private val context: Context,
    private val onStarted: () -> Unit,
    private val onFinalized: (savedMessage: String?, errorMessage: String?) -> Unit
) {

    private var handlerThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var mediaRecorder: MediaRecorder? = null

    private var currentPfd: ParcelFileDescriptor? = null
    private var currentMediaUri: Uri? = null
    private var currentHiddenFile: File? = null
    private var currentFileName: String = ""
    private var currentSegment = 1
    private var isStopping = false
    private var isRecorderStarted = false
    private var recordingStartElapsedMs = 0L
    private val capturedFrameCount = AtomicInteger(0)
    private var activeSettings: AppSettings = AppSettings()

    private var hasFlashUnit: Boolean = false
    private var allowTorchForSession: Boolean = false
    private var supportsVideoStabilization: Boolean = false
    private var desiredFps: Int = 30
    private var validatedVideoFps: Int = 30
    private var validatedVideoBitrate: Int = 6_000_000
    private var chosenSize: Size = Size(1280, 720)
    private var chosenFpsRange: Range<Int>? = null
    private var orientationHint: Int = 90

    @SuppressLint("MissingPermission")
    fun start(settings: AppSettings) {
        // Lock torch policy for this entire recording session from the very start
        allowTorchForSession = TorchPolicy.resolveForSession(
            requestedFlashlightEnabled = settings.flashlightWhileRecording,
            cameraFacing = settings.videoCamera
        )
        activeSettings = settings.copy(flashlightWhileRecording = allowTorchForSession)
        if (!allowTorchForSession) {
            FlashlightController.getInstance(context).turnOff()
        }
        isStopping = false
        isRecorderStarted = false
        capturedFrameCount.set(0)
        currentSegment = 1

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (manager == null) {
            onFinalized(null, "Camera service unavailable")
            return
        }

        val targetLens = if (settings.videoCamera == "Front") {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        val cameraId = findCameraId(manager, targetLens)
        if (cameraId == null) {
            onFinalized(null, "No matching camera available")
            return
        }

        try {
            val chars = manager.getCameraCharacteristics(cameraId)
            hasFlashUnit = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

            val stabModes = chars.get(
                CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES
            )?.toSet().orEmpty()
            supportsVideoStabilization = stabModes.contains(
                CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON
            )

            desiredFps = when (settings.fps) {
                "24 FPS" -> 24
                "30 FPS" -> 30
                "120 FPS" -> 120
                else -> 60
            }

            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = streamMap?.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
            val avcCaps = findAvcEncoderCapabilities()

            chosenSize = pickBestValidatedSize(sizes, settings.videoQuality, avcCaps)

            val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.toList().orEmpty()
            chosenFpsRange = fpsRanges.firstOrNull { it.lower <= desiredFps && it.upper >= desiredFps }
                ?: fpsRanges.filter { it.upper <= desiredFps }.maxByOrNull { it.upper }
                ?: fpsRanges.firstOrNull()

            val candidateFps = (chosenFpsRange?.upper ?: desiredFps).coerceIn(15, 60)
            validatedVideoFps = resolveSupportedEncoderFps(chosenSize, candidateFps, avcCaps)

            val requestedBitrate = when (settings.videoBitrate) {
                "Low" -> 2_500_000
                "High" -> 16_000_000
                else -> 6_000_000
            }
            validatedVideoBitrate = if (avcCaps != null) {
                requestedBitrate.coerceIn(
                    avcCaps.bitrateRange.lower.coerceAtLeast(500_000),
                    avcCaps.bitrateRange.upper
                )
            } else {
                requestedBitrate
            }

            val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            orientationHint = if (settings.videoRatio == "16:9") {
                (sensorOrientation + 270) % 360
            } else {
                sensorOrientation
            }

            val thread = HandlerThread("Camera2BgRecorder").apply { start() }
            handlerThread = thread
            val handler = Handler(thread.looper)
            backgroundHandler = handler

            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        if (isStopping) {
                            releaseResources(deleteEmptyTarget = true)
                            return
                        }
                        if (!allowTorchForSession) {
                            FlashlightController.getInstance(context).turnOff()
                        }
                        val attemptStab = activeSettings.videoStabilization &&
                            supportsVideoStabilization &&
                            validatedVideoFps < 120
                        startSegmentOnCamera(camera, useStabilization = attemptStab)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                        if (!isStopping) {
                            stopAndFinalize(errorMessage = "Camera disconnected")
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        if (!isStopping) {
                            stopAndFinalize(errorMessage = "Camera error ($error)")
                        }
                    }
                },
                handler
            )
        } catch (e: Exception) {
            releaseResources(deleteEmptyTarget = true)
            onFinalized(null, e.message ?: "Unable to start recorder")
        }
    }

    fun stop() {
        if (isStopping) return
        isStopping = true
        val handler = backgroundHandler
        if (handler != null) {
            handler.post {
                stopAndFinalize(errorMessage = null)
            }
        } else {
            stopAndFinalize(errorMessage = null)
        }
    }

    private fun startSegmentOnCamera(camera: CameraDevice, useStabilization: Boolean) {
        try {
            capturedFrameCount.set(0)
            isRecorderStarted = false
            val recorder = createAndPrepareMediaRecorderWithFallback(activeSettings)
            mediaRecorder = recorder
            val recorderSurface = recorder.surface

            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(recorderSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (isStopping || cameraDevice == null) {
                            try {
                                session.close()
                            } catch (_: Exception) {
                            }
                            return
                        }
                        captureSession = session
                        try {
                            val reqBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                addTarget(recorderSurface)
                                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                                chosenFpsRange?.let {
                                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it)
                                }

                                // Strict centralized torch rule: ON only when allowTorchForSession && hasFlashUnit.
                                // When false, force FLASH_MODE_OFF + CONTROL_AE_MODE_ON on every capture request.
                                val shouldEnableTorch = TorchPolicy.canEnableHardwareTorch(
                                    requestedFlashlightEnabled = allowTorchForSession && activeSettings.flashlightWhileRecording,
                                    cameraFacing = activeSettings.videoCamera,
                                    hasFlashUnit = hasFlashUnit
                                )
                                if (hasFlashUnit) {
                                    set(
                                        CaptureRequest.FLASH_MODE,
                                        if (shouldEnableTorch) {
                                            CameraMetadata.FLASH_MODE_TORCH
                                        } else {
                                            CameraMetadata.FLASH_MODE_OFF
                                        }
                                    )
                                }

                                if (supportsVideoStabilization) {
                                    set(
                                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                                        if (useStabilization) {
                                            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
                                        } else {
                                            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                                        }
                                    )
                                }
                            }

                            recorder.start()
                            isRecorderStarted = true
                            recordingStartElapsedMs = SystemClock.elapsedRealtime()

                            val captureCallback = object : CameraCaptureSession.CaptureCallback() {
                                override fun onCaptureCompleted(
                                    session: CameraCaptureSession,
                                    request: CaptureRequest,
                                    result: TotalCaptureResult
                                ) {
                                    capturedFrameCount.incrementAndGet()
                                }
                            }
                            session.setRepeatingRequest(
                                reqBuilder.build(),
                                captureCallback,
                                backgroundHandler
                            )
                            onStarted()
                        } catch (e: Exception) {
                            isRecorderStarted = false
                            if (useStabilization) {
                                resetSessionAndRecorderForRetry()
                                startSegmentOnCamera(camera, useStabilization = false)
                            } else {
                                stopAndFinalize(errorMessage = e.message ?: "Recording failed")
                            }
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (useStabilization) {
                            resetSessionAndRecorderForRetry()
                            startSegmentOnCamera(camera, useStabilization = false)
                        } else {
                            stopAndFinalize(errorMessage = "Camera capture configuration failed")
                        }
                    }
                },
                backgroundHandler
            )
        } catch (e: Exception) {
            if (useStabilization) {
                resetSessionAndRecorderForRetry()
                startSegmentOnCamera(camera, useStabilization = false)
            } else {
                stopAndFinalize(errorMessage = e.message ?: "MediaRecorder setup failed")
            }
        }
    }

    private fun resetSessionAndRecorderForRetry() {
        isRecorderStarted = false
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        deleteIncompleteOutput()
        closePfd()
    }

    private fun createAndPrepareMediaRecorderWithFallback(settings: AppSettings): MediaRecorder {
        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val wantsAudio = !settings.recordWithoutAudio && hasMicPermission && isMicInputResponsive()

        return try {
            createAndPrepareMediaRecorder(settings, includeAudio = wantsAudio)
        } catch (e: Exception) {
            if (wantsAudio) {
                deleteIncompleteOutput()
                closePfd()
                createAndPrepareMediaRecorder(settings, includeAudio = false)
            } else {
                throw e
            }
        }
    }

    /**
     * Quickly probes AudioRecord to confirm the device/emulator actually delivers PCM audio
     * samples; if the virtual audio HAL is unresponsive or stalls, avoids stalling MPEG4Writer.
     */
    @SuppressLint("MissingPermission")
    private fun isMicInputResponsive(): Boolean {
        val sampleRate = 44_100
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false
        var audioRecord: AudioRecord? = null
        return try {
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                false
            } else {
                audioRecord.startRecording()
                if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    false
                } else {
                    val temp = ByteArray(1024)
                    var gotBytes = false
                    for (attempt in 0 until 6) {
                        val read = audioRecord.read(
                            temp,
                            0,
                            temp.size,
                            AudioRecord.READ_NON_BLOCKING
                        )
                        if (read > 0) {
                            gotBytes = true
                            break
                        }
                        SystemClock.sleep(25L)
                    }
                    gotBytes
                }
            }
        } catch (_: Exception) {
            false
        } finally {
            try {
                audioRecord?.stop()
            } catch (_: Exception) {
            }
            try {
                audioRecord?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun createAndPrepareMediaRecorder(
        settings: AppSettings,
        includeAudio: Boolean
    ): MediaRecorder {
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        if (includeAudio) {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        }
        recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)

        val splitBytes = when (settings.videoSplitSize) {
            "1 GB" -> 1_000_000_000L
            "2 GB" -> 2_000_000_000L
            else -> 4_000_000_000L
        }
        recorder.setMaxFileSize(splitBytes)

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        currentFileName = "VID_${timestamp}_part$currentSegment.mp4"
        configureOutputTarget(recorder, settings, currentFileName)

        recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        if (includeAudio) {
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioEncodingBitRate(128_000)
            recorder.setAudioSamplingRate(44_100)
        }
        recorder.setVideoSize(chosenSize.width, chosenSize.height)
        recorder.setVideoFrameRate(validatedVideoFps)
        recorder.setVideoEncodingBitRate(validatedVideoBitrate)
        recorder.setOrientationHint(orientationHint)

        recorder.setOnInfoListener { _, what, _ ->
            if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED && !isStopping) {
                currentSegment += 1
                rotateSegment()
            }
        }

        recorder.setOnErrorListener { _, _, _ ->
            if (!isStopping) {
                stopAndFinalize(errorMessage = "Video recorder stopped unexpectedly")
            }
        }

        recorder.prepare()
        return recorder
    }

    private fun rotateSegment() {
        val cam = cameraDevice ?: return
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        if (isRecorderStarted && capturedFrameCount.get() > 0) {
            try {
                mediaRecorder?.stop()
            } catch (_: Exception) {
            }
        }
        isRecorderStarted = false
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        finalizePendingMediaStoreUri()
        closePfd()
        val attemptStab = activeSettings.videoStabilization &&
            supportsVideoStabilization &&
            validatedVideoFps < 120
        startSegmentOnCamera(cam, useStabilization = attemptStab)
    }

    private fun configureOutputTarget(
        recorder: MediaRecorder,
        settings: AppSettings,
        fileName: String
    ) {
        closePfd()
        currentMediaUri = null
        currentHiddenFile = null

        if (!settings.hideVideoInGallery && settings.videoPathUri.isNotBlank()) {
            try {
                val treeUri = Uri.parse(settings.videoPathUri)
                val treeDoc = DocumentFile.fromTreeUri(context, treeUri)
                val created = treeDoc?.createFile("video/mp4", fileName)
                val pfd = created?.let { context.contentResolver.openFileDescriptor(it.uri, "rw") }
                if (created != null && pfd != null) {
                    currentMediaUri = created.uri
                    currentPfd = pfd
                    recorder.setOutputFile(pfd.fileDescriptor)
                    return
                }
            } catch (_: Exception) {
            }
        }

        // Always keep new recordings privately in the Secret Vault (.nomedia) first;
        // never auto-publish into public MediaStore/Gallery until user taps "Save to Gallery".
        val vaultFile = VaultStorageHelper.createVaultOutputFile(context, fileName)
        currentHiddenFile = vaultFile
        recorder.setOutputFile(vaultFile.absolutePath)
    }

    private fun stopAndFinalize(errorMessage: String?) {
        var didRecord = false
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null

        val elapsed = SystemClock.elapsedRealtime() - recordingStartElapsedMs
        val canSafelyStop = isRecorderStarted && capturedFrameCount.get() > 0 && elapsed >= 350L
        if (canSafelyStop) {
            try {
                mediaRecorder?.let { rec ->
                    rec.stop()
                    didRecord = true
                }
            } catch (_: Exception) {
            }
        }
        isRecorderStarted = false

        releaseResources(deleteEmptyTarget = !didRecord)
        val savedMsg = if (errorMessage == null && didRecord && currentFileName.isNotEmpty()) {
            "Saved $currentFileName"
        } else {
            null
        }
        onFinalized(savedMsg, errorMessage)
    }

    private fun releaseResources(deleteEmptyTarget: Boolean) {
        isRecorderStarted = false
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null

        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null

        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null

        if (deleteEmptyTarget) {
            deleteIncompleteOutput()
        } else {
            finalizePendingMediaStoreUri()
        }
        closePfd()
        FlashlightController.getInstance(context).turnOff()

        try {
            handlerThread?.quitSafely()
        } catch (_: Exception) {
        }
        handlerThread = null
        backgroundHandler = null
    }

    private fun deleteIncompleteOutput() {
        currentMediaUri?.let { uri ->
            try {
                context.contentResolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
        }
        currentMediaUri = null
        currentHiddenFile?.let { file ->
            try {
                if (file.exists() && file.length() == 0L) {
                    file.delete()
                }
            } catch (_: Exception) {
            }
        }
        currentHiddenFile = null
    }

    private fun finalizePendingMediaStoreUri() {
        val uri = currentMediaUri ?: return
        currentMediaUri = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                context.contentResolver.update(uri, values, null, null)
            } catch (_: Exception) {
            }
        }
    }

    private fun closePfd() {
        try {
            currentPfd?.close()
        } catch (_: Exception) {
        }
        currentPfd = null
    }

    private fun findCameraId(manager: CameraManager, targetLens: Int): String? {
        return try {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == targetLens
            } ?: manager.cameraIdList.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun findAvcEncoderCapabilities(): MediaCodecInfo.VideoCapabilities? {
        return try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val hardwareOrSoftware = list.codecInfos
                .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
                .sortedByDescending { info ->
                    val name = info.name.lowercase(Locale.US)
                    !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
                }
            hardwareOrSoftware.firstNotNullOfOrNull { info ->
                try {
                    info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                } catch (_: Exception) {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun pickBestValidatedSize(
        sizes: List<Size>,
        qualityLabel: String,
        avcCaps: MediaCodecInfo.VideoCapabilities?
    ): Size {
        if (sizes.isEmpty()) return Size(1280, 720)
        val validForEncoder = if (avcCaps != null) {
            sizes.filter { s ->
                try {
                    avcCaps.isSizeSupported(s.width, s.height)
                } catch (_: Exception) {
                    false
                }
            }.ifEmpty { sizes }
        } else {
            sizes
        }

        val target = VideoResolutionOption.fromLabel(qualityLabel)
        val targetPixels = target.width.toLong() * target.height.toLong()
        val withinCap = validForEncoder.filter { it.width.toLong() * it.height.toLong() <= targetPixels }
        return withinCap.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: validForEncoder.minByOrNull { it.width.toLong() * it.height.toLong() }
            ?: Size(640, 480)
    }

    private fun resolveSupportedEncoderFps(
        size: Size,
        desired: Int,
        avcCaps: MediaCodecInfo.VideoCapabilities?
    ): Int {
        if (avcCaps == null) return desired.coerceIn(15, 60)
        val candidates = listOf(desired, 30, 24, 15).distinct().sortedDescending()
            .filter { it <= desired }
        for (fps in candidates) {
            try {
                if (avcCaps.areSizeAndRateSupported(size.width, size.height, fps.toDouble())) {
                    return fps
                }
            } catch (_: Exception) {
            }
        }
        return 30
    }
}
