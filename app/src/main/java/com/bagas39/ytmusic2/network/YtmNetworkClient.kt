package com.bagas39.ytmusic2.network

import android.content.Context
import android.media.MediaMetadataRetriever
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.memory.MemoryCache
import coil.request.Options
import com.bagas39.ytmusic2.util.FileUtils
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import okio.buffer
import okio.source

/**
 * Strongly typed wrapper for local audio files whose cover art resolves either from a
 * companion cover file in `YTMusic2/Covers/` or from embedded ID3 APIC tags.
 */
internal data class LocalAudioArtwork(val audioFile: File)

internal class LocalAudioArtworkKeyer(
    private val onKeyInvokedForTest: ((Thread) -> Unit)? = null
) : Keyer<LocalAudioArtwork> {
    override fun key(data: LocalAudioArtwork, options: Options): String {
        onKeyInvokedForTest?.invoke(Thread.currentThread())
        val coverFile = safeResolveCompanionCover(data.audioFile)
        val audioModified = safeLastModified(data.audioFile)
        return if (coverFile != null) {
            "audio_cover:${data.audioFile.absolutePath}|$audioModified|${safeLastModified(coverFile)}"
        } else {
            "audio_cover:${data.audioFile.absolutePath}|$audioModified"
        }
    }
}

internal class LocalAudioArtworkFetcher(
    private val data: LocalAudioArtwork,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val coverFile = safeResolveCompanionCover(data.audioFile)
        if (coverFile != null) {
            return SourceResult(
                source = ImageSource(
                    source = coverFile.source().buffer(),
                    context = options.context
                ),
                mimeType = null,
                dataSource = DataSource.DISK
            )
        }

        if (!data.audioFile.isFile || !data.audioFile.canRead()) {
            return null
        }

        val retriever = MediaMetadataRetriever()
        val embedded = try {
            retriever.setDataSource(data.audioFile.absolutePath)
            retriever.embeddedPicture
        } catch (_: Throwable) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {}
        }

        if (embedded == null || embedded.isEmpty()) {
            return null
        }

        return SourceResult(
            source = ImageSource(
                source = Buffer().write(embedded),
                context = options.context
            ),
            mimeType = null,
            dataSource = DataSource.DISK
        )
    }

    class Factory : Fetcher.Factory<LocalAudioArtwork> {
        override fun create(
            data: LocalAudioArtwork,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = LocalAudioArtworkFetcher(data, options)
    }
}

private fun safeResolveCompanionCover(audioFile: File): File? {
    return try {
        val coversDir = FileUtils.getCoversDir()
        val candidate = FileUtils.findCompanionCoverFile(coversDir, audioFile.nameWithoutExtension)
        candidate.takeIf { it.isFile && it.canRead() }
    } catch (_: Throwable) {
        null
    }
}

private fun safeLastModified(file: File): Long {
    return try {
        if (file.isFile) file.lastModified() else 0L
    } catch (_: SecurityException) {
        0L
    }
}

/**
 * Shared network and serialization infrastructure across lyrics fetching and Coil artwork loading.
 * Maintains a single OkHttp connection pool, HTTP disk cache for JSON endpoints, and a single
 * Coil [ImageLoader] with shared RAM and disk caches.
 */
object YtmNetworkClient {

    private const val CONNECT_TIMEOUT_SEC = 8L
    private const val READ_TIMEOUT_SEC = 8L
    private const val WRITE_TIMEOUT_SEC = 8L
    private const val CALL_TIMEOUT_SEC = 15L
    private const val HTTP_CACHE_SIZE_BYTES = 16L * 1024L * 1024L
    private const val ARTWORK_DISK_CACHE_SIZE_BYTES = 32L * 1024L * 1024L

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var sharedBaseClient: OkHttpClient? = null

    @Volatile
    private var sharedLyricsClient: OkHttpClient? = null

    @Volatile
    private var sharedImageLoader: ImageLoader? = null

    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
        }
        lyricsHttpClient()
        imageLoader(app)
    }

    /**
     * Returns an OkHttpClient configured with timeouts and, when initialized with an Android Context,
     * a persistent HTTP disk cache for API responses.
     */
    fun lyricsHttpClient(): OkHttpClient {
        val ctx = appContext
        sharedLyricsClient?.let { existing ->
            if (ctx == null || existing.cache != null) return existing
        }
        return synchronized(this) {
            val resolvedCtx = appContext
            val current = sharedLyricsClient
            if (current != null && (resolvedCtx == null || current.cache != null)) {
                return@synchronized current
            }
            val base = baseOkHttpClient()
            val builder = base.newBuilder()
            if (resolvedCtx != null) {
                val httpCacheDir = File(resolvedCtx.cacheDir, "ytm_http_cache")
                builder.cache(Cache(httpCacheDir, HTTP_CACHE_SIZE_BYTES))
            }
            builder.build().also { sharedLyricsClient = it }
        }
    }

    /**
     * Returns the process-wide Coil [ImageLoader] backed by one shared RAM cache, one disk cache,
     * and the shared OkHttp connection pool.
     */
    fun imageLoader(context: Context): ImageLoader {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
        }
        sharedImageLoader?.let { return it }
        return synchronized(this) {
            sharedImageLoader?.let { return@synchronized it }
            buildSharedImageLoader(app, baseOkHttpClient()).also { sharedImageLoader = it }
        }
    }

    internal fun setImageLoaderForTest(loader: ImageLoader?) {
        synchronized(this) {
            sharedImageLoader = loader
        }
    }

    internal fun buildSharedImageLoader(
        context: Context,
        networkClient: OkHttpClient,
        keyerObserverForTest: ((Thread) -> Unit)? = null
    ): ImageLoader {
        val app = context.applicationContext
        val diskCacheDir = File(app.cacheDir, "ytm_artwork_cache")
        return ImageLoader.Builder(app)
            .okHttpClient(networkClient)
            .interceptorDispatcher(Dispatchers.IO)
            .components {
                add(LocalAudioArtworkKeyer(keyerObserverForTest))
                add(LocalAudioArtworkFetcher.Factory())
            }
            .memoryCache {
                MemoryCache.Builder(app)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(diskCacheDir)
                    .maxSizeBytes(ARTWORK_DISK_CACHE_SIZE_BYTES)
                    .build()
            }
            .build()
    }

    internal suspend fun executeTextRequest(
        request: Request,
        client: OkHttpClient = lyricsHttpClient()
    ): String? {
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resume(null)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val bodyText = try {
                        response.use { res ->
                            if (!res.isSuccessful) {
                                null
                            } else {
                                res.body?.string()?.takeIf { it.isNotBlank() }
                            }
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    if (continuation.isActive) {
                        continuation.resume(bodyText)
                    }
                }
            })
        }
    }

    private fun baseOkHttpClient(): OkHttpClient {
        sharedBaseClient?.let { return it }
        return OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
            .also { sharedBaseClient = it }
    }
}
