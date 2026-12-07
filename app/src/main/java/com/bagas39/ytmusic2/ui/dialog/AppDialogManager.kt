package com.bagas39.ytmusic2.ui.dialog

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.bagas39.ytmusic2.util.FormatUtils
import java.io.File

class AppDialogManager(private val context: Context) {

    private var activeDialog: AlertDialog? = null

    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            dismissActiveDialog()
            owner.lifecycle.removeObserver(this)
        }
    }

    init {
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        if (lifecycle != null && lifecycle.currentState != Lifecycle.State.DESTROYED) {
            lifecycle.addObserver(lifecycleObserver)
        }
    }

    private fun canShowDialog(): Boolean {
        val activity = context as? Activity ?: return true
        return !activity.isFinishing && !activity.isDestroyed
    }

    private fun dismissActiveDialog() {
        val current = activeDialog
        activeDialog = null
        if (current != null) {
            try {
                if (current.isShowing) {
                    current.dismiss()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun showSafely(
        builder: AlertDialog.Builder,
        onDismiss: (() -> Unit)? = null
    ): AlertDialog? {
        if (!canShowDialog()) {
            onDismiss?.invoke()
            return null
        }
        return showDialogSafely(builder.create(), onDismiss)
    }

    private fun showDialogSafely(
        dialog: AlertDialog,
        onDismiss: (() -> Unit)? = null
    ): AlertDialog? {
        var dismissed = false
        val notifyDismiss = {
            if (!dismissed) {
                dismissed = true
                onDismiss?.invoke()
            }
        }
        if (!canShowDialog()) {
            notifyDismiss()
            return null
        }
        dismissActiveDialog()
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
            }
            notifyDismiss()
        }
        return try {
            dialog.show()
            dialog
        } catch (_: Exception) {
            if (activeDialog === dialog) {
                activeDialog = null
            }
            notifyDismiss()
            null
        }
    }

    fun showDuplicateConfirmDialog(
        existingFile: File,
        onRedownload: () -> Unit,
        onPlayOffline: () -> Unit
    ) {
        val builder = AlertDialog.Builder(context)
            .setTitle("Lagu Sudah Diunduh")
            .setMessage("File '${existingFile.name}' sudah ada di folder unduhan offline.\n\nApakah Anda ingin mengunduhnya ulang atau memutarnya sekarang?")
            .setPositiveButton("Unduh Ulang") { _, _ -> onRedownload() }
            .setNeutralButton("Putar Offline") { _, _ -> onPlayOffline() }
            .setNegativeButton("Batal", null)
        showSafely(builder)
    }

    fun showSmartAutoDownloadDialog(
        title: String,
        artist: String,
        playCount: Int,
        onDownloadNow: () -> Unit,
        onLater: () -> Unit,
        onNeverForTrack: () -> Unit,
        onDismissed: () -> Unit = {}
    ) {
        val trackLabel = if (artist.isNotBlank()) "$artist - $title" else title
        val builder = AlertDialog.Builder(context)
            .setTitle("Unduh untuk Mode Offline?")
            .setMessage(
                "Kamu sudah memutar \"$trackLabel\" sebanyak $playCount kali.\n\n" +
                    "Unduh lagu ini sekarang supaya pemutaran berikutnya lebih hemat kuota dan bisa diputar offline?"
            )
            .setPositiveButton("Unduh Sekarang") { _, _ -> onDownloadNow() }
            .setNeutralButton("Nanti") { _, _ -> onLater() }
            .setNegativeButton("Jangan Ingatkan") { _, _ -> onNeverForTrack() }
        showSafely(builder, onDismiss = onDismissed)
    }

    fun showAllFilesAccessPromptDialog(
        reason: String,
        onOpenSettings: () -> Unit
    ) {
        val builder = AlertDialog.Builder(context)
            .setTitle("Izin Akses Semua File Diperlukan")
            .setMessage(reason)
            .setPositiveButton("Buka Pengaturan") { _, _ -> onOpenSettings() }
            .setNegativeButton("Nanti", null)
        showSafely(builder)
    }

    fun showOfflineFilesDialog(
        files: List<File>,
        storagePath: String,
        hasLyricsPredicate: (File) -> Boolean = { false },
        onSelectFileIndex: (Int) -> Unit,
        onBatchDeleteClicked: () -> Unit = {},
        onOpenFolder: () -> Unit,
        onRequestAllFilesAccess: (() -> Unit)? = null
    ) {
        if (files.isEmpty()) {
            val emptyMessage = buildString {
                append("Belum ada file lagu yang diunduh.\n\nLokasi penyimpanan:\n")
                append(storagePath)
                if (onRequestAllFilesAccess != null) {
                    append("\n\nJika kamu memiliki lagu lama dari instalasi sebelumnya atau salinan manual di Android 11+, aktifkan Akses Semua File agar file lama terbaca.")
                }
            }
            val emptyBuilder = AlertDialog.Builder(context)
                .setTitle("Lagu Offline (0)")
                .setMessage(emptyMessage)
                .setNegativeButton("Tutup", null)
            if (onRequestAllFilesAccess != null) {
                emptyBuilder
                    .setPositiveButton("Izinkan Akses File") { _, _ -> onRequestAllFilesAccess() }
                    .setNeutralButton("Buka Folder") { _, _ -> onOpenFolder() }
            } else {
                emptyBuilder.setPositiveButton("Buka Folder") { _, _ -> onOpenFolder() }
            }
            showSafely(emptyBuilder)
            return
        }

        val names = files.mapIndexed { index, file ->
            val lyricBadge = if (hasLyricsPredicate(file)) " [Lirik]" else ""
            "${index + 1}. ${file.nameWithoutExtension}$lyricBadge (${FormatUtils.formatFileSizeMb(file.length())})"
        }.toTypedArray()

        val builder = AlertDialog.Builder(context)
            .setTitle("Lagu Offline (${files.size})")
            .setItems(names) { _, which ->
                onSelectFileIndex(which)
            }
            .setPositiveButton("Hapus Banyak") { _, _ -> onBatchDeleteClicked() }
            .setNeutralButton("Buka Folder") { _, _ -> onOpenFolder() }
            .setNegativeButton("Tutup", null)
        showSafely(builder)
    }

    fun showBatchDeleteDialog(
        files: List<File>,
        hasLyricsPredicate: (File) -> Boolean = { false },
        onConfirmBatchDelete: (List<File>) -> Unit
    ) {
        if (files.isEmpty()) return

        val checked = BooleanArray(files.size) { false }
        val labels = files.mapIndexed { index, file ->
            val lyricBadge = if (hasLyricsPredicate(file)) " [Lirik]" else ""
            "${index + 1}. ${file.nameWithoutExtension}$lyricBadge (${FormatUtils.formatFileSizeMb(file.length())})"
        }.toTypedArray()

        val dialog = AlertDialog.Builder(context)
            .setTitle("Pilih Lagu untuk Dihapus")
            .setMultiChoiceItems(labels, checked) { dialogInterface, which, isChecked ->
                checked[which] = isChecked
                val selectedCount = checked.count { it }
                (dialogInterface as? AlertDialog)
                    ?.getButton(AlertDialog.BUTTON_NEUTRAL)
                    ?.text = if (selectedCount == files.size) "Batal Pilih Semua" else "Pilih Semua"
            }
            .setPositiveButton("Hapus Terpilih", null)
            .setNeutralButton("Pilih Semua", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            val neutralBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val listView = dialog.listView

            neutralBtn.setOnClickListener {
                val allSelected = checked.all { it }
                val targetState = !allSelected
                for (i in checked.indices) {
                    checked[i] = targetState
                    listView?.setItemChecked(i, targetState)
                }
                neutralBtn.text = if (targetState) "Batal Pilih Semua" else "Pilih Semua"
            }

            positiveBtn.setOnClickListener {
                val selectedFiles = files.filterIndexed { index, _ -> checked[index] }
                if (selectedFiles.isEmpty()) {
                    Toast.makeText(context, "Pilih minimal 1 lagu untuk dihapus", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                val confirmBuilder = AlertDialog.Builder(context)
                    .setTitle("Hapus ${selectedFiles.size} Lagu?")
                    .setMessage(
                        "Apakah Anda yakin ingin menghapus ${selectedFiles.size} lagu terpilih " +
                        "beserta file lirik (.lrc) dan sampul album pendampingnya?"
                    )
                    .setPositiveButton("Ya, Hapus") { _, _ ->
                        onConfirmBatchDelete(selectedFiles)
                    }
                    .setNegativeButton("Batal", null)
                showSafely(confirmBuilder)
            }
        }

        showDialogSafely(dialog)
    }

    fun showFileActionDialog(
        file: File,
        hasLyrics: Boolean = false,
        onPlay: () -> Unit,
        onOpenWith: () -> Unit,
        onShare: () -> Unit,
        onDownloadLyrics: () -> Unit = {},
        onDeleteLyricsOnly: () -> Unit = {},
        onDelete: () -> Unit
    ) {
        val lyricsOption = if (hasLyrics) {
            "Hapus Lirik (.lrc) Saja"
        } else {
            "Cari & Unduh Lirik (.lrc)"
        }
        val options = arrayOf(
            "Putar Lagu",
            "Buka di Pemutar Lain",
            "Bagikan File",
            lyricsOption,
            "Hapus Lagu (Beserta Lirik & Sampul)"
        )
        val builder = AlertDialog.Builder(context)
            .setTitle(file.nameWithoutExtension)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> onPlay()
                    1 -> onOpenWith()
                    2 -> onShare()
                    3 -> if (hasLyrics) onDeleteLyricsOnly() else onDownloadLyrics()
                    4 -> onDelete()
                }
            }
            .setNegativeButton("Batal", null)
        showSafely(builder)
    }

    fun showClearListeningHistoryDialog(onConfirmClear: () -> Unit) {
        val builder = AlertDialog.Builder(context)
            .setTitle("Reset Riwayat Putaran?")
            .setMessage(
                "Top 5 lagu, top artis, dan total waktu dengar lokal akan dikosongkan. " +
                    "Statistik blokir iklan YTM Shield tetap dipertahankan."
            )
            .setPositiveButton("Reset") { _, _ -> onConfirmClear() }
            .setNegativeButton("Batal", null)
        showSafely(builder)
    }

    fun showDeleteConfirmDialog(
        file: File,
        onConfirmDelete: () -> Unit
    ) {
        val builder = AlertDialog.Builder(context)
            .setTitle("Hapus Lagu?")
            .setMessage("Apakah Anda yakin ingin menghapus '${file.name}' beserta file lirik (.lrc) dan sampul pendampingnya?")
            .setPositiveButton("Hapus") { _, _ -> onConfirmDelete() }
            .setNegativeButton("Batal", null)
        showSafely(builder)
    }

    fun showSleepTimerDialog(
        isActive: Boolean,
        remainingText: String?,
        onSelectMinutes: (Int) -> Unit,
        onCancelTimer: () -> Unit
    ) {
        val minutePresets = intArrayOf(15, 30, 45, 60)
        val options = (minutePresets.map { "$it Menit" } + "Custom (Atur Menit Sendiri)...").toTypedArray()
        val title = if (isActive && !remainingText.isNullOrBlank()) {
            "Sleep Timer (Aktif: $remainingText)"
        } else {
            "Sleep Timer"
        }

        val builder = AlertDialog.Builder(context)
            .setTitle(title)
            .setItems(options) { _, which ->
                if (which < minutePresets.size) {
                    onSelectMinutes(minutePresets[which])
                } else {
                    showCustomSleepTimerInputDialog(onSelectMinutes)
                }
            }
            .setNegativeButton("Tutup", null)

        if (isActive) {
            builder.setNeutralButton("Matikan Timer") { _, _ ->
                onCancelTimer()
            }
        }

        showSafely(builder)
    }

    private fun showCustomSleepTimerInputDialog(onSelectMinutes: (Int) -> Unit) {
        val density = context.resources.displayMetrics.density
        val paddingHorizontal = (20 * density).toInt()
        val paddingVertical = (8 * density).toInt()

        val input = EditText(context).apply {
            hint = "Contoh: 20 (dalam menit)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }

        val container = FrameLayout(context).apply {
            setPadding(paddingHorizontal, paddingVertical, paddingHorizontal, 0)
            addView(input)
        }

        val builder = AlertDialog.Builder(context)
            .setTitle("Custom Sleep Timer")
            .setMessage("Masukkan durasi waktu tidur (dalam menit):")
            .setView(container)
            .setPositiveButton("Mulai") { _, _ ->
                val minutes = input.text.toString().trim().toIntOrNull()
                if (minutes != null && minutes in 1..1440) {
                    onSelectMinutes(minutes)
                } else {
                    Toast.makeText(context, "Masukkan angka menit yang valid (1 - 1440)", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal", null)
        showSafely(builder)
    }
}
