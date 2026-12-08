package com.bagas39.ytmusic2.webview

import com.bagas39.ytmusic2.audiofx.AudioFxManager
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.player.AudioQuality
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewJsBehavioralTest {

    @Test
    fun allWebViewAndAudioFxScriptsPassDomVmAndEs5RegressionSuite() {
        val scriptFile = resolveTestScript()
        val payloadJson = buildString {
            append('{')
            appendJsonField("bypassJs", YtmWebManager.buildBypassScript(isDataSaverEnabled = true))
            append(',')
            appendJsonField(
                "optimizerJs",
                StreamMediaOptimizer.buildOptimizerScript(
                    isDataSaverEnabled = true,
                    isWindowFocused = true,
                    audioQuality = AudioQuality.LOW,
                    reloadCurrentStream = true
                )
            )
            append(',')
            appendJsonField(
                "optimizerNoReloadJs",
                StreamMediaOptimizer.buildOptimizerScript(
                    isDataSaverEnabled = true,
                    isWindowFocused = true,
                    audioQuality = AudioQuality.LOW,
                    reloadCurrentStream = false
                )
            )
            append(',')
            appendJsonField("observerJs", AdSkipObserver.buildObserverScript())
            append(',')
            appendJsonField(
                "audioFxJs",
                AudioFxManager.buildWebAudioFxScript(
                    AudioFxState(
                        bassBoostStrength = 300,
                        volumeNormalizerEnabled = true
                    )
                )
            )
            append(',')
            appendJsonField(
                "offlineErrorHtml",
                YtmWebManager.buildOfflineErrorHtml("ERR_INTERNET_DISCONNECTED")
            )
            append('}')
        }

        val tempPayload = Files.createTempFile("ytm-webview-js-", ".json").toFile()
        try {
            tempPayload.writeText(payloadJson, Charsets.UTF_8)
            val process = ProcessBuilder("node", scriptFile.absolutePath, tempPayload.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val exitCode = process.waitFor()
            assertEquals("Node JS regression suite failed (exit=$exitCode):\n$output", 0, exitCode)
            assertTrue("Expected pass marker in output:\n$output", output.contains("ALL_WEBVIEW_JS_SCENARIOS_PASSED"))
        } finally {
            tempPayload.delete()
        }
    }

    private fun resolveTestScript(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(cwd, "scripts/test-webview-js.js"),
            File(cwd.parentFile, "scripts/test-webview-js.js")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate scripts/test-webview-js.js from ${cwd.absolutePath}")
    }

    private fun StringBuilder.appendJsonField(name: String, value: String) {
        append('"').append(escapeJson(name)).append("\":\"")
        append(escapeJson(value)).append('"')
    }

    private fun escapeJson(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }
}
