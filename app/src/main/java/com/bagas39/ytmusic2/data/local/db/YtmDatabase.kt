package com.bagas39.ytmusic2.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        TrackEntity::class,
        PlayEventEntity::class,
        AdSkipEventEntity::class,
        ListeningMetaEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class YtmDatabase : RoomDatabase() {

    abstract fun trackDao(): TrackDao

    abstract fun listeningStatsDao(): ListeningStatsDao

    companion object {
        const val DATABASE_NAME = "ytmusic_local.db"

        @Volatile
        private var instance: YtmDatabase? = null

        fun getInstance(context: Context): YtmDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    YtmDatabase::class.java,
                    DATABASE_NAME
                ).build().also { instance = it }
            }
        }
    }
}
