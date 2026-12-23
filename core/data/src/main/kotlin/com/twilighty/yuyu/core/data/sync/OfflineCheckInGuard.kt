package com.twilighty.yuyu.core.data.sync

import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.database.dao.PendingCheckInDao
import com.twilighty.yuyu.core.database.dao.RosterDao
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The one place that keeps offline check-in data with the account it belongs
 * to when the session changes without an explicit sign-out (an explicit
 * sign-out, after its unsynced warning, wipes the whole database). The session
 * can end on the server's say-so (refresh refused, session revoked, 180-day
 * limit); call [onSessionEnded] and [onSignedIn] from any such path rather
 * than adding another cleanup.
 *
 * - Session ended: every saved guest list (names, emails, answers) is deleted
 *   at once. Queued check-ins stay, unsent.
 * - Signed in: guest lists another account downloaded are deleted. Queued
 *   check-ins of other accounts are **kept**, never sent under this account,
 *   and shown as waiting for their account; only an explicit, confirmed choice
 *   in the scanner discards them. A waiting sync of this account's own
 *   check-ins is scheduled (background sync stops when the session ends).
 *
 * A session that ends inside a worker-only process (no screen, so the auth
 * state is never loaded there) is handled at the next app start.
 */
@Singleton
class OfflineCheckInGuard @Inject constructor(
    private val auth: AuthRepository,
    private val rosterDao: RosterDao,
    private val pendingDao: PendingCheckInDao,
    private val scheduler: CheckInSyncScheduler,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    @Volatile private var started = false

    /** Whether this process has seen its first settled session state (see [onAccount]). */
    private var firstStateSeen = false

    /** Call once at app start. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            auth.sessionState
                .map { state ->
                    when (state) {
                        SessionState.Loading -> Account.Unknown
                        is SessionState.SignedIn -> Account.User(state.user.id, state.user.email ?: state.user.name.orEmpty())
                        else -> Account.None
                    }
                }
                .distinctUntilChanged()
                .collect { runCatching { onAccount(it) } }
        }
    }

    internal sealed interface Account {
        data object Unknown : Account
        data object None : Account
        data class User(val id: String, val label: String) : Account
    }

    internal suspend fun onAccount(account: Account) {
        if (account == Account.Unknown) return
        if (!firstStateSeen) {
            firstStateSeen = true
            // Check-ins queued before owners were recorded: the session that survived the
            // upgrade is the one that queued them (signing out wipes the queue). If none
            // survived, nobody can tell, so they wait for an explicit choice.
            when (account) {
                is Account.User -> pendingDao.resolvePreUpgrade(account.id, account.label)
                else -> pendingDao.resolvePreUpgrade(PendingCheckInEntity.OWNER_UNKNOWN, "")
            }
        }
        when (account) {
            is Account.User -> onSignedIn(account.id)
            else -> onSessionEnded()
        }
    }

    /** The session ended: delete every saved guest list; queued check-ins stay. */
    suspend fun onSessionEnded() {
        rosterDao.clearAll()
    }

    /** [userId] signed in: drop other accounts' guest lists, keep every queue, resume this account's sync. */
    suspend fun onSignedIn(userId: String) {
        rosterDao.deleteNotOwnedBy(userId)
        if (pendingDao.all().any { it.ownerUserId == userId }) scheduler.schedule()
    }
}
