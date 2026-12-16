package com.bagas39.ytmusic2.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface ListeningStatsDao {

    @Query("SELECT * FROM listening_meta WHERE id = ${ListeningMetaEntity.SINGLETON_ID} LIMIT 1")
    suspend fun getMeta(): ListeningMetaEntity?

    @Upsert
    suspend fun upsertMeta(meta: ListeningMetaEntity)

    @Query("SELECT * FROM play_events ORDER BY timestamp_ms ASC, id ASC")
    suspend fun getAllPlayEvents(): List<PlayEventEntity>

    @Insert
    suspend fun insertPlayEvents(events: List<PlayEventEntity>)

    @Query("DELETE FROM play_events")
    suspend fun deleteAllPlayEvents()

    @Query(
        "UPDATE play_events SET track_id = :targetTrackId, canonical_key = :targetCanonicalKey, " +
            "title = :title, artist = :artist WHERE track_id IN (:sourceTrackIds)"
    )
    suspend fun reassignPlayEvents(
        sourceTrackIds: List<String>,
        targetTrackId: String,
        targetCanonicalKey: String,
        title: String,
        artist: String
    )

    @Query("SELECT * FROM ad_skip_events ORDER BY timestamp_ms ASC, id ASC")
    suspend fun getAllAdSkipEvents(): List<AdSkipEventEntity>

    @Insert
    suspend fun insertAdSkipEvents(events: List<AdSkipEventEntity>)

    @Query("DELETE FROM ad_skip_events")
    suspend fun deleteAllAdSkipEvents()
}
