package com.example.vault

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.MediaController
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.data.AppSettings
import com.example.data.SettingsRepository
import com.example.databinding.ActivityVaultBinding
import com.example.databinding.DialogVaultPlayerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Secret Vault screen (XML + Kotlin + RecyclerView).
 * - Protects entry using the app's configured PIN and/or Fingerprint settings.
 * - Lists videos stored exclusively in the .nomedia secret Vault folder.
 * - Supports safe in-app or external playback, Save to Gallery export via MediaStore,
 *   and deletion with confirmation while keeping unexported videos hidden from Gallery.
 */
class VaultActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVaultBinding
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var videoAdapter: VaultVideoAdapter

    private var currentSettings: AppSettings = AppSettings()
    private var isVaultUnlocked: Boolean = false
    private var currentVideos: List<VaultVideoItem> = emptyList()
    private var isSelectionMode: Boolean = false
    private val selectedIds = linkedSetOf<String>()

    private var pendingGalleryExportItem: VaultVideoItem? = null
    private var pendingBatchGalleryExport: Boolean = false

    private val selectionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (isSelectionMode) {
                exitSelectionMode()
            }
        }
    }

    private val legacyStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val item = pendingGalleryExportItem
        val batch = pendingBatchGalleryExport
        pendingGalleryExportItem = null
        pendingBatchGalleryExport = false
        if (granted) {
            if (batch) {
                val targets = currentVideos.filter { selectedIds.contains(it.id) }
                if (targets.isNotEmpty()) {
                    exportBatchToGallery(targets)
                }
            } else if (item != null) {
                exportVideoToGallery(item)
            }
        } else {
            showFeedback("Storage permission is required on this Android version to save to Gallery.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityVaultBinding.inflate(layoutInflater)
        setContentView(binding.root)

        isVaultUnlocked = savedInstanceState?.getBoolean(KEY_VAULT_UNLOCKED, false) ?: false
        isSelectionMode = savedInstanceState?.getBoolean(KEY_SELECTION_MODE, false) ?: false
        savedInstanceState?.getStringArrayList(KEY_SELECTED_IDS)?.let { saved ->
            selectedIds.clear()
            selectedIds.addAll(saved)
        }

        onBackPressedDispatcher.addCallback(this, selectionBackCallback)

        applyInsets()
        settingsRepository = SettingsRepository(applicationContext)
        setupRecyclerView()
        setupListeners()
        initializeSecurityGate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_VAULT_UNLOCKED, isVaultUnlocked)
        outState.putBoolean(KEY_SELECTION_MODE, isSelectionMode)
        outState.putStringArrayList(KEY_SELECTED_IDS, ArrayList(selectedIds))
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.vaultRoot) { view, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = sysBars.left,
                top = sysBars.top,
                right = sysBars.right,
                bottom = sysBars.bottom
            )
            insets
        }
    }

    private fun setupRecyclerView() {
        videoAdapter = VaultVideoAdapter(
            scope = lifecycleScope,
            onPlayClick = { item -> playVaultVideo(item) },
            onSaveToGalleryClick = { item -> requestExportToGallery(item) },
            onDeleteClick = { item -> confirmDeleteVideo(item) },
            onToggleSelect = { item -> toggleItemSelection(item) },
            onItemLongPress = { item -> onVideoLongPressed(item) }
        )
        binding.rvVaultVideos.apply {
            layoutManager = LinearLayoutManager(this@VaultActivity)
            adapter = videoAdapter
            setHasFixedSize(false)
        }
    }

    private fun setupListeners() {
        binding.btnVaultBack.setOnClickListener {
            finish()
        }

        binding.btnVaultRefresh.setOnClickListener {
            if (isVaultUnlocked) {
                refreshVaultVideos()
            }
        }

        binding.btnVaultSelect.setOnClickListener {
            if (isVaultUnlocked && currentVideos.isNotEmpty()) {
                enterSelectionMode(initialItem = null)
            }
        }

        binding.btnSelectionCancel.setOnClickListener {
            exitSelectionMode()
        }

        binding.btnSelectAllToggle.setOnClickListener {
            toggleSelectAll()
        }

        binding.btnBatchSaveToGallery.setOnClickListener {
            requestBatchExportToGallery()
        }

        binding.btnBatchDelete.setOnClickListener {
            confirmBatchDelete()
        }

        binding.btnUnlockPin.setOnClickListener {
            verifyPinAndUnlock()
        }

        binding.etVaultPin.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                verifyPinAndUnlock()
                true
            } else {
                false
            }
        }

        binding.btnUnlockFingerprint.setOnClickListener {
            promptBiometricUnlock(autoTriggered = false)
        }

        binding.btnEmergencyFallback.setOnClickListener {
            unlockVaultAndLoad()
        }
    }

    private fun initializeSecurityGate() {
        lifecycleScope.launch {
            currentSettings = withContext(Dispatchers.IO) {
                settingsRepository.settingsFlow.first()
            }
            val hasPin = currentSettings.protectedPasswordEnabled &&
                currentSettings.protectedPasswordHash.isNotEmpty()
            val hasFingerprint = currentSettings.unlockWithFingerprint

            if (isVaultUnlocked || (!hasPin && !hasFingerprint)) {
                unlockVaultAndLoad()
            } else {
                showLockGate(hasPin = hasPin, hasFingerprint = hasFingerprint)
            }
        }
    }

    private fun showLockGate(hasPin: Boolean, hasFingerprint: Boolean) {
        isVaultUnlocked = false
        isSelectionMode = false
        selectedIds.clear()
        syncSelectionUi()
        binding.layoutVaultLockGate.visibility = View.VISIBLE
        binding.layoutVaultContent.visibility = View.GONE
        binding.btnVaultRefresh.visibility = View.INVISIBLE
        binding.btnVaultSelect.visibility = View.GONE

        binding.tilVaultPin.visibility = if (hasPin) View.VISIBLE else View.GONE
        binding.btnUnlockPin.visibility = if (hasPin) View.VISIBLE else View.GONE
        binding.tvVaultLockError.visibility = View.GONE
        binding.tvBiometricFallbackNote.visibility = View.GONE
        binding.btnEmergencyFallback.visibility = View.GONE

        if (hasFingerprint) {
            val bioStatus = checkBiometricStatus()
            if (bioStatus == BiometricManager.BIOMETRIC_SUCCESS) {
                binding.btnUnlockFingerprint.visibility = View.VISIBLE
                binding.tvVaultLockSubtitle.text = if (hasPin) {
                    "Verify your PIN or fingerprint to view secret recordings."
                } else {
                    "Verify your fingerprint to view secret recordings."
                }
                promptBiometricUnlock(autoTriggered = true)
            } else {
                binding.btnUnlockFingerprint.visibility = View.GONE
                binding.tvBiometricFallbackNote.visibility = View.VISIBLE
                binding.tvBiometricFallbackNote.text = when (bioStatus) {
                    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                        "No fingerprint enrolled on this device."
                    else ->
                        "Fingerprint hardware is unavailable on this device."
                }
                if (hasPin) {
                    binding.tvVaultLockSubtitle.text = "Use your configured PIN to unlock the Vault."
                } else {
                    // Never lock user out if biometric-only was enabled but device biometrics were removed
                    binding.tvVaultLockSubtitle.text = "Biometric unlock unavailable on this device."
                    binding.btnEmergencyFallback.visibility = View.VISIBLE
                }
            }
        } else {
            binding.btnUnlockFingerprint.visibility = View.GONE
            binding.tvVaultLockSubtitle.text = "Enter your protected PIN to unlock the Vault."
        }
    }

    private fun checkBiometricStatus(): Int {
        val manager = BiometricManager.from(this)
        return manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
    }

    private fun verifyPinAndUnlock() {
        val entered = binding.etVaultPin.text?.toString().orEmpty()
        val expectedHash = currentSettings.protectedPasswordHash
        if (entered.isNotEmpty() &&
            expectedHash.isNotEmpty() &&
            SettingsRepository.hashPin(entered) == expectedHash
        ) {
            binding.etVaultPin.setText("")
            binding.tvVaultLockError.visibility = View.GONE
            unlockVaultAndLoad()
        } else {
            binding.tvVaultLockError.text = "Incorrect PIN. Please try again."
            binding.tvVaultLockError.visibility = View.VISIBLE
            binding.etVaultPin.setText("")
        }
    }

    private fun promptBiometricUnlock(autoTriggered: Boolean) {
        val status = checkBiometricStatus()
        if (status != BiometricManager.BIOMETRIC_SUCCESS) {
            if (!autoTriggered) {
                showFeedback("Biometric authentication is unavailable on this device.")
            }
            return
        }

        val hasPin = currentSettings.protectedPasswordEnabled &&
            currentSettings.protectedPasswordHash.isNotEmpty()
        val negativeText = if (hasPin) "Use PIN" else "Cancel"

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    unlockVaultAndLoad()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    val isCancel = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (!isCancel) {
                        binding.tvVaultLockError.text = errString.toString()
                        binding.tvVaultLockError.visibility = View.VISIBLE
                    }
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    binding.tvVaultLockError.text = "Fingerprint not recognized. Try again."
                    binding.tvVaultLockError.visibility = View.VISIBLE
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Secret Vault")
            .setSubtitle("Authenticate to access private recordings")
            .setNegativeButtonText(negativeText)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
            )
            .build()

        try {
            prompt.authenticate(promptInfo)
        } catch (_: Exception) {
            binding.tvBiometricFallbackNote.text = "Unable to start biometric prompt; use PIN instead."
            binding.tvBiometricFallbackNote.visibility = View.VISIBLE
        }
    }

    private fun unlockVaultAndLoad() {
        isVaultUnlocked = true
        binding.layoutVaultLockGate.visibility = View.GONE
        binding.layoutVaultContent.visibility = View.VISIBLE
        binding.btnVaultRefresh.visibility = View.VISIBLE
        syncSelectionUi()
        refreshVaultVideos()
    }

    private fun refreshVaultVideos() {
        setBusy(true, "Loading Vault...")
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                VaultStorageHelper.loadVaultVideos(this@VaultActivity)
            }
            setBusy(false)
            currentVideos = items
            val validIds = items.mapTo(HashSet()) { it.id }
            selectedIds.retainAll(validIds)
            if (items.isEmpty() && isSelectionMode) {
                isSelectionMode = false
                selectedIds.clear()
            }
            videoAdapter.submitList(items)
            binding.layoutEmptyVault.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            binding.rvVaultVideos.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            binding.tvVaultSubtitle.text =
                "${items.size} private video${if (items.size == 1) "" else "s"} • .nomedia active"
            syncSelectionUi()
        }
    }

    private fun onVideoLongPressed(item: VaultVideoItem) {
        if (!isVaultUnlocked) return
        if (!isSelectionMode) {
            enterSelectionMode(initialItem = item)
        } else {
            toggleItemSelection(item)
        }
    }

    private fun enterSelectionMode(initialItem: VaultVideoItem?) {
        isSelectionMode = true
        selectedIds.clear()
        if (initialItem != null) {
            selectedIds.add(initialItem.id)
        }
        syncSelectionUi()
    }

    private fun exitSelectionMode() {
        isSelectionMode = false
        selectedIds.clear()
        syncSelectionUi()
    }

    private fun toggleItemSelection(item: VaultVideoItem) {
        if (!isSelectionMode) return
        if (!selectedIds.add(item.id)) {
            selectedIds.remove(item.id)
        }
        syncSelectionUi()
    }

    private fun toggleSelectAll() {
        if (!isSelectionMode || currentVideos.isEmpty()) return
        if (selectedIds.size < currentVideos.size) {
            selectedIds.clear()
            currentVideos.forEach { selectedIds.add(it.id) }
        } else {
            selectedIds.clear()
        }
        syncSelectionUi()
    }

    private fun syncSelectionUi() {
        val activeSelection = isVaultUnlocked && isSelectionMode
        selectionBackCallback.isEnabled = activeSelection

        if (activeSelection) {
            binding.layoutNormalHeader.visibility = View.GONE
            binding.layoutSelectionHeader.visibility = View.VISIBLE
            binding.tvSelectionCount.text =
                getString(R.string.vault_selected_count, selectedIds.size)

            val allSelected = currentVideos.isNotEmpty() && selectedIds.size == currentVideos.size
            binding.btnSelectAllToggle.text = getString(
                if (allSelected) R.string.vault_deselect_all else R.string.vault_select_all
            )
            binding.btnSelectAllToggle.isEnabled = currentVideos.isNotEmpty()
        } else {
            binding.layoutSelectionHeader.visibility = View.GONE
            binding.layoutNormalHeader.visibility = View.VISIBLE
            binding.btnVaultSelect.visibility =
                if (isVaultUnlocked && currentVideos.isNotEmpty()) View.VISIBLE else View.GONE
        }

        binding.layoutBatchActionBar.visibility =
            if (activeSelection && selectedIds.isNotEmpty()) View.VISIBLE else View.GONE

        videoAdapter.updateSelectionState(
            selectionMode = activeSelection,
            selectedIds = selectedIds
        )
    }

    private fun playVaultVideo(item: VaultVideoItem) {
        if (!item.file.exists()) {
            showFeedback("Video file no longer exists in Vault.")
            refreshVaultVideos()
            return
        }

        val playerBinding = DialogVaultPlayerBinding.inflate(layoutInflater)
        playerBinding.tvPlayerTitle.text = item.displayName

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(playerBinding.root)
            .create()

        dialog.setOnDismissListener {
            try {
                playerBinding.vaultVideoView.stopPlayback()
            } catch (_: Exception) {
            }
        }

        val controller = MediaController(this)
        controller.setAnchorView(playerBinding.vaultVideoView)
        playerBinding.vaultVideoView.setMediaController(controller)
        playerBinding.vaultVideoView.setVideoURI(item.contentUri)
        playerBinding.vaultVideoView.setOnPreparedListener { mp ->
            mp.isLooping = false
            playerBinding.vaultVideoView.start()
        }
        playerBinding.vaultVideoView.setOnErrorListener { _, _, _ ->
            dialog.dismiss()
            openWithExternalPlayer(item)
            true
        }

        playerBinding.btnOpenExternalPlayer.setOnClickListener {
            dialog.dismiss()
            openWithExternalPlayer(item)
        }
        playerBinding.btnClosePlayer.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun openWithExternalPlayer(item: VaultVideoItem) {
        val playIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(item.contentUri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(playIntent)
        } catch (_: Exception) {
            showFeedback("No compatible external video player installed.")
        }
    }

    private fun requestExportToGallery(item: VaultVideoItem) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingGalleryExportItem = item
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        exportVideoToGallery(item)
    }

    private fun exportVideoToGallery(item: VaultVideoItem) {
        setBusy(true, "Saving to Gallery...")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                VaultStorageHelper.exportToPublicGallery(this@VaultActivity, item)
            }
            setBusy(false)
            when (result) {
                is GalleryExportResult.Success -> {
                    showFeedback("Saved ${result.displayName} to Gallery (kept in Vault).")
                }
                is GalleryExportResult.PermissionRequired -> {
                    pendingGalleryExportItem = item
                    legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                is GalleryExportResult.Error -> {
                    showFeedback(result.message)
                }
            }
        }
    }

    private fun confirmDeleteVideo(item: VaultVideoItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete from Vault?")
            .setMessage("Permanently delete '${item.displayName}' from your Secret Vault? This cannot be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        VaultStorageHelper.deleteVaultVideo(item)
                    }
                    if (deleted) {
                        showFeedback("Deleted ${item.displayName} from Vault.")
                        refreshVaultVideos()
                    } else {
                        showFeedback("Could not delete ${item.displayName}.")
                    }
                }
            }
            .show()
    }

    private fun requestBatchExportToGallery() {
        val targets = currentVideos.filter { selectedIds.contains(it.id) }
        if (targets.isEmpty()) return

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingGalleryExportItem = null
            pendingBatchGalleryExport = true
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        exportBatchToGallery(targets)
    }

    private fun exportBatchToGallery(targets: List<VaultVideoItem>) {
        if (targets.isEmpty()) return
        setBusy(true, "Saving ${targets.size} video${if (targets.size == 1) "" else "s"} to Gallery...")
        lifecycleScope.launch {
            var successCount = 0
            var permissionRequired = false
            var firstError: String? = null

            withContext(Dispatchers.IO) {
                for (item in targets) {
                    when (val result = VaultStorageHelper.exportToPublicGallery(this@VaultActivity, item)) {
                        is GalleryExportResult.Success -> successCount++
                        is GalleryExportResult.PermissionRequired -> {
                            permissionRequired = true
                            break
                        }
                        is GalleryExportResult.Error -> {
                            if (firstError == null) firstError = result.message
                        }
                    }
                }
            }

            setBusy(false)
            when {
                permissionRequired -> {
                    pendingGalleryExportItem = null
                    pendingBatchGalleryExport = true
                    legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                successCount == targets.size -> {
                    exitSelectionMode()
                    showFeedback(
                        "Saved $successCount video${if (successCount == 1) "" else "s"} to Gallery (kept in Vault)."
                    )
                }
                successCount > 0 -> {
                    exitSelectionMode()
                    showFeedback(
                        "Saved $successCount of ${targets.size} videos to Gallery. ${firstError ?: ""}".trim()
                    )
                }
                else -> {
                    showFeedback(firstError ?: "Failed to save selected videos to Gallery.")
                }
            }
        }
    }

    private fun confirmBatchDelete() {
        val targets = currentVideos.filter { selectedIds.contains(it.id) }
        if (targets.isEmpty()) return

        val count = targets.size
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete $count video${if (count == 1) "" else "s"}?")
            .setMessage(
                "Permanently delete $count selected video${if (count == 1) "" else "s"} from your Secret Vault? This cannot be undone."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                setBusy(true, "Deleting $count video${if (count == 1) "" else "s"}...")
                lifecycleScope.launch {
                    val deletedCount = withContext(Dispatchers.IO) {
                        var deleted = 0
                        for (item in targets) {
                            if (VaultStorageHelper.deleteVaultVideo(item)) {
                                deleted++
                            }
                        }
                        deleted
                    }
                    setBusy(false)
                    exitSelectionMode()
                    if (deletedCount > 0) {
                        showFeedback(
                            "Deleted $deletedCount video${if (deletedCount == 1) "" else "s"} from Vault."
                        )
                    } else {
                        showFeedback("Could not delete selected videos.")
                    }
                    refreshVaultVideos()
                }
            }
            .show()
    }

    private fun setBusy(busy: Boolean, message: String = "") {
        binding.layoutVaultBusy.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy && message.isNotEmpty()) {
            binding.tvVaultBusyMessage.text = message
        }
    }

    private fun showFeedback(message: String) {
        try {
            Snackbar.make(binding.vaultRoot, message, Snackbar.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val KEY_VAULT_UNLOCKED = "key_vault_unlocked"
        private const val KEY_SELECTION_MODE = "key_selection_mode"
        private const val KEY_SELECTED_IDS = "key_selected_ids"
    }
}
