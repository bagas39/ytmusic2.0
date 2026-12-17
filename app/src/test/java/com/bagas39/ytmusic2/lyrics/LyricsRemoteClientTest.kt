package com.bagas39.ytmusic2.lyrics

import com.bagas39.ytmusic2.network.YtmNetworkClient
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LyricsRemoteClientTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun createClient(httpClient: OkHttpClient = YtmNetworkClient.lyricsHttpClient()): LyricsRemoteClient {
        val base = server.url("/").toString().trimEnd('/')
        return LyricsRemoteClient(
            httpClientProvider = { httpClient },
            endpoints = LyricsEndpoints(
                lrclibSearchUrl = "$base/lrclib/search",
                neteaseSearchUrl = "$base/netease/search",
                neteaseLyricUrl = "$base/netease/lyric",
                kugouSearchUrl = "$base/kugou/search",
                kugouDownloadUrl = "$base/kugou/download",
                lyricsOvhBaseUrl = "$base/ovh"
            ),
            json = YtmNetworkClient.json
        )
    }

    @Test
    fun lrclib_handlesExplicitJsonNullsWithoutStringifyingNull(): Unit = runBlocking {
        val client = createClient()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [
                      {
                        "trackName": "Evaluasi",
                        "artistName": null,
                        "duration": 195.0,
                        "syncedLyrics": null,
                        "plainLyrics": "   "
                      },
                      {
                        "trackName": "Evaluasi",
                        "artistName": "Hindia",
                        "duration": 195.0,
                        "syncedLyrics": "[00:10.00] Yang tak pernah selesai\n[00:15.00] Mengingat lagi",
                        "plainLyrics": null
                      }
                    ]
                    """.trimIndent()
                )
        )

        val result = client.fetchLyricsWithFallbacks("Evaluasi", "Hindia", 195_000L)
        assertNotNull(result)
        assertEquals("Evaluasi", result!!.title)
        assertEquals("Hindia", result.artist)
        assertTrue(result.isSynced)
        assertEquals(2, result.lines.size)
    }

    @Test
    fun fallbackProviders_decodeNeteaseKugouBase64AndLyricsOvh(): Unit = runBlocking {
        val base64Lrc = "[00:12.00] Kuning di langit".encodeUtf8().base64()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/lrclib/search") -> MockResponse().setResponseCode(200).setBody("[]")
                    path.startsWith("/netease/search") -> MockResponse().setResponseCode(200).setBody(
                        """{"result":{"songs":[{"id":42,"name":"Nina","artists":[{"name":"Feast"}],"duration":240000}]}}"""
                    )
                    path.startsWith("/netease/lyric") && path.contains("id=42") -> MockResponse().setResponseCode(200).setBody(
                        """{"lrc":{"lyric":"[00:08.50] Tumbuh lebih baik"},"klyric":{"lyric":null}}"""
                    )
                    path.startsWith("/kugou/search") -> MockResponse().setResponseCode(200).setBody(
                        """{"candidates":[{"id":"kg1","accesskey":"ak1","song":"Kuning","singer":"Rumahsakit","duration":240000}]}"""
                    )
                    path.startsWith("/kugou/download") -> MockResponse().setResponseCode(200).setBody(
                        """{"content":"$base64Lrc"}"""
                    )
                    path.startsWith("/ovh/") -> MockResponse().setResponseCode(200).setBody(
                        """{"lyrics":"Paroles de la chanson Stay by Artist\r\nLine one\r\nLine two"}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val neteaseClient = createClient()
        val neteaseResult = neteaseClient.fetchLyricsWithFallbacks("Nina", "Feast", 240_000L)
        assertNotNull(neteaseResult)
        assertTrue(neteaseResult!!.isSynced)
        assertEquals("Tumbuh lebih baik", neteaseResult.lines.first().text)

        // Force NetEase miss on a second Dispatcher targeting KuGou Base64.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/lrclib/search") -> MockResponse().setResponseCode(200).setBody("[]")
                    path.startsWith("/netease/search") -> MockResponse().setResponseCode(200).setBody("""{"result":{"songs":[]}}""")
                    path.startsWith("/kugou/search") -> MockResponse().setResponseCode(200).setBody(
                        """{"candidates":[{"id":"kg1","accesskey":"ak1","song":"Kuning","singer":"Rumahsakit","duration":240000}]}"""
                    )
                    path.startsWith("/kugou/download") -> MockResponse().setResponseCode(200).setBody(
                        """{"content":"$base64Lrc"}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val kugouResult = neteaseClient.fetchLyricsWithFallbacks("Kuning", "Rumahsakit", 240_000L)
        assertNotNull(kugouResult)
        assertTrue(kugouResult!!.isSynced)
        assertEquals("Kuning di langit", kugouResult.lines.first().text)

        // Finally verify Lyrics.ovh fallback + header stripping.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/ovh/") -> MockResponse().setResponseCode(200).setBody(
                        """{"lyrics":"Paroles de la chanson Stay by Artist\r\nFirst line\r\nSecond line"}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val ovhResult = neteaseClient.fetchLyricsWithFallbacks("Stay", "Artist", 180_000L)
        assertNotNull(ovhResult)
        assertFalse(ovhResult!!.isSynced)
        assertEquals("First line", ovhResult.lines.first().text)
    }

    @Test
    fun okHttpDiskCache_servesRepeatedLrclibQueryWithoutSecondNetworkCall(): Unit = runBlocking {
        val cacheDir = tempFolder.newFolder("http_cache")
        val cachedOkHttp = OkHttpClient.Builder()
            .cache(Cache(cacheDir, 2L * 1024L * 1024L))
            .build()
        val client = createClient(cachedOkHttp)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Cache-Control", "public, max-age=60")
                .setBody(
                    """[{"trackName":"Hysteria","artistName":"Muse","duration":227.0,"syncedLyrics":"[00:10.00] It's bugging me"}]"""
                )
        )

        val first = client.fetchLyricsWithFallbacks("Hysteria", "Muse", 227_000L)
        val second = client.fetchLyricsWithFallbacks("Hysteria", "Muse", 227_000L)

        assertNotNull(first)
        assertNotNull(second)
        assertEquals(1, server.requestCount)
        assertEquals("It's bugging me", second!!.lines.first().text)

        cachedOkHttp.dispatcher.executorService.shutdown()
        cachedOkHttp.connectionPool.evictAll()
        cachedOkHttp.cache?.close()
    }

    @Test
    fun cancellingCoroutine_abortsSlowInFlightOkHttpRequestQuickly(): Unit = runBlocking {
        val client = createClient()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBodyDelay(3, TimeUnit.SECONDS)
                .setBody("""[{"trackName":"Slow","artistName":"Band","duration":100.0,"syncedLyrics":"[00:01.00] Hi"}]""")
        )

        var thrown: Throwable? = null
        val elapsed = measureTimeMillis {
            val job = async {
                try {
                    client.fetchLyricsWithFallbacks("Slow", "Band", 100_000L)
                } catch (c: CancellationException) {
                    thrown = c
                    throw c
                }
            }
            delay(80L)
            job.cancel()
            job.join()
        }

        assertNotNull(server.takeRequest(100, TimeUnit.MILLISECONDS))
        assertTrue("Expected fast cancellation under 1500ms, took ${elapsed}ms", elapsed < 1500L)
        assertTrue(thrown is CancellationException)
    }
}
