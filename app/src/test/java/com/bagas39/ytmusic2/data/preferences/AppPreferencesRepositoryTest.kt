package com.bagas39.ytmusic2.data.preferences

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPreferencesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scopesToCancel = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopesToCancel.forEach { it.cancel() }
        scopesToCancel.clear()
    }

    @Test
    fun defaultSettings_matchExpectedValues() = runBlocking {
        val repo = createRepository(File(tempFolder.root, "defaults_${UUID.randomUUID()}.preferences_pb"))
        val settings = repo.readCurrentSettings()

        assertFalse(settings.dataSaverEnabled)
        assertEquals(AudioQuality.AUTO, settings.audioQuality)
        assertFalse(settings.ambientCarMode)
        assertTrue(settings.ambientMotionEnabled)
        assertFalse(settings.isShuffle)
        assertEquals(RepeatMode.OFF, settings.repeatMode)
        assertEquals(AudioFxState(), settings.audioFxState)
        assertFalse(settings.floatingOverlayEnabled)
        assertFalse(settings.floatingLyricsLocked)
        assertEquals(AppSettings.DEFAULT_FLOATING_LYRICS_SCALE, settings.floatingLyricsScale, 0.0001f)
        assertEquals(AppSettings.DEFAULT_FLOATING_LYRICS_ALPHA, settings.floatingLyricsAlpha, 0.0001f)
    }

    @Test
    fun roundTrip_persistsAll13PreferenceKeysAndAudioFxState() = runBlocking {
        val storeFile = File(tempFolder.root, "roundtrip_${UUID.randomUUID()}.preferences_pb")
        val customFx = AudioFxState(
            speedPreset = SpeedPreset.NIGHTCORE,
            customSpeed = 1.18f,
            customPitch = 1.12f,
            bassBoostStrength = 450,
            equalizerPreset = EqualizerPreset.CUSTOM,
            customBandGainsDb = listOf(3.5f, 1.0f, -1.5f, 2.5f, 4.0f),
            volumeNormalizerEnabled = true
        )

        val repo = createRepository(storeFile)
        repo.updateDataSaverEnabled(true)
        repo.updateAudioQuality(AudioQuality.HIGH)
        repo.updateAmbientCarMode(true)
        repo.updateAmbientMotionEnabled(false)
        repo.updateShuffleEnabled(true)
        repo.updateRepeatMode(RepeatMode.ALL)
        repo.updateAudioFxState(customFx)

        val loaded = repo.readCurrentSettings()
        assertTrue(loaded.dataSaverEnabled)
        assertEquals(AudioQuality.HIGH, loaded.audioQuality)
        assertTrue(loaded.ambientCarMode)
        assertFalse(loaded.ambientMotionEnabled)
        assertTrue(loaded.isShuffle)
        assertEquals(RepeatMode.ALL, loaded.repeatMode)
        assertEquals(customFx.normalized(), loaded.audioFxState)
    }

    @Test
    fun legacySharedPreferencesMigration_migratesSettingsAndPreservesAdTotals() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val legacyPrefsName = "ytm_prefs_test_${UUID.randomUUID()}"
        val legacyPrefs = context.getSharedPreferences(legacyPrefsName, Context.MODE_PRIVATE)
        legacyPrefs.edit()
            .putBoolean("data_saver_enabled", true)
            .putString("audio_quality", AudioQuality.LOW.name)
            .putBoolean("ambient_car_mode", true)
            .putBoolean("ambient_motion_enabled", false)
            .putString("fx_speed_preset", SpeedPreset.SLOWED.name)
            .putFloat("fx_custom_speed", 0.85f)
            .putFloat("fx_custom_pitch", 0.85f)
            .putInt("fx_bass_boost", 350)
            .putString("fx_eq_preset", EqualizerPreset.BASS_BOOST.name)
            .putString("fx_custom_eq_bands", "6.0,4.0,0.0,1.0,2.0")
            .putBoolean("fx_volume_normalizer", true)
            .putInt("total_ads_skipped", 27)
            .putInt("total_ad_seconds_saved", 405)
            .commit()

        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopesToCancel.add(it) }
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            migrations = listOf(
                SharedPreferencesMigration(
                    context = context,
                    sharedPreferencesName = legacyPrefsName,
                    keysToMigrate = AppPreferenceKeys.MIGRATED_LEGACY_PREF_KEYS
                )
            ),
            produceFile = { File(tempFolder.root, "migrated_${UUID.randomUUID()}.preferences_pb") }
        )
        val repo = AppPreferencesRepository(dataStore = dataStore, writeScope = dsScope)

        val migrated = repo.readCurrentSettings()
        assertTrue(migrated.dataSaverEnabled)
        assertEquals(AudioQuality.LOW, migrated.audioQuality)
        assertTrue(migrated.ambientCarMode)
        assertFalse(migrated.ambientMotionEnabled)
        assertEquals(SpeedPreset.SLOWED, migrated.audioFxState.speedPreset)
        assertEquals(0.85f, migrated.audioFxState.effectiveSpeed, 0.001f)
        assertEquals(350, migrated.audioFxState.clampedBassBoost)
        assertEquals(EqualizerPreset.BASS_BOOST, migrated.audioFxState.equalizerPreset)
        assertTrue(migrated.audioFxState.volumeNormalizerEnabled)

        assertEquals(27, legacyPrefs.getInt("total_ads_skipped", 0))
        assertEquals(405, legacyPrefs.getInt("total_ad_seconds_saved", 0))
        assertFalse(legacyPrefs.contains("data_saver_enabled"))
        assertFalse(legacyPrefs.contains("audio_quality"))
        assertFalse(AppPreferenceKeys.MIGRATED_LEGACY_PREF_KEYS.contains("floating_overlay_enabled"))
        assertFalse(AppPreferenceKeys.MIGRATED_LEGACY_PREF_KEYS.contains("floating_lyrics_locked"))
        assertFalse(AppPreferenceKeys.MIGRATED_LEGACY_PREF_KEYS.contains("floating_lyrics_scale"))
        assertFalse(AppPreferenceKeys.MIGRATED_LEGACY_PREF_KEYS.contains("floating_lyrics_alpha"))
    }

    @Test
    fun floatingOverlayPreferences_roundTripAndClampExtremeOrNonFiniteValues() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopesToCancel.add(it) }
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { File(tempFolder.root, "overlay_${UUID.randomUUID()}.preferences_pb") }
        )
        val repo = AppPreferencesRepository(dataStore = dataStore, writeScope = dsScope)

        repo.updateFloatingOverlayEnabled(true)
        repo.updateFloatingLyricsLocked(true)
        repo.updateFloatingLyricsScale(1.25f)
        repo.updateFloatingLyricsAlpha(0.65f)

        val roundTrip = repo.readCurrentSettings()
        assertTrue(roundTrip.floatingOverlayEnabled)
        assertTrue(roundTrip.floatingLyricsLocked)
        assertEquals(1.25f, roundTrip.floatingLyricsScale, 0.0001f)
        assertEquals(0.65f, roundTrip.floatingLyricsAlpha, 0.0001f)

        repo.updateFloatingLyricsScale(5.0f)
        repo.updateFloatingLyricsAlpha(0.1f)
        var clamped = repo.readCurrentSettings()
        assertEquals(AppSettings.MAX_FLOATING_LYRICS_SCALE, clamped.floatingLyricsScale, 0.0001f)
        assertEquals(AppSettings.MIN_FLOATING_LYRICS_ALPHA, clamped.floatingLyricsAlpha, 0.0001f)

        repo.updateFloatingLyricsScale(Float.NaN)
        repo.updateFloatingLyricsAlpha(Float.NEGATIVE_INFINITY)
        clamped = repo.readCurrentSettings()
        assertEquals(AppSettings.DEFAULT_FLOATING_LYRICS_SCALE, clamped.floatingLyricsScale, 0.0001f)
        assertEquals(AppSettings.DEFAULT_FLOATING_LYRICS_ALPHA, clamped.floatingLyricsAlpha, 0.0001f)

        dataStore.edit { prefs ->
            prefs[AppPreferenceKeys.FLOATING_LYRICS_SCALE] = -2.0f
            prefs[AppPreferenceKeys.FLOATING_LYRICS_ALPHA] = 3.0f
        }
        clamped = repo.readCurrentSettings()
        assertEquals(AppSettings.MIN_FLOATING_LYRICS_SCALE, clamped.floatingLyricsScale, 0.0001f)
        assertEquals(AppSettings.MAX_FLOATING_LYRICS_ALPHA, clamped.floatingLyricsAlpha, 0.0001f)

        dataStore.edit { prefs ->
            prefs[AppPreferenceKeys.FLOATING_LYRICS_SCALE] = Float.POSITIVE_INFINITY
            prefs[AppPreferenceKeys.FLOATING_LYRICS_ALPHA] = Float.NaN
        }
        clamped = repo.readCurrentSettings()
        assertEquals(AppSettings.DEFAULT_FLOATING_LYRICS_SCALE, clamped.floatingLyricsScale, 0.0001f)
        assertEquals(AppSettings.DEFAULT_FLOATING_LYRICS_ALPHA, clamped.floatingLyricsAlpha, 0.0001f)
    }

    private fun createRepository(storeFile: File): AppPreferencesRepository {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopesToCancel.add(it) }
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dsScope,
            produceFile = { storeFile }
        )
        return AppPreferencesRepository(dataStore = dataStore, writeScope = dsScope)
    }
}
