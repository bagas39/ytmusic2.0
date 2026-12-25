package com.bagas39.ytmusic2.data.preferences

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode

/**
 * Immutable snapshot of user-configurable app preferences stored in Jetpack DataStore.
 */
data class AppSettings(
    val dataSaverEnabled: Boolean = false,
    val audioQuality: AudioQuality = AudioQuality.AUTO,
    val ambientCarMode: Boolean = false,
    val ambientMotionEnabled: Boolean = true,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val audioFxState: AudioFxState = AudioFxState(),
    val floatingOverlayEnabled: Boolean = false,
    val floatingLyricsLocked: Boolean = false,
    val floatingLyricsScale: Float = DEFAULT_FLOATING_LYRICS_SCALE,
    val floatingLyricsAlpha: Float = DEFAULT_FLOATING_LYRICS_ALPHA
) {
    companion object {
        const val DEFAULT_FLOATING_LYRICS_SCALE = 1.0f
        const val MIN_FLOATING_LYRICS_SCALE = 0.75f
        const val MAX_FLOATING_LYRICS_SCALE = 1.5f
        const val DEFAULT_FLOATING_LYRICS_ALPHA = 0.88f
        const val MIN_FLOATING_LYRICS_ALPHA = 0.35f
        const val MAX_FLOATING_LYRICS_ALPHA = 1.0f

        fun clampFloatingLyricsScale(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_FLOATING_LYRICS_SCALE
            return value.coerceIn(MIN_FLOATING_LYRICS_SCALE, MAX_FLOATING_LYRICS_SCALE)
        }

        fun clampFloatingLyricsAlpha(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_FLOATING_LYRICS_ALPHA
            return value.coerceIn(MIN_FLOATING_LYRICS_ALPHA, MAX_FLOATING_LYRICS_ALPHA)
        }
    }
}

/**
 * Typed preference keys and legacy `SharedPreferences` migration constants.
 */
object AppPreferenceKeys {
    const val LEGACY_PREFS_NAME = "ytm_prefs"

    val DATA_SAVER_ENABLED = booleanPreferencesKey("data_saver_enabled")
    val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
    val AMBIENT_CAR_MODE = booleanPreferencesKey("ambient_car_mode")
    val AMBIENT_MOTION_ENABLED = booleanPreferencesKey("ambient_motion_enabled")
    val IS_SHUFFLE = booleanPreferencesKey("is_shuffle")
    val REPEAT_MODE = stringPreferencesKey("repeat_mode")

    val FX_SPEED_PRESET = stringPreferencesKey("fx_speed_preset")
    val FX_CUSTOM_SPEED = floatPreferencesKey("fx_custom_speed")
    val FX_CUSTOM_PITCH = floatPreferencesKey("fx_custom_pitch")
    val FX_BASS_BOOST = intPreferencesKey("fx_bass_boost")
    val FX_EQ_PRESET = stringPreferencesKey("fx_eq_preset")
    val FX_CUSTOM_EQ_BANDS = stringPreferencesKey("fx_custom_eq_bands")
    val FX_VOLUME_NORMALIZER = booleanPreferencesKey("fx_volume_normalizer")

    val FLOATING_OVERLAY_ENABLED = booleanPreferencesKey("floating_overlay_enabled")
    val FLOATING_LYRICS_LOCKED = booleanPreferencesKey("floating_lyrics_locked")
    val FLOATING_LYRICS_SCALE = floatPreferencesKey("floating_lyrics_scale")
    val FLOATING_LYRICS_ALPHA = floatPreferencesKey("floating_lyrics_alpha")

    /**
     * Intentionally omits legacy ad totals (`total_ads_skipped`, `total_ad_seconds_saved`)
     * so Room's one-time stats migration can read them safely before cleanup.
     */
    val MIGRATED_LEGACY_PREF_KEYS: Set<String> = setOf(
        "data_saver_enabled",
        "audio_quality",
        "ambient_car_mode",
        "ambient_motion_enabled",
        "fx_speed_preset",
        "fx_custom_speed",
        "fx_custom_pitch",
        "fx_bass_boost",
        "fx_eq_preset",
        "fx_custom_eq_bands",
        "fx_volume_normalizer"
    )
}
