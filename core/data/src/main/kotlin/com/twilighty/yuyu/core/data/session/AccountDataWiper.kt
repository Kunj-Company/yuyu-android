package com.twilighty.yuyu.core.data.session

import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.database.YuyuDatabase
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Removes what belongs to the signed-in account: the Room cache and every
 * feature's [LocalDataCleaner] (scheduled reminders, drafts, organiser
 * preferences). The one cleanup path for every way a session ends.
 */
interface AccountDataWiper {
    /**
     * [keepUnsentCheckIns]: keep check-ins scanned offline that haven't reached the
     * server yet, so nothing from the door is lost if the same person signs back in
     * (the offline check-in guard decides what happens to them at the next sign-in).
     */
    suspend fun wipe(keepUnsentCheckIns: Boolean)
}

@Singleton
class RoomAccountDataWiper @Inject constructor(
    private val database: YuyuDatabase,
    private val cleaners: Set<@JvmSuppressWildcards LocalDataCleaner>,
) : AccountDataWiper {
    override suspend fun wipe(keepUnsentCheckIns: Boolean) {
        withContext(Dispatchers.IO) {
            val pending = database.pendingCheckInDao()
            val keep = if (keepUnsentCheckIns) runCatching { pending.all() }.getOrDefault(emptyList()) else emptyList()
            database.clearAllTables()
            keep.forEach { runCatching { pending.enqueue(it) } }
        }
        // One feature's failure must never leave another feature's data behind.
        for (cleaner in cleaners) runCatching { cleaner.clear() }
    }
}

/**
 * Wipes the account's local data after its session ended without the person
 * signing out (refused, expired, or an interrupted refresh). [SessionStore]
 * leaves a marker on disk when that happens, so a session that ended in a
 * background process is cleaned up at the next start ([runPending] from
 * `AuthRepository.initialize`); while the app runs, [start] reacts at once.
 * Unsent offline check-ins are kept.
 */
@Singleton
class ForcedSignOutCleanup @Inject constructor(
    private val sessionStore: SessionStore,
    private val wiper: AccountDataWiper,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val mutex = Mutex()

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch { sessionStore.signedOutEvents.collect { runCatching { runPending() } } }
    }

    suspend fun runPending() = mutex.withLock {
        if (!sessionStore.accountWipePending()) return@withLock
        // Signed in again meanwhile: that is a new session, leave its data alone.
        if (sessionStore.session.value != null) {
            sessionStore.accountWipeDone()
            return@withLock
        }
        wiper.wipe(keepUnsentCheckIns = true)
        sessionStore.accountWipeDone()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AccountDataWiperModule {
    @Binds
    abstract fun bindsAccountDataWiper(impl: RoomAccountDataWiper): AccountDataWiper
}
