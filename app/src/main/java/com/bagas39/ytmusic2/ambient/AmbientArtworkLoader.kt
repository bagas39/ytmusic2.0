package com.bagas39.ytmusic2.ambient

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.bagas39.ytmusic2.util.FileUtils
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

sealed interface AmbientArtworkState {
    data object Empty : AmbientArtworkState
    data object Loading : AmbientArtworkState
    data class Ready(val bitmap: Bitmap) : AmbientArtworkState
    data object Fallback : AmbientArtworkState
}

object AmbientArtworkLoader {
    private const val MAX_ARTWORK_DIM_PX = 544
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 5000

    private val cache = LruCache<String, Bitmap>(12)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AmbientArtworkLoader").apply { isDaemon = true }
    }
    private val googleSizeRegex = Regex("=w\\d+-h\\d+[^&\\s]*")

    fun load(source: String, onState: (AmbientArtworkState) -> Unit) {
        val trimmed = source.trim()
        if (trimmed.isBlank()) {
            onState(AmbientArtworkState.Empty)
            return
        }

        val cached = synchronized(cache) { cache.get(trimmed) }
        if (cached != null && !cached.isRecycled) {
            onState(AmbientArtworkState.Ready(cached))
            return
        }

        onState(AmbientArtworkState.Loading)

        executor.execute {
            val rawBitmap = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                loadRemoteBitmap(trimmed)
            } else {
                loadLocalBitmap(trimmed)
            }

            val sanitized = rawBitmap?.let { raw ->
                try {
                    sanitizeBitmap(raw, MAX_ARTWORK_DIM_PX)
                } finally {
                    if (!raw.isRecycled) raw.recycle()
                }
            }

            if (sanitized != null) {
                synchronized(cache) { cache.put(trimmed, sanitized) }
            }

            mainHandler.post {
                if (sanitized != null) {
                    onState(AmbientArtworkState.Ready(sanitized))
                } else {
                    onState(AmbientArtworkState.Fallback)
                }
            }
        }
    }

    private fun loadRemoteBitmap(url: String): Bitmap? {
        val upgradedUrl = url.replace(googleSizeRegex, "=w544-h544-l90-rj")
        if (upgradedUrl != url) {
            fetchBitmapFromUrl(upgradedUrl)?.let { return it }
        }
        return fetchBitmapFromUrl(url)
    }

    private fun fetchBitmapFromUrl(urlString: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                doInput = true
                connect()
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun loadLocalBitmap(path: String): Bitmap? {
        val audioFile = File(path)
        val baseName = audioFile.nameWithoutExtension
        val coversDir = FileUtils.getCoversDir()
        for (ext in listOf("jpg", "jpeg", "png", "webp")) {
            val coverFile = File(coversDir, "$baseName.$ext")
            if (coverFile.exists() && coverFile.isFile) {
                val decoded = BitmapFactory.decodeFile(coverFile.absolutePath)
                if (decoded != null) return decoded
            }
        }

        if (!audioFile.exists()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(audioFile.absolutePath)
            val embedded = retriever.embeddedPicture
            if (embedded != null) {
                BitmapFactory.decodeByteArray(embedded, 0, embedded.size)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {}
        }
    }

    // Normalize bitmap to ARGB_8888 within bounded dimensions so Compose renders safely on API 24-36.
    private fun sanitizeBitmap(raw: Bitmap, maxDim: Int): Bitmap {
        val w = raw.width.coerceAtLeast(1)
        val h = raw.height.coerceAtLeast(1)
        val scale = if (w > maxDim || h > maxDim) {
            maxDim.toFloat() / maxOf(w, h)
        } else {
            1.0f
        }
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)
        val clean = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(clean)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(raw, Rect(0, 0, w, h), Rect(0, 0, targetW, targetH), paint)
        return clean
    }
}
