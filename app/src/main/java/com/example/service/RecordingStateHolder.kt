package com.example.service

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.vault.VaultStorageHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class RecordingStatus(
    val isRecording: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val segmentIndex: Int = 1,
    val activeWidgetId: Int? = null,
    val activeTileMode: String? = null,
    val activeFlashlightEnabled: Boolean = false,
    val lastSavedMessage: String? = null,
    val lastError: String? = null
)

data class SavedVideoItem(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
    val dateAddedMillis: Long,
    val uri: Uri,
    val isHidden: Boolean,
    val filePath: String? = null
)

object RecordingStateHolder {
    private val _status = MutableStateFlow(RecordingStatus())
    val status: StateFlow<RecordingStatus> = _status.asStateFlow()

    fun update(transform: (RecordingStatus) -> RecordingStatus) {
        _status.value = transform(_status.value)
    }

    fun getHiddenVaultDir(context: Context): File {
        return VaultStorageHelper.getVaultDir(context)
    }

    fun loadSavedVideos(context: Context): List<SavedVideoItem> {
        val results = mutableListOf<SavedVideoItem>()

        // 1. Scan Secret Vault private files via VaultStorageHelper
        VaultStorageHelper.loadVaultVideos(context).forEach { vaultItem ->
            results.add(
                SavedVideoItem(
                    id = "hidden_${vaultItem.displayName}",
                    displayName = vaultItem.displayName,
                    sizeBytes = vaultItem.sizeBytes,
                    dateAddedMillis = vaultItem.dateAddedMillis,
                    uri = vaultItem.contentUri,
                    isHidden = true,
                    filePath = vaultItem.file.absolutePath
                )
            )
        }

        // 2. Scan MediaStore AntiFlashLight videos created by this app
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED
        )
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        } else {
            "${MediaStore.Video.Media.DATA} LIKE ?"
        }
        val selectionArgs = arrayOf("%AntiFlashLight%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "video.mp4"
                    val size = cursor.getLong(sizeCol)
                    val dateSec = cursor.getLong(dateCol)
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    results.add(
                        SavedVideoItem(
                            id = "media_$id",
                            displayName = name,
                            sizeBytes = size,
                            dateAddedMillis = dateSec * 1000L,
                            uri = uri,
                            isHidden = false
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }

        return results.sortedByDescending { it.dateAddedMillis }
    }

    fun deleteSavedVideo(context: Context, item: SavedVideoItem): Boolean {
        return try {
            if (item.isHidden && item.filePath != null) {
                File(item.filePath).delete()
            } else {
                context.contentResolver.delete(item.uri, null, null) > 0
            }
        } catch (_: Exception) {
            false
        }
    }
}
