package com.bagas39.ytmusic2.util

import android.app.Activity
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import java.io.File

object FileUtils {

    const val BASE_DIR = "YTMusic2"
    const val DOWNLOAD_DIR = "YTMusic2/Downloads"
    const val LYRICS_DIR = "YTMusic2/Lyrics"
    const val COVERS_DIR = "YTMusic2/Covers"

    fun getBaseDir(): File {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            BASE_DIR
        )
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getDownloadDir(): File {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DOWNLOAD_DIR
        )
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getLyricsDir(): File {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            LYRICS_DIR
        )
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCoversDir(): File {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            COVERS_DIR
        )
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCompanionLrcFile(audioFile: File): File {
        return File(getLyricsDir(), "${audioFile.nameWithoutExtension}.lrc")
    }

    fun findCompanionCoverFile(coversDir: File, baseName: String): File {
        val candidates = listOf("webp", "jpg", "jpeg", "png")
        for (ext in candidates) {
            val candidate = File(coversDir, "$baseName.$ext")
            if (candidate.exists()) return candidate
        }
        return File(coversDir, "$baseName.jpg")
    }

    fun getCompanionCoverFile(audioFile: File): File {
        return findCompanionCoverFile(getCoversDir(), audioFile.nameWithoutExtension)
    }

    fun deleteSongAndCompanions(audioFile: File): Boolean {
        val deleted = audioFile.delete()
        if (deleted) {
            val lrcFile = getCompanionLrcFile(audioFile)
            if (lrcFile.exists()) lrcFile.delete()

            val legacyLrc = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
            if (legacyLrc.exists()) legacyLrc.delete()

            val baseName = audioFile.nameWithoutExtension
            val coversDir = getCoversDir()
            listOf("jpg", "jpeg", "png", "webp").forEach { ext ->
                val coverFile = File(coversDir, "$baseName.$ext")
                if (coverFile.exists()) coverFile.delete()
            }
        }
        return deleted
    }

    fun isAudio(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".mp3") || lower.endsWith(".m4a") ||
            lower.endsWith(".webm") || lower.endsWith(".opus") ||
            lower.endsWith(".aac") || lower.endsWith(".ogg") ||
            lower.endsWith(".flac") || lower.endsWith(".wav")
    }

    fun isImage(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".png") || lower.endsWith(".webp")
    }

    fun moveStrayThumbnailsToCoversDir() {
        moveStrayThumbnails(getDownloadDir(), getCoversDir())
    }

    internal fun moveStrayThumbnails(downloadDir: File, coversDir: File) {
        if (!coversDir.exists()) coversDir.mkdirs()
        val entries = downloadDir.listFiles() ?: return
        val activeTempNames = entries.filter { f ->
            if (!f.isFile) return@filter false
            val lower = f.name.lowercase()
            lower.endsWith(".part") ||
                lower.endsWith(".ytdl") ||
                lower.endsWith(".temp") ||
                lower.contains(".temp.")
        }.map { it.name }

        val imageFiles = entries.filter { it.isFile && isImage(it.name) }
        for (img in imageFiles) {
            val baseName = img.nameWithoutExtension
            if (baseName.isNotEmpty() && activeTempNames.any { it.startsWith("$baseName.", ignoreCase = true) }) {
                continue
            }
            val target = File(coversDir, img.name)
            val tmp = File(coversDir, ".${img.name}.${System.nanoTime()}.tmp")
            try {
                if (!target.exists() && img.renameTo(target)) {
                    cleanupOtherCoverExtensions(coversDir, baseName, img.name)
                    continue
                }
                img.copyTo(tmp, overwrite = true)
                if (tmp.renameTo(target)) {
                    img.delete()
                    cleanupOtherCoverExtensions(coversDir, baseName, img.name)
                } else if (target.exists()) {
                    val backup = File(coversDir, ".${img.name}.${System.nanoTime()}.bak")
                    if (target.renameTo(backup)) {
                        if (tmp.renameTo(target)) {
                            backup.delete()
                            img.delete()
                            cleanupOtherCoverExtensions(coversDir, baseName, img.name)
                        } else {
                            backup.renameTo(target)
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    private fun cleanupOtherCoverExtensions(coversDir: File, baseName: String, keepName: String) {
        if (baseName.isEmpty()) return
        for (ext in listOf("webp", "jpg", "jpeg", "png")) {
            val candidateName = "$baseName.$ext"
            if (!candidateName.equals(keepName, ignoreCase = true)) {
                val stale = File(coversDir, candidateName)
                if (stale.isFile) {
                    stale.delete()
                }
            }
        }
    }

    fun getOfflineAudioFiles(): List<File> {
        val dir = getDownloadDir()
        return dir.listFiles { f -> f.isFile && isAudio(f.name) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun openFileWithExternalApp(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "audio/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Buka dengan...").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal membuka file: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareFile(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Bagikan lagu").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Gagal membagikan: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun openDownloadFolder(activity: Activity) {
        val dir = getDownloadDir()
        val path = dir.absolutePath

        try {
            val uri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Download/$DOWNLOAD_DIR"
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            return
        } catch (_: Exception) {}

        try {
            val uri = DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Download"
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            return
        } catch (_: Exception) {}

        try {
            val dmIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(dmIntent)
            return
        } catch (_: Exception) {}

        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Download Path", path))

        AlertDialog.Builder(activity)
            .setTitle("Lokasi Folder Unduhan")
            .setMessage(
                "Path folder sudah disalin ke clipboard!\n\n" +
                "$path\n\n" +
                "Anda dapat membukanya melalui aplikasi Pengelola File / File Manager bawaan HP di:\n" +
                "Penyimpanan Internal > Download > YTMusic2 > Downloads"
            )
            .setPositiveButton("OK", null)
            .show()
    }
}
