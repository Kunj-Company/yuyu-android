package com.twilighty.yuyu.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.twilighty.yuyu.core.database.entity.RosterMetaEntity
import com.twilighty.yuyu.core.database.entity.RosterRowEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RosterDao {
    @Query("SELECT * FROM roster_rows WHERE eventId = :eventId ORDER BY displayName COLLATE NOCASE")
    fun observeRoster(eventId: String): Flow<List<RosterRowEntity>>

    @Query("SELECT COUNT(*) FROM roster_rows WHERE eventId = :eventId")
    suspend fun count(eventId: String): Int

    @Query("SELECT MAX(generatedAt) FROM roster_rows WHERE eventId = :eventId")
    suspend fun generatedAt(eventId: String): String?

    @Query("SELECT * FROM roster_rows WHERE eventId = :eventId AND ticketTokenSha256 = :tokenHash LIMIT 1")
    suspend fun findByTokenHash(eventId: String, tokenHash: String): RosterRowEntity?

    /** Event-group pass QR (contract 1.4.0 `passScanCodeHash`). */
    @Query("SELECT * FROM roster_rows WHERE eventId = :eventId AND passScanCodeSha256 = :passHash LIMIT 1")
    suspend fun findByPassHash(eventId: String, passHash: String): RosterRowEntity?

    @Query("SELECT * FROM roster_rows WHERE eventId = :eventId AND rsvpId = :rsvpId")
    suspend fun find(eventId: String, rsvpId: String): RosterRowEntity?

    @Query(
        "SELECT * FROM roster_rows WHERE eventId = :eventId AND (displayName LIKE '%' || :query || '%' " +
            "OR email LIKE '%' || :query || '%') ORDER BY displayName COLLATE NOCASE LIMIT :limit",
    )
    suspend fun search(eventId: String, query: String, limit: Int = 20): List<RosterRowEntity>

    @Query("UPDATE roster_rows SET checkedInAt = :checkedInAt WHERE eventId = :eventId AND rsvpId = :rsvpId")
    suspend fun markCheckedIn(eventId: String, rsvpId: String, checkedInAt: String?)

    /** Per-day events: the whole `{ day: time }` map, plus [checkedInAt] for the roster's own day. */
    @Query(
        "UPDATE roster_rows SET dayCheckInsJson = :dayCheckInsJson, checkedInAt = :checkedInAt " +
            "WHERE eventId = :eventId AND rsvpId = :rsvpId",
    )
    suspend fun markDayCheckIns(eventId: String, rsvpId: String, dayCheckInsJson: String?, checkedInAt: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<RosterRowEntity>)

    @Query("DELETE FROM roster_rows WHERE eventId = :eventId")
    suspend fun deleteForEvent(eventId: String)

    @Query("DELETE FROM roster_rows")
    suspend fun clear()

    @Transaction
    suspend fun replaceRoster(eventId: String, rows: List<RosterRowEntity>) {
        deleteForEvent(eventId)
        insertAll(rows)
    }

    // ---- Roster-wide facts (owner, event group, per-day check-in) ----------------------

    @Query("SELECT * FROM roster_meta WHERE eventId = :eventId")
    suspend fun meta(eventId: String): RosterMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: RosterMetaEntity)

    @Query("DELETE FROM roster_meta WHERE eventId = :eventId")
    suspend fun deleteMetaForEvent(eventId: String)

    @Query("DELETE FROM roster_meta")
    suspend fun clearMeta()

    /** A fresh download: rows and their facts replace the previous copy together. */
    @Transaction
    suspend fun replaceRoster(meta: RosterMetaEntity, rows: List<RosterRowEntity>) {
        deleteForEvent(meta.eventId)
        insertAll(rows)
        upsertMeta(meta)
    }

    /** Every saved guest list (sign-out, a forced sign-out, another account). */
    @Transaction
    suspend fun clearAll() {
        clear()
        clearMeta()
    }

    /** Drops guest lists another account downloaded; lists saved before owners were recorded have no meta and stay. */
    @Transaction
    suspend fun deleteNotOwnedBy(userId: String) {
        deleteRowsNotOwnedBy(userId)
        deleteMetaNotOwnedBy(userId)
    }

    @Query("DELETE FROM roster_rows WHERE eventId IN (SELECT eventId FROM roster_meta WHERE ownerUserId != :userId)")
    suspend fun deleteRowsNotOwnedBy(userId: String)

    @Query("DELETE FROM roster_meta WHERE ownerUserId != :userId")
    suspend fun deleteMetaNotOwnedBy(userId: String)
}
