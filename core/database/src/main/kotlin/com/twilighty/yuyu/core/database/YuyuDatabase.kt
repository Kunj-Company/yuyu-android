package com.twilighty.yuyu.core.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import com.twilighty.yuyu.core.database.dao.CachedScheduleDao
import com.twilighty.yuyu.core.database.dao.CachedTicketDao
import com.twilighty.yuyu.core.database.dao.PendingCheckInDao
import com.twilighty.yuyu.core.database.dao.RosterDao
import com.twilighty.yuyu.core.database.entity.CachedScheduleEntity
import com.twilighty.yuyu.core.database.entity.CachedTicketEntity
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import com.twilighty.yuyu.core.database.entity.RosterMetaEntity
import com.twilighty.yuyu.core.database.entity.RosterRowEntity

/**
 * Local cache only: the server stays the source of truth. Schemas are exported
 * to `core/database/schemas/`; bump [version] with an explicit migration (or
 * `@AutoMigration`) whenever an entity changes. The whole database is wiped on
 * sign-out and when switching servers.
 */
@Database(
    entities = [
        CachedTicketEntity::class,
        RosterRowEntity::class,
        PendingCheckInEntity::class,
        CachedScheduleEntity::class,
        RosterMetaEntity::class,
    ],
    version = 4,
    exportSchema = true,
    // 2: cached_schedules (offline programme for organisers). 3: its venue and map link.
    // 4: roster_meta, hashed pass codes and per-day check-ins in the roster, and the
    //    queue's day and owner (one entry per person and day).
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
abstract class YuyuDatabase : RoomDatabase() {
    abstract fun cachedTicketDao(): CachedTicketDao
    abstract fun rosterDao(): RosterDao
    abstract fun pendingCheckInDao(): PendingCheckInDao
    abstract fun cachedScheduleDao(): CachedScheduleDao

    companion object {
        const val NAME = "yuyu.db"
    }
}
