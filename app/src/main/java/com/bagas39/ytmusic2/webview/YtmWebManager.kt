package com.bagas39.ytmusic2.webview

import android.annotation.SuppressLint
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bagas39.ytmusic2.KeepAliveWebView
import java.io.ByteArrayInputStream

class YtmWebManager(private val webView: KeepAliveWebView) {

    var onSongStateChanged: ((SongMetadata) -> Unit)? = null
    var onPlaybackProgressChanged: ((positionMs: Long, durationMs: Long) -> Unit)? = null
    var onTitleDetected: ((String) -> Unit)? = null
    var onPageLifecycleInject: (() -> Unit)? = null
    var onOpenOfflineRequested: (() -> Unit)? = null
    @Volatile var isCallAudioActiveProvider: (() -> Boolean)? = null
    @Volatile var isExternalAudioBlockingProvider: (() -> Boolean)? = null

    @Volatile
    private var currentDomVideoId: String? = null

    @Volatile
    private var earlyInjectedUrl: String? = null

    var isDataSaverEnabled: Boolean = false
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
                val now = System.currentTimeMillis()
                if (now - lastProgressLogMs >= 1000L) {
                    lastProgressLogMs = now
                    Log.d("YTM-PROGRESS", "Online position: $safePos ms / $safeDur ms")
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
                val msg = consoleMessage?.message() ?: return false
                Log.d("YTM-CONSOLE", msg)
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
        executeJs(buildBypassScript(isDataSaverEnabled))
    }

    companion object {
        internal fun buildOfflineErrorHtml(errorDetail: String = ""): String {
            val escapedDetail = errorDetail
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
            val detailBlock = if (escapedDetail.isNotBlank()) {
                "<p class=\"detail\">Detail: $escapedDetail</p>"
            } else {
                ""
            }
            return """
                <!DOCTYPE html>
                <html lang="id">
                <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                <style>
                  * { box-sizing: border-box; }
                  html, body {
                    margin: 0;
                    padding: 0;
                    width: 100%;
                    min-height: 100%;
                    background: #0A0A0A;
                    color: #F1F1F1;
                    font-family: Roboto, sans-serif;
                  }
                  .wrap {
                    min-height: 100vh;
                    padding: 32px 24px;
                    display: flex;
                    align-items: center;
                    justify-content: center;
                  }
                  .card {
                    width: 100%;
                    max-width: 420px;
                    background: #1C1C1C;
                    border: 1px solid #292929;
                    border-radius: 16px;
                    padding: 24px 20px;
                  }
                  h1 {
                    margin: 0 0 8px 0;
                    font-size: 19px;
                    line-height: 1.35;
                    color: #F1F1F1;
                  }
                  p {
                    margin: 0 0 14px 0;
                    font-size: 14px;
                    line-height: 1.5;
                    color: #C2C2C2;
                  }
                  .detail {
                    font-size: 12px;
                    color: #8E8E8E;
                    word-break: break-word;
                  }
                  .actions {
                    display: flex;
                    margin: 13px -5px -5px -5px;
                    flex-wrap: wrap;
                  }
                  .actions button {
                    flex: 1 1 140px;
                    min-height: 44px;
                    margin: 5px;
                    border-radius: 10px;
                    font-size: 14px;
                    font-weight: 600;
                    cursor: pointer;
                    padding: 10px 14px;
                  }
                  .primary {
                    background: #D4002A;
                    color: #FFFFFF;
                    border: 1px solid #FF4D6D;
                  }
                  .secondary {
                    background: #181818;
                    color: #F1F1F1;
                    border: 1px solid #525252;
                  }
                </style>
                </head>
                <body>
                  <div class="wrap">
                    <div class="card">
                      <h1>Tidak dapat memuat YouTube Music</h1>
                      <p>Periksa koneksi internet Anda, lalu coba muat ulang atau buka lagu yang sudah tersimpan di perangkat.</p>
                      $detailBlock
                      <div class="actions">
                        <button type="button" class="primary" onclick="if (window.AndroidBridge && AndroidBridge.onRetryLoad) AndroidBridge.onRetryLoad();">Coba Lagi</button>
                        <button type="button" class="secondary" onclick="if (window.AndroidBridge && AndroidBridge.onOpenOffline) AndroidBridge.onOpenOffline();">Putar Lagu Offline</button>
                      </div>
                    </div>
                  </div>
                </body>
                </html>
            """.trimIndent()
        }

        internal fun buildClickPreviousScript(): String {
            return """
                (function() {
                    if (typeof window._ytmSkipToPreviousTrack === 'function') {
                        window._ytmSkipToPreviousTrack();
                        return;
                    }
                    window._ytmAudioFocusPaused = false;
                    window._ytmPendingQualityResume = null;
                    window._ytmUserIntentPlaying = true;
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = Date.now() + 1500;
                    if (typeof window._ytmCancelEndedFallback === 'function') {
                        window._ytmCancelEndedFallback();
                    }
                    var queue = document.querySelector('ytmusic-player-queue');
                    if (queue) {
                        var items = queue.querySelectorAll('ytmusic-player-queue-item');
                        var selectedIdx = -1;
                        for (var q = 0; q < items.length; q++) {
                            if (items[q].hasAttribute('selected')) {
                                selectedIdx = q;
                                break;
                            }
                        }
                        if (selectedIdx > 0) {
                            var prevItem = items[selectedIdx - 1];
                            var clickTarget = prevItem.querySelector('.song-info, .song-title, a') || prevItem;
                            try { clickTarget.click(); } catch(e) {}
                            return;
                        }
                    }
                    var fsPrev = document.querySelector('ytmusic-player-controls .previous-button button, ytmusic-player-controls .previous-button');
                    if (fsPrev) {
                        var v = document.querySelector('video');
                        if (v && v.currentTime > 0.5) v.currentTime = 0;
                        try { fsPrev.click(); } catch(e) {}
                        return;
                    }
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.previousVideo === 'function') {
                        try {
                            var v2 = document.querySelector('video');
                            if (v2 && v2.currentTime > 0.5) v2.currentTime = 0;
                            mp.previousVideo();
                            return;
                        } catch(e) {}
                    }
                    var vFallback = document.querySelector('video');
                    if (vFallback) vFallback.currentTime = 0;
                })();
            """.trimIndent()
        }

        internal fun buildClickPlayPauseScript(): String {
            return """
                (function() {
                    var v = document.querySelector('video');
                    var isCurrentlyPlaying = !!(v && !v.paused);
                    window._ytmUserIntentPlaying = !isCurrentlyPlaying;
                    if (!isCurrentlyPlaying) {
                        window._ytmAudioFocusPaused = false;
                        window._ytmUnexpectedPauseStart = 0;
                    } else {
                        window._ytmTrackTransitionUntil = 0;
                        if (window._ytmReviveTimer200) {
                            clearTimeout(window._ytmReviveTimer200);
                            window._ytmReviveTimer200 = null;
                        }
                        if (window._ytmReviveTimer600) {
                            clearTimeout(window._ytmReviveTimer600);
                            window._ytmReviveTimer600 = null;
                        }
                        if (typeof window._ytmCancelEndedFallback === 'function') {
                            window._ytmCancelEndedFallback();
                        }
                    }
                    var btn = document.querySelector('#play-pause-button') || document.querySelector('.play-pause-button') || document.querySelector('#play-pause-button-mweb');
                    if (btn) {
                        btn.click();
                    } else if (v) {
                        isCurrentlyPlaying ? v.pause() : v.play();
                    }
                })();
            """.trimIndent()
        }

        internal fun buildClickNextScript(): String {
            return """
                (function() {
                    window._ytmAudioFocusPaused = false;
                    window._ytmPendingQualityResume = null;
                    window._ytmUserIntentPlaying = true;
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = Date.now() + 1500;
                    if (typeof window._ytmCancelEndedFallback === 'function') {
                        window._ytmCancelEndedFallback();
                    }
                    var b = document.querySelector('.next-button') || document.querySelector('#next-button');
                    if (b) b.click();
                })();
            """.trimIndent()
        }

        internal fun buildPausePlaybackScript(): String {
            return """
                (function() {
                    window._ytmUserIntentPlaying = false;
                    window._ytmTrackTransitionUntil = 0;
                    if (window._ytmReviveTimer200) {
                        clearTimeout(window._ytmReviveTimer200);
                        window._ytmReviveTimer200 = null;
                    }
                    if (window._ytmReviveTimer600) {
                        clearTimeout(window._ytmReviveTimer600);
                        window._ytmReviveTimer600 = null;
                    }
                    if (typeof window._ytmCancelEndedFallback === 'function') {
                        window._ytmCancelEndedFallback();
                    }
                    var v = document.querySelector('video');
                    if (v) v.pause();
                })();
            """.trimIndent()
        }

        internal fun buildResumePlaybackScript(): String {
            return """
                (function() {
                    window._ytmAudioFocusPaused = false;
                    window._ytmUserIntentPlaying = true;
                    window._ytmUnexpectedPauseStart = 0;
                    var v = document.querySelector('video');
                    if (v && v.paused) {
                        try { v.play(); } catch(e) {}
                    }
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.playVideo === 'function') {
                        try { mp.playVideo(); } catch(e) {}
                    }
                })();
            """.trimIndent()
        }

        internal fun buildSeekToScript(positionMs: Long): String {
            val safePositionMs = positionMs.coerceAtLeast(0L)
            val seconds = safePositionMs / 1000.0
            return """
                (function() {
                    window._ytmPendingQualityResume = null;
                    var v = document.querySelector('video');
                    if (v && isFinite(v.duration)) {
                        v.currentTime = $seconds;
                        if (window.AndroidBridge && window.AndroidBridge.onPlaybackProgress) {
                            window.AndroidBridge.onPlaybackProgress($safePositionMs, Math.round(v.duration * 1000));
                        }
                    }
                })();
            """.trimIndent()
        }

        internal fun buildBypassScript(isDataSaverEnabled: Boolean): String {
            return """
            (function() {
            try {
                if (!document.getElementById('ytm-no-select-style')) {
                    var s = document.createElement('style');
                    s.id = 'ytm-no-select-style';
                    s.textContent = '* { -webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; } ' +
                                    'input, textarea, [contenteditable="true"] { -webkit-user-select: text !important; user-select: text !important; -webkit-touch-callout: default !important; } ' +
                                    '.ad-showing video { opacity: 0 !important; } ' +
                                    '.ad-showing .video-ads, .ad-showing .ytp-ad-module, .ytp-ad-player-overlay, .ytp-ad-overlay-container, .ytp-ad-message-container, .ytp-ad-text { display: none !important; }';
                    (document.head || document.documentElement).appendChild(s);
                }
                if (!document.getElementById('ytm-miniplayer-fix-style')) {
                    var ms = document.createElement('style');
                    ms.id = 'ytm-miniplayer-fix-style';
                    ms.textContent = 'ytmusic-mealbar-promo-renderer, ytm-mealbar-promo-renderer, yt-mealbar-promo-renderer, ' +
                                    'ytmusic-upsell-dialog-renderer, ytm-upsell-dialog-renderer, ' +
                                    'ytmusic-interstitial-promo-renderer, yt-interstitial-promo-renderer, ' +
                                    'ytmusic-open-in-app-dialog-renderer, ytm-open-in-app-dialog-renderer, ' +
                                    'yt-banner-promo-renderer, ytmusic-promo-banner-renderer, ytm-app-banner, ' +
                                    '.ytmusic-mealbar-promo-renderer, [dialog-type="MEALBAR"] { display: none !important; visibility: hidden !important; pointer-events: none !important; } ' +
                                    'ytd-ad-slot-renderer, ytmusic-ad-slot-renderer { display: none !important; } ' +
                                    'ytmusic-app-layout[player-page-open] > ytmusic-player-bar, ' +
                                    'ytmusic-app-layout[player-ui-state="PLAYER_PAGE_OPEN"] > ytmusic-player-bar, ' +
                                    'ytmusic-player-page[player-page-open] ~ ytmusic-player-bar { visibility: hidden !important; display: none !important; pointer-events: none !important; } ' +
                                    'ytmusic-player-page:not([player-page-open]) { visibility: hidden !important; pointer-events: none !important; } ' +
                                    'ytmusic-player-page:not([player-page-open]) * { pointer-events: none !important; } ' +
                                    'ytmusic-app-layout:not([player-page-open]):not([player-ui-state="PLAYER_PAGE_OPEN"]) > ytmusic-player-bar { z-index: 1000 !important; visibility: visible !important; pointer-events: auto !important; } ' +
                                    'ytmusic-app-layout:not([player-page-open]):not([player-ui-state="PLAYER_PAGE_OPEN"]) > ytmusic-player-bar #right-controls-mweb { z-index: 1001 !important; pointer-events: auto !important; overflow: visible !important; } ' +
                                    '.ytm-custom-prev-btn { position: relative !important; z-index: 1002 !important; pointer-events: auto !important; touch-action: manipulation !important; user-select: none !important; -webkit-user-select: none !important; transition: transform 0.1s ease, background 0.1s ease; } ' +
                                    '.ytm-custom-prev-btn:active { transform: scale(0.85) !important; background: rgba(255, 255, 255, 0.2) !important; }';
                    (document.head || document.documentElement).appendChild(ms);
                }
            } catch (e) {}

            window._ytmDataSaver = $isDataSaverEnabled;
            if ($isDataSaverEnabled) {
                try {
                    if (!document.getElementById('ytm-data-saver-style')) {
                        var ds = document.createElement('style');
                        ds.id = 'ytm-data-saver-style';
                        ds.textContent = 'ytmusic-player-page .canvas-container { opacity: 0.001 !important; visibility: hidden !important; } ' +
                                         'ytmusic-player-page video { opacity: 0 !important; visibility: hidden !important; }';
                        (document.head || document.documentElement).appendChild(ds);
                    }
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.setPlaybackQualityRange === 'function') {
                        if (typeof mp.getPlaybackQuality !== 'function' || mp.getPlaybackQuality() !== 'tiny') {
                            mp.setPlaybackQualityRange('tiny', 'tiny');
                            mp.setPlaybackQuality('tiny');
                        }
                    }
                } catch (e) {}
            }

            // ES5 Promise syntax required for API 24 WebView.
            if (!window._hasPlayerFetchInterceptor && typeof window.fetch === 'function') {
                window._hasPlayerFetchInterceptor = true;
                var origFetch = window.fetch;
                window.fetch = function() {
                    var args = arguments;
                    var url = args[0];
                    var urlStr = (typeof url === 'string') ? url : (url && url.url ? url.url : '');
                    return origFetch.apply(this, args).then(function(response) {
                        try {
                            if (response && response.ok && urlStr.indexOf('/youtubei/v1/player') !== -1) {
                                var clone = response.clone();
                                return clone.json().then(function(data) {
                                    try {
                                        if (data && (data.adPlacements || data.playerAds || data.adSlots)) {
                                            (window._ytmStrippedPayloads = window._ytmStrippedPayloads || []).push({
                                                p: data.playerAds, a: data.adPlacements, s: data.adSlots
                                            });
                                            delete data.adPlacements;
                                            delete data.playerAds;
                                            delete data.adSlots;
                                            var newHeaders = new Headers(response.headers);
                                            newHeaders.delete('content-encoding');
                                            newHeaders.delete('content-length');
                                            return new Response(JSON.stringify(data), {
                                                status: response.status,
                                                statusText: response.statusText,
                                                headers: newHeaders
                                            });
                                        }
                                    } catch (e) {}
                                    return response;
                                }, function() {
                                    return response;
                                });
                            }
                        } catch (e) {}
                        return response;
                    });
                };
            }

            try {
                if (window.ytInitialPlayerResponse) {
                    if (window.ytInitialPlayerResponse.adPlacements || window.ytInitialPlayerResponse.playerAds || window.ytInitialPlayerResponse.adSlots) {
                        (window._ytmStrippedPayloads = window._ytmStrippedPayloads || []).push({
                            p: window.ytInitialPlayerResponse.playerAds,
                            a: window.ytInitialPlayerResponse.adPlacements,
                            s: window.ytInitialPlayerResponse.adSlots
                        });
                    }
                    delete window.ytInitialPlayerResponse.adPlacements;
                    delete window.ytInitialPlayerResponse.playerAds;
                    delete window.ytInitialPlayerResponse.adSlots;
                }
            } catch (e) {}

            try {
                Object.defineProperty(document, 'hidden', { value: false, writable: true, configurable: true });
                Object.defineProperty(document, 'visibilityState', { value: 'visible', writable: true, configurable: true });
                document.dispatchEvent(new Event('visibilitychange'));

                // Fake focus: YTM free-tier cek focus buat deteksi background playback
                Object.defineProperty(document, 'hasFocus', { value: function() { return true; }, writable: true, configurable: true });
                document.dispatchEvent(new Event('focus'));
                if (!window._ytmVisibilityPatched) {
                    window._ytmVisibilityPatched = true;
                    window.addEventListener('blur', function(e) {
                        if (e.target === window || e.target === document) {
                            e.stopImmediatePropagation();
                        }
                    }, true);
                    window.addEventListener('focusout', function(e) {
                        if (e.target === window || e.target === document) {
                            e.stopImmediatePropagation();
                        }
                    }, true);
                    window.addEventListener('pagehide', function(e) { e.stopImmediatePropagation(); }, true);
                }
            } catch (e) {}

            window._ytmUserIntentPlaying = (typeof window._ytmUserIntentPlaying === 'boolean') ? window._ytmUserIntentPlaying : false;
            window._ytmAudioFocusPaused = (typeof window._ytmAudioFocusPaused === 'boolean') ? window._ytmAudioFocusPaused : false;
            window._ytmUnexpectedPauseStart = window._ytmUnexpectedPauseStart || 0;
            window._ytmLastReviveTime = window._ytmLastReviveTime || 0;
            window._ytmTrackTransitionUntil = window._ytmTrackTransitionUntil || 0;
            window._ytmEndedSeq = window._ytmEndedSeq || 0;
            window._ytmLastYouThereTime = window._ytmLastYouThereTime || 0;

            function isCallAudioBlocking() {
                try {
                    return !!(window.AndroidBridge &&
                        typeof window.AndroidBridge.isCallAudioActive === 'function' &&
                        window.AndroidBridge.isCallAudioActive());
                } catch (e) {
                    return false;
                }
            }

            function isExternalAudioBlocking() {
                try {
                    return !!(window.AndroidBridge &&
                        typeof window.AndroidBridge.isExternalAudioBlocking === 'function' &&
                        window.AndroidBridge.isExternalAudioBlocking());
                } catch (e) {
                    return false;
                }
            }

            function yieldToExternalAudio() {
                window._ytmAudioFocusPaused = true;
                window._ytmUserIntentPlaying = false;
                window._ytmUnexpectedPauseStart = 0;
                window._ytmTrackTransitionUntil = 0;
                if (window._ytmReviveTimer200) {
                    clearTimeout(window._ytmReviveTimer200);
                    window._ytmReviveTimer200 = null;
                }
                if (window._ytmReviveTimer600) {
                    clearTimeout(window._ytmReviveTimer600);
                    window._ytmReviveTimer600 = null;
                }
                if (typeof window._ytmCancelEndedFallback === 'function') {
                    window._ytmCancelEndedFallback();
                }
            }

            if (!window._ytmUserClickCaptured) {
                window._ytmUserClickCaptured = true;
                document.addEventListener('click', function(e) {
                    var target = e.target;
                    if (!target || !target.closest) return;
                    var explicitPlayPauseBtn = target.closest('#play-pause-button, .play-pause-button, #play-pause-button-mweb');
                    var playRenderer = explicitPlayPauseBtn ? null : target.closest('ytmusic-play-button-renderer');
                    var playPauseBtn = explicitPlayPauseBtn || playRenderer;
                    if (playPauseBtn && e.isTrusted) {
                        var v = document.querySelector('video');
                        var currentlyPlaying = !!(v && !v.paused);
                        var isSelfPauseBtn = true;
                        if (!explicitPlayPauseBtn && playRenderer) {
                            var innerBtn = playRenderer.querySelector('button, [aria-label]');
                            var rendererAria = (playRenderer.getAttribute('aria-label') || '') + ' ' +
                                (innerBtn ? (innerBtn.getAttribute('aria-label') || '') : '');
                            isSelfPauseBtn = playRenderer.getAttribute('state') === 'playing' ||
                                playRenderer.hasAttribute('playing') ||
                                /\b(pause|jeda)\b/i.test(rendererAria);
                        }
                        if (currentlyPlaying && isSelfPauseBtn) {
                            window._ytmUserIntentPlaying = false;
                            window._ytmTrackTransitionUntil = 0;
                            if (window._ytmReviveTimer200) {
                                clearTimeout(window._ytmReviveTimer200);
                                window._ytmReviveTimer200 = null;
                            }
                            if (window._ytmReviveTimer600) {
                                clearTimeout(window._ytmReviveTimer600);
                                window._ytmReviveTimer600 = null;
                            }
                            if (typeof window._ytmCancelEndedFallback === 'function') {
                                window._ytmCancelEndedFallback();
                            }
                            console.log('[YTM-BYPASS] User explicitly paused via web UI click');
                        } else {
                            window._ytmAudioFocusPaused = false;
                            window._ytmUserIntentPlaying = true;
                            window._ytmUnexpectedPauseStart = 0;
                            if (!explicitPlayPauseBtn) {
                                window._ytmTrackTransitionUntil = Date.now() + 2000;
                            }
                            console.log('[YTM-BYPASS] User explicitly played via web UI click');
                        }
                    }
                }, true);
            }

            if (!window._ytmUserKeyCaptured) {
                window._ytmUserKeyCaptured = true;
                document.addEventListener('keydown', function(e) {
                    if (!e.isTrusted || e.ctrlKey || e.altKey || e.metaKey || e.repeat) return;
                    var target = e.target;
                    if (target && target.closest && target.closest('input, textarea, [contenteditable="true"], button, a, select, [role="button"], ytmusic-search-box')) return;
                    if (typeof e.composedPath === 'function') {
                        var path = e.composedPath();
                        for (var pi = 0; pi < path.length; pi++) {
                            var pNode = path[pi];
                            if (!pNode || !pNode.tagName) continue;
                            var pTag = String(pNode.tagName).toUpperCase();
                            if (pTag === 'INPUT' || pTag === 'TEXTAREA' || pTag === 'SELECT' || pTag === 'BUTTON' || pTag === 'A' || pTag === 'YTMUSIC-SEARCH-BOX') return;
                            if (pNode.contentEditable === 'true' || (typeof pNode.getAttribute === 'function' && pNode.getAttribute('role') === 'button')) return;
                        }
                    }
                    var key = e.key || '';
                    var code = e.code || '';
                    var keyCode = e.keyCode || 0;
                    var isToggleKey = (key === ' ' || code === 'Space' || keyCode === 32 || key === 'k' || key === 'K' || keyCode === 75);
                    if (!isToggleKey) return;
                    var v = document.querySelector('video');
                    var currentlyPlaying = !!(v && !v.paused);
                    if (currentlyPlaying) {
                        window._ytmUserIntentPlaying = false;
                        window._ytmTrackTransitionUntil = 0;
                        if (window._ytmReviveTimer200) {
                            clearTimeout(window._ytmReviveTimer200);
                            window._ytmReviveTimer200 = null;
                        }
                        if (window._ytmReviveTimer600) {
                            clearTimeout(window._ytmReviveTimer600);
                            window._ytmReviveTimer600 = null;
                        }
                        if (typeof window._ytmCancelEndedFallback === 'function') {
                            window._ytmCancelEndedFallback();
                        }
                    } else {
                        window._ytmAudioFocusPaused = false;
                        window._ytmUserIntentPlaying = true;
                        window._ytmUnexpectedPauseStart = 0;
                    }
                }, true);
            }

            function isAdActive() {
                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                return !!(
                    document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay') ||
                    (player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting')))
                );
            }

            function isTrackAtEnd(v) {
                if (!v) return false;
                if (v.ended) return true;
                if (isFinite(v.duration) && v.duration > 1 && v.currentTime >= v.duration - 0.5) {
                    return true;
                }
                return false;
            }

            function getActiveVideoId() {
                try {
                    var mp = document.getElementById('movie_player');
                    if (mp && typeof mp.getVideoData === 'function') {
                        var vd = mp.getVideoData();
                        if (vd && vd.video_id) {
                            return vd.video_id.trim();
                        }
                    }
                } catch (e) {}
                try {
                    var mUrl = window.location.href.match(/[?&]v=([\w-]{11})/);
                    if (mUrl) return mUrl[1];
                } catch (e) {}
                return '';
            }

            function cancelPendingEndedFallback() {
                window._ytmEndedSeq = (window._ytmEndedSeq || 0) + 1;
                if (window._ytmEndedFallbackTimer) {
                    clearTimeout(window._ytmEndedFallbackTimer);
                    window._ytmEndedFallbackTimer = null;
                }
            }
            window._ytmCancelEndedFallback = cancelPendingEndedFallback;

            function skipAdsFast() {
                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                var isAd = isAdActive();
                var v = document.querySelector('video');

                if (isAd && v) {
                    var adId = (player && typeof player.getAdVideoId === 'function') ? (player.getAdVideoId() || '') : '';
                    var adSig = adId || (v.currentSrc || v.src || 'dom_ad');
                    var nowSkipTs = Date.now();
                    var minCooldown = (adSig === 'dom_ad') ? 2500 : 300;
                    var isNewAdPod = (adSig !== window._ytmLastAdSig) ||
                                     (window._ytmAdJumpedToEnd && window._ytmAdSawProgress && v.currentTime < 1.5 && (nowSkipTs - (window._ytmLastAdCountTs || 0) > minCooldown));
                    if (isNewAdPod) {
                        window._ytmLastAdSig = adSig;
                        window._ytmLastAdCountTs = nowSkipTs;
                        window._ytmAdJumpedToEnd = false;
                        window._ytmAdSawProgress = false;
                        var domDur = (isFinite(v.duration) && v.duration > 0) ? Math.round(v.duration) : 15;
                        (window._ytmStrippedPayloads = window._ytmStrippedPayloads || []).push({
                            domAd: true, dur: domDur
                        });
                    }
                    window._ytmAdSkipping = true;
                    window._ytmAdSkipTs = Date.now();
                    window._ytmLastAdEndedTs = Date.now();
                    v.muted = true;
                    try { v.playbackRate = 16.0; } catch (e) {}
                    if (isFinite(v.duration) && v.duration > 0) {
                        if (v.currentTime >= 2.0) {
                            window._ytmAdSawProgress = true;
                        }
                        try {
                            v.currentTime = v.duration;
                            window._ytmAdJumpedToEnd = true;
                        } catch (e) {}
                    }
                    if (player && typeof player.skipAd === 'function') {
                        try { player.skipAd(); } catch (e) {}
                    }
                    var skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern, .ad-skip-button, .ytp-ad-skip-button-slot button, [id^="skip-button"], .ytp-ad-overlay-close-button');
                    if (skipBtn) {
                        try { skipBtn.click(); } catch (e) {}
                    }

                    if (!window._ytmFastSkipRaf) {
                        window._ytmFastSkipRaf = requestAnimationFrame(function() {
                            window._ytmFastSkipRaf = null;
                            skipAdsFast();
                        });
                    }
                } else {
                    window._ytmLastAdSig = '';
                    window._ytmAdJumpedToEnd = false;
                    window._ytmAdSawProgress = false;
                    if (window._ytmFastSkipRaf) {
                        cancelAnimationFrame(window._ytmFastSkipRaf);
                        window._ytmFastSkipRaf = null;
                    }
                    if (v && (window._ytmAdSkipping || v.playbackRate > 2.5)) {
                        window._ytmAdSkipping = false;
                        window._ytmAdSkipTs = 0;
                        v.muted = false;
                        if (typeof window._ytmSyncAudioFx === 'function') {
                            window._ytmSyncAudioFx();
                        }
                        var targetRate = (window._ytmAudioFx && typeof window._ytmAudioFx.speed === 'number')
                            ? window._ytmAudioFx.speed
                            : 1.0;
                        if (Math.abs((v.playbackRate || 1) - targetRate) > 0.005) {
                            try { v.playbackRate = targetRate; } catch (e) {}
                        }
                    }
                }
            }

            function isElementActive(el, ignoreCssHidden) {
                if (!el) return false;
                // Chromium Android WebView zeroes layout geometry in background; inspect attributes and style instead.
                if (el.hidden) return false;
                if (el.getAttribute('aria-hidden') === 'true') return false;
                if (typeof el.opened === 'boolean' && !el.opened) return false;
                if (el.hasAttribute('opened') && el.getAttribute('opened') === 'false') return false;
                if (el.disabled || el.hasAttribute('disabled')) return false;
                if (!ignoreCssHidden) {
                    try {
                        var style = window.getComputedStyle ? window.getComputedStyle(el) : el.style;
                        if (style && (style.display === 'none' || style.visibility === 'hidden')) {
                            return false;
                        }
                    } catch (e) {}
                }
                return true;
            }

            function dismissPromos() {
                if (window._ytmPromoSweeping) return;
                window._ytmPromoSweeping = true;
                try {
                    var dismissRegex = /\b(close|dismiss|not now|no,? thanks|no thank you|not interested|maybe later|later|skip|skip trial|stay on web|stay here|continue in browser|continue on web|web version|cancel|tutup|lain kali|lain kali saja|tidak|tidak,? terima kasih|tidak perlu|jangan sekarang|nanti|nanti saja|lewati|lewati uji coba|abaikan|tetap di web|tetap di browser|lanjut di web|lanjutkan di web|lanjut di browser|lanjutkan di browser|batal)\b/i;
                    var avoidRegex = /\b(open app|open in app|open in youtube music|open youtube music|get the app|get youtube music|download the app|use the app|switch to the app|switch to app|listen in the app|install|try it free|subscribe|upgrade|buka aplikasi|buka di aplikasi|buka youtube music|buka di youtube music|dapatkan aplikasi|unduh aplikasi|gunakan aplikasi|coba aplikasi|beralih ke aplikasi|dengarkan di aplikasi|instal|coba gratis|langganan|beli)\b/i;
                    var upsellBtnRegex = /\b(open app|open in app|open in youtube music|open youtube music|get the app|get youtube music|download the app|use the app|switch to the app|switch to app|try it free|music premium|upgrade to|upgrade|uji coba gratis|coba gratis|langganan premium|dapatkan aplikasi|unduh aplikasi|gunakan aplikasi|coba aplikasi|beralih ke aplikasi|buka aplikasi|buka di aplikasi|buka youtube music|buka di youtube music)\b/i;
                    var upsellCopyRegex = /\b(youtube music premium|music premium|free trial|get the app|get youtube music|open in app|open app|open in youtube music|open youtube music|download the app|use the app|switch to the app|switch to app|listen in the app|better in the app|upgrade to|uji coba gratis|coba gratis|langganan premium|dapatkan aplikasi|unduh aplikasi|gunakan aplikasi|coba aplikasi|beralih ke aplikasi|dengarkan di aplikasi|lebih baik di aplikasi|buka aplikasi|buka di aplikasi|buka youtube music|buka di youtube music|aplikasi youtube music)\b/i;
                    var knownPromoSelector = 'ytmusic-mealbar-promo-renderer, ytm-mealbar-promo-renderer, yt-mealbar-promo-renderer, ' +
                        'ytmusic-upsell-dialog-renderer, ytm-upsell-dialog-renderer, ' +
                        'ytmusic-interstitial-promo-renderer, yt-interstitial-promo-renderer, ' +
                        'ytmusic-open-in-app-dialog-renderer, ytm-open-in-app-dialog-renderer, ' +
                        'yt-banner-promo-renderer, ytmusic-promo-banner-renderer, ytm-app-banner, [dialog-type="MEALBAR"]';
                    var dialogQuery = knownPromoSelector +
                        ', tp-yt-paper-dialog, ytmusic-dialog, ytm-dialog, yt-dialog-view-model, yt-sheet-view-model, tp-yt-bottom-sheet, bottom-sheet-container, [role="dialog"], [role="alertdialog"]';

                    var dialogs = document.querySelectorAll(dialogQuery);
                    var clickedButtons = [];
                    var dismissedAny = false;
                    for (var d = 0; d < dialogs.length; d++) {
                        var dlg = dialogs[d];
                        if (dlg.querySelector('ytmusic-you-there-renderer') || (dlg.closest && dlg.closest('ytmusic-you-there-renderer'))) {
                            continue;
                        }
                        var tag = (dlg.tagName || '').toLowerCase();
                        var isKnownPromo = (
                            tag === 'ytmusic-mealbar-promo-renderer' ||
                            tag === 'ytm-mealbar-promo-renderer' ||
                            tag === 'yt-mealbar-promo-renderer' ||
                            tag === 'ytmusic-upsell-dialog-renderer' ||
                            tag === 'ytm-upsell-dialog-renderer' ||
                            tag === 'ytmusic-interstitial-promo-renderer' ||
                            tag === 'yt-interstitial-promo-renderer' ||
                            tag === 'ytmusic-open-in-app-dialog-renderer' ||
                            tag === 'ytm-open-in-app-dialog-renderer' ||
                            tag === 'yt-banner-promo-renderer' ||
                            tag === 'ytmusic-promo-banner-renderer' ||
                            tag === 'ytm-app-banner' ||
                            dlg.getAttribute('dialog-type') === 'MEALBAR'
                        );
                        if (!isElementActive(dlg, isKnownPromo)) {
                            continue;
                        }
                        var hasPromoChild = !isKnownPromo && !!dlg.querySelector(knownPromoSelector);
                        var allowCssHidden = isKnownPromo || hasPromoChild;
                        var dlgText = (dlg.textContent || '');
                        var hasUpsellCopy = !isKnownPromo && !hasPromoChild && upsellCopyRegex.test(dlgText);

                        var innerBtns = dlg.querySelectorAll('button, a, [role="button"], tp-yt-paper-button, tp-yt-paper-icon-button, yt-icon-button, yt-button-view-model, button-view-model');
                        var rendererBtns = dlg.querySelectorAll('yt-button-renderer');
                        var btns = [];
                        var bIdx;
                        for (bIdx = 0; bIdx < innerBtns.length; bIdx++) btns.push(innerBtns[bIdx]);
                        for (bIdx = 0; bIdx < rendererBtns.length; bIdx++) btns.push(rendererBtns[bIdx]);

                        var hasUpsellBtn = false;
                        if (!isKnownPromo && !hasPromoChild && !hasUpsellCopy) {
                            for (var u = 0; u < btns.length; u++) {
                                if (!isElementActive(btns[u], false)) continue;
                                var uLabel = ((btns[u].getAttribute('aria-label') || '') + ' ' + (btns[u].getAttribute('title') || '') + ' ' + (btns[u].textContent || '')).trim();
                                if (upsellBtnRegex.test(uLabel)) {
                                    hasUpsellBtn = true;
                                    break;
                                }
                            }
                        }
                        if (!isKnownPromo && !hasPromoChild && !hasUpsellCopy && !hasUpsellBtn) {
                            continue;
                        }
                        var clickedDismiss = false;
                        for (var i = 0; i < btns.length; i++) {
                            var btn = btns[i];
                            if (!isElementActive(btn, allowCssHidden)) continue;
                            var label = ((btn.getAttribute('aria-label') || '') + ' ' + (btn.getAttribute('title') || '') + ' ' + (btn.textContent || '')).trim();
                            if (avoidRegex.test(label)) continue;
                            if (dismissRegex.test(label)) {
                                if (clickedButtons.indexOf(btn) !== -1) {
                                    clickedDismiss = true;
                                    break;
                                }
                                try {
                                    clickedButtons.push(btn);
                                    btn.click();
                                    clickedDismiss = true;
                                    console.log('[YTM-BYPASS] promo DISMISSED: ' + label);
                                } catch (e) {}
                                break;
                            }
                        }
                        var parentDlg = dlg.closest ? dlg.closest('tp-yt-paper-dialog, ytmusic-dialog, ytm-dialog') : null;
                        if (typeof dlg.close === 'function') {
                            try { dlg.close(); } catch (e) {}
                        }
                        if (parentDlg && parentDlg !== dlg && !parentDlg.querySelector('ytmusic-you-there-renderer') && typeof parentDlg.close === 'function') {
                            try { parentDlg.close(); } catch (e) {}
                        }
                        if (!clickedDismiss) {
                            try {
                                dlg.style.display = 'none';
                                dlg.setAttribute('aria-hidden', 'true');
                            } catch (e) {}
                        }
                        dismissedAny = true;
                    }
                    if (dismissedAny) {
                        var openDialogs = document.querySelectorAll('tp-yt-paper-dialog, ytmusic-dialog, ytm-dialog, [role="dialog"], [role="alertdialog"]');
                        var hasOtherOpenDialog = false;
                        for (var od = 0; od < openDialogs.length; od++) {
                            var openDlg = openDialogs[od];
                            if (isElementActive(openDlg, false) && !openDlg.querySelector(knownPromoSelector)) {
                                hasOtherOpenDialog = true;
                                break;
                            }
                        }
                        if (!hasOtherOpenDialog) {
                            var backdrops = document.querySelectorAll('tp-yt-iron-overlay-backdrop');
                            for (var bk = 0; bk < backdrops.length; bk++) {
                                try {
                                    backdrops[bk].removeAttribute('opened');
                                    backdrops[bk].style.display = 'none';
                                } catch (e) {}
                            }
                        }
                    }
                } finally {
                    window._ytmPromoSweeping = false;
                }
            }

            window._ytmSkipToPreviousTrack = function() {
                window._ytmAudioFocusPaused = false;
                window._ytmPendingQualityResume = null;
                window._ytmUserIntentPlaying = true;
                window._ytmUnexpectedPauseStart = 0;
                window._ytmTrackTransitionUntil = Date.now() + 1500;
                cancelPendingEndedFallback();

                var queue = document.querySelector('ytmusic-player-queue');
                if (queue) {
                    var items = queue.querySelectorAll('ytmusic-player-queue-item');
                    var selectedIdx = -1;
                    for (var q = 0; q < items.length; q++) {
                        if (items[q].hasAttribute('selected')) {
                            selectedIdx = q;
                            break;
                        }
                    }
                    if (selectedIdx > 0) {
                        var prevItem = items[selectedIdx - 1];
                        var clickTarget = prevItem.querySelector('.song-info, .song-title, a') || prevItem;
                        try { clickTarget.click(); } catch(e) {}
                        console.log('[YTM-BYPASS] Skipped to previous track via queue index: ' + (selectedIdx - 1));
                        return true;
                    }
                }

                var fsPrev = document.querySelector('ytmusic-player-controls .previous-button button, ytmusic-player-controls .previous-button');
                if (fsPrev) {
                    var v = document.querySelector('video');
                    if (v && v.currentTime > 0.5) v.currentTime = 0;
                    try { fsPrev.click(); } catch(e) {}
                    console.log('[YTM-BYPASS] Skipped to previous track via fsPrev');
                    return true;
                }

                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.previousVideo === 'function') {
                    try {
                        var v2 = document.querySelector('video');
                        if (v2 && v2.currentTime > 0.5) v2.currentTime = 0;
                        mp.previousVideo();
                        console.log('[YTM-BYPASS] Skipped to previous track via mp.previousVideo()');
                        return true;
                    } catch(e) {}
                }

                var vFallback = document.querySelector('video');
                if (vFallback) {
                    vFallback.currentTime = 0;
                    console.log('[YTM-BYPASS] No previous track in queue, rewound to start');
                }
                return false;
            };

            function injectPrevButton() {
                var strays = document.querySelectorAll('ytmusic-player-page .ytm-custom-prev-btn, ytmusic-player-controls .ytm-custom-prev-btn, #top-player-bar .ytm-custom-prev-btn');
                for (var s = 0; s < strays.length; s++) {
                    strays[s].remove();
                }

                var playPauseBtns = document.querySelectorAll('#right-controls-mweb #play-pause-button-mweb');
                for (var i = 0; i < playPauseBtns.length; i++) {
                    var pp = playPauseBtns[i];
                    if (pp.closest('ytmusic-player-page, ytmusic-player-controls, #top-player-bar')) continue;

                    var parent = pp.parentNode;
                    if (!parent) continue;
                    if (parent.querySelector('.ytm-custom-prev-btn')) continue;

                    var prevBtn = document.createElement('button');
                    prevBtn.type = 'button';
                    prevBtn.className = 'ytm-custom-prev-btn';
                    prevBtn.setAttribute('aria-label', 'Previous track');
                    prevBtn.setAttribute('title', 'Lagu Sebelumnya');
                    prevBtn.style.cssText = 'background: transparent; border: none; outline: none; padding: 6px; cursor: pointer; display: inline-flex; align-items: center; justify-content: center; width: 44px; height: 44px; border-radius: 50%; color: #ffffff; vertical-align: middle; margin-right: 2px; -webkit-tap-highlight-color: transparent; flex-shrink: 0; position: relative; z-index: 1002; pointer-events: auto; touch-action: manipulation;';

                    var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
                    svg.setAttribute('viewBox', '0 0 24 24');
                    svg.style.cssText = 'width: 24px; height: 24px; fill: currentColor; pointer-events: none;';

                    var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
                    path.setAttribute('d', 'M6 6h2v12H6zm3.5 6l8.5 6V6z');
                    svg.appendChild(path);
                    prevBtn.appendChild(svg);

                    var stopTouch = function(e) { e.stopPropagation(); };
                    prevBtn.addEventListener('touchstart', stopTouch, { passive: true });
                    prevBtn.addEventListener('pointerdown', stopTouch, { passive: true });
                    prevBtn.addEventListener('touchend', stopTouch, { passive: true });

                    prevBtn.addEventListener('click', function(e) {
                        e.preventDefault();
                        e.stopPropagation();
                        console.log('[YTM-BYPASS] Injected Prev button clicked');
                        window._ytmSkipToPreviousTrack();
                    });

                    parent.insertBefore(prevBtn, pp);
                    console.log('[YTM-BYPASS] Injected Prev button placed in mini-player bar before ' + (pp.id || pp.className));
                }
            }

            function checkYouThere() {
                var youThere = document.querySelector('ytmusic-you-there-renderer');
                if (!youThere) return false;

                var parentDlg = youThere.closest('tp-yt-paper-dialog, ytmusic-dialog, [role="dialog"]');
                if (parentDlg) {
                    if (parentDlg.getAttribute('aria-hidden') === 'true') return false;
                    if (parentDlg.style.display === 'none') return false;
                    if (typeof parentDlg.opened === 'boolean' && !parentDlg.opened) return false;
                }

                var now = Date.now();
                if (now - (window._ytmLastYouThereTime || 0) > 1200) {
                    window._ytmLastYouThereTime = now;
                    console.log('[YTM-BYPASS] you-there PROMPT FOUND. Dismissing...');

                    var confirmBtn = youThere.querySelector(
                        'yt-button-renderer[dialog-confirm] button, ' +
                        '[dialog-confirm], ' +
                        '#confirm-button button, ' +
                        '#confirm-button, ' +
                        'tp-yt-paper-button, ' +
                        'button[role="button"], ' +
                        'button'
                    );

                    if (confirmBtn) {
                        try {
                            confirmBtn.click();
                            console.log('[YTM-BYPASS] you-there CONFIRMED via button click');
                        } catch (e) {
                            console.log('[YTM-BYPASS] you-there button click err: ' + e);
                        }
                    } else if (parentDlg && typeof parentDlg.close === 'function') {
                        try {
                            parentDlg.close();
                            console.log('[YTM-BYPASS] you-there parent dialog closed directly');
                        } catch (e) {}
                    }

                    revivePlayback('you-there confirmed', true);
                    return true;
                }
                return false;
            }

            function revivePlayback(reason, skipYouThereCheck, skipExternalMediaCheck) {
                if (!window._ytmUserIntentPlaying || window._ytmAudioFocusPaused) return;
                var useCallOnlyCheck = (reason === 'you-there confirmed') || !!skipExternalMediaCheck;
                var blocked = useCallOnlyCheck ? isCallAudioBlocking() : isExternalAudioBlocking();
                if (blocked) {
                    yieldToExternalAudio();
                    return;
                }
                var v = document.querySelector('video');
                if (v && isTrackAtEnd(v)) return;
                if (reason !== 'you-there confirmed' && Date.now() < (window._ytmTrackTransitionUntil || 0)) return;
                console.log('[YTM-BYPASS] revivePlayback called: ' + reason);

                var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');

                if (!skipYouThereCheck && checkYouThere()) {
                    return;
                }
                dismissPromos();

                try {
                    if (window._ytmAudioCtx && window._ytmAudioCtx.state === 'suspended') {
                        window._ytmAudioCtx.resume();
                    }
                } catch (e) {}

                if (v && v.paused) {
                    try {
                        var p = v.play();
                        if (p && typeof p.catch === 'function') {
                            p.catch(function(err) {
                                console.log('[YTM-BYPASS] v.play() catch: ' + err + ', fallback to movie_player');
                                if (mp && typeof mp.playVideo === 'function') {
                                    try { mp.playVideo(); } catch (e) {}
                                }
                            });
                        }
                    } catch (e) {}
                }

                if (mp && typeof mp.playVideo === 'function') {
                    try {
                        if (typeof mp.getPlayerState === 'function' && mp.getPlayerState() !== 1) {
                            mp.playVideo();
                        }
                    } catch (e) {}
                }

                if (window._ytmReviveTimer200) {
                    clearTimeout(window._ytmReviveTimer200);
                    window._ytmReviveTimer200 = null;
                }
                window._ytmReviveTimer200 = setTimeout(function() {
                    window._ytmReviveTimer200 = null;
                    if (!window._ytmUserIntentPlaying || window._ytmAudioFocusPaused) return;
                    var blocked200 = useCallOnlyCheck ? isCallAudioBlocking() : isExternalAudioBlocking();
                    if (blocked200) {
                        yieldToExternalAudio();
                        return;
                    }
                    if (reason !== 'you-there confirmed' && Date.now() < (window._ytmTrackTransitionUntil || 0)) return;
                    var v2 = document.querySelector('video');
                    if (!v2 || !v2.paused || isTrackAtEnd(v2)) return;
                    console.log('[YTM-BYPASS] Still paused after 200ms, trying UI click & retry...');
                    if (v2.readyState >= 2) {
                        var playBtn = document.querySelector('#play-pause-button, .play-pause-button, #play-pause-button-mweb');
                        if (playBtn) {
                            try { playBtn.click(); } catch (e) {}
                        }
                    }
                    if (mp && typeof mp.playVideo === 'function') {
                        try { mp.playVideo(); } catch (e) {}
                    }
                    if (v2 && v2.paused) {
                        try { v2.play(); } catch (e) {}
                    }
                }, 200);

                if (window._ytmReviveTimer600) {
                    clearTimeout(window._ytmReviveTimer600);
                    window._ytmReviveTimer600 = null;
                }
                window._ytmReviveTimer600 = setTimeout(function() {
                    window._ytmReviveTimer600 = null;
                    if (!window._ytmUserIntentPlaying || window._ytmAudioFocusPaused) return;
                    var blocked600 = useCallOnlyCheck ? isCallAudioBlocking() : isExternalAudioBlocking();
                    if (blocked600) {
                        yieldToExternalAudio();
                        return;
                    }
                    if (reason !== 'you-there confirmed' && Date.now() < (window._ytmTrackTransitionUntil || 0)) return;
                    var v3 = document.querySelector('video');
                    if (!v3 || !v3.paused || isTrackAtEnd(v3)) return;
                    console.log('[YTM-BYPASS] Still paused after 600ms, final retry...');
                    if (!skipYouThereCheck) {
                        checkYouThere();
                    }
                    dismissPromos();
                    if (v3 && v3.paused) {
                        try { v3.play(); } catch (e) {}
                    }
                    if (mp && typeof mp.playVideo === 'function') {
                        try { mp.playVideo(); } catch (e) {}
                    }
                }, 600);
            }

            function setupVideoHooks(v) {
                if (!v || v._hasFastSkipHooks) return;
                v._hasFastSkipHooks = true;
                v.addEventListener('ended', function() {
                    if (isAdActive() || window._ytmAdSkipping || (Date.now() - (window._ytmLastAdEndedTs || 0) < 1500)) {
                        return;
                    }
                    if (!window._ytmUserIntentPlaying) {
                        return;
                    }
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = Date.now() + 2500;
                    cancelPendingEndedFallback();

                    var endedSeq = window._ytmEndedSeq;
                    var endedVid = getActiveVideoId();
                    var endedSrc = v.currentSrc || v.src || '';
                    var endedTrackKey = endedVid || endedSrc;

                    // Defer next-button fallback so native YouTube Music auto-next finishes without colliding.
                    window._ytmEndedFallbackTimer = setTimeout(function() {
                        window._ytmEndedFallbackTimer = null;
                        if (endedSeq !== window._ytmEndedSeq) return;
                        if (!window._ytmUserIntentPlaying) return;
                        if (isAdActive() || window._ytmAdSkipping || (Date.now() - (window._ytmLastAdEndedTs || 0) < 1500)) return;

                        var vNow = document.querySelector('video');
                        if (!vNow || !vNow.ended || !vNow.paused) return;

                        var curVid = getActiveVideoId();
                        var curSrc = vNow.currentSrc || vNow.src || '';
                        if (endedVid && curVid && curVid !== endedVid) return;
                        if (!endedVid && endedSrc && curSrc && curSrc !== endedSrc) return;

                        var mpNow = document.getElementById('movie_player');
                        if (mpNow && typeof mpNow.getPlayerState === 'function') {
                            try {
                                if (mpNow.getPlayerState() !== 0) return;
                            } catch (e) {}
                        }

                        var playerBar = document.querySelector('ytmusic-player-bar');
                        if (playerBar && playerBar.getAttribute('repeat-mode') === 'ONE') return;

                        var nowTs = Date.now();
                        if (endedTrackKey && endedTrackKey === window._ytmLastAutoNextKey && (nowTs - (window._ytmLastAutoNextTs || 0) < 5000)) {
                            return;
                        }

                        var nextBtn = document.querySelector('.next-button') || document.querySelector('#next-button');
                        if (!nextBtn || nextBtn.disabled || nextBtn.hasAttribute('disabled') || nextBtn.getAttribute('aria-disabled') === 'true') {
                            return;
                        }

                        window._ytmLastAutoNextKey = endedTrackKey;
                        window._ytmLastAutoNextTs = nowTs;
                        window._ytmTrackTransitionUntil = nowTs + 1500;
                        try { nextBtn.click(); } catch (e) {}
                    }, 2500);
                });

                v.addEventListener('play', function() {
                    if (!window._ytmAudioFocusPaused) {
                        window._ytmUserIntentPlaying = true;
                    }
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = 0;
                    cancelPendingEndedFallback();
                });
                v.addEventListener('playing', function() {
                    if (!isCallAudioBlocking()) {
                        window._ytmAudioFocusPaused = false;
                        window._ytmUserIntentPlaying = true;
                    }
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = 0;
                    cancelPendingEndedFallback();
                });

                v.addEventListener('loadstart', function() {
                    cancelPendingEndedFallback();
                    if (window._ytmUserIntentPlaying) {
                        window._ytmTrackTransitionUntil = Date.now() + 1500;
                    }
                });
                v.addEventListener('emptied', function() {
                    cancelPendingEndedFallback();
                    if (window._ytmUserIntentPlaying) {
                        window._ytmTrackTransitionUntil = Date.now() + 1500;
                    }
                });

                v.addEventListener('pause', function() {
                    if (window._ytmAudioFocusPaused) return;
                    if (!window._ytmUserIntentPlaying) return;
                    if (isTrackAtEnd(v) || isAdActive() || window._ytmAdSkipping) return;
                    if (Date.now() < (window._ytmTrackTransitionUntil || 0)) return;
                    if (isCallAudioBlocking()) {
                        yieldToExternalAudio();
                        return;
                    }
                    if (checkYouThere()) {
                        return;
                    }
                    if (!window._ytmUnexpectedPauseStart) {
                        window._ytmUnexpectedPauseStart = Date.now();
                    }
                });

                var events = ['loadedmetadata', 'durationchange', 'canplay', 'play', 'playing', 'timeupdate'];
                events.forEach(function(evt) {
                    v.addEventListener(evt, function() {
                        skipAdsFast();
                        if (window._ytmDataSaver && evt === 'loadedmetadata') {
                            var mp = document.getElementById('movie_player');
                            if (mp && typeof mp.setPlaybackQualityRange === 'function') {
                                try {
                                    if (typeof mp.getPlaybackQuality !== 'function' || mp.getPlaybackQuality() !== 'tiny') {
                                        mp.setPlaybackQualityRange('tiny', 'tiny');
                                        mp.setPlaybackQuality('tiny');
                                    }
                                } catch (e) {}
                            }
                        }
                    });
                });
            }

            setupVideoHooks(document.querySelector('video'));
            injectPrevButton();
            dismissPromos();

            if (!window._ytmAdObserver) {
                var obsTarget = document.documentElement || document.body;
                if (obsTarget) {
                    try {
                        var adObs = new MutationObserver(function() {
                            dismissPromos();
                            if (window._ytmAdObsTimer) return;
                            window._ytmAdObsTimer = setTimeout(function() {
                                window._ytmAdObsTimer = null;
                                skipAdsFast();
                                injectPrevButton();
                                checkYouThere();
                                dismissPromos();
                            }, 50);
                        });
                        adObs.observe(obsTarget, {
                            childList: true,
                            subtree: true,
                            attributes: true,
                            attributeFilter: ['class', 'dialog', 'open', 'opened', 'style', 'aria-hidden', 'hidden']
                        });
                        window._ytmAdObserver = adObs;
                    } catch (e) {}
                }
            }

            if (window._ytmBypassInterval) {
                clearInterval(window._ytmBypassInterval);
            }
            window._ytmBypassInterval = setInterval(function() {
                var v = document.querySelector('video');
                setupVideoHooks(v);
                injectPrevButton();
                skipAdsFast();
                checkYouThere();
                dismissPromos();

                var inTrackTransition = !!(window._ytmUserIntentPlaying && Date.now() < (window._ytmTrackTransitionUntil || 0));
                if (window._ytmUserIntentPlaying && !window._ytmAudioFocusPaused && v && v.paused && !isTrackAtEnd(v) && !inTrackTransition && !isAdActive() && !window._ytmAdSkipping) {
                    var nowPause = Date.now();
                    if (!window._ytmUnexpectedPauseStart) {
                        window._ytmUnexpectedPauseStart = nowPause;
                    }
                    var pausedMs = nowPause - window._ytmUnexpectedPauseStart;
                    var ctxStillRunning = !!(window._ytmAudioCtx && window._ytmAudioCtx.state === 'running');
                    if (pausedMs >= 200 && ctxStillRunning && typeof window._ytmAudioCtx.suspend === 'function') {
                        try {
                            var sp = window._ytmAudioCtx.suspend();
                            if (sp && typeof sp.catch === 'function') sp.catch(function() {});
                        } catch (e) {}
                        ctxStillRunning = !!(window._ytmAudioCtx && window._ytmAudioCtx.state === 'running');
                    }
                    if (pausedMs >= 700) {
                        if (isCallAudioBlocking()) {
                            yieldToExternalAudio();
                        } else if (ctxStillRunning && pausedMs < 1100) {
                            // Wait briefly for AudioContext.suspend() to settle before querying external media state.
                        } else {
                            var skipExtMedia = ctxStillRunning;
                            var blockedByExternal = skipExtMedia ? isCallAudioBlocking() : isExternalAudioBlocking();
                            if (blockedByExternal) {
                                yieldToExternalAudio();
                            } else if (!window._ytmLastReviveTime || (nowPause - window._ytmLastReviveTime > 800)) {
                                window._ytmLastReviveTime = nowPause;
                                revivePlayback('watchdog (' + pausedMs + 'ms)', false, skipExtMedia);
                            }
                        }
                    }
                } else if ((v && !v.paused) || isTrackAtEnd(v) || inTrackTransition) {
                    window._ytmUnexpectedPauseStart = 0;
                }

                if (isAdActive() || window._ytmAdSkipping) return;

                try {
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
                            var tElem = playerBar.querySelector('.content-info-wrapper .title, yt-formatted-string.title, .title');
                            if (tElem) sTitle = (tElem.getAttribute('title') || tElem.textContent || '').trim();
                        }
                        if (!sArtist) {
                            var aElem = playerBar.querySelector('.content-info-wrapper .byline, .content-info-wrapper .subtitle, yt-formatted-string.byline, .byline, .subtitle');
                            if (aElem) sArtist = (aElem.getAttribute('title') || aElem.textContent || '').trim();
                        }
                        if (!sArt) {
                            var imgElem = playerBar.querySelector('img.image, #song-image img, .thumbnail-image-wrapper img');
                            if (imgElem && imgElem.src) sArt = imgElem.src;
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
                        var linkElem = playerBar.querySelector('a[href*="watch?v="]');
                        if (linkElem && linkElem.href) {
                            var mLink = linkElem.href.match(/[?&]v=([\w-]{11})/);
                            if (mLink) sVid = mLink[1];
                        }
                    }
                    if (!sVid) {
                        var mUrl = window.location.href.match(/[?&]v=([\w-]{11})/);
                        if (mUrl) sVid = mUrl[1];
                    }
                    if (sVid && sVid !== window._lastReportedVideoId) {
                        window._lastReportedVideoId = sVid;
                        if (window.AndroidBridge && window.AndroidBridge.onVideoId) {
                            window.AndroidBridge.onVideoId(sVid);
                        }
                    }

                    var actualPlaying = !!(v && !v.paused);
                    if (actualPlaying && !window._ytmAudioFocusPaused) {
                        window._ytmUserIntentPlaying = true;
                    }
                    // Invariant protection: Jangan biarkan MediaSession turun ke STATE_PAUSED
                    // saat watchdog sedang memulihkan jeda tak terduga (< 3000ms)
                    var isPlay = actualPlaying || inTrackTransition || (window._ytmUserIntentPlaying && window._ytmUnexpectedPauseStart > 0 && (Date.now() - window._ytmUnexpectedPauseStart < 3000));

                    var durMs = (v && v.duration && isFinite(v.duration)) ? Math.round(v.duration * 1000) : 0;
                    var posMs = (v && v.currentTime && isFinite(v.currentTime)) ? Math.round(v.currentTime * 1000) : 0;
                    var nowMs = Date.now();
                    var expectedPosMs = (window._lastReportedPos || 0) + (window._lastReportedPlay ? (nowMs - (window._lastReportTime || nowMs)) : 0);
                    var isSeekJump = Math.abs(posMs - expectedPosMs) > 3500;
                    var isDurChanged = Math.abs(durMs - (window._lastReportedDur || 0)) > 1500;

                    var lastProgressTime = window._lastProgressReportTime || 0;
                    if ((isPlay && (nowMs - lastProgressTime >= 250)) || isSeekJump) {
                        window._lastProgressReportTime = nowMs;
                        if (window.AndroidBridge && window.AndroidBridge.onPlaybackProgress) {
                            window.AndroidBridge.onPlaybackProgress(posMs, durMs);
                        }
                    }

                    if (sTitle && (
                        sTitle !== window._lastReportedTitle ||
                        sArtist !== window._lastReportedArtist ||
                        isPlay !== window._lastReportedPlay ||
                        sArt !== window._lastReportedArt ||
                        isDurChanged ||
                        isSeekJump
                    )) {
                        window._lastReportedTitle = sTitle;
                        window._lastReportedArtist = sArtist;
                        window._lastReportedPlay = isPlay;
                        window._lastReportedArt = sArt;
                        window._lastReportedDur = durMs;
                        window._lastReportedPos = posMs;
                        window._lastReportTime = nowMs;
                        if (window.AndroidBridge && window.AndroidBridge.onSongState) {
                            window.AndroidBridge.onSongState(sTitle, sArtist, isPlay, durMs, posMs, sArt);
                        }
                    }
                } catch (e) {}
            }, 100);
            })();
        """.trimIndent()
        }
    }
}
