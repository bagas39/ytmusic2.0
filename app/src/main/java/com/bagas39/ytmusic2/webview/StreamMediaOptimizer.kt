package com.bagas39.ytmusic2.webview

import android.webkit.WebView
import com.bagas39.ytmusic2.player.AudioQuality

class StreamMediaOptimizer(private val webView: WebView) {

    var isDataSaverEnabled: Boolean = false
        private set

    var audioQuality: AudioQuality = AudioQuality.AUTO
        private set

    private var isWindowFocused: Boolean = true

    fun setDataSaverEnabled(enabled: Boolean) {
        isDataSaverEnabled = enabled
        applyOptimizerState()
    }

    fun setAudioQuality(quality: AudioQuality, applyImmediately: Boolean = false) {
        audioQuality = quality
        applyOptimizerState(reloadCurrentStream = applyImmediately)
    }

    fun setWindowFocused(focused: Boolean) {
        isWindowFocused = focused
        val focusedLiteral = if (focused) "true" else "false"
        webView.evaluateJavascript(
            """
            (function() {
                window._ytmWindowFocused = $focusedLiteral;
                if (window._ytmSyncVisualizerDom) {
                    window._ytmSyncVisualizerDom();
                }
            })();
            """.trimIndent(),
            null
        )
    }

    fun injectOptimizerScript() {
        applyOptimizerState()
    }

    private fun applyOptimizerState(reloadCurrentStream: Boolean = false) {
        webView.evaluateJavascript(
            buildOptimizerScript(
                isDataSaverEnabled = isDataSaverEnabled,
                isWindowFocused = isWindowFocused,
                audioQuality = audioQuality,
                reloadCurrentStream = reloadCurrentStream
            ),
            null
        )
    }

    companion object {
        internal fun buildOptimizerScript(
            isDataSaverEnabled: Boolean,
            isWindowFocused: Boolean,
            audioQuality: AudioQuality,
            reloadCurrentStream: Boolean = false
        ): String {
            val quotedQualityName = quoteJsString(audioQuality.name)
            val quotedQualityDisplay = quoteJsString(audioQuality.displayName.uppercase())
            val enabledLiteral = if (isDataSaverEnabled) "true" else "false"
            val focusedLiteral = if (isWindowFocused) "true" else "false"
            val reloadLiteral = if (reloadCurrentStream) "true" else "false"

            return """
            (function() {
                window._ytmDataSaver = $enabledLiteral;
                window._ytmWindowFocused = $focusedLiteral;
                window._ytmAudioQuality = $quotedQualityName;
                window._ytmAudioQualityDisplay = $quotedQualityDisplay;

                var styleId = 'ytm-stream-optimizer-style';
                function ensureStyle() {
                    var s = document.getElementById(styleId);
                    if (!s) {
                        s = document.createElement('style');
                        s.id = styleId;
                        s.textContent =
                            'ytmusic-player-page ytmusic-player,' +
                            'ytmusic-player-page #song-media-window,' +
                            'ytmusic-player-page #song-video,' +
                            'ytmusic-player-page #player,' +
                            'ytmusic-player-page #movie_player,' +
                            'ytmusic-player-page .html5-video-player,' +
                            'ytmusic-player-page .player-wrapper {' +
                            '  background: transparent !important;' +
                            '  background-color: transparent !important;' +
                            '  box-shadow: none !important;' +
                            '}' +
                            '#ytm-visualizer-overlay {' +
                            '  position: absolute;' +
                            '  top: 0;' +
                            '  right: 0;' +
                            '  bottom: 0;' +
                            '  left: 0;' +
                            '  width: 100%;' +
                            '  height: 100%;' +
                            '  display: none;' +
                            '  flex-direction: column;' +
                            '  align-items: center;' +
                            '  justify-content: center;' +
                            '  background: transparent;' +
                            '  z-index: 20;' +
                            '  pointer-events: none !important;' +
                            '  user-select: none;' +
                            '  box-sizing: border-box;' +
                            '}' +
                            'ytmusic-app-layout:not([player-page-open]):not([player-ui-state="PLAYER_PAGE_OPEN"]) #ytm-visualizer-overlay,' +
                            'ytmusic-app-layout[player-ui-state="INACTIVE"] #ytm-visualizer-overlay,' +
                            'ytmusic-player-page:not([player-page-open]) #ytm-visualizer-overlay {' +
                            '  display: none !important;' +
                            '  visibility: hidden !important;' +
                            '  pointer-events: none !important;' +
                            '}' +
                            'ytmusic-app-layout[player-page-open] ytmusic-player-page[player-page-open] #ytm-visualizer-overlay,' +
                            'ytmusic-app-layout[player-ui-state="PLAYER_PAGE_OPEN"] ytmusic-player-page[player-page-open] #ytm-visualizer-overlay {' +
                            '  visibility: visible !important;' +
                            '}' +
                            '.ytm-viz-bars {' +
                            '  display: flex;' +
                            '  align-items: center;' +
                            '  justify-content: center;' +
                            '  height: 64px;' +
                            '  margin-bottom: 18px;' +
                            '}' +
                            '.ytm-viz-bar {' +
                            '  width: 3px;' +
                            '  margin: 0 2.5px;' +
                            '  height: var(--bar-peak, 32px);' +
                            '  background-color: rgba(255, 255, 255, 0.88);' +
                            '  border-radius: 99px;' +
                            '  box-shadow: none;' +
                            '  transform: scaleY(0.08);' +
                            '  transform-origin: center;' +
                            '  will-change: transform, opacity;' +
                            '  transition: transform 0.25s ease, opacity 0.25s ease;' +
                            '}' +
                            '#ytm-visualizer-overlay.is-playing .ytm-viz-bar {' +
                            '  background-color: rgba(255, 240, 243, 0.92);' +
                            '  box-shadow: 0 0 6px rgba(255, 77, 109, 0.72), 0 0 12px rgba(212, 0, 42, 0.45);' +
                            '  transition: none !important;' +
                            '  animation: ytmSpectrum 0.85s cubic-bezier(0.4, 0, 0.2, 1) infinite alternate;' +
                            '}' +
                            '#ytm-visualizer-overlay.is-paused .ytm-viz-bar {' +
                            '  transform: scaleY(0.08) !important;' +
                            '  opacity: 0.28;' +
                            '  box-shadow: none !important;' +
                            '  animation: none !important;' +
                            '}' +
                            '.ytm-viz-meta {' +
                            '  font-family: Roboto, -apple-system, BlinkMacSystemFont, sans-serif;' +
                            '  font-size: 10px;' +
                            '  font-weight: 500;' +
                            '  letter-spacing: 1.5px;' +
                            '  text-transform: uppercase;' +
                            '  color: rgba(255, 255, 255, 0.42);' +
                            '  text-align: center;' +
                            '}' +
                            '@keyframes ytmSpectrum {' +
                            '  0% { transform: scaleY(0.1); opacity: 0.4; }' +
                            '  50% { transform: scaleY(0.55); opacity: 0.72; }' +
                            '  100% { transform: scaleY(1.0); opacity: 0.9; }' +
                            '}';
                        (document.head || document.documentElement).appendChild(s);
                    }
                }

                function clearRestoredBackgrounds() {
                    var cleared = document.querySelectorAll('[data-ytm-bg-cleared="1"]');
                    for (var i = 0; i < cleared.length; i++) {
                        cleared[i].style.removeProperty('background');
                        cleared[i].style.removeProperty('background-color');
                        cleared[i].style.removeProperty('box-shadow');
                        cleared[i].removeAttribute('data-ytm-bg-cleared');
                    }
                }

                function isAncestryVisible(el) {
                    var cur = el;
                    while (cur && cur !== document.body && cur !== document.documentElement) {
                        var st = window.getComputedStyle(cur);
                        if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) < 0.1) {
                            return false;
                        }
                        cur = cur.parentElement;
                    }
                    return true;
                }

                function buildOverlayElement() {
                    var overlay = document.createElement('div');
                    overlay.id = 'ytm-visualizer-overlay';
                    overlay.className = 'is-paused';

                    var bars = document.createElement('div');
                    bars.className = 'ytm-viz-bars';
                    var peaks = ['12px', '18px', '26px', '16px', '34px', '44px', '28px', '52px', '36px', '58px', '38px', '50px', '30px', '42px', '24px', '32px', '20px', '14px', '10px'];
                    var delays = ['-0.15s', '-0.55s', '-0.3s', '-0.75s', '-0.1s', '-0.45s', '-0.85s', '-0.25s', '-0.65s', '-0.05s', '-0.5s', '-0.2s', '-0.7s', '-0.35s', '-0.8s', '-0.4s', '-0.6s', '-0.22s', '-0.48s'];
                    var durations = ['0.78s', '0.92s', '0.7s', '1.05s', '0.84s', '0.74s', '0.98s', '0.68s', '0.88s', '0.76s', '0.94s', '0.72s', '1.02s', '0.8s', '0.9s', '0.75s', '0.96s', '0.82s', '0.86s'];

                    for (var i = 0; i < peaks.length; i++) {
                        var b = document.createElement('div');
                        b.className = 'ytm-viz-bar';
                        b.style.setProperty('--bar-peak', peaks[i]);
                        b.style.animationDelay = delays[i];
                        b.style.animationDuration = durations[i];
                        bars.appendChild(b);
                    }
                    overlay.appendChild(bars);

                    var meta = document.createElement('div');
                    meta.className = 'ytm-viz-meta';
                    meta.id = 'ytm-viz-meta-text';
                    meta.textContent = 'MODE AUDIO SAJA  ·  AUDIO ' + (window._ytmAudioQualityDisplay || 'OTOMATIS');
                    overlay.appendChild(meta);

                    return overlay;
                }

                function ensureVisualizerObservers() {
                    if (!window._ytmVizObsLayout) {
                        var targetLayout = document.querySelector('ytmusic-app-layout');
                        if (targetLayout && typeof MutationObserver === 'function') {
                            try {
                                var layoutObs = new MutationObserver(function() {
                                    if (window._ytmSyncVisualizerDom) {
                                        window._ytmSyncVisualizerDom();
                                    }
                                });
                                layoutObs.observe(targetLayout, { attributes: true, attributeFilter: ['player-page-open', 'player-ui-state'] });
                                window._ytmVizObsLayout = true;
                            } catch (e) {}
                        }
                    }
                    if (!window._ytmVizObsPage) {
                        var targetPage = document.querySelector('ytmusic-player-page');
                        if (targetPage && typeof MutationObserver === 'function') {
                            try {
                                var pageObs = new MutationObserver(function() {
                                    if (window._ytmSyncVisualizerDom) {
                                        window._ytmSyncVisualizerDom();
                                    }
                                });
                                pageObs.observe(targetPage, { attributes: true, attributeFilter: ['player-page-open', 'player-page-ui-state', 'video-mode'] });
                                window._ytmVizObsPage = true;
                            } catch (e) {}
                        }
                    }
                }

                function syncVisualizerDom() {
                    ensureVisualizerObservers();
                    var existing = document.getElementById('ytm-visualizer-overlay');
                    if (!window._ytmDataSaver) {
                        if (existing && existing.parentNode) {
                            existing.parentNode.removeChild(existing);
                        }
                        clearRestoredBackgrounds();
                        var s = document.getElementById(styleId);
                        if (s && s.parentNode) {
                            s.parentNode.removeChild(s);
                        }
                        return;
                    }

                    var layout = document.querySelector('ytmusic-app-layout');
                    var playerPage = document.querySelector('ytmusic-player-page');
                    var isPageOpen = !!((layout && (layout.hasAttribute('player-page-open') || layout.getAttribute('player-ui-state') === 'PLAYER_PAGE_OPEN')) ||
                                        (playerPage && playerPage.hasAttribute('player-page-open')));

                    // Hide visualizer overlay outside the full player view.
                    if (!isPageOpen) {
                        if (existing) {
                            existing.style.display = 'none';
                        }
                        return;
                    }

                    if (window._ytmWindowFocused === false) {
                        if (existing && existing.className !== 'is-paused') {
                            existing.className = 'is-paused';
                        }
                        return;
                    }

                    var v = (playerPage ? playerPage.querySelector('video') : null) || document.querySelector('video');
                    var hasActiveMedia = !!(v && (v.currentSrc || v.src) && v.readyState >= 1 && !v.error);
                    var songVideo = playerPage ? playerPage.querySelector('#song-video') : null;
                    if (!playerPage || !songVideo || !hasActiveMedia) {
                        if (existing) existing.style.display = 'none';
                        return;
                    }

                    var svStyle = window.getComputedStyle(songVideo);
                    var svRect = songVideo.getBoundingClientRect();
                    if (svStyle.display === 'none' || svStyle.visibility === 'hidden' || svRect.width < 40 || svRect.height < 40) {
                        if (existing) existing.style.display = 'none';
                        return;
                    }

                    if (existing && existing.parentElement && (document.body && document.body.contains(existing.parentElement)) && existing.style.display !== 'none') {
                        if (!isAncestryVisible(existing.parentElement)) {
                            existing.style.display = 'none';
                            return;
                        }
                        var hostRectNow = existing.parentElement.getBoundingClientRect();
                        if (hostRectNow.width < 80 || hostRectNow.height < 80 || hostRectNow.top < -20 || hostRectNow.bottom > window.innerHeight + 20) {
                            existing.style.display = 'none';
                            return;
                        }
                        var cxNow = hostRectNow.left + hostRectNow.width / 2;
                        var cyNow = hostRectNow.top + hostRectNow.height / 2;
                        var topElNow = (typeof document.elementFromPoint === 'function') ? document.elementFromPoint(cxNow, cyNow) : null;
                        if (!topElNow || !playerPage.contains(topElNow)) {
                            existing.style.display = 'none';
                            return;
                        }
                        var isPlaying = !!(v && !v.paused && !v.ended);
                        var targetClass = isPlaying ? 'is-playing' : 'is-paused';
                        if (existing.className !== targetClass) {
                            existing.className = targetClass;
                        }
                        var metaEl = document.getElementById('ytm-viz-meta-text');
                        var expectedMeta = 'MODE AUDIO SAJA  ·  AUDIO ' + (window._ytmAudioQualityDisplay || 'OTOMATIS');
                        if (metaEl && metaEl.textContent !== expectedMeta) {
                            metaEl.textContent = expectedMeta;
                        }
                        return;
                    }

                    var pageRect = playerPage.getBoundingClientRect();
                    var host = songVideo.parentElement;
                    var cur = songVideo;
                    while (cur && cur !== playerPage && cur !== document.body) {
                        var r = cur.getBoundingClientRect();
                        if (r.height > 0 && r.height < pageRect.height * 0.82) {
                            if (!cur.hasAttribute('data-ytm-bg-cleared')) {
                                cur.style.setProperty('background', 'transparent', 'important');
                                cur.style.setProperty('background-color', 'transparent', 'important');
                                cur.style.setProperty('box-shadow', 'none', 'important');
                                cur.setAttribute('data-ytm-bg-cleared', '1');
                            }
                            if (cur !== songVideo) {
                                host = cur;
                            }
                        } else {
                            break;
                        }
                        cur = cur.parentElement;
                    }

                    if (!host || !isAncestryVisible(host)) {
                        if (existing) existing.style.display = 'none';
                        return;
                    }

                    var hostRect = host.getBoundingClientRect();
                    if (hostRect.width < 80 || hostRect.height < 80 || hostRect.top < -20 || hostRect.bottom > window.innerHeight + 20) {
                        if (existing) existing.style.display = 'none';
                        return;
                    }

                    var cx = hostRect.left + hostRect.width / 2;
                    var cy = hostRect.top + hostRect.height / 2;
                    var topEl = (typeof document.elementFromPoint === 'function') ? document.elementFromPoint(cx, cy) : null;
                    if (!topEl || !playerPage.contains(topEl)) {
                        if (existing) existing.style.display = 'none';
                        return;
                    }

                    ensureStyle();

                    if (window.getComputedStyle(host).position === 'static') {
                        host.style.position = 'relative';
                    }

                    if (!existing) {
                        existing = buildOverlayElement();
                        host.appendChild(existing);
                    } else if (existing.parentElement !== host) {
                        host.appendChild(existing);
                    }

                    existing.style.display = 'flex';

                    var metaEl = document.getElementById('ytm-viz-meta-text');
                    var expectedMeta = 'MODE AUDIO SAJA  ·  AUDIO ' + (window._ytmAudioQualityDisplay || 'OTOMATIS');
                    if (metaEl && metaEl.textContent !== expectedMeta) {
                        metaEl.textContent = expectedMeta;
                    }

                    var isPlaying = !!(v && !v.paused && !v.ended);
                    var targetClass = isPlaying ? 'is-playing' : 'is-paused';
                    if (existing.className !== targetClass) {
                        existing.className = targetClass;
                    }

                    if (v && !v._hasVizListeners) {
                        v._hasVizListeners = true;
                        var triggerSync = function() {
                            if (window._ytmSyncVisualizerDom) window._ytmSyncVisualizerDom();
                        };
                        v.addEventListener('play', triggerSync);
                        v.addEventListener('pause', triggerSync);
                        v.addEventListener('ended', triggerSync);
                        v.addEventListener('emptied', triggerSync);
                    }
                }

                window._ytmSyncVisualizerDom = syncVisualizerDom;
                ensureVisualizerObservers();
                syncVisualizerDom();

                if (!window._hasVisualizerSyncInterval) {
                    window._hasVisualizerSyncInterval = true;
                    setInterval(function() {
                        try {
                            if (window._ytmSyncVisualizerDom) {
                                window._ytmSyncVisualizerDom();
                            }
                        } catch (e) {}
                    }, 1500);
                }

                function isDrcFormat(f) {
                    if (!f) return false;
                    return !!(
                        f.isDrc ||
                        (f.audioTrack && f.audioTrack.id && /drc/i.test(f.audioTrack.id)) ||
                        (f.xtags && /drc=1/i.test(f.xtags))
                    );
                }

                function isOpusFormat(f) {
                    if (!f) return false;
                    return !!(
                        f.itag === 249 ||
                        f.itag === 250 ||
                        f.itag === 251 ||
                        f.itag === 774 ||
                        (f.mimeType && f.mimeType.toLowerCase().indexOf('opus') !== -1)
                    );
                }

                function getFormatBitrate(f) {
                    var raw = f && (f.averageBitrate || f.bitrate);
                    var n = Number(raw);
                    return (isFinite(n) && n > 0) ? n : 0;
                }

                function selectAudioFormatsForQuality(audioFormats, targetQ) {
                    if (!Array.isArray(audioFormats) || audioFormats.length === 0 || targetQ === 'AUTO') {
                        return audioFormats;
                    }

                    var pool = audioFormats;
                    if (typeof MediaSource !== 'undefined' && typeof MediaSource.isTypeSupported === 'function') {
                        var supported = pool.filter(function(f) {
                            try {
                                return !f.mimeType || MediaSource.isTypeSupported(f.mimeType);
                            } catch (e) {
                                return true;
                            }
                        });
                        if (supported.length > 0) {
                            pool = supported;
                        }
                    }

                    var defaultTracks = pool.filter(function(f) {
                        return f.audioTrack && f.audioTrack.audioIsDefault === true;
                    });
                    if (defaultTracks.length > 0) {
                        pool = defaultTracks;
                    } else {
                        var nonDubbed = pool.filter(function(f) {
                            return !(f.audioTrack && f.audioTrack.isAutoDubbed);
                        });
                        if (nonDubbed.length > 0) {
                            pool = nonDubbed;
                        }
                    }

                    var nonDrc = pool.filter(function(f) { return !isDrcFormat(f); });
                    if (nonDrc.length > 0) {
                        pool = nonDrc;
                    }

                    var stereoPool = pool.filter(function(f) {
                        return !f.audioChannels || Number(f.audioChannels) <= 2;
                    });
                    if (stereoPool.length > 0) {
                        pool = stereoPool;
                    }

                    var winner = null;
                    if (targetQ === 'HIGH') {
                        var ultraOrHigh = pool.filter(function(f) {
                            return f.itag === 774 || f.itag === 141 || getFormatBitrate(f) >= 200000;
                        });
                        if (ultraOrHigh.length > 0) {
                            ultraOrHigh.sort(function(a, b) {
                                var diff = getFormatBitrate(b) - getFormatBitrate(a);
                                if (diff !== 0) return diff;
                                return (isOpusFormat(b) ? 1 : 0) - (isOpusFormat(a) ? 1 : 0);
                            });
                            winner = ultraOrHigh[0];
                        } else {
                            var opusPool = pool.filter(isOpusFormat);
                            var highCandidates = opusPool.length > 0 ? opusPool : pool.slice();
                            highCandidates.sort(function(a, b) { return getFormatBitrate(b) - getFormatBitrate(a); });
                            winner = highCandidates[0];
                        }
                    } else if (targetQ === 'NORMAL') {
                        var midCandidates = pool.filter(function(f) {
                            var br = getFormatBitrate(f);
                            return br >= 85000 && br <= 150000;
                        });
                        var normalCandidates = midCandidates.length > 0 ? midCandidates.slice() : pool.slice();
                        var aac140 = null;
                        var hasHigherOpus = false;
                        for (var i = 0; i < normalCandidates.length; i++) {
                            if (normalCandidates[i].itag === 140) aac140 = normalCandidates[i];
                            if (normalCandidates[i].itag === 251) hasHigherOpus = true;
                        }
                        if (aac140 && hasHigherOpus) {
                            winner = aac140;
                        } else {
                            normalCandidates.sort(function(a, b) {
                                return Math.abs(getFormatBitrate(a) - 128000) - Math.abs(getFormatBitrate(b) - 128000);
                            });
                            winner = normalCandidates[0];
                        }
                    } else if (targetQ === 'LOW') {
                        var lowCandidates = pool.filter(function(f) {
                            var br = getFormatBitrate(f);
                            return br > 0 && br <= 85000;
                        });
                        var lowPool = lowCandidates.length > 0 ? lowCandidates.slice() : pool.slice();
                        var lowOpus = lowPool.filter(isOpusFormat);
                        var rankedLow = lowOpus.length > 0 ? lowOpus : lowPool;
                        rankedLow.sort(function(a, b) {
                            var ba = getFormatBitrate(a) || 999999999;
                            var bb = getFormatBitrate(b) || 999999999;
                            return ba - bb;
                        });
                        winner = rankedLow[0];
                    }

                    return winner ? [winner] : audioFormats;
                }

                function applyQualityToPlayerResponse(data, targetQ) {
                    if (!data || !data.streamingData || !Array.isArray(data.streamingData.adaptiveFormats) || targetQ === 'AUTO') {
                        return false;
                    }
                    var formats = data.streamingData.adaptiveFormats;
                    var audioFormats = formats.filter(function(f) {
                        return f && f.mimeType && f.mimeType.indexOf('audio/') === 0;
                    });
                    var videoFormats = formats.filter(function(f) {
                        return !f || !f.mimeType || f.mimeType.indexOf('audio/') !== 0;
                    });
                    if (audioFormats.length === 0) return false;
                    var selectedAudio = selectAudioFormatsForQuality(audioFormats, targetQ);
                    if (!selectedAudio || selectedAudio.length === 0) return false;
                    data.streamingData.adaptiveFormats = selectedAudio.concat(videoFormats);
                    return true;
                }
                window._ytmApplyAudioQualityToResponse = applyQualityToPlayerResponse;

                try {
                    var initResp = window.ytInitialPlayerResponse;
                    if (initResp && initResp.streamingData && Array.isArray(initResp.streamingData.adaptiveFormats)) {
                        if (!initResp._ytmOrigAdaptiveFormats) {
                            initResp._ytmOrigAdaptiveFormats = initResp.streamingData.adaptiveFormats.slice();
                        }
                        var curTargetQ = window._ytmAudioQuality || 'AUTO';
                        initResp.streamingData.adaptiveFormats = initResp._ytmOrigAdaptiveFormats.slice();
                        if (curTargetQ !== 'AUTO') {
                            applyQualityToPlayerResponse(initResp, curTargetQ);
                        }
                    }
                } catch (e) {}

                if (!window._hasQualityFetchInterceptor && typeof window.fetch === 'function') {
                    window._hasQualityFetchInterceptor = true;
                    var origFetch = window.fetch;
                    window.fetch = function() {
                        var args = arguments;
                        var url = args[0];
                        var urlStr = (typeof url === 'string') ? url : (url && url.url ? url.url : '');
                        return origFetch.apply(this, args).then(function(response) {
                            try {
                                if (response && response.ok && urlStr.indexOf('/youtubei/v1/player') !== -1) {
                                    var targetQ = window._ytmAudioQuality || 'AUTO';
                                    if (targetQ !== 'AUTO') {
                                        var clone = response.clone();
                                        return clone.json().then(function(data) {
                                            try {
                                                if (typeof window._ytmApplyAudioQualityToResponse === 'function' &&
                                                    window._ytmApplyAudioQualityToResponse(data, targetQ)) {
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
                                }
                            } catch (e) {}
                            return response;
                        });
                    };
                }

                function getPlayerVideoId(mp) {
                    var vid = '';
                    if (mp && typeof mp.getVideoData === 'function') {
                        var vd = mp.getVideoData();
                        if (vd && vd.video_id) vid = String(vd.video_id).trim();
                    }
                    if (!vid) {
                        var mUrl = window.location.href.match(/[?&]v=([\w-]{11})/);
                        if (mUrl) vid = mUrl[1];
                    }
                    return vid;
                }

                function reloadCurrentTrackStream() {
                    try {
                        var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                        var v = document.querySelector('video');
                        if (!mp || !v) return;
                        var isAdDom = !!(
                            document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay') ||
                            (mp.classList && (mp.classList.contains('ad-showing') || mp.classList.contains('ad-interrupting')))
                        );
                        if (window._ytmAdSkipping || isAdDom) return;
                        if (!isFinite(v.duration) || v.duration <= 0) return;

                        var vid = getPlayerVideoId(mp);
                        if (!vid) return;

                        var resumePos = (isFinite(v.currentTime) && v.currentTime > 0) ? Math.max(0, Math.round(v.currentTime * 10) / 10) : 0;
                        if (v.duration - resumePos < 2.0) return;
                        var wasPlaying = !v.paused && !v.ended;
                        var canReload = wasPlaying ? (typeof mp.loadVideoById === 'function') : (typeof mp.cueVideoById === 'function');
                        if (!canReload) return;

                        if (typeof window._ytmCancelEndedFallback === 'function') {
                            window._ytmCancelEndedFallback();
                        }

                        if (resumePos > 1) {
                            window._ytmPendingQualityResume = {
                                vid: vid,
                                pos: resumePos,
                                sawReload: false,
                                expiresAt: Date.now() + (wasPlaying ? 15000 : 600000)
                            };
                            if (!v._hasQualityResumeHook) {
                                v._hasQualityResumeHook = true;
                                var restoreQualityPos = function() {
                                    var pending = window._ytmPendingQualityResume;
                                    if (!pending) return;
                                    if (Date.now() > pending.expiresAt) {
                                        window._ytmPendingQualityResume = null;
                                        return;
                                    }
                                    var activeMp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                                    var curVid = getPlayerVideoId(activeMp);
                                    if (curVid && curVid !== pending.vid) {
                                        window._ytmPendingQualityResume = null;
                                        return;
                                    }
                                    if (!pending.sawReload) return;
                                    if (isFinite(v.duration) && v.duration > pending.pos && v.currentTime < 1.0) {
                                        window._ytmQualityRestoring = true;
                                        try {
                                            v.currentTime = pending.pos;
                                            window._ytmPendingQualityResume = null;
                                        } catch (e) {
                                        } finally {
                                            window._ytmQualityRestoring = false;
                                        }
                                    } else if (v.currentTime >= pending.pos - 1.5) {
                                        window._ytmPendingQualityResume = null;
                                    }
                                };
                                ['emptied', 'loadstart'].forEach(function(evt) {
                                    v.addEventListener(evt, function() {
                                        if (window._ytmPendingQualityResume) {
                                            window._ytmPendingQualityResume.sawReload = true;
                                        }
                                    });
                                });
                                v.addEventListener('seeking', function() {
                                    if (!window._ytmQualityRestoring && window._ytmPendingQualityResume && window._ytmPendingQualityResume.sawReload) {
                                        window._ytmPendingQualityResume = null;
                                    }
                                });
                                ['loadedmetadata', 'canplay', 'playing'].forEach(function(evt) {
                                    v.addEventListener(evt, restoreQualityPos);
                                });
                            }
                        } else {
                            window._ytmPendingQualityResume = null;
                        }

                        if (wasPlaying) {
                            window._ytmUserIntentPlaying = true;
                            window._ytmUnexpectedPauseStart = 0;
                            window._ytmTrackTransitionUntil = Date.now() + 2500;
                            mp.loadVideoById({ videoId: vid, startSeconds: resumePos });
                        } else {
                            mp.cueVideoById({ videoId: vid, startSeconds: resumePos });
                        }
                    } catch (e) {
                        window._ytmPendingQualityResume = null;
                    }
                }

                if ($reloadLiteral) {
                    reloadCurrentTrackStream();
                }
            })();
        """.trimIndent()
        }

        private fun quoteJsString(value: String): String {
            val escaped = value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
            return "\"$escaped\""
        }
    }
}
