package com.bagas39.ytmusic2.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

internal fun Context.isAndroidTvDevice(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvUiMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    @Suppress("DEPRECATION")
    val hasTvFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
    val noTouchscreen = !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    return isTvUiMode || hasTvFeature || noTouchscreen
}

val LocalIsAndroidTv = staticCompositionLocalOf<Boolean?> { null }

@Composable
internal fun rememberIsAndroidTv(): Boolean {
    val provided = LocalIsAndroidTv.current
    if (provided != null) return provided
    val context = LocalContext.current
    return remember(context) { context.isAndroidTvDevice() }
}

private val YtmDarkColorScheme = darkColorScheme(
    primary = YtmPalette.CrimsonPrimary,
    onPrimary = Color.White,
    surface = YtmPalette.ObsidianBg,
    onSurface = YtmPalette.TextPrimary,
    secondaryContainer = YtmPalette.ControlSurface,
    onSecondaryContainer = YtmPalette.TextPrimary
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtmTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val isTvMode = remember(context) { context.isAndroidTvDevice() }
    val rippleConfig = remember(isTvMode) {
        RippleConfiguration(
            color = Color.White,
            rippleAlpha = RippleAlpha(
                draggedAlpha = 0.08f,
                focusedAlpha = if (isTvMode) 0.12f else 0f,
                hoveredAlpha = 0.04f,
                pressedAlpha = 0.08f
            )
        )
    }

    MaterialTheme(
        colorScheme = YtmDarkColorScheme,
        typography = YtmTypography
    ) {
        CompositionLocalProvider(
            LocalIsAndroidTv provides isTvMode,
            LocalRippleConfiguration provides rippleConfig,
            content = content
        )
    }
}
