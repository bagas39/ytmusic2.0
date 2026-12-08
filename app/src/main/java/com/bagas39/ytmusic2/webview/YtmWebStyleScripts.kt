package com.bagas39.ytmusic2.webview

/**
 * Injects Chromium 51 compatible CSS stylesheets for selection lock, ad/promo hiding,
 * mobile mini-player layering, and Audio-Only video suppression.
 */
internal object YtmWebStyleScripts {

    fun buildStyleInjectionJs(isDataSaverEnabled: Boolean): String {
        return """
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
        """.trimIndent()
    }
}
