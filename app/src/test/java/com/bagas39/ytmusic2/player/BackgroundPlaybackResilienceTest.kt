package com.bagas39.ytmusic2.player

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.webkit.WebView
import com.bagas39.ytmusic2.KeepAliveWebView
import com.bagas39.ytmusic2.MusicBackgroundService
import com.bagas39.ytmusic2.webview.YtmWebManager
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundPlaybackResilienceTest {

    @Test
    fun transientPause_underGracePeriod_keepsLocksHeldAndCancelsReleaseOnResume() {
        var acquireCount = 0
        var releaseCount = 0
        var scheduleCount = 0
        var cancelCount = 0
        var pendingAction: (() -> Unit)? = null

        val controller = BackgroundLockController(
            gracePeriodMs = 30_000L,
            acquireLocks = { acquireCount += 1 },
            releaseLocks = { releaseCount += 1 },
            scheduleRelease = { _, action ->
                scheduleCount += 1
                pendingAction = action
            },
            cancelScheduledRelease = {
                cancelCount += 1
                pendingAction = null
            }
        )

        controller.onPlaybackStateUpdated(isPlaying = true)
        assertEquals(1, acquireCount)
        assertEquals(0, releaseCount)

        controller.onPlaybackStateUpdated(isPlaying = false)
        assertEquals(1, scheduleCount)
        assertEquals(0, releaseCount)

        // Track resumes before the 30s grace period expires.
        controller.onPlaybackStateUpdated(isPlaying = true)
        assertEquals(1, cancelCount)
        assertEquals(2, acquireCount)
        assertEquals(0, releaseCount)
        assertEquals(null, pendingAction)
    }

    @Test
    fun transientPause_afterGracePeriodExpires_releasesLocksOnce() {
        var releaseCount = 0
        var scheduledDelayMs = -1L
        var pendingAction: (() -> Unit)? = null

        val controller = BackgroundLockController(
            gracePeriodMs = 30_000L,
            acquireLocks = {},
            releaseLocks = { releaseCount += 1 },
            scheduleRelease = { delayMs, action ->
                scheduledDelayMs = delayMs
                pendingAction = action
            },
            cancelScheduledRelease = { pendingAction = null }
        )

        controller.onPlaybackStateUpdated(isPlaying = true)
        controller.onPlaybackStateUpdated(isPlaying = false)
        assertEquals(30_000L, scheduledDelayMs)
        assertEquals(0, releaseCount)

        pendingAction?.invoke()
        assertEquals(1, releaseCount)
    }

    @Test
    fun repeatedPauseTicks_doNotResetAlreadyScheduledGraceTimer() {
        var scheduleCount = 0
        var releaseCount = 0
        var pendingAction: (() -> Unit)? = null

        val controller = BackgroundLockController(
            gracePeriodMs = 30_000L,
            acquireLocks = {},
            releaseLocks = { releaseCount += 1 },
            scheduleRelease = { _, action ->
                scheduleCount += 1
                pendingAction = action
            },
            cancelScheduledRelease = { pendingAction = null }
        )

        controller.onPlaybackStateUpdated(isPlaying = true)
        controller.onPlaybackStateUpdated(isPlaying = false)
        controller.onPlaybackStateUpdated(isPlaying = false)
        controller.onPlaybackStateUpdated(isPlaying = false)

        assertEquals(1, scheduleCount)
        pendingAction?.invoke()
        assertEquals(1, releaseCount)
    }

    @Test
    fun explicitPauseOrStop_releasesLocksImmediatelyAndCancelsTimer() {
        var releaseCount = 0
        var cancelCount = 0
        var pendingAction: (() -> Unit)? = null

        val controller = BackgroundLockController(
            gracePeriodMs = 30_000L,
            acquireLocks = {},
            releaseLocks = { releaseCount += 1 },
            scheduleRelease = { _, action -> pendingAction = action },
            cancelScheduledRelease = {
                cancelCount += 1
                pendingAction = null
            }
        )

        controller.onPlaybackStateUpdated(isPlaying = true)
        controller.onPlaybackStateUpdated(isPlaying = false)
        controller.onExplicitPauseOrStop()

        assertEquals(1, cancelCount)
        assertEquals(1, releaseCount)
        assertEquals(null, pendingAction)
    }

    @Test
    fun ytmWebManager_setsImportantRendererPriorityAndDisablesVisibilityWaiver() {
        val context = RuntimeEnvironment.getApplication()
        val webView = KeepAliveWebView(context)
        val manager = YtmWebManager(webView)

        assertEquals(WebView.RENDERER_PRIORITY_IMPORTANT, manager.appliedRendererPriority)
        assertFalse(manager.appliedRendererWaivedWhenNotVisible)
        assertEquals(View.VISIBLE, webView.resolveEffectiveVisibility(View.GONE))
        assertEquals(View.VISIBLE, webView.resolveEffectiveVisibility(View.INVISIBLE))

        val onWindowVisibilityMethod = KeepAliveWebView::class.java.getDeclaredMethod(
            "onWindowVisibilityChanged",
            Int::class.javaPrimitiveType
        )
        onWindowVisibilityMethod.isAccessible = true
        onWindowVisibilityMethod.invoke(webView, View.GONE)

        webView.dispatchWindowVisibilityChanged(View.GONE)

        val onVisibilityMethod = KeepAliveWebView::class.java.getDeclaredMethod(
            "onVisibilityChanged",
            View::class.java,
            Int::class.javaPrimitiveType
        )
        onVisibilityMethod.isAccessible = true
        onVisibilityMethod.invoke(webView, webView, View.GONE)

        webView.destroySafely()
        assertEquals(View.GONE, webView.resolveEffectiveVisibility(View.GONE))
    }

    @Test
    fun musicBackgroundService_holdsCpuAndWifiLocksAcrossTransientPauseAndReleasesAfterGrace() {
        val context = RuntimeEnvironment.getApplication()
        MusicBackgroundService.controlCallback = {}
        val controller = Robolectric.buildService(MusicBackgroundService::class.java).create()
        val service = controller.get()
        try {
            assertTrue(MusicBackgroundService.isRunning)

            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_UPDATE_SONG
                    putExtra(MusicBackgroundService.EXTRA_TITLE, "Hysteria")
                    putExtra(MusicBackgroundService.EXTRA_ARTIST, "Muse")
                    putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, true)
                }
            ).startCommand(0, 1)

            assertTrue(service.isCpuWakeLockHeldForTest)
            assertTrue(service.isWifiLockHeldForTest)

            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_UPDATE_SONG
                    putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, false)
                }
            ).startCommand(0, 2)

            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15))
            assertTrue(service.isCpuWakeLockHeldForTest)
            assertTrue(service.isWifiLockHeldForTest)

            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_UPDATE_SONG
                    putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, true)
                }
            ).startCommand(0, 3)

            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(35))
            assertTrue(service.isCpuWakeLockHeldForTest)
            assertTrue(service.isWifiLockHeldForTest)

            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_UPDATE_SONG
                    putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, false)
                }
            ).startCommand(0, 4)

            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
            assertFalse(service.isCpuWakeLockHeldForTest)
            assertFalse(service.isWifiLockHeldForTest)
        } finally {
            controller.destroy()
            MusicBackgroundService.controlCallback = null
        }

        assertFalse(MusicBackgroundService.isRunning)
        assertFalse(service.isCpuWakeLockHeldForTest)
        assertFalse(service.isWifiLockHeldForTest)
    }

    @Test
    fun musicBackgroundService_releasesCpuAndWifiLocksImmediatelyOnExplicitPause() {
        val context = RuntimeEnvironment.getApplication()
        MusicBackgroundService.controlCallback = {}
        val controller = Robolectric.buildService(MusicBackgroundService::class.java).create()
        val service = controller.get()
        try {
            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_UPDATE_SONG
                    putExtra(MusicBackgroundService.EXTRA_TITLE, "Starlight")
                    putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, true)
                }
            ).startCommand(0, 1)

            assertTrue(service.isCpuWakeLockHeldForTest)
            assertTrue(service.isWifiLockHeldForTest)

            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_PAUSE
                }
            ).startCommand(0, 2)

            assertFalse(service.isCpuWakeLockHeldForTest)
            assertFalse(service.isWifiLockHeldForTest)
        } finally {
            controller.destroy()
            MusicBackgroundService.controlCallback = null
        }
    }

    @Test
    fun manifest_declaresWakeLockAndAccessWifiStatePermissions() {
        val context = RuntimeEnvironment.getApplication()
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES
        )
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(Manifest.permission.WAKE_LOCK in requested)
        assertTrue(Manifest.permission.ACCESS_WIFI_STATE in requested)
        assertTrue(Manifest.permission.SYSTEM_ALERT_WINDOW in requested)
        val appServices = pkgInfo.services
            ?.map { it.name }
            ?.filter { it.startsWith(context.packageName) }
            .orEmpty()
        assertEquals(listOf(MusicBackgroundService::class.java.name), appServices)
    }

    @Test
    fun musicBackgroundService_notifiesOverlayLifecycleAndConfigListeners() {
        val lifecycleEvents = mutableListOf<Boolean>()
        var configChanges = 0
        MusicBackgroundService.controlCallback = {}
        MusicBackgroundService.overlayLifecycleListener = { running -> lifecycleEvents.add(running) }
        MusicBackgroundService.overlayConfigurationChangedListener = { configChanges += 1 }
        val controller = Robolectric.buildService(MusicBackgroundService::class.java).create()
        try {
            controller.get().onConfigurationChanged(Configuration())
            assertEquals(listOf(true), lifecycleEvents)
            assertEquals(1, configChanges)
        } finally {
            controller.destroy()
            MusicBackgroundService.overlayLifecycleListener = null
            MusicBackgroundService.overlayConfigurationChangedListener = null
            MusicBackgroundService.controlCallback = null
        }
        assertEquals(listOf(true, false), lifecycleEvents)
    }

    @Test
    fun musicBackgroundService_releasesLocksEvenWhenOverlayLifecycleListenerThrows() {
        val context = RuntimeEnvironment.getApplication()
        MusicBackgroundService.controlCallback = {}
        MusicBackgroundService.overlayLifecycleListener = { running ->
            if (!running) throw RuntimeException("overlay failure")
        }
        val controller = Robolectric.buildService(MusicBackgroundService::class.java).create()
        val service = controller.get()
        try {
            controller.withIntent(
                Intent(context, MusicBackgroundService::class.java).apply {
                    action = MusicBackgroundService.ACTION_UPDATE_SONG
                    putExtra(MusicBackgroundService.EXTRA_TITLE, "Plug In Baby")
                    putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, true)
                }
            ).startCommand(0, 1)
            assertTrue(service.isCpuWakeLockHeldForTest)
            assertTrue(service.isWifiLockHeldForTest)

            controller.destroy()
            assertFalse(MusicBackgroundService.isRunning)
            assertFalse(service.isCpuWakeLockHeldForTest)
            assertFalse(service.isWifiLockHeldForTest)
        } finally {
            MusicBackgroundService.overlayLifecycleListener = null
            MusicBackgroundService.controlCallback = null
        }
    }
}
