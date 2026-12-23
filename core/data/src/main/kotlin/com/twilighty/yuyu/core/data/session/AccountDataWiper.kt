package com.twilighty.yuyu.core.data.session

import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.data.sync.OfflineCheckInGuard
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
 * preferences). The one cleanup path for every way a session ends; offline
 * check-in data follows [OfflineCheckInGuard]'s rules.
 */
interface AccountDataWiper {
    /**
     * [keepCheckInData]: leave the offline check-in tables (guest lists and queued
     * check-ins) to [OfflineCheckInGuard], which deletes guest lists and keeps every
     * account's unsent check-ins. False only for an explicit sign-out or server
     * change, after the person confirmed losing unsent check-ins.
     */
    suspend fun wipe(keepCheckInData: Boolean)
}

@Singleton
class RoomAccountDataWiper @Inject constructor(
    private val database: YuyuDatabase,
    private val cleaners: Set<@JvmSuppressWildcards LocalDataCleaner>,
) : AccountDataWiper {
    override suspend fun wipe(keepCheckInData: Boolean) {
        withContext(Dispatchers.IO) {
            if (keepCheckInData) clearAllTablesExcept(CHECK_IN_TABLES) else database.clearAllTables()
        }
        // One feature's failure must never leave another feature's data behind.
        for (cleaner in cleaners) runCatching { cleaner.clear() }
    }

    /** Every app table except [kept], in one transaction (observers are told on commit). */
    private fun clearAllTablesExcept(kept: Set<String>) {
        val db = database.openHelper.writableDatabase
        val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }.filter { it !in kept && it !in SYSTEM_TABLES && !it.startsWith("sqlite_") }
        database.runInTransaction(Runnable { tables.forEach { db.execSQL("DELETE FROM `$it`") } })
    }

    private companion object {
        val CHECK_IN_TABLES = setOf("pending_check_ins", "roster_rows", "roster_meta")
        val SYSTEM_TABLES = setOf("android_metadata", "room_master_table")
    }
}

/**
 * Cleans up after a session ended without the person signing out (refused,
 * expired, or an interrupted refresh). [SessionStore] leaves a marker on disk
 * when that happens, so a session that ended in a background process is
 * cleaned up at the next start ([runPending] from `AuthRepository.initialize`);
 * while the app runs, [start] reacts at once. Account data goes through
 * [AccountDataWiper]; offline check-in data through
 * [OfflineCheckInGuard.onSessionEnded] (guest lists deleted, every account's
 * unsent check-ins kept).
 */
@Singleton
class ForcedSignOutCleanup @Inject constructor(
    private val sessionStore: SessionStore,
    private val wiper: AccountDataWiper,
    // Lazy: the guard watches AuthRepository, which owns this cleanup.
    private val checkInGuard: dagger.Lazy<OfflineCheckInGuard>,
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
        wiper.wipe(keepCheckInData = true)
        runCatching { checkInGuard.get().onSessionEnded() }
        sessionStore.accountWipeDone()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AccountDataWiperModule {
    @Binds
    abstract fun bindsAccountDataWiper(impl: RoomAccountDataWiper): AccountDataWiper
}
