package com.bagas39.ytmusic2.ambient

import android.content.Context
import android.graphics.Bitmap
import com.bagas39.ytmusic2.artwork.SharedArtworkLoader

sealed interface AmbientArtworkState {
    data object Empty : AmbientArtworkState
    data object Loading : AmbientArtworkState
    data class Ready(val bitmap: Bitmap) : AmbientArtworkState
    data object Fallback : AmbientArtworkState
}

/**
 * Ambient Mode artwork facade backed by [SharedArtworkLoader] (shared Coil RAM and disk cache)
 * and structured coroutine cancellation rather than a global request counter.
 */
object AmbientArtworkLoader {
    suspend fun load(context: Context, source: String): AmbientArtworkState {
        return SharedArtworkLoader.loadAmbientState(context = context, source = source)
    }
}
