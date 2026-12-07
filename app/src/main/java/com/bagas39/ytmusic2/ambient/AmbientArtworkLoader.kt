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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

sealed interface AmbientArtworkState {
    data object Empty : AmbientArtworkState
    data object Loading : AmbientArtworkState
    data class Ready(val bitmap: Bitmap) : AmbientArtworkState
    data object Fallback : AmbientArtworkState
}

object AmbientArtworkLoader {
    private const val MAX_ARTWORK_DIM_PX = 544
    private const val MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 5000

    private val cache = LruCache<String, Bitmap>(12)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestGeneration = AtomicLong(0L)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AmbientArtworkLoader").apply { isDaemon = true }
    }
    private val googleSizeRegex = Regex("=w\\d+-h\\d+[^&\\s]*")

    fun load(source: String, onState: (AmbientArtworkState) -> Unit) {
        val gen = requestGeneration.incrementAndGet()
        val trimmed = source.trim()
        if (trimmed.isBlank()) {
            onState(AmbientArtworkState.Empty)
            return
        }

        val isRemote = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        if (isRemote) {
            val cached = synchronized(cache) { cache.get(trimmed) }
            if (cached != null && !cached.isRecycled) {
                onState(AmbientArtworkState.Ready(cached))
                return
            }
        }

        onState(AmbientArtworkState.Loading)

        executor.execute {
            if (gen != requestGeneration.get()) return@execute

            val cacheKey = buildCacheKey(trimmed, isRemote)
            val workerCached = synchronized(cache) { cache.get(cacheKey) }
            if (workerCached != null && !workerCached.isRecycled) {
                mainHandler.post {
                    if (gen == requestGeneration.get()) {
                        onState(AmbientArtworkState.Ready(workerCached))
                    }
                }
                return@execute
            }

            val sanitized = try {
                val rawBitmap = if (isRemote) {
                    loadRemoteBitmap(trimmed, gen)
                } else {
                    loadLocalBitmap(trimmed)
                }

                if (gen != requestGeneration.get()) {
                    if (rawBitmap != null && !rawBitmap.isRecycled) {
                        rawBitmap.recycle()
                    }
                    return@execute
                }

                rawBitmap?.let { raw ->
                    var scaled: Bitmap? = null
                    try {
                        scaled = sanitizeBitmap(raw, MAX_ARTWORK_DIM_PX)
                        scaled
                    } finally {
                        if (scaled !== raw && !raw.isRecycled) {
                            raw.recycle()
                        }
                    }
                }
            } catch (_: Throwable) {
                null
            }

            if (sanitized != null && !sanitized.isRecycled) {
                synchronized(cache) { cache.put(cacheKey, sanitized) }
            }

            if (gen != requestGeneration.get()) {
                return@execute
            }

            mainHandler.post {
                if (gen != requestGeneration.get()) return@post
                if (sanitized != null && !sanitized.isRecycled) {
                    onState(AmbientArtworkState.Ready(sanitized))
                } else {
                    onState(AmbientArtworkState.Fallback)
                }
            }
        }
    }

    private fun buildCacheKey(trimmedSource: String, isRemote: Boolean): String {
        if (isRemote) return trimmedSource
        return try {
            val audioFile = File(trimmedSource)
            val coverFile = resolveLocalCoverFile(audioFile)
            if (coverFile != null) {
                "$trimmedSource|${audioFile.lastModified()}|${coverFile.lastModified()}"
            } else {
                "$trimmedSource|${audioFile.lastModified()}"
            }
        } catch (_: Throwable) {
            trimmedSource
        }
    }

    private fun resolveLocalCoverFile(audioFile: File): File? {
        val baseName = audioFile.nameWithoutExtension
        val coversDir = FileUtils.getCoversDir()
        for (ext in listOf("webp", "jpg", "jpeg", "png")) {
            val coverFile = File(coversDir, "$baseName.$ext")
            if (coverFile.exists() && coverFile.isFile) {
                return coverFile
            }
        }
        return null
    }

    private fun loadRemoteBitmap(url: String, gen: Long): Bitmap? {
        val upgradedUrl = url.replace(googleSizeRegex, "=w544-h544-l90-rj")
        if (upgradedUrl != url) {
            fetchBitmapFromUrl(upgradedUrl)?.let { return it }
        }
        if (gen != requestGeneration.get()) return null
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
                val bytes = conn.inputStream.use { stream -> readBoundedBytes(stream, MAX_DOWNLOAD_BYTES) }
                if (bytes != null) decodeSampledByteArray(bytes, MAX_ARTWORK_DIM_PX) else null
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun loadLocalBitmap(path: String): Bitmap? {
        val audioFile = File(path)
        val coverFile = resolveLocalCoverFile(audioFile)
        if (coverFile != null) {
            val decoded = decodeSampledFile(coverFile.absolutePath, MAX_ARTWORK_DIM_PX)
            if (decoded != null) return decoded
        }

        if (!audioFile.exists()) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(audioFile.absolutePath)
            val embedded = retriever.embeddedPicture
            if (embedded != null) {
                decodeSampledByteArray(embedded, MAX_ARTWORK_DIM_PX)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {}
        }
    }

    private fun decodeSampledFile(filePath: String, maxDim: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(filePath, decodeOpts)
    }

    private fun decodeSampledByteArray(bytes: ByteArray, maxDim: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    private fun calculateInSampleSize(rawWidth: Int, rawHeight: Int, maxDim: Int): Int {
        if (rawWidth <= 0 || rawHeight <= 0 || maxDim <= 0) return 1
        var inSampleSize = 1
        if (rawHeight > maxDim || rawWidth > maxDim) {
            val halfHeight = rawHeight / 2
            val halfWidth = rawWidth / 2
            while ((halfHeight / inSampleSize) >= maxDim && (halfWidth / inSampleSize) >= maxDim) {
                inSampleSize *= 2
            }
            // Guard extreme aspect ratios (e.g. 8000x400) against decoding oversized strips.
            while ((rawWidth / inSampleSize) > maxDim * 4 || (rawHeight / inSampleSize) > maxDim * 4) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    // Normalize bitmap to ARGB_8888 within bounded dimensions so Compose renders safely on API 24-36.
    private fun sanitizeBitmap(raw: Bitmap, maxDim: Int): Bitmap {
        val w = raw.width.coerceAtLeast(1)
        val h = raw.height.coerceAtLeast(1)
        if (w <= maxDim && h <= maxDim && raw.config == Bitmap.Config.ARGB_8888) {
            return raw
        }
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
