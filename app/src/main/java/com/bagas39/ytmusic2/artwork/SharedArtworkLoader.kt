package com.bagas39.ytmusic2.artwork

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import coil.ImageLoader
import coil.decode.DataSource
import coil.network.HttpException
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import com.bagas39.ytmusic2.ambient.AmbientArtworkState
import com.bagas39.ytmusic2.network.LocalAudioArtwork
import com.bagas39.ytmusic2.network.YtmNetworkClient
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

internal data class ArtworkFetchResult(
    val bitmap: Bitmap?,
    val isTransientFailure: Boolean,
    val dataSource: DataSource? = null
)

/**
 * Single artwork loading pipeline built on top of Coil's shared RAM and disk caches for both
 * [com.bagas39.ytmusic2.ui.view.OledAmbientModeOverlay] and [com.bagas39.ytmusic2.MusicBackgroundService].
 */
internal object SharedArtworkLoader {

    const val SHARED_ARTWORK_MAX_DIM_PX = 544

    private val googleSizeRegex = Regex("=w\\d+-h\\d+[^&\\s]*")

    suspend fun loadAmbientState(
        context: Context,
        source: String,
        imageLoader: ImageLoader = YtmNetworkClient.imageLoader(context)
    ): AmbientArtworkState {
        val trimmed = source.trim()
        if (trimmed.isBlank()) return AmbientArtworkState.Empty

        val result = loadBitmapInternal(
            context = context,
            source = trimmed,
            maxDimPx = SHARED_ARTWORK_MAX_DIM_PX,
            imageLoader = imageLoader
        )
        val bitmap = result.bitmap
        return if (bitmap != null && !bitmap.isRecycled) {
            AmbientArtworkState.Ready(bitmap)
        } else {
            AmbientArtworkState.Fallback
        }
    }

    suspend fun loadNotificationArtwork(
        context: Context,
        source: String,
        imageLoader: ImageLoader = YtmNetworkClient.imageLoader(context)
    ): ArtworkFetchResult {
        val trimmed = source.trim()
        if (trimmed.isBlank()) {
            return ArtworkFetchResult(bitmap = null, isTransientFailure = false)
        }
        return loadBitmapInternal(
            context = context,
            source = trimmed,
            maxDimPx = SHARED_ARTWORK_MAX_DIM_PX,
            imageLoader = imageLoader
        )
    }

    internal fun buildRemoteCandidateUrls(url: String): List<String> {
        val upgradedUrl = url.replace(googleSizeRegex, "=w544-h544-l90-rj")
        return if (upgradedUrl != url) {
            listOf(upgradedUrl, url)
        } else {
            listOf(url)
        }
    }

    internal fun toBoundedSoftwareBitmap(raw: Bitmap, maxDim: Int): Bitmap {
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

    internal suspend fun loadBitmapInternal(
        context: Context,
        source: String,
        maxDimPx: Int,
        imageLoader: ImageLoader
    ): ArtworkFetchResult {
        val isRemote = source.startsWith("http://") || source.startsWith("https://")
        if (isRemote) {
            var lastTransientFailure = false
            for (candidateUrl in buildRemoteCandidateUrls(source)) {
                val request = buildCoilRequest(
                    context = context,
                    data = candidateUrl,
                    maxDimPx = maxDimPx
                )
                when (val result = imageLoader.execute(request)) {
                    is SuccessResult -> {
                        val bmp = (result.drawable as? BitmapDrawable)?.bitmap
                        if (bmp != null && !bmp.isRecycled) {
                            return ArtworkFetchResult(
                                bitmap = toBoundedSoftwareBitmap(bmp, maxDimPx),
                                isTransientFailure = false,
                                dataSource = result.dataSource
                            )
                        }
                    }
                    is ErrorResult -> {
                        if (result.throwable is CancellationException) {
                            throw result.throwable
                        }
                        if (isTransientError(result.throwable)) {
                            lastTransientFailure = true
                        }
                    }
                }
            }
            return ArtworkFetchResult(bitmap = null, isTransientFailure = lastTransientFailure)
        }

        val request = buildCoilRequest(
            context = context,
            data = LocalAudioArtwork(File(source)),
            maxDimPx = maxDimPx
        )
        return when (val result = imageLoader.execute(request)) {
            is SuccessResult -> {
                val bmp = (result.drawable as? BitmapDrawable)?.bitmap
                val bounded = bmp?.takeIf { !it.isRecycled }?.let { toBoundedSoftwareBitmap(it, maxDimPx) }
                ArtworkFetchResult(
                    bitmap = bounded,
                    isTransientFailure = false,
                    dataSource = result.dataSource
                )
            }
            is ErrorResult -> {
                if (result.throwable is CancellationException) {
                    throw result.throwable
                }
                ArtworkFetchResult(bitmap = null, isTransientFailure = false)
            }
        }
    }

    internal fun buildCoilRequest(
        context: Context,
        data: Any,
        maxDimPx: Int
    ): ImageRequest {
        return ImageRequest.Builder(context.applicationContext)
            .data(data)
            .size(maxDimPx, maxDimPx)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            .allowHardware(false)
            .bitmapConfig(Bitmap.Config.ARGB_8888)
            .build()
    }

    internal fun isTransientError(throwable: Throwable): Boolean {
        return when (throwable) {
            is HttpException -> {
                val code = throwable.response.code
                code >= 500 || code == 429
            }
            is IOException -> true
            else -> false
        }
    }
}
