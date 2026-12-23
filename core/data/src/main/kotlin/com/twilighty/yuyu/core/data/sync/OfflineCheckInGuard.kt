package com.twilighty.yuyu.core.data.sync

import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.database.dao.PendingCheckInDao
import com.twilighty.yuyu.core.database.dao.RosterDao
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps offline check-in data with the account it belongs to. An explicit
 * sign-out already wipes the whole database; this covers the session ending
 * some other way (refresh refused, session revoked, 180-day limit):
 *
 * - signed out: every saved guest list (names, emails, answers) is deleted at
 *   once. Queued check-ins stay, unsent, so nothing from the door is lost if
 *   the same person signs back in.
 * - signed in: guest lists and queued check-ins of any other account are
 *   deleted, never shown or sent under this one; then, if check-ins are still
 *   waiting, a sync is scheduled (background sync stops when the session ends).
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

    /** Call once at app start. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            auth.sessionState
                .map { state ->
                    when (state) {
                        SessionState.Loading -> Account.Unknown
                        is SessionState.SignedIn -> Account.User(state.user.id)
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
        data class User(val id: String) : Account
    }

    internal suspend fun onAccount(account: Account) {
        when (account) {
            Account.Unknown -> Unit
            Account.None -> rosterDao.clearAll()
            is Account.User -> {
                rosterDao.deleteNotOwnedBy(account.id)
                pendingDao.deleteNotOwnedBy(account.id)
                pendingDao.adoptUnowned(account.id)
                if (pendingDao.all().isNotEmpty()) scheduler.schedule()
            }
        }
    }
}
