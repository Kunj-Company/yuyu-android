package com.twilighty.yuyu.feature.checkin.domain

import com.twilighty.yuyu.core.data.repository.CheckInRepositoryImpl
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import com.twilighty.yuyu.core.network.model.SyncCheckInsResultDto

sealed interface SyncOutcome {
    data object Synced : SyncOutcome
    data object AlreadyCheckedIn : SyncOutcome
    data class Failed(val reason: String) : SyncOutcome

    /** The server didn't mention it: it stays queued and is retried. */
    data object StillQueued : SyncOutcome
}

data class SyncItem(val rsvpId: String, val displayName: String, val outcome: SyncOutcome)

data class SyncReport(val items: List<SyncItem>) {
    val synced: Int get() = items.count { it.outcome == SyncOutcome.Synced }
    val alreadyCheckedIn: Int get() = items.count { it.outcome == SyncOutcome.AlreadyCheckedIn }
    val failed: Int get() = items.count { it.outcome is SyncOutcome.Failed }
    val stillQueued: Int get() = items.count { it.outcome == SyncOutcome.StillQueued }

    val summary: String
        get() = buildList {
            if (synced > 0) add("$synced synced")
            if (alreadyCheckedIn > 0) add("$alreadyCheckedIn already checked in")
            if (failed > 0) add("$failed need attention")
            if (stillQueued > 0) add("$stillQueued still waiting")
        }.ifEmpty { listOf("Nothing to sync") }.joinToString(" · ")
}

/** A queued offline check-in, for the "waiting to sync" list. */
data class PendingItem(
    val rsvpId: String,
    val displayName: String,
    val checkedInAt: String,
    val attempts: Int,
    val lastError: String?,
)

/**
 * Maps a `POST …/check-in/sync` response onto the items that were sent, in the
 * order they were queued. Precedence follows what the repository does with the
 * queue: settled entries are removed (so they win over a stray `failed` entry),
 * failed ones stay queued with their reason.
 *
 * Per-day events (contract 1.1.0) are matched per entry by `clientMutationId`
 * (`completedMutationIds`, `failed[].clientMutationId`), because one guest can
 * be queued once per day; older answers are matched by rsvp id. The server's
 * id lists don't say which day of a guest was new and which was already in,
 * only how many of each, so those labels are assigned by count. Entries the
 * server had no allowance left for are still waiting, not failures.
 */
object SyncReportMapper {
    fun map(
        sent: List<PendingCheckInEntity>,
        result: SyncCheckInsResultDto,
        names: Map<String, String> = emptyMap(),
    ): SyncReport {
        val synced = result.syncedIds.toSet()
        val already = result.alreadyCheckedInIds.toSet()
        // Per-day answers list a guest once per settled day, in either list, and don't say
        // which day was which. Hand out each guest's "synced" answers first, then "already".
        val syncedLeft = result.syncedIds.groupingBy { it }.eachCount().toMutableMap()
        val completed = result.completedMutationIds?.toSet()
        val failuresByMutation = result.failed.filter { it.clientMutationId != null }.associate { it.clientMutationId to it.error }
        val failuresByRsvp = result.failed.filter { it.clientMutationId == null }.associate { it.rsvpId to it.error }
        val entries = if (completed != null) sent.distinctBy { it.clientMutationId } else sent.distinctBy { it.rsvpId }
        val items = entries.map { item ->
            val failure = failuresByMutation[item.clientMutationId] ?: failuresByRsvp[item.rsvpId]
            val settled = if (completed != null) item.clientMutationId in completed else item.rsvpId in synced || item.rsvpId in already
            val outcome = when {
                settled && completed != null -> {
                    val left = syncedLeft[item.rsvpId] ?: 0
                    if (left > 0) {
                        syncedLeft[item.rsvpId] = left - 1
                        SyncOutcome.Synced
                    } else {
                        SyncOutcome.AlreadyCheckedIn
                    }
                }
                settled && item.rsvpId in synced -> SyncOutcome.Synced
                settled -> SyncOutcome.AlreadyCheckedIn
                failure != null && CheckInRepositoryImpl.isOverAllowance(failure) -> SyncOutcome.StillQueued
                failure != null -> SyncOutcome.Failed(failure.ifBlank { "The server couldn't check this guest in." })
                else -> SyncOutcome.StillQueued
            }
            SyncItem(item.rsvpId, names[item.rsvpId] ?: "Guest", outcome)
        }
        return SyncReport(items)
    }

    fun pendingItems(pending: List<PendingCheckInEntity>, names: Map<String, String>): List<PendingItem> =
        pending.map { PendingItem(it.rsvpId, names[it.rsvpId] ?: "Guest", it.checkedInAt, it.attempts, it.lastError) }
}
