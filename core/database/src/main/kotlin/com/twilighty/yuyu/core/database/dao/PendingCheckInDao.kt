package com.twilighty.yuyu.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingCheckInDao {
    @Query("SELECT * FROM pending_check_ins WHERE eventId = :eventId ORDER BY createdAt")
    fun observeForEvent(eventId: String): Flow<List<PendingCheckInEntity>>

    @Query("SELECT COUNT(*) FROM pending_check_ins")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT * FROM pending_check_ins ORDER BY createdAt")
    suspend fun all(): List<PendingCheckInEntity>

    @Query("SELECT * FROM pending_check_ins WHERE eventId = :eventId ORDER BY createdAt")
    suspend fun forEvent(eventId: String): List<PendingCheckInEntity>

    /** Keeps the first offline scan if the same guest is scanned twice (on the same day). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(checkIn: PendingCheckInEntity): Long

    /** Whole-event entries of [rsvpIds] (an older server's answer, which carries no mutation ids). */
    @Query("DELETE FROM pending_check_ins WHERE eventId = :eventId AND rsvpId IN (:rsvpIds)")
    suspend fun remove(eventId: String, rsvpIds: List<String>)

    /** Entries the server settled, by their idempotency keys (contract 1.1.0 `completedMutationIds`). */
    @Query("DELETE FROM pending_check_ins WHERE clientMutationId IN (:mutationIds)")
    suspend fun removeByMutationIds(mutationIds: List<String>)

    /** Undo of one queued entry (one day, or "" for whole-event check-in). */
    @Query("DELETE FROM pending_check_ins WHERE eventId = :eventId AND rsvpId = :rsvpId AND day = :day")
    suspend fun removeOne(eventId: String, rsvpId: String, day: String): Int

    @Query(
        "UPDATE pending_check_ins SET attempts = attempts + 1, lastError = :error " +
            "WHERE eventId = :eventId AND rsvpId = :rsvpId",
    )
    suspend fun markFailed(eventId: String, rsvpId: String, error: String?)

    @Query("UPDATE pending_check_ins SET attempts = attempts + 1, lastError = :error WHERE clientMutationId = :mutationId")
    suspend fun markFailedByMutationId(mutationId: String, error: String?)

    /**
     * Gives rows from before the upgrade ([PendingCheckInEntity.OWNER_PRE_UPGRADE])
     * their owner: the account still signed in from before, or
     * [PendingCheckInEntity.OWNER_UNKNOWN] when nobody is.
     */
    @Query("UPDATE pending_check_ins SET ownerUserId = :ownerUserId, ownerLabel = :ownerLabel WHERE ownerUserId = '${PendingCheckInEntity.OWNER_PRE_UPGRADE}'")
    suspend fun resolvePreUpgrade(ownerUserId: String, ownerLabel: String)

    /** Hands one event's entries of [fromOwner] to [toOwner] (an explicit choice in the app). */
    @Query("UPDATE pending_check_ins SET ownerUserId = :toOwner, ownerLabel = :toLabel WHERE eventId = :eventId AND ownerUserId = :fromOwner")
    suspend fun reassign(eventId: String, fromOwner: String, toOwner: String, toLabel: String): Int

    /** Discards one event's entries of [ownerUserId] (only after the person confirmed it). */
    @Query("DELETE FROM pending_check_ins WHERE eventId = :eventId AND ownerUserId = :ownerUserId")
    suspend fun deleteOwnedBy(eventId: String, ownerUserId: String): Int

    @Query("DELETE FROM pending_check_ins")
    suspend fun clear()
}
