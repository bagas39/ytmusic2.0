package com.bagas39.ytmusic2.webview

/**
 * Generates ES5 DOM logic to dismiss YouTube Music upsell/app-promo dialogs
 * without disturbing "Are you still there?" prompts or artist subscription modals.
 */
internal object YtmPromoDismissalScript {

    fun buildJs(): String {
        return """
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
        """.trimIndent()
    }
}
