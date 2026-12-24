package com.bagas39.ytmusic2.webview

/**
 * Provides the ES5 background playback watchdog, Audio Focus yield state machine,
 * mini-player Previous button injection, video lifecycle hooks, and state reporting loop.
 */
internal object YtmPlaybackWatchdogScript {

    fun buildPreludeJs(): String {
        return """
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
            window._ytmHybridQueueActive = (typeof window._ytmHybridQueueActive === 'boolean') ? window._ytmHybridQueueActive : false;
            window._ytmHybridSuppressOnline = (typeof window._ytmHybridSuppressOnline === 'boolean') ? window._ytmHybridSuppressOnline : false;
            window._ytmLastHybridEndedVid = window._ytmLastHybridEndedVid || '';
            window._ytmLastHybridEndedTs = window._ytmLastHybridEndedTs || 0;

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
        """.trimIndent()
    }

    fun buildTrackHelpersJs(): String {
        return """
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
        """.trimIndent()
    }

    fun buildRuntimeJs(): String {
        return """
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

                    if (window._ytmHybridQueueActive === true) {
                        var hybridEndedVid = getActiveVideoId();
                        var hybridNow = Date.now();
                        window._ytmUserIntentPlaying = false;
                        window._ytmTrackTransitionUntil = 0;
                        window._ytmHybridSuppressOnline = true;
                        if (window._ytmReviveTimer200) {
                            clearTimeout(window._ytmReviveTimer200);
                            window._ytmReviveTimer200 = null;
                        }
                        if (window._ytmReviveTimer600) {
                            clearTimeout(window._ytmReviveTimer600);
                            window._ytmReviveTimer600 = null;
                        }
                        try { v.pause(); } catch (e) {}
                        if (hybridEndedVid !== window._ytmLastHybridEndedVid || (hybridNow - (window._ytmLastHybridEndedTs || 0) >= 2000)) {
                            window._ytmLastHybridEndedVid = hybridEndedVid;
                            window._ytmLastHybridEndedTs = hybridNow;
                            try {
                                if (window.AndroidBridge && typeof window.AndroidBridge.onOnlineTrackEnded === 'function') {
                                    window.AndroidBridge.onOnlineTrackEnded(hybridEndedVid);
                                }
                            } catch (e) {}
                        }
                        return;
                    }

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
                    if (window._ytmHybridQueueActive === true && window._ytmHybridSuppressOnline === true) {
                        window._ytmUserIntentPlaying = false;
                        window._ytmTrackTransitionUntil = 0;
                        try { v.pause(); } catch (e) {}
                        return;
                    }
                    if (!window._ytmAudioFocusPaused) {
                        window._ytmUserIntentPlaying = true;
                    }
                    window._ytmUnexpectedPauseStart = 0;
                    window._ytmTrackTransitionUntil = 0;
                    cancelPendingEndedFallback();
                });
                v.addEventListener('playing', function() {
                    if (window._ytmHybridQueueActive === true && window._ytmHybridSuppressOnline === true) {
                        window._ytmUserIntentPlaying = false;
                        window._ytmTrackTransitionUntil = 0;
                        try { v.pause(); } catch (e) {}
                        return;
                    }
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

                if (window._ytmHybridQueueActive === true && window._ytmHybridSuppressOnline === true) {
                    window._ytmUserIntentPlaying = false;
                    window._ytmTrackTransitionUntil = 0;
                    if (v && !v.paused) {
                        try { v.pause(); } catch (e) {}
                    }
                    return;
                }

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
        """.trimIndent()
    }
}
