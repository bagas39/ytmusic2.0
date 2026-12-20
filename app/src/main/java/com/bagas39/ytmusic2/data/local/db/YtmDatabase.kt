package com.bagas39.ytmusic2.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TrackEntity::class,
        PlayEventEntity::class,
        AdSkipEventEntity::class,
        ListeningMetaEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class YtmDatabase : RoomDatabase() {

    abstract fun trackDao(): TrackDao

    abstract fun listeningStatsDao(): ListeningStatsDao

    abstract fun playlistDao(): PlaylistDao

    companion object {
        const val DATABASE_NAME = "ytmusic_local.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (" +
                        "`playlist_id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`normalized_name` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, " +
                        "`created_at_ms` INTEGER NOT NULL, " +
                        "`updated_at_ms` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`playlist_id`))"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_playlists_normalized_name` " +
                        "ON `playlists` (`normalized_name`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_tracks` (" +
                        "`entry_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`playlist_id` TEXT NOT NULL, " +
                        "`track_id` TEXT NOT NULL, " +
                        "`canonical_key` TEXT NOT NULL, " +
                        "`source_type` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL, " +
                        "`video_id` TEXT NOT NULL, " +
                        "`local_file_path` TEXT NOT NULL, " +
                        "`duration_ms` INTEGER NOT NULL, " +
                        "`artwork_source` TEXT NOT NULL, " +
                        "`sort_order` INTEGER NOT NULL, " +
                        "`added_at_ms` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`playlist_id`) REFERENCES `playlists`(`playlist_id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlist_id` " +
                        "ON `playlist_tracks` (`playlist_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlist_id_sort_order` " +
                        "ON `playlist_tracks` (`playlist_id`, `sort_order`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playlist_tracks_track_id` " +
                        "ON `playlist_tracks` (`track_id`)"
                )
            }
        }

        @Volatile
        private var instance: YtmDatabase? = null

        fun getInstance(context: Context): YtmDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    YtmDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
