package com.bagas39.ytmusic2.player

enum class RepeatMode {
    OFF,
    ALL,
    ONE;

    companion object {
        fun fromName(name: String?): RepeatMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: OFF
        }
    }
}
