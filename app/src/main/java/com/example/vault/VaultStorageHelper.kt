package com.example.vault

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class VaultVideoItem(
    val id: String,
    val file: File,
    val displayName: String,
    val sizeBytes: Long,
    val durationMillis: Long,
    val dateAddedMillis: Long,
    val contentUri: Uri,
    val width: Int = 0,
    val height: Int = 0
)

sealed class GalleryExportResult {
    data class Success(val displayName: String, val galleryUri: Uri?) : GalleryExportResult()
    data object PermissionRequired : GalleryExportResult()
    data class Error(val message: String) : GalleryExportResult()
}

/**
 * Helper managing the secret app-specific Vault directory (<package>/files/Movies/HiddenVault),
 * protected by a .nomedia file so unexported recordings do not appear in public Gallery apps.
 */
object VaultStorageHelper {

    private const val VAULT_SUBFOLDER = "HiddenVault"
    private const val PUBLIC_EXPORT_FOLDER = "AntiFlashLight"
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "3gp", "webm")

    /**
     * Returns the secret Vault directory and ensures a .nomedia marker file is present.
     */
    fun getVaultDir(context: Context): File {
        val appContext = context.applicationContext
        val moviesBase = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: File(appContext.filesDir, "hidden_videos")
        val vaultDir = File(moviesBase, VAULT_SUBFOLDER)
        if (!vaultDir.exists()) {
            vaultDir.mkdirs()
        }
        ensureNomedia(moviesBase)
        ensureNomedia(vaultDir)
        return vaultDir
    }

    private fun ensureNomedia(directory: File) {
        try {
            if (!directory.exists()) {
                directory.mkdirs()
            }
            val nomedia = File(directory, ".nomedia")
            if (!nomedia.exists()) {
                nomedia.createNewFile()
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Creates a target File inside the secret Vault for a new recording.
     */
    fun createVaultOutputFile(context: Context, fileName: String): File {
        return File(getVaultDir(context), fileName)
    }

    /**
     * Safely scans and loads all non-empty video files from the secret Vault directory,
     * extracting duration/resolution metadata without crashing on missing or corrupt files.
     */
    fun loadVaultVideos(context: Context): List<VaultVideoItem> {
        val vaultDir = try {
            getVaultDir(context)
        } catch (_: Exception) {
            return emptyList()
        }
        if (!vaultDir.exists() || !vaultDir.isDirectory) return emptyList()

        val files = try {
            vaultDir.listFiles { file ->
                file.isFile &&
                    file.length() > 0L &&
                    VIDEO_EXTENSIONS.contains(file.extension.lowercase())
            }?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        val items = mutableListOf<VaultVideoItem>()
        for (file in files) {
            try {
                if (!file.exists() || file.length() <= 0L) continue
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val meta = readVideoMetadata(file)
                items.add(
                    VaultVideoItem(
                        id = file.absolutePath,
                        file = file,
                        displayName = file.name,
                        sizeBytes = file.length(),
                        durationMillis = meta.durationMillis,
                        dateAddedMillis = file.lastModified(),
                        contentUri = uri,
                        width = meta.width,
                        height = meta.height
                    )
                )
            } catch (_: Exception) {
            }
        }
        return items.sortedByDescending { it.dateAddedMillis }
    }

    private data class VideoMetadata(
        val durationMillis: Long = 0L,
        val width: Int = 0,
        val height: Int = 0
    )

    private fun readVideoMetadata(file: File): VideoMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            VideoMetadata(durationMillis = duration, width = width, height = height)
        } catch (_: Exception) {
            VideoMetadata()
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Safely decodes a scaled thumbnail frame for display inside the Vault RecyclerView.
     */
    fun loadVideoThumbnail(file: File, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (!file.exists() || file.length() <= 0L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    reqWidth.coerceAtLeast(160),
                    reqHeight.coerceAtLeast(100)
                )
            } else {
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Exports a copy of a secret Vault video into the device's public Gallery (MediaStore.Video.Media),
     * while keeping the original private file safely inside the Vault.
     */
    fun exportToPublicGallery(context: Context, item: VaultVideoItem): GalleryExportResult {
        val source = item.file
        if (!source.exists() || source.length() <= 0L) {
            return GalleryExportResult.Error("Video file is missing or empty.")
        }

        val resolver = context.contentResolver
        val exportName = source.name

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, exportName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$PUBLIC_EXPORT_FOLDER"
                )
                put(MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000L)
                put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }

            var insertedUri: Uri? = null
            return try {
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return GalleryExportResult.Error("Unable to create Gallery entry.")
                insertedUri = uri

                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                        out.flush()
                    }
                } ?: run {
                    resolver.delete(uri, null, null)
                    return GalleryExportResult.Error("Unable to write to Gallery output stream.")
                }

                val finalizeValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, finalizeValues, null, null)
                GalleryExportResult.Success(displayName = exportName, galleryUri = uri)
            } catch (e: Exception) {
                insertedUri?.let { uri ->
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Exception) {
                    }
                }
                GalleryExportResult.Error(e.message ?: "Failed to save video to Gallery.")
            }
        } else {
            val hasWritePerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasWritePerm) {
                return GalleryExportResult.PermissionRequired
            }

            return try {
                @Suppress("DEPRECATION")
                val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                val targetDir = File(moviesDir, PUBLIC_EXPORT_FOLDER)
                if (!targetDir.exists() && !targetDir.mkdirs()) {
                    return GalleryExportResult.Error("Unable to create Movies/$PUBLIC_EXPORT_FOLDER folder.")
                }
                val targetFile = resolveUniqueFile(targetDir, exportName)
                FileInputStream(source).use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                        output.flush()
                    }
                }

                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, targetFile.name)
                    put(MediaStore.Video.Media.TITLE, targetFile.nameWithoutExtension)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000L)
                    put(MediaStore.Video.Media.SIZE, targetFile.length())
                    @Suppress("DEPRECATION")
                    put(MediaStore.Video.Media.DATA, targetFile.absolutePath)
                }
                val uri = try {
                    resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                } catch (_: Exception) {
                    null
                }
                MediaScannerConnection.scanFile(
                    context.applicationContext,
                    arrayOf(targetFile.absolutePath),
                    arrayOf("video/mp4"),
                    null
                )
                GalleryExportResult.Success(displayName = targetFile.name, galleryUri = uri)
            } catch (e: Exception) {
                GalleryExportResult.Error(e.message ?: "Failed to save video to Gallery.")
            }
        }
    }

    private fun resolveUniqueFile(dir: File, originalName: String): File {
        var candidate = File(dir, originalName)
        if (!candidate.exists()) return candidate
        val base = originalName.substringBeforeLast('.')
        val ext = originalName.substringAfterLast('.', "mp4")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$counter.$ext")
            counter++
        }
        return candidate
    }

    fun deleteVaultVideo(item: VaultVideoItem): Boolean {
        return try {
            item.file.exists() && item.file.delete()
        } catch (_: Exception) {
            false
        }
    }
}
