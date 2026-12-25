package com.bagas39.ytmusic2.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Centralized repository managing typed settings reads, reactive flows, and async writes
 * backed by Jetpack Preferences DataStore.
 */
class AppPreferencesRepository(
    private val dataStore: DataStore<Preferences>,
    private val writeScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    val settingsFlow: Flow<AppSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs -> mapPreferencesToSettings(prefs) }

    suspend fun readCurrentSettings(): AppSettings = settingsFlow.first()

    suspend fun updateDataSaverEnabled(enabled: Boolean) {
        updateKey(AppPreferenceKeys.DATA_SAVER_ENABLED, enabled)
    }

    suspend fun updateAudioQuality(quality: AudioQuality) {
        updateKey(AppPreferenceKeys.AUDIO_QUALITY, quality.name)
    }

    suspend fun updateAmbientCarMode(enabled: Boolean) {
        updateKey(AppPreferenceKeys.AMBIENT_CAR_MODE, enabled)
    }

    suspend fun updateAmbientMotionEnabled(enabled: Boolean) {
        updateKey(AppPreferenceKeys.AMBIENT_MOTION_ENABLED, enabled)
    }

    suspend fun updateShuffleEnabled(enabled: Boolean) {
        updateKey(AppPreferenceKeys.IS_SHUFFLE, enabled)
    }

    suspend fun updateRepeatMode(repeatMode: RepeatMode) {
        updateKey(AppPreferenceKeys.REPEAT_MODE, repeatMode.name)
    }

    suspend fun updateFloatingOverlayEnabled(enabled: Boolean) {
        updateKey(AppPreferenceKeys.FLOATING_OVERLAY_ENABLED, enabled)
    }

    suspend fun updateFloatingLyricsLocked(locked: Boolean) {
        updateKey(AppPreferenceKeys.FLOATING_LYRICS_LOCKED, locked)
    }

    suspend fun updateFloatingLyricsScale(scale: Float) {
        updateKey(
            AppPreferenceKeys.FLOATING_LYRICS_SCALE,
            AppSettings.clampFloatingLyricsScale(scale)
        )
    }

    suspend fun updateFloatingLyricsAlpha(alpha: Float) {
        updateKey(
            AppPreferenceKeys.FLOATING_LYRICS_ALPHA,
            AppSettings.clampFloatingLyricsAlpha(alpha)
        )
    }

    suspend fun updateAudioFxState(fx: AudioFxState) {
        val normalized = fx.normalized()
        dataStore.edit { prefs ->
            prefs[AppPreferenceKeys.FX_SPEED_PRESET] = normalized.speedPreset.name
            prefs[AppPreferenceKeys.FX_CUSTOM_SPEED] = normalized.effectiveSpeed
            prefs[AppPreferenceKeys.FX_CUSTOM_PITCH] = normalized.effectivePitch
            prefs[AppPreferenceKeys.FX_BASS_BOOST] = normalized.clampedBassBoost
            prefs[AppPreferenceKeys.FX_EQ_PRESET] = normalized.equalizerPreset.name
            prefs[AppPreferenceKeys.FX_CUSTOM_EQ_BANDS] =
                AudioFxState.serializeBandGains(normalized.customBandGainsDb)
            prefs[AppPreferenceKeys.FX_VOLUME_NORMALIZER] = normalized.volumeNormalizerEnabled
        }
    }

    fun saveDataSaverEnabledAsync(enabled: Boolean) = launchPersist {
        updateDataSaverEnabled(enabled)
    }

    fun saveAudioQualityAsync(quality: AudioQuality) = launchPersist {
        updateAudioQuality(quality)
    }

    fun saveAmbientCarModeAsync(enabled: Boolean) = launchPersist {
        updateAmbientCarMode(enabled)
    }

    fun saveAmbientMotionEnabledAsync(enabled: Boolean) = launchPersist {
        updateAmbientMotionEnabled(enabled)
    }

    fun saveShuffleEnabledAsync(enabled: Boolean) = launchPersist {
        updateShuffleEnabled(enabled)
    }

    fun saveRepeatModeAsync(repeatMode: RepeatMode) = launchPersist {
        updateRepeatMode(repeatMode)
    }

    fun saveAudioFxStateAsync(fx: AudioFxState) = launchPersist {
        updateAudioFxState(fx)
    }

    fun saveFloatingOverlayEnabledAsync(enabled: Boolean) = launchPersist {
        updateFloatingOverlayEnabled(enabled)
    }

    fun saveFloatingLyricsLockedAsync(locked: Boolean) = launchPersist {
        updateFloatingLyricsLocked(locked)
    }

    fun saveFloatingLyricsScaleAsync(scale: Float) = launchPersist {
        updateFloatingLyricsScale(scale)
    }

    fun saveFloatingLyricsAlphaAsync(alpha: Float) = launchPersist {
        updateFloatingLyricsAlpha(alpha)
    }

    private suspend fun <T> updateKey(key: Preferences.Key<T>, value: T) {
        dataStore.edit { prefs ->
            prefs[key] = value
        }
    }

    private fun launchPersist(block: suspend () -> Unit) {
        writeScope.launch(NonCancellable) {
            block()
        }
    }

    private fun mapPreferencesToSettings(prefs: Preferences): AppSettings {
        val speedPreset = SpeedPreset.fromName(prefs[AppPreferenceKeys.FX_SPEED_PRESET])
        val customSpeed = (prefs[AppPreferenceKeys.FX_CUSTOM_SPEED] ?: speedPreset.speed)
            .coerceIn(AudioFxState.MIN_SPEED, AudioFxState.MAX_SPEED)
        val customPitch = (prefs[AppPreferenceKeys.FX_CUSTOM_PITCH] ?: speedPreset.pitch)
            .coerceIn(AudioFxState.MIN_PITCH, AudioFxState.MAX_PITCH)
        val bassBoost = (prefs[AppPreferenceKeys.FX_BASS_BOOST] ?: 0)
            .coerceIn(0, AudioFxState.MAX_BASS_BOOST)
        val eqPreset = EqualizerPreset.fromName(prefs[AppPreferenceKeys.FX_EQ_PRESET])
        val customBands = AudioFxState.deserializeBandGains(prefs[AppPreferenceKeys.FX_CUSTOM_EQ_BANDS])
        val normalizer = prefs[AppPreferenceKeys.FX_VOLUME_NORMALIZER] ?: false

        val fxState = AudioFxState(
            speedPreset = speedPreset,
            customSpeed = customSpeed,
            customPitch = customPitch,
            bassBoostStrength = bassBoost,
            equalizerPreset = eqPreset,
            customBandGainsDb = customBands,
            volumeNormalizerEnabled = normalizer
        ).normalized()

        return AppSettings(
            dataSaverEnabled = prefs[AppPreferenceKeys.DATA_SAVER_ENABLED] ?: false,
            audioQuality = AudioQuality.fromName(prefs[AppPreferenceKeys.AUDIO_QUALITY]),
            ambientCarMode = prefs[AppPreferenceKeys.AMBIENT_CAR_MODE] ?: false,
            ambientMotionEnabled = prefs[AppPreferenceKeys.AMBIENT_MOTION_ENABLED] ?: true,
            isShuffle = prefs[AppPreferenceKeys.IS_SHUFFLE] ?: false,
            repeatMode = RepeatMode.fromName(prefs[AppPreferenceKeys.REPEAT_MODE]),
            audioFxState = fxState,
            floatingOverlayEnabled = prefs[AppPreferenceKeys.FLOATING_OVERLAY_ENABLED] ?: false,
            floatingLyricsLocked = prefs[AppPreferenceKeys.FLOATING_LYRICS_LOCKED] ?: false,
            floatingLyricsScale = AppSettings.clampFloatingLyricsScale(
                prefs[AppPreferenceKeys.FLOATING_LYRICS_SCALE]
                    ?: AppSettings.DEFAULT_FLOATING_LYRICS_SCALE
            ),
            floatingLyricsAlpha = AppSettings.clampFloatingLyricsAlpha(
                prefs[AppPreferenceKeys.FLOATING_LYRICS_ALPHA]
                    ?: AppSettings.DEFAULT_FLOATING_LYRICS_ALPHA
            )
        )
    }
}

private val Context.ytmSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ytm_settings",
    produceMigrations = { context ->
        listOf(
            SharedPreferencesMigration(
                context = context,
                sharedPreferencesName = AppPreferenceKeys.LEGACY_PREFS_NAME,
                keysToMigrate = AppPreferenceKeys.MIGRATED_LEGACY_PREF_KEYS
            )
        )
    }
)

/**
 * Process-wide provider ensuring a single DataStore-backed [AppPreferencesRepository] instance.
 */
object AppPreferencesStoreProvider {
    @Volatile
    private var instance: AppPreferencesRepository? = null

    fun get(context: Context): AppPreferencesRepository {
        return instance ?: synchronized(this) {
            instance ?: AppPreferencesRepository(
                dataStore = context.applicationContext.ytmSettingsDataStore
            ).also { instance = it }
        }
    }
}
