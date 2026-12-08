package com.bagas39.ytmusic2.webview

/**
 * Generates the dark-themed offline HTML fallback page shown when KeepAliveWebView
 * encounters a main-frame connectivity error.
 */
internal object YtmOfflineErrorPage {

    fun buildHtml(errorDetail: String = ""): String {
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
}
