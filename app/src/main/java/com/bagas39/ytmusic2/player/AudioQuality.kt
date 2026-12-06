package com.bagas39.ytmusic2.player

enum class AudioQuality(
    val displayName: String,
    val ytDlpFormatSpec: String,
    val ytDlpQuality: String,
    val bitrateLabel: String
) {
    AUTO("Otomatis", "ba", "160K", "Adaptif"),
    LOW("Rendah", "ba[abr<=96]/ba", "96K", "~50-70 kbps"),
    NORMAL("Normal", "ba[abr<=145]/ba", "128K", "~128 kbps"),
    HIGH("Tinggi", "ba", "192K", "Maksimal (~160 kbps)");

    companion object {
        fun fromName(name: String?): AudioQuality {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: AUTO
        }
    }
}
