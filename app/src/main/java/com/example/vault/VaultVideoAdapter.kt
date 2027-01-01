package com.example.vault

import android.graphics.Bitmap
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemVaultVideoBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VaultVideoAdapter(
    private val scope: CoroutineScope,
    private val onPlayClick: (VaultVideoItem) -> Unit,
    private val onSaveToGalleryClick: (VaultVideoItem) -> Unit,
    private val onDeleteClick: (VaultVideoItem) -> Unit,
    private val onToggleSelect: (VaultVideoItem) -> Unit,
    private val onItemLongPress: (VaultVideoItem) -> Unit
) : ListAdapter<VaultVideoItem, VaultVideoAdapter.VaultVideoViewHolder>(DiffCallback) {

    private val thumbCache = object : LruCache<String, Bitmap>(24) {}
    private val dateFormatter = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())

    private var isSelectionMode: Boolean = false
    private var selectedIds: Set<String> = emptySet()

    fun updateSelectionState(selectionMode: Boolean, selectedIds: Set<String>) {
        val modeChanged = this.isSelectionMode != selectionMode
        val selectionChanged = this.selectedIds != selectedIds
        this.isSelectionMode = selectionMode
        this.selectedIds = selectedIds.toSet()
        if ((modeChanged || selectionChanged) && itemCount > 0) {
            notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION_CHANGED)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VaultVideoViewHolder {
        val binding = ItemVaultVideoBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VaultVideoViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VaultVideoViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(
        holder: VaultVideoViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_SELECTION_CHANGED)) {
            holder.bindSelectionState(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onViewRecycled(holder: VaultVideoViewHolder) {
        super.onViewRecycled(holder)
        holder.cancelThumbJob()
    }

    inner class VaultVideoViewHolder(
        private val binding: ItemVaultVideoBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var thumbJob: Job? = null
        private var boundItemId: String? = null

        fun cancelThumbJob() {
            thumbJob?.cancel()
            thumbJob = null
        }

        fun bind(item: VaultVideoItem) {
            cancelThumbJob()
            boundItemId = item.id

            binding.tvVideoName.text = item.displayName
            binding.tvDurationBadge.text = formatDuration(item.durationMillis)

            val sizeMb = item.sizeBytes / (1024f * 1024f)
            val dateText = dateFormatter.format(Date(item.dateAddedMillis))
            val resPart = if (item.width > 0 && item.height > 0) {
                " • ${item.width}x${item.height}"
            } else {
                ""
            }
            binding.tvVideoMeta.text = String.format(
                Locale.US,
                "%.1f MB • %s%s",
                sizeMb,
                dateText,
                resPart
            )

            val cached = thumbCache.get(item.id)
            if (cached != null && !cached.isRecycled) {
                binding.ivVideoThumb.setImageBitmap(cached)
            } else {
                binding.ivVideoThumb.setImageBitmap(null)
                val targetId = item.id
                thumbJob = scope.launch(Dispatchers.IO) {
                    val bmp = VaultStorageHelper.loadVideoThumbnail(item.file, 224, 144)
                    if (bmp != null) {
                        thumbCache.put(targetId, bmp)
                        withContext(Dispatchers.Main) {
                            if (boundItemId == targetId) {
                                binding.ivVideoThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }

            bindSelectionState(item)
        }

        fun bindSelectionState(item: VaultVideoItem) {
            val ctx = binding.root.context
            val isSelected = isSelectionMode && selectedIds.contains(item.id)
            val density = ctx.resources.displayMetrics.density

            binding.cbVaultSelect.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
            binding.cbVaultSelect.isChecked = isSelected
            binding.cbVaultSelect.contentDescription =
                ctx.getString(R.string.vault_select_item_cd, item.displayName)

            if (isSelected) {
                binding.cardVaultItem.setCardBackgroundColor(
                    ContextCompat.getColor(ctx, R.color.card_surface_selected)
                )
                binding.cardVaultItem.strokeColor = ContextCompat.getColor(ctx, R.color.cyan_accent)
                binding.cardVaultItem.strokeWidth = (2f * density).toInt()
                binding.cardVaultItem.cardElevation = 6f * density
            } else {
                binding.cardVaultItem.setCardBackgroundColor(
                    ContextCompat.getColor(ctx, R.color.card_surface)
                )
                binding.cardVaultItem.strokeColor = ContextCompat.getColor(ctx, R.color.card_stroke)
                binding.cardVaultItem.strokeWidth = (1f * density).toInt()
                binding.cardVaultItem.cardElevation = 3f * density
            }

            binding.rowVaultActions.alpha = if (isSelectionMode) 0.38f else 1.0f

            binding.cardVaultItem.setOnClickListener {
                if (isSelectionMode) {
                    onToggleSelect(item)
                } else {
                    onPlayClick(item)
                }
            }
            binding.cardVaultItem.setOnLongClickListener {
                onItemLongPress(item)
                true
            }
            binding.cbVaultSelect.setOnClickListener {
                onToggleSelect(item)
            }

            if (!isSelectionMode) {
                binding.btnPlayVideo.setOnClickListener { onPlayClick(item) }
                binding.btnSaveToGallery.setOnClickListener { onSaveToGalleryClick(item) }
                binding.btnDeleteVideo.setOnClickListener { onDeleteClick(item) }
            } else {
                binding.btnPlayVideo.setOnClickListener(null)
                binding.btnSaveToGallery.setOnClickListener(null)
                binding.btnDeleteVideo.setOnClickListener(null)
            }

            binding.btnPlayVideo.isClickable = !isSelectionMode
            binding.btnPlayVideo.isFocusable = !isSelectionMode
            binding.btnSaveToGallery.isClickable = !isSelectionMode
            binding.btnSaveToGallery.isFocusable = !isSelectionMode
            binding.btnDeleteVideo.isClickable = !isSelectionMode
            binding.btnDeleteVideo.isFocusable = !isSelectionMode
        }
    }

    private fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "00:00"
        val totalSeconds = durationMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<VaultVideoItem>() {
        override fun areItemsTheSame(oldItem: VaultVideoItem, newItem: VaultVideoItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: VaultVideoItem, newItem: VaultVideoItem): Boolean {
            return oldItem.sizeBytes == newItem.sizeBytes &&
                oldItem.dateAddedMillis == newItem.dateAddedMillis &&
                oldItem.durationMillis == newItem.durationMillis
        }
    }

    companion object {
        private const val PAYLOAD_SELECTION_CHANGED = "payload_selection_changed"
    }
}
