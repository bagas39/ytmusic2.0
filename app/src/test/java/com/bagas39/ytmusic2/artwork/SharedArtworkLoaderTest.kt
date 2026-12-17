package com.bagas39.ytmusic2.artwork

import android.graphics.Bitmap
import android.os.Looper
import com.bagas39.ytmusic2.ambient.AmbientArtworkLoader
import com.bagas39.ytmusic2.ambient.AmbientArtworkState
import com.bagas39.ytmusic2.network.YtmNetworkClient
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedArtworkLoaderTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        YtmNetworkClient.setImageLoaderForTest(null)
        server.shutdown()
    }

    private fun createPngBytes(width: Int = 32, height: Int = 32): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFFD4002A.toInt())
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun <T> runBlockingWithMainLooper(block: suspend () -> T): T {
        val resultRef = AtomicReference<Result<T>?>(null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val job = scope.launch {
            resultRef.set(runCatching { block() })
        }
        val deadlineMs = System.currentTimeMillis() + 10_000L
        while (job.isActive && System.currentTimeMillis() < deadlineMs) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        scope.cancel()
        return resultRef.get()?.getOrThrow()
            ?: throw AssertionError("Timed out awaiting Coil coroutine result")
    }

    @Test
    fun remoteArtwork_sharesSingleCoilCacheBetweenServiceAndAmbientOverlay() = runBlockingWithMainLooper {
        val context = RuntimeEnvironment.getApplication()
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        val sharedLoader = YtmNetworkClient.buildSharedImageLoader(context, okHttp)
        YtmNetworkClient.setImageLoaderForTest(sharedLoader)

        val pngBytes = createPngBytes()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "image/png")
                .addHeader("Cache-Control", "public, max-age=120")
                .setBody(Buffer().write(pngBytes))
        )

        val coverUrl = server.url("/covers/hysteria.png").toString()

        val serviceResult = SharedArtworkLoader.loadNotificationArtwork(context, coverUrl, sharedLoader)
        assertNotNull(serviceResult.bitmap)
        assertFalse(serviceResult.isTransientFailure)

        val ambientState = AmbientArtworkLoader.load(context, coverUrl)
        assertTrue(ambientState is AmbientArtworkState.Ready)
        assertEquals(1, server.requestCount)

        sharedLoader.shutdown()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun googleArtworkUpgrade_fallsBackToOriginalUrlWhenUpgradedReturns404() = runBlockingWithMainLooper {
        val context = RuntimeEnvironment.getApplication()
        val okHttp = OkHttpClient.Builder().build()
        val sharedLoader = YtmNetworkClient.buildSharedImageLoader(context, okHttp)
        val pngBytes = createPngBytes()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return if (path.contains("=w544-h544-l90-rj")) {
                    MockResponse().setResponseCode(404)
                } else {
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(pngBytes))
                }
            }
        }

        val url = server.url("/img/art=w120-h120-l90-rj").toString()
        val state = SharedArtworkLoader.loadAmbientState(context, url, sharedLoader)
        assertTrue(state is AmbientArtworkState.Ready)
        assertEquals(2, server.requestCount)

        sharedLoader.shutdown()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun blankAndHttpErrors_preserveEmptyAndTransientFailureSemantics() = runBlockingWithMainLooper {
        val context = RuntimeEnvironment.getApplication()
        val okHttp = OkHttpClient.Builder().build()
        val sharedLoader = YtmNetworkClient.buildSharedImageLoader(context, okHttp)

        assertEquals(AmbientArtworkState.Empty, SharedArtworkLoader.loadAmbientState(context, "   ", sharedLoader))

        server.enqueue(MockResponse().setResponseCode(503))
        val transientFail = SharedArtworkLoader.loadNotificationArtwork(
            context = context,
            source = server.url("/err/503.png").toString(),
            imageLoader = sharedLoader
        )
        assertNull(transientFail.bitmap)
        assertTrue(transientFail.isTransientFailure)

        server.enqueue(MockResponse().setResponseCode(404))
        val permanentFail = SharedArtworkLoader.loadNotificationArtwork(
            context = context,
            source = server.url("/err/404.png").toString(),
            imageLoader = sharedLoader
        )
        assertNull(permanentFail.bitmap)
        assertFalse(permanentFail.isTransientFailure)

        sharedLoader.shutdown()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }
}
