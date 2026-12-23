package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.map
import com.twilighty.yuyu.core.common.result.onSuccess
import com.twilighty.yuyu.core.data.crypto.sha256Hex
import com.twilighty.yuyu.core.data.sync.CheckInSyncScheduler
import com.twilighty.yuyu.core.data.sync.OfflineCheckInOwner
import com.twilighty.yuyu.core.data.util.CheckInPayload
import com.twilighty.yuyu.core.data.util.OfflineCheckInRules
import com.twilighty.yuyu.core.database.dao.PendingCheckInDao
import com.twilighty.yuyu.core.database.dao.RosterDao
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import com.twilighty.yuyu.core.database.entity.RosterMetaEntity
import com.twilighty.yuyu.core.database.entity.RosterRowEntity
import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.error.apiCallUnit
import com.twilighty.yuyu.core.network.model.CheckInDayDto
import com.twilighty.yuyu.core.network.model.CheckInPreviewDto
import com.twilighty.yuyu.core.network.model.CheckInPreviewRequest
import com.twilighty.yuyu.core.network.model.CheckInRequest
import com.twilighty.yuyu.core.network.model.CheckInResultDto
import com.twilighty.yuyu.core.network.model.CheckInStatsDto
import com.twilighty.yuyu.core.network.model.GuestDto
import com.twilighty.yuyu.core.network.model.LabelValueDto
import com.twilighty.yuyu.core.network.model.OfflineCheckInDto
import com.twilighty.yuyu.core.network.model.RosterRowDto
import com.twilighty.yuyu.core.network.model.RsvpIdRequest
import com.twilighty.yuyu.core.network.model.SyncCheckInsRequest
import com.twilighty.yuyu.core.network.model.SyncCheckInsResultDto
import com.twilighty.yuyu.core.network.model.SyncFailureDto
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * An offline roster row, details decoded. For per-day events [checkedInAt] is
 * the check-in on [checkInDay] (today's event day, worked out offline), so a
 * guest who came yesterday can come in again today.
 */
data class OfflineGuest(
    val rsvpId: String,
    val displayName: String,
    val email: String?,
    val status: String,
    val checkedInAt: String?,
    val isGuest: Boolean,
    val checkInDetails: List<LabelValueDto>,
    val registrationDetails: List<LabelValueDto>,
    /** Per-day events only: the event day (`YYYY-MM-DD`) this row's check-in state is for. */
    val checkInDay: String? = null,
)

/** Result of matching a scanned or typed code against the offline roster. */
sealed interface OfflineCodeMatch {
    data class Found(val guest: OfflineGuest) : OfflineCodeMatch

    data object NotFound : OfflineCodeMatch

    /**
     * An event-group pass QR that isn't in the saved list of a grouped event:
     * it may be a walk-in or a newer booking, which only the server can decide.
     */
    data object PassNeedsConnection : OfflineCodeMatch
}

data class RosterInfo(val generatedAt: String?, val count: Int)

/**
 * Check-ins on this phone queued by another account (or, from before the
 * upgrade, by an account the app can't name). They are never sent under the
 * signed-in account; they wait for their own account, or for an explicit choice.
 */
data class WaitingCheckIns(val ownerUserId: String, val ownerLabel: String?, val count: Int) {
    /** Saved before owners were recorded, with no account signed in to claim them. */
    val unknownAccount: Boolean get() = ownerUserId == PendingCheckInEntity.OWNER_UNKNOWN
}

/**
 * Organiser check-in (requires the event CHECK_IN permission server-side),
 * plus the offline roster and queue. Offline decisions are hints only: the
 * server re-applies every rule when the queue syncs.
 */
interface CheckInRepository {
    suspend fun preview(orgSlug: String, eventId: String, rawInput: String): AppResult<CheckInPreviewDto>
    suspend fun previewByRsvp(orgSlug: String, eventId: String, rsvpId: String): AppResult<CheckInPreviewDto>

    /** Fails with [AppError.NeedsForce] when an override is possible; retry with `force = true`. */
    suspend fun checkInByCode(orgSlug: String, eventId: String, rawInput: String, force: Boolean = false): AppResult<CheckInResultDto>
    suspend fun checkInByRsvp(orgSlug: String, eventId: String, rsvpId: String, force: Boolean = false): AppResult<CheckInResultDto>
    suspend fun undo(orgSlug: String, eventId: String, rsvpId: String): AppResult<Unit>

    /** [query] must be at least 2 characters. */
    suspend fun lookup(orgSlug: String, eventId: String, query: String): AppResult<List<GuestDto>>
    suspend fun stats(orgSlug: String, eventId: String): AppResult<CheckInStatsDto>

    /** Downloads `…/check-in/roster` into Room (replacing the previous copy). */
    suspend fun downloadRoster(orgSlug: String, eventId: String): AppResult<RosterInfo>
    suspend fun rosterInfo(eventId: String): RosterInfo
    fun observeRoster(eventId: String): Flow<List<OfflineGuest>>
    suspend fun findOfflineByCode(eventId: String, rawInput: String): OfflineGuest?

    /** Like [findOfflineByCode], and also tells a grouped event's unknown pass apart from an unknown ticket. */
    suspend fun matchOfflineCode(eventId: String, rawInput: String): OfflineCodeMatch =
        findOfflineByCode(eventId, rawInput)?.let { OfflineCodeMatch.Found(it) } ?: OfflineCodeMatch.NotFound
    suspend fun findOfflineByRsvp(eventId: String, rsvpId: String): OfflineGuest?
    suspend fun searchOffline(eventId: String, query: String): List<OfflineGuest>

    /** Records an offline check-in, marks the roster row and schedules a background sync. */
    suspend fun recordOfflineCheckIn(orgSlug: String, eventId: String, rsvpId: String, force: Boolean = false)

    /**
     * Undo for an offline check-in that hasn't synced yet: drops it from the
     * queue and clears the roster mark. Returns false when nothing was queued
     * for [rsvpId] (it already synced, so undo it online instead).
     */
    suspend fun undoOfflineCheckIn(eventId: String, rsvpId: String): Boolean
    /** This account's queued check-ins for [eventId] (the ones a sync sends). */
    fun observePending(eventId: String): Flow<List<PendingCheckInEntity>>

    /** Queued check-ins across all events and accounts (the sign-out warning counts these). */
    fun observePendingCount(): Flow<Int>

    /** Queued check-ins for [eventId] that belong to other accounts, by account. */
    fun observeWaitingForOtherAccounts(eventId: String): Flow<List<WaitingCheckIns>> = flowOf(emptyList())

    /** Discards [ownerUserId]'s queued check-ins for [eventId]; only after the person confirmed it. Returns how many. */
    suspend fun discardWaiting(eventId: String, ownerUserId: String): Int = 0

    /**
     * Sends check-ins from before the upgrade whose account is unknown under the
     * signed-in account (an explicit, confirmed choice), then syncs. Returns how many.
     */
    suspend fun claimUnknownWaiting(eventId: String): Int = 0

    /** Pushes queued check-ins for one event now. */
    suspend fun syncPending(orgSlug: String, eventId: String): AppResult<SyncCheckInsResultDto>

    /** Pushes every queued event (used by the background worker). */
    suspend fun syncAllPending(): AppResult<Unit>
}

@Singleton
class CheckInRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
    private val rosterDao: RosterDao,
    private val pendingDao: PendingCheckInDao,
    private val syncScheduler: CheckInSyncScheduler,
    private val owner: OfflineCheckInOwner,
) : CheckInRepository {
    private val detailsSerializer = ListSerializer(LabelValueDto.serializer())
    private val daysSerializer = ListSerializer(CheckInDayDto.serializer())
    private val dayMapSerializer = MapSerializer(String.serializer(), String.serializer())

    /** One sync at a time (the screen's "Sync now" and the background worker), so a batch is never sent twice at once. */
    private val syncMutex = Mutex()

    /** Clock for offline check-in times and the offline check-in day; replaceable in tests. */
    internal var clock: () -> Instant = Instant::now

    override suspend fun preview(orgSlug: String, eventId: String, rawInput: String) =
        apiCall { api.checkInPreview(orgSlug, eventId, CheckInPreviewRequest(rawInput = rawInput.trim())) }

    override suspend fun previewByRsvp(orgSlug: String, eventId: String, rsvpId: String) =
        apiCall { api.checkInPreview(orgSlug, eventId, CheckInPreviewRequest(rsvpId = rsvpId)) }

    override suspend fun checkInByCode(orgSlug: String, eventId: String, rawInput: String, force: Boolean) =
        apiCall { api.checkIn(orgSlug, eventId, CheckInRequest(rawInput = rawInput.trim(), force = force)) }
            .onSuccess { result -> markLocally(eventId, result.rsvpId, result.checkedInAt, result.checkInDay?.date) }

    override suspend fun checkInByRsvp(orgSlug: String, eventId: String, rsvpId: String, force: Boolean) =
        apiCall { api.checkIn(orgSlug, eventId, CheckInRequest(rsvpId = rsvpId, force = force)) }
            .onSuccess { result -> markLocally(eventId, result.rsvpId, result.checkedInAt, result.checkInDay?.date) }

    override suspend fun undo(orgSlug: String, eventId: String, rsvpId: String) =
        apiCallUnit { api.undoCheckIn(orgSlug, eventId, RsvpIdRequest(rsvpId)) }
            .onSuccess { markLocally(eventId, rsvpId, null, offlineDay(eventId)) }

    override suspend fun lookup(orgSlug: String, eventId: String, query: String): AppResult<List<GuestDto>> {
        val q = query.trim()
        if (q.length < 2) return AppResult.Failure(AppError.InvalidRequest("Type at least 2 letters to search."))
        return apiCall { api.checkInLookup(orgSlug, eventId, q) }.map { it.rows }
    }

    override suspend fun stats(orgSlug: String, eventId: String) = apiCall { api.checkInStats(orgSlug, eventId) }

    /** The offline copy mirrors server check-ins; a local database error must not fail the check-in itself. */
    private suspend fun markLocally(eventId: String, rsvpId: String, checkedInAt: String?, day: String?) {
        runCatching { markRow(eventId, rsvpId, checkedInAt, day) }
    }

    /** Records a check-in (or its undo, [checkedInAt] null) on the saved row, per day where the roster is per-day. */
    private suspend fun markRow(eventId: String, rsvpId: String, checkedInAt: String?, day: String?) {
        val meta = rosterDao.meta(eventId)
        if (meta == null || !meta.dailyCheckIn || day == null) {
            rosterDao.markCheckedIn(eventId, rsvpId, checkedInAt)
            return
        }
        val row = rosterDao.find(eventId, rsvpId) ?: return
        val days = decodeDayMap(row.dayCheckInsJson).toMutableMap()
        if (checkedInAt == null) days.remove(day) else days[day] = checkedInAt
        val onRosterDay = if (day == meta.rosterDay) checkedInAt else row.checkedInAt
        rosterDao.markDayCheckIns(eventId, rsvpId, NetworkJson.encodeToString(dayMapSerializer, days), onRosterDay)
    }

    override suspend fun downloadRoster(orgSlug: String, eventId: String): AppResult<RosterInfo> = try {
        saveRoster(orgSlug, eventId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppResult.Failure(AppError.Unknown("Couldn't save the guest list on this phone. Check the free space and try again."))
    }

    private suspend fun saveRoster(orgSlug: String, eventId: String): AppResult<RosterInfo> {
        val userId = owner.currentUserId() ?: return AppResult.Failure(AppError.Unauthenticated())
        return apiCall { api.checkInRoster(orgSlug, eventId) }.map { roster ->
            val daily = roster.dailyCheckIn && roster.checkInDays.isNotEmpty()
            val rows = roster.rows.map { row -> row.toEntity(orgSlug, eventId, roster.generatedAt, daily) }
            val meta = RosterMetaEntity(
                eventId = eventId,
                orgSlug = orgSlug,
                ownerUserId = userId,
                generatedAt = roster.generatedAt,
                isGrouped = roster.isGrouped,
                dailyCheckIn = daily,
                checkInDaysJson = if (daily) NetworkJson.encodeToString(daysSerializer, roster.checkInDays) else null,
                rosterDay = roster.rosterDay.takeIf { daily && OfflineCheckInRules.isDay(it) },
                timezone = roster.timezone.takeIf { daily },
                checkInDayStartMinute = roster.checkInDayStartMinute.takeIf { daily },
            )
            rosterDao.replaceRoster(meta, rows)
            // Re-apply queued offline check-ins on top of the fresh copy. An entry queued
            // without a day counts, like on the server, for the day its scan time falls on.
            pendingDao.forEvent(eventId).forEach { markRow(eventId, it.rsvpId, it.checkedInAt, it.day.ifEmpty { null } ?: dayOf(meta, it.checkedInAt)) }
            RosterInfo(roster.generatedAt, rows.size)
        }
    }

    /**
     * Only hashes reach the database (contract 1.4.0). The server's hash is
     * used when it is well formed; an older server sends only the raw token,
     * which is hashed here in memory. Either way the raw value is dropped.
     */
    private fun RosterRowDto.toEntity(orgSlug: String, eventId: String, generatedAt: String, daily: Boolean) = RosterRowEntity(
        eventId = eventId,
        rsvpId = rsvpId,
        orgSlug = orgSlug,
        displayName = displayName,
        email = email,
        status = status,
        checkedInAt = checkedInAt,
        registeredAt = registeredAt,
        isGuest = isGuest,
        ticketTokenSha256 = ticketTokenHash.takeIf(OfflineCheckInRules::isSha256Hex) ?: ticketToken?.let(::sha256Hex),
        checkInDetailsJson = NetworkJson.encodeToString(detailsSerializer, checkInDetails),
        registrationDetailsJson = NetworkJson.encodeToString(detailsSerializer, registrationDetails),
        generatedAt = generatedAt,
        passScanCodeSha256 = passScanCodeHash.takeIf(OfflineCheckInRules::isSha256Hex) ?: passScanCode?.let(::sha256Hex),
        dayCheckInsJson = if (daily) NetworkJson.encodeToString(dayMapSerializer, dayCheckIns.orEmpty()) else null,
    )

    override suspend fun rosterInfo(eventId: String) =
        runCatching { RosterInfo(rosterDao.generatedAt(eventId), rosterDao.count(eventId)) }.getOrElse { RosterInfo(null, 0) }

    /** Re-reads today's day every minute, so an open list rolls over at the day-start minute. */
    override fun observeRoster(eventId: String): Flow<List<OfflineGuest>> =
        combine(rosterDao.observeRoster(eventId), dayTicks(eventId)) { rows, day -> rows.map { it.toOffline(day) } }

    private fun dayTicks(eventId: String): Flow<String?> = flow {
        while (true) {
            emit(offlineDay(eventId))
            delay(DAY_CHECK_MILLIS)
        }
    }.distinctUntilChanged()

    override suspend fun findOfflineByCode(eventId: String, rawInput: String): OfflineGuest? =
        (matchOfflineCode(eventId, rawInput) as? OfflineCodeMatch.Found)?.guest

    /**
     * Parses [rawInput] exactly as the server parses `rawInput`, hashes it and
     * compares with the ticket hashes, then (for a pass-shaped code) the pass
     * hashes, as the web desk's `matchOfflineAttendee` does.
     */
    override suspend fun matchOfflineCode(eventId: String, rawInput: String): OfflineCodeMatch {
        val token = CheckInPayload.extractToken(rawInput).ifEmpty { return OfflineCodeMatch.NotFound }
        val hash = sha256Hex(token)
        val day = offlineDay(eventId)
        rosterDao.findByTokenHash(eventId, hash)?.let { return OfflineCodeMatch.Found(it.toOffline(day)) }
        if (!OfflineCheckInRules.isScanCodeShape(token)) return OfflineCodeMatch.NotFound
        rosterDao.findByPassHash(eventId, hash)?.let { return OfflineCodeMatch.Found(it.toOffline(day)) }
        // Events outside any group never accept pass codes: the same answer as an unknown ticket.
        return if (rosterDao.meta(eventId)?.isGrouped == true) OfflineCodeMatch.PassNeedsConnection else OfflineCodeMatch.NotFound
    }

    override suspend fun findOfflineByRsvp(eventId: String, rsvpId: String): OfflineGuest? =
        rosterDao.find(eventId, rsvpId)?.toOffline(offlineDay(eventId))

    override suspend fun searchOffline(eventId: String, query: String): List<OfflineGuest> {
        val day = offlineDay(eventId)
        return rosterDao.search(eventId, query.trim()).map { it.toOffline(day) }
    }

    /** Today's event day for a per-day roster, worked out offline like the server; null otherwise. */
    private suspend fun offlineDay(eventId: String): String? {
        val meta = runCatching { rosterDao.meta(eventId) }.getOrNull() ?: return null
        return dayAt(meta, clock())
    }

    private fun dayAt(meta: RosterMetaEntity, instant: Instant): String? {
        if (!meta.dailyCheckIn) return null
        val days = decodeDays(meta.checkInDaysJson).map { it.date }.filter(OfflineCheckInRules::isDay).sorted()
        return OfflineCheckInRules.checkInDay(days, meta.timezone, meta.checkInDayStartMinute, instant)
    }

    private fun dayOf(meta: RosterMetaEntity, checkedInAt: String): String? =
        runCatching { Instant.parse(checkedInAt) }.getOrNull()?.let { dayAt(meta, it) }

    override suspend fun recordOfflineCheckIn(orgSlug: String, eventId: String, rsvpId: String, force: Boolean) {
        val now = clock()
        val day = offlineDay(eventId)
        pendingDao.enqueue(
            PendingCheckInEntity(
                orgSlug = orgSlug,
                eventId = eventId,
                rsvpId = rsvpId,
                checkedInAt = now.toString(),
                force = force,
                createdAt = now.toEpochMilli(),
                clientMutationId = UUID.randomUUID().toString(),
                day = day.orEmpty(),
                // Never "": an entry without a known account is kept but never sent automatically.
                ownerUserId = owner.currentUserId() ?: PendingCheckInEntity.OWNER_UNKNOWN,
                ownerLabel = owner.currentUserLabel().orEmpty(),
            ),
        )
        markRow(eventId, rsvpId, now.toString(), day)
        syncScheduler.schedule()
    }

    override suspend fun undoOfflineCheckIn(eventId: String, rsvpId: String): Boolean {
        val day = offlineDay(eventId)
        if (pendingDao.removeOne(eventId, rsvpId, day.orEmpty()) == 0) return false
        markRow(eventId, rsvpId, null, day)
        return true
    }

    override fun observePending(eventId: String): Flow<List<PendingCheckInEntity>> =
        pendingDao.observeForEvent(eventId).map { rows ->
            val me = owner.currentUserId()
            rows.filter { it.ownerUserId == me }
        }

    override fun observePendingCount() = pendingDao.observeTotalCount()

    override fun observeWaitingForOtherAccounts(eventId: String): Flow<List<WaitingCheckIns>> =
        pendingDao.observeForEvent(eventId).map { rows ->
            val me = owner.currentUserId()
            rows.filter { it.ownerUserId != me }
                .groupBy { it.ownerUserId }
                .map { (ownerId, entries) -> WaitingCheckIns(ownerId, entries.firstOrNull { it.ownerLabel.isNotBlank() }?.ownerLabel, entries.size) }
        }

    override suspend fun discardWaiting(eventId: String, ownerUserId: String): Int {
        // This account's own queue is never discarded from here.
        if (ownerUserId == owner.currentUserId()) return 0
        return pendingDao.deleteOwnedBy(eventId, ownerUserId)
    }

    override suspend fun claimUnknownWaiting(eventId: String): Int {
        val me = owner.currentUserId() ?: return 0
        val claimed = pendingDao.reassign(eventId, PendingCheckInEntity.OWNER_UNKNOWN, me, owner.currentUserLabel().orEmpty())
        if (claimed > 0) syncScheduler.schedule()
        return claimed
    }

    /**
     * Sends the queue in order, [SYNC_BATCH] at a time (the server takes up to
     * 500, but charges every write against a per-user allowance of 300 a minute,
     * so smaller batches waste nothing). Each batch's results are applied before
     * the next is sent, clearing entries by `completedMutationIds` when the
     * server sends them (contract 1.1.0) and by rsvp id otherwise.
     *
     * Nothing is ever dropped: failed entries stay queued with their reason.
     * When the server is out of allowance (items answered "Too many check-ins
     * to sync…", or a whole-request 429) the sync stops there, the rest stays
     * queued untouched, and a background retry is scheduled after the server's
     * Retry-After. Any other error stops the sync and is returned; batches
     * already applied are not resent. Every entry carries its idempotency key,
     * so a resent batch never double-counts.
     */
    override suspend fun syncPending(orgSlug: String, eventId: String): AppResult<SyncCheckInsResultDto> =
        syncMutex.withLock { syncLocked(orgSlug, eventId) }.result

    /** [overAllowance]: the server had no allowance left, so syncing other events now would be refused too. */
    private class EventSync(val result: AppResult<SyncCheckInsResultDto>, val overAllowance: Boolean = false)

    private suspend fun syncLocked(orgSlug: String, eventId: String): EventSync {
        val userId = owner.currentUserId() ?: return EventSync(AppResult.Failure(AppError.Unauthenticated()))
        // Only this account's entries: other accounts' wait for their own sign-in.
        val pending = pendingDao.forEvent(eventId).filter { it.ownerUserId == userId }
        if (pending.isEmpty()) return EventSync(AppResult.Success(SyncCheckInsResultDto()))
        val synced = mutableListOf<String>()
        val alreadyCheckedIn = mutableListOf<String>()
        val failed = mutableListOf<SyncFailureDto>()
        val completed = mutableListOf<String>()
        var anyCompletedIds = false
        var overAllowance = false
        for (batch in pending.chunked(SYNC_BATCH)) {
            val request = SyncCheckInsRequest(
                batch.map { OfflineCheckInDto(it.rsvpId, it.checkedInAt, it.force, it.clientMutationId, it.day.ifEmpty { null }) },
            )
            when (val result = apiCall { api.syncCheckIns(orgSlug, eventId, request) }) {
                is AppResult.Failure -> {
                    val error = result.error
                    if (error is AppError.RateLimited) {
                        syncScheduler.scheduleAfter(retryDelaySeconds(error.retryAfterSeconds))
                        // Earlier batches were applied: report them; the rest stays queued.
                        if (synced.isNotEmpty() || alreadyCheckedIn.isNotEmpty() || failed.isNotEmpty()) {
                            overAllowance = true
                            break
                        }
                    }
                    return EventSync(result)
                }
                is AppResult.Success -> {
                    val data = result.data
                    applyBatch(eventId, batch, data)
                    synced += data.syncedIds
                    alreadyCheckedIn += data.alreadyCheckedInIds
                    failed += data.failed
                    data.completedMutationIds?.let {
                        anyCompletedIds = true
                        completed += it
                    }
                    if (data.failed.any { isOverAllowance(it.error) }) {
                        syncScheduler.scheduleAfter(RATE_LIMIT_RETRY_SECONDS)
                        overAllowance = true
                        break
                    }
                }
            }
        }
        return EventSync(AppResult.Success(SyncCheckInsResultDto(synced, alreadyCheckedIn, failed, completed.takeIf { anyCompletedIds })), overAllowance)
    }

    private suspend fun applyBatch(eventId: String, batch: List<PendingCheckInEntity>, data: SyncCheckInsResultDto) {
        val completedIds = data.completedMutationIds
        if (completedIds != null) {
            if (completedIds.isNotEmpty()) pendingDao.removeByMutationIds(completedIds)
        } else {
            // An older server (or an event without per-day check-in): settled by rsvp id,
            // clearing only the entries this batch sent.
            val done = (data.syncedIds + data.alreadyCheckedInIds).toSet()
            val ids = batch.filter { it.rsvpId in done }.map { it.clientMutationId }
            if (ids.isNotEmpty()) pendingDao.removeByMutationIds(ids)
        }
        val sentIds = batch.map { it.clientMutationId }.toSet()
        data.failed.forEach { failure ->
            // Over the allowance is not the entry's fault: it stays queued untouched.
            if (isOverAllowance(failure.error)) return@forEach
            val mutationId = failure.clientMutationId
            if (mutationId != null && mutationId in sentIds) {
                pendingDao.markFailedByMutationId(mutationId, failure.error)
            } else {
                pendingDao.markFailed(eventId, failure.rsvpId, failure.error)
            }
        }
    }

    /**
     * Every event with this account's queued check-ins. Stops for this run as
     * soon as the server is out of allowance (a 429, or items answered "Too many
     * check-ins to sync…"): the other events would be refused too, and the
     * retry after Retry-After picks them up.
     */
    override suspend fun syncAllPending(): AppResult<Unit> {
        val userId = owner.currentUserId() ?: return AppResult.Failure(AppError.Unauthenticated())
        val byEvent = pendingDao.all().filter { it.ownerUserId == userId }.groupBy { it.orgSlug to it.eventId }
        var lastFailure: AppResult.Failure? = null
        for ((orgSlug, eventId) in byEvent.keys) {
            val sync = syncMutex.withLock { syncLocked(orgSlug, eventId) }
            val result = sync.result
            if (result is AppResult.Failure) lastFailure = result
            val stop = sync.overAllowance ||
                (result is AppResult.Failure && (result.error is AppError.Unauthenticated || result.error is AppError.RateLimited))
            if (stop) break
        }
        return lastFailure ?: AppResult.Success(Unit)
    }

    private fun RosterRowEntity.toOffline(day: String?) = OfflineGuest(
        rsvpId = rsvpId,
        displayName = displayName,
        email = email,
        status = status,
        checkedInAt = if (day == null) checkedInAt else decodeDayMap(dayCheckInsJson)[day],
        isGuest = isGuest,
        checkInDetails = runCatching { NetworkJson.decodeFromString(detailsSerializer, checkInDetailsJson) }.getOrDefault(emptyList()),
        registrationDetails = runCatching { NetworkJson.decodeFromString(detailsSerializer, registrationDetailsJson) }.getOrDefault(emptyList()),
        checkInDay = day,
    )

    private fun decodeDayMap(json: String?): Map<String, String> =
        json?.let { runCatching { NetworkJson.decodeFromString(dayMapSerializer, it) }.getOrNull() }.orEmpty()

    private fun decodeDays(json: String?): List<CheckInDayDto> =
        json?.let { runCatching { NetworkJson.decodeFromString(daysSerializer, it) }.getOrNull() }.orEmpty()

    companion object {
        /** Server cap on `checkIns` per `POST …/check-in/sync` (`.max(500)`). */
        const val MAX_SYNC_BATCH = 500

        /** What the app sends per request: a third of the per-user allowance of 300 writes a minute. */
        const val SYNC_BATCH = 100

        /** The server's sync allowance is per minute. */
        const val RATE_LIMIT_RETRY_SECONDS = 60L

        /** How often an open guest list re-checks today's event day. */
        private const val DAY_CHECK_MILLIS = 60_000L

        /** `OFFLINE_SYNC_RATE_LIMITED` in the server's lib/checkIn.ts. */
        private const val OVER_ALLOWANCE_PREFIX = "Too many check-ins to sync"

        fun isOverAllowance(error: String): Boolean = error.startsWith(OVER_ALLOWANCE_PREFIX)

        internal fun retryDelaySeconds(retryAfter: Long?): Long = (retryAfter ?: RATE_LIMIT_RETRY_SECONDS).coerceIn(1, 3_600)
    }
}
