package com.bagas39.ytmusic2.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.bagas39.ytmusic2.data.preferences.AppSettings
import com.bagas39.ytmusic2.ui.theme.isAndroidTvDevice
import com.bagas39.ytmusic2.util.PermissionHelper
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OverlayPosition(
    val x: Int,
    val y: Int
)

data class OverlayScreenBounds(
    val widthPx: Int,
    val heightPx: Int
)

data class FloatingOverlayState(
    val isTvDevice: Boolean = false,
    val isEnabled: Boolean = false,
    val isLocked: Boolean = false,
    val scale: Float = AppSettings.DEFAULT_FLOATING_LYRICS_SCALE,
    val alpha: Float = AppSettings.DEFAULT_FLOATING_LYRICS_ALPHA,
    val isAppInForeground: Boolean = true,
    val isServiceRunning: Boolean = false,
    val hasPermission: Boolean = false,
    val isOverlayAttached: Boolean = false,
    val positionX: Int = 0,
    val positionY: Int = 0
)

interface OverlayWindowHost {
    fun addView(view: View, params: WindowManager.LayoutParams)
    fun updateViewLayout(view: View, params: WindowManager.LayoutParams)
    fun removeViewImmediate(view: View)
}

private class SystemOverlayWindowHost(
    private val windowManager: WindowManager?
) : OverlayWindowHost {
    override fun addView(view: View, params: WindowManager.LayoutParams) {
        val manager = windowManager ?: throw IllegalStateException("WindowManager unavailable")
        manager.addView(view, params)
    }

    override fun updateViewLayout(view: View, params: WindowManager.LayoutParams) {
        val manager = windowManager ?: throw IllegalStateException("WindowManager unavailable")
        manager.updateViewLayout(view, params)
    }

    override fun removeViewImmediate(view: View) {
        val manager = windowManager ?: throw IllegalStateException("WindowManager unavailable")
        manager.removeViewImmediate(view)
    }
}

class FloatingOverlayController(
    context: Context,
    isTvDevice: (() -> Boolean)? = null,
    canDrawOverlays: (() -> Boolean)? = null,
    windowHost: OverlayWindowHost? = null,
    screenBoundsProvider: (() -> OverlayScreenBounds)? = null,
    overlayViewFactory: ((Context) -> View)? = null,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT }
) {
    private val appContext: Context = context.applicationContext ?: context
    private val isTvDeviceProvider: () -> Boolean =
        isTvDevice ?: { appContext.isAndroidTvDevice() }
    private val canDrawOverlaysProvider: () -> Boolean =
        canDrawOverlays ?: { PermissionHelper.hasOverlayPermission(appContext) }
    private val systemWindowManager: WindowManager? =
        if (windowHost == null || screenBoundsProvider == null) {
            appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        } else {
            null
        }
    private val host: OverlayWindowHost =
        windowHost ?: SystemOverlayWindowHost(systemWindowManager)
    private val boundsProvider: () -> OverlayScreenBounds =
        screenBoundsProvider ?: { resolveScreenBounds(appContext, systemWindowManager) }
    private var viewFactory: (Context) -> View =
        overlayViewFactory ?: { ctx -> FrameLayout(ctx) }

    private var attachedView: View? = null
    private var attachedParams: WindowManager.LayoutParams? = null

    private val _state = MutableStateFlow(
        FloatingOverlayState(
            isTvDevice = safeIsTvDevice(),
            hasPermission = false
        )
    )
    val state: StateFlow<FloatingOverlayState> = _state.asStateFlow()

    fun setOverlayViewFactory(factory: ((Context) -> View)?) {
        viewFactory = factory ?: { ctx -> FrameLayout(ctx) }
        if (attachedView != null) {
            detachOverlay()
            syncVisibility()
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (handleTvGateIfNeeded()) return
        _state.update { it.copy(isEnabled = enabled) }
        syncVisibility()
    }

    fun setLocked(locked: Boolean) {
        if (handleTvGateIfNeeded()) return
        _state.update { it.copy(isLocked = locked) }
        syncAttachedLayoutIfPresent()
    }

    fun setScale(scale: Float) {
        val clamped = AppSettings.clampFloatingLyricsScale(scale)
        if (handleTvGateIfNeeded()) return
        _state.update { it.copy(scale = clamped) }
        reclampAndUpdateAttachedLayout()
    }

    fun setAlpha(alpha: Float) {
        val clamped = AppSettings.clampFloatingLyricsAlpha(alpha)
        if (handleTvGateIfNeeded()) return
        _state.update { it.copy(alpha = clamped) }
        syncAttachedLayoutIfPresent()
    }

    fun setAppInForeground(inForeground: Boolean) {
        _state.update { it.copy(isAppInForeground = inForeground) }
        syncVisibility()
    }

    fun setServiceRunning(running: Boolean) {
        _state.update { it.copy(isServiceRunning = running) }
        syncVisibility()
    }

    fun updatePosition(x: Int, y: Int) {
        if (handleTvGateIfNeeded()) return
        val current = _state.value
        val (viewWidth, viewHeight) = resolveOverlaySize(current.scale)
        val bounds = safeReadScreenBounds()
        val clamped = clampPosition(
            x = x,
            y = y,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            screenWidth = bounds.widthPx,
            screenHeight = bounds.heightPx
        )
        _state.update { it.copy(positionX = clamped.x, positionY = clamped.y) }
        syncAttachedLayoutIfPresent()
    }

    fun onScreenBoundsChanged() {
        if (handleTvGateIfNeeded()) return
        reclampAndUpdateAttachedLayout()
    }

    fun attachOverlay() {
        syncVisibility()
    }

    fun syncVisibility() {
        if (handleTvGateIfNeeded()) return
        val permitted = safeCanDrawOverlays()
        _state.update { it.copy(isTvDevice = false, hasPermission = permitted) }
        val current = _state.value
        val shouldAttach = current.isEnabled &&
            !current.isAppInForeground &&
            current.isServiceRunning &&
            permitted
        if (!shouldAttach) {
            detachOverlay()
            return
        }
        if (attachedView == null) {
            attachInternal()
        } else {
            syncAttachedLayoutIfPresent()
        }
    }

    fun detachOverlay() {
        val view = attachedView
        attachedView = null
        attachedParams = null
        if (view != null) {
            // safe detach
            try {
                host.removeViewImmediate(view)
            } catch (_: SecurityException) {
            } catch (_: WindowManager.BadTokenException) {
            } catch (_: IllegalArgumentException) {
            } catch (_: Exception) {
            }
        }
        _state.update { it.copy(isOverlayAttached = false) }
    }

    fun release() {
        detachOverlay()
        _state.update { it.copy(isServiceRunning = false, isOverlayAttached = false) }
    }

    private fun handleTvGateIfNeeded(): Boolean {
        if (!safeIsTvDevice()) return false
        // tv gate
        if (attachedView != null) {
            detachOverlay()
        }
        _state.update {
            it.copy(
                isTvDevice = true,
                hasPermission = false,
                isOverlayAttached = false
            )
        }
        return true
    }

    private fun attachInternal() {
        val current = _state.value
        val params = buildLayoutParams(current)
        val view = try {
            viewFactory(appContext)
        } catch (_: Exception) {
            _state.update { it.copy(isOverlayAttached = false) }
            return
        }
        try {
            host.addView(view, params)
            attachedView = view
            attachedParams = params
            _state.update {
                it.copy(
                    isOverlayAttached = true,
                    positionX = params.x,
                    positionY = params.y
                )
            }
        } catch (_: SecurityException) {
            attachedView = null
            attachedParams = null
            _state.update { it.copy(isOverlayAttached = false) }
        } catch (_: WindowManager.BadTokenException) {
            attachedView = null
            attachedParams = null
            _state.update { it.copy(isOverlayAttached = false) }
        } catch (_: IllegalArgumentException) {
            attachedView = null
            attachedParams = null
            _state.update { it.copy(isOverlayAttached = false) }
        } catch (_: Exception) {
            attachedView = null
            attachedParams = null
            _state.update { it.copy(isOverlayAttached = false) }
        }
    }

    private fun reclampAndUpdateAttachedLayout() {
        val current = _state.value
        val (viewWidth, viewHeight) = resolveOverlaySize(current.scale)
        val bounds = safeReadScreenBounds()
        val clamped = clampPosition(
            x = current.positionX,
            y = current.positionY,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            screenWidth = bounds.widthPx,
            screenHeight = bounds.heightPx
        )
        _state.update { it.copy(positionX = clamped.x, positionY = clamped.y) }
        syncAttachedLayoutIfPresent()
    }

    private fun syncAttachedLayoutIfPresent() {
        val view = attachedView ?: return
        val params = attachedParams ?: return
        val current = _state.value
        val (widthPx, heightPx) = resolveOverlaySize(current.scale)
        val bounds = safeReadScreenBounds()
        val clamped = clampPosition(
            x = current.positionX,
            y = current.positionY,
            viewWidth = widthPx,
            viewHeight = heightPx,
            screenWidth = bounds.widthPx,
            screenHeight = bounds.heightPx
        )
        val targetType = resolveOverlayWindowType(sdkIntProvider())
        val targetFlags = resolveOverlayWindowFlags(current.isLocked)
        val changed = params.type != targetType ||
            params.flags != targetFlags ||
            params.width != widthPx ||
            params.height != heightPx ||
            params.x != clamped.x ||
            params.y != clamped.y ||
            params.alpha != current.alpha
        if (!changed) return

        params.type = targetType
        params.flags = targetFlags
        params.width = widthPx
        params.height = heightPx
        params.x = clamped.x
        params.y = clamped.y
        params.alpha = current.alpha
        try {
            host.updateViewLayout(view, params)
            _state.update { it.copy(positionX = clamped.x, positionY = clamped.y) }
        } catch (_: SecurityException) {
            detachOverlay()
        } catch (_: WindowManager.BadTokenException) {
            detachOverlay()
        } catch (_: IllegalArgumentException) {
            detachOverlay()
        } catch (_: Exception) {
            detachOverlay()
        }
    }

    private fun buildLayoutParams(current: FloatingOverlayState): WindowManager.LayoutParams {
        val (widthPx, heightPx) = resolveOverlaySize(current.scale)
        val bounds = safeReadScreenBounds()
        val clamped = clampPosition(
            x = current.positionX,
            y = current.positionY,
            viewWidth = widthPx,
            viewHeight = heightPx,
            screenWidth = bounds.widthPx,
            screenHeight = bounds.heightPx
        )
        return WindowManager.LayoutParams(
            widthPx,
            heightPx,
            resolveOverlayWindowType(sdkIntProvider()),
            resolveOverlayWindowFlags(current.isLocked),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clamped.x
            y = clamped.y
            alpha = current.alpha
        }
    }

    private fun resolveOverlaySize(scale: Float): Pair<Int, Int> {
        val density = appContext.resources.displayMetrics.density
            .let { if (it.isFinite() && it > 0f) it else 1f }
        val clampedScale = AppSettings.clampFloatingLyricsScale(scale)
        val widthPx = (DEFAULT_OVERLAY_WIDTH_DP * density * clampedScale).roundToInt().coerceAtLeast(1)
        val heightPx = (DEFAULT_OVERLAY_HEIGHT_DP * density * clampedScale).roundToInt().coerceAtLeast(1)
        return widthPx to heightPx
    }

    private fun safeIsTvDevice(): Boolean {
        return try {
            isTvDeviceProvider()
        } catch (_: Exception) {
            false
        }
    }

    private fun safeCanDrawOverlays(): Boolean {
        return try {
            canDrawOverlaysProvider()
        } catch (_: Exception) {
            false
        }
    }

    private fun safeReadScreenBounds(): OverlayScreenBounds {
        return try {
            val bounds = boundsProvider()
            OverlayScreenBounds(
                widthPx = bounds.widthPx.coerceAtLeast(0),
                heightPx = bounds.heightPx.coerceAtLeast(0)
            )
        } catch (_: Exception) {
            OverlayScreenBounds(widthPx = 0, heightPx = 0)
        }
    }

    companion object {
        const val DEFAULT_OVERLAY_WIDTH_DP = 280
        const val DEFAULT_OVERLAY_HEIGHT_DP = 76

        @SuppressLint("InlinedApi")
        fun resolveOverlayWindowType(sdkInt: Int = Build.VERSION.SDK_INT): Int {
            return if (sdkInt >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
        }

        fun resolveOverlayWindowFlags(isLocked: Boolean): Int {
            var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            if (isLocked) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            return flags
        }

        fun clampPosition(
            x: Int,
            y: Int,
            viewWidth: Int,
            viewHeight: Int,
            screenWidth: Int,
            screenHeight: Int
        ): OverlayPosition {
            val safeScreenWidth = screenWidth.coerceAtLeast(0)
            val safeScreenHeight = screenHeight.coerceAtLeast(0)
            val safeViewWidth = viewWidth.coerceAtLeast(0)
            val safeViewHeight = viewHeight.coerceAtLeast(0)
            val maxX = (safeScreenWidth - safeViewWidth).coerceAtLeast(0)
            val maxY = (safeScreenHeight - safeViewHeight).coerceAtLeast(0)
            return OverlayPosition(
                x = x.coerceIn(0, maxX),
                y = y.coerceIn(0, maxY)
            )
        }

        internal fun resolveScreenBounds(
            context: Context,
            windowManager: WindowManager?
        ): OverlayScreenBounds {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
                try {
                    val bounds = windowManager.currentWindowMetrics.bounds
                    if (bounds.width() > 0 && bounds.height() > 0) {
                        return OverlayScreenBounds(
                            widthPx = bounds.width(),
                            heightPx = bounds.height()
                        )
                    }
                } catch (_: Exception) {
                }
            }
            val metrics = context.resources.displayMetrics
            return OverlayScreenBounds(
                widthPx = metrics.widthPixels.coerceAtLeast(0),
                heightPx = metrics.heightPixels.coerceAtLeast(0)
            )
        }
    }
}
