package com.bagas39.ytmusic2.overlay

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import com.bagas39.ytmusic2.ui.theme.isAndroidTvDevice
import com.bagas39.ytmusic2.util.PermissionHelper
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FloatingOverlayControllerTest {

    private lateinit var appContext: Context

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        configurePhoneDevice(appContext)
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun androidTvDetectionAndPermissionHelper_gateOverlayOnTvAndAllowOnPhone() {
        assertFalse(appContext.isAndroidTvDevice())
        ShadowSettings.setCanDrawOverlays(true)
        assertTrue(PermissionHelper.hasOverlayPermission(appContext))

        val intent = PermissionHelper.createOverlayPermissionIntent(appContext)
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, intent.action)
        assertEquals("package:${appContext.packageName}", intent.data?.toString())

        val phoneActivity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(PermissionHelper.requestOverlayPermission(phoneActivity))

        configureTvDevice(appContext)
        assertTrue(appContext.isAndroidTvDevice())
        assertFalse(PermissionHelper.hasOverlayPermission(appContext))
        assertFalse(PermissionHelper.requestOverlayPermission(phoneActivity))
    }

    @Test
    fun tvGate_isTotalNoOpAndNeverTouchesWindowHost() {
        val host = FakeOverlayWindowHost()
        var permissionChecks = 0
        var viewCreates = 0
        val controller = FloatingOverlayController(
            context = appContext,
            isTvDevice = { true },
            canDrawOverlays = {
                permissionChecks += 1
                true
            },
            windowHost = host,
            screenBoundsProvider = { OverlayScreenBounds(1080, 1920) },
            overlayViewFactory = { ctx ->
                viewCreates += 1
                FrameLayout(ctx)
            },
            sdkIntProvider = { 34 }
        )

        controller.setEnabled(true)
        controller.setAppInForeground(false)
        controller.setServiceRunning(true)
        controller.setLocked(true)
        controller.setScale(1.3f)
        controller.setAlpha(0.5f)
        controller.updatePosition(120, 240)
        controller.onScreenBoundsChanged()
        controller.attachOverlay()
        controller.syncVisibility()

        val state = controller.state.value
        assertTrue(state.isTvDevice)
        assertFalse(state.isOverlayAttached)
        assertFalse(state.hasPermission)
        assertEquals(0, permissionChecks)
        assertEquals(0, viewCreates)
        assertEquals(0, host.addCount)
        assertEquals(0, host.updateCount)
        assertEquals(0, host.removeCount)
    }

    @Test
    fun resolveOverlayWindowType_matchesApiLevels() {
        @Suppress("DEPRECATION")
        val legacyType = WindowManager.LayoutParams.TYPE_PHONE
        assertEquals(legacyType, FloatingOverlayController.resolveOverlayWindowType(24))
        assertEquals(legacyType, FloatingOverlayController.resolveOverlayWindowType(25))
        assertEquals(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            FloatingOverlayController.resolveOverlayWindowType(26)
        )
        assertEquals(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            FloatingOverlayController.resolveOverlayWindowType(34)
        )
    }

    @Test
    fun permissionMissingAndRevoked_blocksAttachAndDetachesDeterministically() {
        var permitted = false
        val host = FakeOverlayWindowHost()
        val controller = createPhoneController(host = host, canDrawOverlays = { permitted })

        controller.setEnabled(true)
        controller.setAppInForeground(false)
        controller.setServiceRunning(true)

        assertFalse(controller.state.value.hasPermission)
        assertFalse(controller.state.value.isOverlayAttached)
        assertEquals(0, host.addCount)

        permitted = true
        controller.syncVisibility()

        assertTrue(controller.state.value.hasPermission)
        assertTrue(controller.state.value.isOverlayAttached)
        assertEquals(1, host.addCount)
        val params = host.lastParams
        assertNotNull(params)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, params?.type)
        assertTrue(((params?.flags ?: 0) and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertEquals(0, (params?.flags ?: 0) and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(PixelFormat.TRANSLUCENT, params?.format)
        assertEquals(Gravity.TOP or Gravity.START, params?.gravity)

        // permission revoked
        permitted = false
        controller.syncVisibility()

        assertFalse(controller.state.value.hasPermission)
        assertFalse(controller.state.value.isOverlayAttached)
        assertEquals(1, host.removeCount)
    }

    @Test
    fun foregroundBackgroundServiceAndRelease_manageAttachAndIgnoreRemoveExceptions() {
        val host = FakeOverlayWindowHost()
        val controller = createPhoneController(host = host, canDrawOverlays = { true })

        controller.setEnabled(true)
        controller.setServiceRunning(true)
        assertFalse(controller.state.value.isOverlayAttached)

        controller.setAppInForeground(false)
        assertTrue(controller.state.value.isOverlayAttached)
        assertEquals(1, host.addCount)

        controller.setAppInForeground(true)
        assertFalse(controller.state.value.isOverlayAttached)
        assertEquals(1, host.removeCount)

        controller.setAppInForeground(false)
        assertTrue(controller.state.value.isOverlayAttached)
        assertEquals(2, host.addCount)

        host.removeThrowable = IllegalArgumentException("not attached")
        controller.setServiceRunning(false)
        assertFalse(controller.state.value.isOverlayAttached)
        assertEquals(2, host.removeCount)

        controller.setServiceRunning(true)
        assertTrue(controller.state.value.isOverlayAttached)
        controller.release()
        assertFalse(controller.state.value.isOverlayAttached)
        assertFalse(controller.state.value.isServiceRunning)
    }

    @Test
    fun addAndUpdateFailures_resetAttachedStateSafely() {
        val host = FakeOverlayWindowHost()
        val controller = createPhoneController(host = host, canDrawOverlays = { true })
        host.addThrowable = SecurityException("denied")

        controller.setEnabled(true)
        controller.setServiceRunning(true)
        controller.setAppInForeground(false)
        assertFalse(controller.state.value.isOverlayAttached)
        assertFalse(controller.state.value.hasPermission)

        host.addThrowable = null
        controller.syncVisibility()
        assertTrue(controller.state.value.isOverlayAttached)
        assertTrue(controller.state.value.hasPermission)

        host.updateThrowable = IllegalArgumentException("stale window")
        controller.setLocked(true)
        assertFalse(controller.state.value.isOverlayAttached)

        host.updateThrowable = null
        controller.setLocked(false)
        controller.syncVisibility()
        assertTrue(controller.state.value.isOverlayAttached)

        host.updateThrowable = SecurityException("revoked")
        controller.setLocked(true)
        assertFalse(controller.state.value.isOverlayAttached)
        assertFalse(controller.state.value.hasPermission)
    }

    @Test
    fun lockMode_togglesNotTouchableWhileKeepingNotFocusable() {
        val host = FakeOverlayWindowHost()
        val controller = createPhoneController(host = host, canDrawOverlays = { true })
        controller.setEnabled(true)
        controller.setServiceRunning(true)
        controller.setAppInForeground(false)

        controller.setLocked(true)
        val lockedFlags = host.lastParams?.flags ?: 0
        assertTrue((lockedFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((lockedFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        controller.setLocked(false)
        val unlockedFlags = host.lastParams?.flags ?: 0
        assertTrue((unlockedFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertEquals(0, unlockedFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    }

    @Test
    fun positionAndScreenBounds_clampCoordinatesAcrossOrientationChanges() {
        val clampedNeg = FloatingOverlayController.clampPosition(
            x = -40,
            y = -80,
            viewWidth = 200,
            viewHeight = 100,
            screenWidth = 1080,
            screenHeight = 1920
        )
        assertEquals(OverlayPosition(0, 0), clampedNeg)

        val clampedMax = FloatingOverlayController.clampPosition(
            x = 2500,
            y = 3000,
            viewWidth = 200,
            viewHeight = 100,
            screenWidth = 1080,
            screenHeight = 1920
        )
        assertEquals(OverlayPosition(880, 1820), clampedMax)

        val clampedOversized = FloatingOverlayController.clampPosition(
            x = 120,
            y = 90,
            viewWidth = 1200,
            viewHeight = 900,
            screenWidth = 800,
            screenHeight = 600
        )
        assertEquals(OverlayPosition(0, 0), clampedOversized)

        var bounds = OverlayScreenBounds(1080, 1920)
        val host = FakeOverlayWindowHost()
        val controller = FloatingOverlayController(
            context = appContext,
            isTvDevice = { false },
            canDrawOverlays = { true },
            windowHost = host,
            screenBoundsProvider = { bounds },
            sdkIntProvider = { 34 }
        )
        controller.setEnabled(true)
        controller.setServiceRunning(true)
        controller.setAppInForeground(false)

        controller.updatePosition(-50, -50)
        assertEquals(0, controller.state.value.positionX)
        assertEquals(0, controller.state.value.positionY)

        controller.updatePosition(5000, 5000)
        val portraitWidth = host.lastParams?.width ?: 0
        val portraitHeight = host.lastParams?.height ?: 0
        assertEquals(1080 - portraitWidth, controller.state.value.positionX)
        assertEquals(1920 - portraitHeight, controller.state.value.positionY)

        bounds = OverlayScreenBounds(1920, 720)
        controller.onScreenBoundsChanged()
        assertEquals(1080 - portraitWidth, controller.state.value.positionX)
        assertEquals(720 - portraitHeight, controller.state.value.positionY)

        controller.updatePosition(5000, 5000)
        assertEquals(1920 - portraitWidth, controller.state.value.positionX)
        assertEquals(720 - portraitHeight, controller.state.value.positionY)

        bounds = OverlayScreenBounds(640, 480)
        controller.onScreenBoundsChanged()
        assertEquals(640 - portraitWidth, controller.state.value.positionX)
        assertEquals(480 - portraitHeight, controller.state.value.positionY)
    }

    @Test
    fun scaleAndAlpha_clampOutOfRangeAndNonFiniteValues() {
        val host = FakeOverlayWindowHost()
        val controller = createPhoneController(host = host, canDrawOverlays = { true })
        controller.setEnabled(true)
        controller.setServiceRunning(true)
        controller.setAppInForeground(false)

        controller.setScale(Float.NaN)
        assertEquals(1.0f, controller.state.value.scale, 0.0001f)
        controller.setScale(4.0f)
        assertEquals(1.5f, controller.state.value.scale, 0.0001f)
        controller.setScale(0.1f)
        assertEquals(0.75f, controller.state.value.scale, 0.0001f)

        controller.setAlpha(Float.POSITIVE_INFINITY)
        assertEquals(0.88f, controller.state.value.alpha, 0.0001f)
        controller.setAlpha(0.05f)
        assertEquals(0.35f, controller.state.value.alpha, 0.0001f)
        controller.setAlpha(2.0f)
        assertEquals(1.0f, controller.state.value.alpha, 0.0001f)
        assertEquals(1.0f, host.lastParams?.alpha ?: 0f, 0.0001f)
    }

    @Test
    fun attachedViewIsLightweightAndControllerDoesNotRetainActivity() {
        val host = FakeOverlayWindowHost()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val controller = FloatingOverlayController(
            context = activity,
            isTvDevice = { false },
            canDrawOverlays = { true },
            windowHost = host,
            screenBoundsProvider = { OverlayScreenBounds(1080, 1920) },
            sdkIntProvider = { 34 }
        )
        controller.setEnabled(true)
        controller.setServiceRunning(true)
        controller.setAppInForeground(false)

        val view = host.lastView
        assertNotNull(view)
        assertSame(activity.applicationContext, view?.context)
        assertFalse(view is ComposeView)
        assertTrue(view is FrameLayout)

        val retainsActivity = retainsReference(controller, activity)
        assertFalse(retainsActivity)

        val defaultController = FloatingOverlayController(context = activity)
        assertFalse(retainsReference(defaultController, activity))
    }

    private fun createPhoneController(
        host: FakeOverlayWindowHost,
        canDrawOverlays: () -> Boolean
    ): FloatingOverlayController {
        return FloatingOverlayController(
            context = appContext,
            isTvDevice = { false },
            canDrawOverlays = canDrawOverlays,
            windowHost = host,
            screenBoundsProvider = { OverlayScreenBounds(1080, 1920) },
            sdkIntProvider = { 34 }
        )
    }

    private fun configurePhoneDevice(context: Context) {
        val pm = Shadows.shadowOf(context.packageManager)
        pm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        pm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
        @Suppress("DEPRECATION")
        pm.setSystemFeature(PackageManager.FEATURE_TELEVISION, false)
    }

    private fun configureTvDevice(context: Context) {
        val pm = Shadows.shadowOf(context.packageManager)
        pm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, false)
        pm.setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
    }

    private fun retainsReference(root: Any, target: Any): Boolean {
        val visited = mutableSetOf<Int>()
        val queue = ArrayDeque<Any>()
        queue.addLast(root)
        while (queue.isNotEmpty()) {
            val value = queue.removeFirst()
            if (value === target) return true
            val id = System.identityHashCode(value)
            if (!visited.add(id)) continue
            val cls = value.javaClass
            if (cls.isPrimitive || value is String || value is Number || value is Boolean) continue
            if (value is Context) continue
            if (cls.name.startsWith("kotlinx.coroutines.")) continue
            if (cls.isArray && !cls.componentType.isPrimitive) {
                val array = value as Array<*>
                for (element in array) {
                    if (element != null) queue.addLast(element)
                }
                continue
            }
            var current: Class<*>? = cls
            while (current != null && current != Any::class.java) {
                for (field in current.declaredFields) {
                    if (Modifier.isStatic(field.modifiers)) continue
                    try {
                        field.isAccessible = true
                        val nested = field.get(value) ?: continue
                        queue.addLast(nested)
                    } catch (_: Exception) {
                    }
                }
                current = current.superclass
            }
        }
        return false
    }

    private class FakeOverlayWindowHost : OverlayWindowHost {
        var addCount = 0
        var updateCount = 0
        var removeCount = 0
        var lastView: View? = null
        var lastParams: WindowManager.LayoutParams? = null
        var addThrowable: Throwable? = null
        var updateThrowable: Throwable? = null
        var removeThrowable: Throwable? = null

        override fun addView(view: View, params: WindowManager.LayoutParams) {
            addCount += 1
            addThrowable?.let { throw it }
            lastView = view
            lastParams = params
        }

        override fun updateViewLayout(view: View, params: WindowManager.LayoutParams) {
            updateCount += 1
            updateThrowable?.let { throw it }
            lastView = view
            lastParams = params
        }

        override fun removeViewImmediate(view: View) {
            removeCount += 1
            removeThrowable?.let { throw it }
        }
    }
}
