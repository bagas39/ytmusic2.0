package com.bagas39.ytmusic2.webview

import android.annotation.SuppressLint
import android.os.Build
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bagas39.ytmusic2.BuildConfig
import com.bagas39.ytmusic2.KeepAliveWebView
import java.io.ByteArrayInputStream

class YtmWebManager(private val webView: KeepAliveWebView) {

    var onSongStateChanged: ((SongMetadata) -> Unit)? = null
    var onPlaybackProgressChanged: ((positionMs: Long, durationMs: Long) -> Unit)? = null
    var onTitleDetected: ((String) -> Unit)? = null
    var onOnlineTrackEnded: ((videoId: String) -> Unit)? = null
    var onPageLifecycleInject: (() -> Unit)? = null
    var onOpenOfflineRequested: (() -> Unit)? = null
    @Volatile var isCallAudioActiveProvider: (() -> Boolean)? = null
    @Volatile var isExternalAudioBlockingProvider: (() -> Boolean)? = null

    @Volatile
    private var currentDomVideoId: String? = null

    @Volatile
    private var earlyInjectedUrl: String? = null

    @Volatile
    private var hybridQueueActive: Boolean = false

    @Volatile
    private var hybridSuppressOnline: Boolean = false

    var isDataSaverEnabled: Boolean = false
        private set

    internal var appliedRendererPriority: Int = -1
        private set

    internal var appliedRendererWaivedWhenNotVisible: Boolean = true
        private set

    fun setDataSaverEnabled(enabled: Boolean) {
        isDataSaverEnabled = enabled
        applyDataSaver(enabled)
    }

    private fun applyDataSaver(enabled: Boolean) {
        val script = """
            (function() {
                window._ytmDataSaver = $enabled;
                var styleId = 'ytm-data-saver-style';
                var s = document.getElementById(styleId);
                if ($enabled) {
                    if (!s) {
                        s = document.createElement('style');
                        s.id = styleId;
                        s.textContent = 'ytmusic-player-page .canvas-container { opacity: 0.001 !important; visibility: hidden !important; } ' +
                                        'ytmusic-player-page video { opacity: 0 !important; visibility: hidden !important; }';
                        (document.head || document.documentElement).appendChild(s);
                    }
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.setPlaybackQualityRange === 'function') {
                        try {
                            if (typeof mp.getPlaybackQuality !== 'function' || mp.getPlaybackQuality() !== 'tiny') {
                                mp.setPlaybackQualityRange('tiny', 'tiny');
                                mp.setPlaybackQuality('tiny');
                            }
                        } catch(e) {}
                    }
                } else {
                    if (s && s.parentNode) s.parentNode.removeChild(s);
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.setPlaybackQualityRange === 'function') {
                        try {
                            if (typeof mp.getPlaybackQuality !== 'function' || mp.getPlaybackQuality() === 'tiny') {
                                mp.setPlaybackQualityRange('auto', 'auto');
                                mp.setPlaybackQuality('auto');
                            }
                        } catch(e) {}
                    }
                }
            })();
        """.trimIndent()
        executeJs(script)
    }

    private val adHosts = arrayOf(
        "googleads.g.doubleclick.net",
        "adservice.google.com",
        "youtube.com/api/stats/ads",
        "youtube.com/pagead/",
        "googlesyndication.com"
    )

    init {
        setupWebView()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setOnLongClickListener { v ->
            val hit = (v as? WebView)?.hitTestResult
            val isInput = hit?.type == WebView.HitTestResult.EDIT_TEXT_TYPE
            !isInput
        }
        webView.isHapticFeedbackEnabled = false
        val isDebuggable = (webView.context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(isDebuggable)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(
                WebView.RENDERER_PRIORITY_IMPORTANT,
                false
            )
            appliedRendererPriority = WebView.RENDERER_PRIORITY_IMPORTANT
            appliedRendererWaivedWhenNotVisible = false
        }

        val defaultUa = settings.userAgentString
        val cleanUa = if (!defaultUa.contains("Mobile")) {
            // Pada Android TV / tablet, paksa identitas mobile agar YouTube Music menyajikan web player lengkap tanpa redirect ke Play Store
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        } else {
            defaultUa.replace("; wv", "")
        }
        settings.userAgentString = cleanUa

        setupJsBridge()
        setupClients()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupJsBridge() {
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun onTitle(title: String) {
                if (title.isNotEmpty()) {
                    onTitleDetected?.invoke(title)
                }
            }

            @JavascriptInterface
            fun onVideoId(videoId: String) {
                if (videoId.isNotBlank()) {
                    currentDomVideoId = videoId.trim()
                }
            }

            @JavascriptInterface
            fun isCallAudioActive(): Boolean {
                return try {
                    isCallAudioActiveProvider?.invoke() == true
                } catch (_: Exception) {
                    false
                }
            }

            @JavascriptInterface
            fun isExternalAudioBlocking(): Boolean {
                return try {
                    isExternalAudioBlockingProvider?.invoke() == true
                } catch (_: Exception) {
                    false
                }
            }

            @JavascriptInterface
            fun onSongState(
                title: String,
                artist: String,
                isPlaying: Boolean,
                durationMs: Long,
                positionMs: Long,
                artworkUrl: String
            ) {
                if (title.isNotEmpty()) {
                    onSongStateChanged?.invoke(
                        SongMetadata(
                            title = title,
                            artist = artist,
                            isPlaying = isPlaying,
                            durationMs = durationMs.coerceAtLeast(0L),
                            positionMs = positionMs.coerceAtLeast(0L),
                            artworkUrl = artworkUrl
                        )
                    )
                }
            }

            private var lastProgressLogMs: Long = 0L

            @JavascriptInterface
            fun onPlaybackProgress(positionMs: Long, durationMs: Long) {
                val safePos = positionMs.coerceAtLeast(0L)
                val safeDur = durationMs.coerceAtLeast(0L)
                if (BuildConfig.DEBUG) {
                    val now = System.currentTimeMillis()
                    if (now - lastProgressLogMs >= 1000L) {
                        lastProgressLogMs = now
                        Log.d("YTM-PROGRESS", "Online position: $safePos ms / $safeDur ms")
                    }
                }
                onPlaybackProgressChanged?.invoke(safePos, safeDur)
            }

            @JavascriptInterface
            fun onRetryLoad() {
                webView.post { loadHome() }
            }

            @JavascriptInterface
            fun onOpenOffline() {
                webView.post { onOpenOfflineRequested?.invoke() }
            }

            @JavascriptInterface
            fun onOnlineTrackEnded(videoId: String) {
                onOnlineTrackEnded?.invoke(videoId.trim())
            }
        }, "AndroidBridge")
    }

    private fun setupClients() {
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress >= 15) {
                    val targetUrl = view?.url.orEmpty()
                    if (targetUrl.startsWith("http") && earlyInjectedUrl != targetUrl) {
                        earlyInjectedUrl = targetUrl
                        onPageLifecycleInject?.invoke()
                        injectBypassScript()
                    }
                }
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                if (BuildConfig.DEBUG) {
                    val msg = consoleMessage?.message() ?: return false
                    Log.d("YTM-CONSOLE", msg)
                }
                return false
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith("intent://") ||
                    url.startsWith("vnd.youtube") ||
                    url.startsWith("market://") ||
                    url.contains("play.google.com") ||
                    url.contains("google.com/url")
                ) {
                    Log.d("YTM-BYPASS", "Blocked external app/store redirect: $url")
                    return true
                }
                return super.shouldOverrideUrlLoading(view, request)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString().orEmpty()

                for (adHost in adHosts) {
                    if (url.contains(adHost)) {
                        val origin = request?.requestHeaders?.get("Origin") ?: "https://music.youtube.com"
                        val reqHeaders = request?.requestHeaders?.get("Access-Control-Request-Headers") ?: "*"

                        val headers = HashMap<String, String>().apply {
                            put("Access-Control-Allow-Origin", origin)
                            put("Access-Control-Allow-Credentials", "true")
                            put("Access-Control-Allow-Methods", "GET, POST, OPTIONS, HEAD")
                            put("Access-Control-Allow-Headers", reqHeaders)
                        }

                        return WebResourceResponse(
                            "application/json",
                            "UTF-8",
                            200,
                            "OK",
                            headers,
                            ByteArrayInputStream("{}".toByteArray())
                        )
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                val failedUrl = request.url?.toString().orEmpty()
                if (!failedUrl.startsWith("http")) return
                val errorCode = error?.errorCode ?: 0
                val isNetworkError = errorCode == WebViewClient.ERROR_HOST_LOOKUP ||
                    errorCode == WebViewClient.ERROR_CONNECT ||
                    errorCode == WebViewClient.ERROR_TIMEOUT ||
                    errorCode == WebViewClient.ERROR_IO
                if (!isNetworkError) return
                val desc = error?.description?.toString().orEmpty()
                currentDomVideoId = null
                view?.loadDataWithBaseURL(
                    null,
                    buildOfflineErrorHtml(desc),
                    "text/html",
                    "UTF-8",
                    null
                )
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                earlyInjectedUrl = null
                val targetUrl = url.orEmpty()
                if (targetUrl.contains("play.google.com") || targetUrl.contains("google.com/store")) {
                    Log.d("YTM-BYPASS", "Redirecting from Play Store back to YouTube Music")
                    currentDomVideoId = null
                    view?.stopLoading()
                    view?.loadUrl("https://music.youtube.com/")
                    return
                }
                if (!targetUrl.startsWith("http")) return
                currentDomVideoId = null
                onPageLifecycleInject?.invoke()
                injectBypassScript()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                val targetUrl = url.orEmpty()
                if (!targetUrl.startsWith("http")) return
                earlyInjectedUrl = targetUrl
                onPageLifecycleInject?.invoke()
                injectBypassScript()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val targetUrl = url.orEmpty()
                if (!targetUrl.startsWith("http")) return
                onPageLifecycleInject?.invoke()
                injectBypassScript()
                captureCurrentSong()
            }
        }
    }

    fun loadHome() {
        webView.loadUrl("https://music.youtube.com")
    }

    fun canGoBack(): Boolean = webView.canGoBack()

    fun goBack() = webView.goBack()

    fun extractVideoId(url: String?): String? {
        if (url == null) return null
        val match = Regex("[?&]v=([\\w-]{11})").find(url)
        return match?.groupValues?.get(1)
    }

    fun getCurrentVideoId(): String? = currentDomVideoId?.takeIf { it.isNotBlank() } ?: extractVideoId(webView.url)

    fun executeJs(script: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            webView.evaluateJavascript(script, null)
        } else {
            webView.post { webView.evaluateJavascript(script, null) }
        }
    }

    fun clickPrevious() {
        executeJs(buildClickPreviousScript())
    }

    fun clickPlayPause() {
        executeJs(buildClickPlayPauseScript())
    }

    fun clickNext() {
        executeJs(buildClickNextScript())
    }

    fun pausePlayback() {
        executeJs(buildPausePlaybackScript())
    }

    fun resumePlayback() {
        executeJs(buildResumePlaybackScript())
    }

    fun seekTo(positionMs: Long) {
        executeJs(buildSeekToScript(positionMs))
    }

    fun setHybridQueueActive(active: Boolean) {
        hybridQueueActive = active
        if (!active) {
            hybridSuppressOnline = false
            executeJs("window._ytmHybridQueueActive = false; window._ytmHybridSuppressOnline = false;")
        } else {
            executeJs("window._ytmHybridQueueActive = true;")
        }
    }

    fun setHybridSuppressOnline(suppress: Boolean) {
        hybridSuppressOnline = suppress
        executeJs("window._ytmHybridSuppressOnline = $suppress;")
    }

    fun loadTrackByVideoId(videoId: String): Boolean {
        val trimmed = videoId.trim()
        if (!VIDEO_ID_REGEX.matches(trimmed)) return false
        currentDomVideoId = trimmed
        hybridSuppressOnline = false
        executeJs(buildPrepareHybridOnlineTrackScript())
        val url = "https://music.youtube.com/watch?v=$trimmed"
        if (Looper.myLooper() == Looper.getMainLooper()) {
            webView.loadUrl(url)
        } else {
            webView.post { webView.loadUrl(url) }
        }
        return true
    }

    fun captureCurrentSong() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            webView.post { captureCurrentSong() }
            return
        }
        val url = webView.url ?: return
        executeJs(
            """
            (function() {
                if (window._ytmAdSkipping || document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay')) return;
                var sTitle = '';
                var sArtist = '';
                var sArt = '';
                if (navigator.mediaSession && navigator.mediaSession.metadata) {
                    sTitle = (navigator.mediaSession.metadata.title || '').trim();
                    sArtist = (navigator.mediaSession.metadata.artist || '').trim();
                    var arts = navigator.mediaSession.metadata.artwork;
                    if (arts && arts.length > 0) {
                        sArt = arts[arts.length - 1].src || '';
                    }
                }
                var playerBar = document.querySelector('ytmusic-player-bar');
                if (playerBar) {
                    if (!sTitle) {
                        var t = playerBar.querySelector('.content-info-wrapper .title, yt-formatted-string.title, .title');
                        if (t) sTitle = (t.getAttribute('title') || t.textContent || '').trim();
                    }
                    if (!sArtist) {
                        var a = playerBar.querySelector('.content-info-wrapper .byline, .content-info-wrapper .subtitle, yt-formatted-string.byline, .byline, .subtitle');
                        if (a) sArtist = (a.getAttribute('title') || a.textContent || '').trim();
                    }
                    if (!sArt) {
                        var img = playerBar.querySelector('img.image, #song-image img, .thumbnail-image-wrapper img');
                        if (img && img.src) sArt = img.src;
                    }
                }
                var sVid = '';
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.getVideoData === 'function') {
                    var vd = mp.getVideoData();
                    if (vd) {
                        if (!sTitle && vd.title) sTitle = vd.title.trim();
                        if (!sArtist && vd.author) sArtist = vd.author.trim();
                        if (vd.video_id) sVid = vd.video_id.trim();
                    }
                }
                if (!sVid && playerBar) {
                    var linkEl = playerBar.querySelector('a[href*="watch?v="]');
                    if (linkEl && linkEl.href) {
                        var mLink = linkEl.href.match(/[?&]v=([\w-]{11})/);
                        if (mLink) sVid = mLink[1];
                    }
                }
                if (!sVid) {
                    var mUrl = window.location.href.match(/[?&]v=([\w-]{11})/);
                    if (mUrl) sVid = mUrl[1];
                }
                if (sVid && window.AndroidBridge && window.AndroidBridge.onVideoId) {
                    window._lastReportedVideoId = sVid;
                    window.AndroidBridge.onVideoId(sVid);
                }
                var v = document.querySelector('video');
                var actualPlaying = !!(v && !v.paused);
                if (actualPlaying && !window._ytmAudioFocusPaused) {
                    window._ytmUserIntentPlaying = true;
                }
                var isPlay = actualPlaying || (window._ytmUserIntentPlaying && (Date.now() - (window._ytmUnexpectedPauseStart || 0) < 3000));
                var durMs = (v && v.duration && isFinite(v.duration)) ? Math.round(v.duration * 1000) : 0;
                var posMs = (v && v.currentTime && isFinite(v.currentTime)) ? Math.round(v.currentTime * 1000) : 0;
                if (sTitle && window.AndroidBridge && window.AndroidBridge.onSongState) {
                    window.AndroidBridge.onSongState(sTitle, sArtist, isPlay, durMs, posMs, sArt);
                } else if (sTitle && window.AndroidBridge && window.AndroidBridge.onTitle) {
                    window.AndroidBridge.onTitle(sTitle);
                }
            })();
            """.trimIndent()
        )
    }

    fun injectBypassScript() {
        executeJs(buildBypassScript(isDataSaverEnabled, hybridQueueActive, hybridSuppressOnline))
    }

    companion object {
        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

        internal fun buildPrepareHybridOnlineTrackScript(): String {
            return """
                (function() {
                    window._ytmAudioFocusPaused = false;
                    window._ytmPendingQualityResume = null;
                    window._ytmUserIntentPlaying = true;
                    window._ytmHybridSuppressOnline = false;
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = Date.now() + 3000;
                    window._ytmLastHybridEndedVid = '';
                    window._ytmLastHybridEndedTs = 0;
                    if (typeof window._ytmCancelEndedFallback === 'function') {
                        window._ytmCancelEndedFallback();
                    }
                })();
            """.trimIndent()
        }

        internal fun buildOfflineErrorHtml(errorDetail: String = ""): String =
            YtmOfflineErrorPage.buildHtml(errorDetail)

        internal fun buildClickPreviousScript(): String =
            YtmMediaControlScripts.buildClickPreviousScript()

        internal fun buildClickPlayPauseScript(): String =
            YtmMediaControlScripts.buildClickPlayPauseScript()

        internal fun buildClickNextScript(): String =
            YtmMediaControlScripts.buildClickNextScript()

        internal fun buildPausePlaybackScript(): String =
            YtmMediaControlScripts.buildPausePlaybackScript()

        internal fun buildResumePlaybackScript(): String =
            YtmMediaControlScripts.buildResumePlaybackScript()

        internal fun buildSeekToScript(positionMs: Long): String =
            YtmMediaControlScripts.buildSeekToScript(positionMs)

        internal fun buildBypassScript(
            isDataSaverEnabled: Boolean,
            hybridQueueActive: Boolean = false,
            hybridSuppressOnline: Boolean = false
        ): String {
            return listOf(
                "(function() {",
                "window._ytmHybridQueueActive = $hybridQueueActive;",
                "window._ytmHybridSuppressOnline = $hybridSuppressOnline;",
                YtmWebStyleScripts.buildStyleInjectionJs(isDataSaverEnabled),
                YtmAdInterceptionScript.buildFetchInterceptorJs(),
                YtmPlaybackWatchdogScript.buildPreludeJs(),
                YtmAdInterceptionScript.buildAdDetectionJs(),
                YtmPlaybackWatchdogScript.buildTrackHelpersJs(),
                YtmAdInterceptionScript.buildFastSkipJs(),
                YtmPromoDismissalScript.buildJs(),
                YtmPlaybackWatchdogScript.buildRuntimeJs(),
                "})();"
            ).joinToString("\n")
        }
    }
}
