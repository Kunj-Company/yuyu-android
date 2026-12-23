package com.twilighty.yuyu.core.data.sync

import com.twilighty.yuyu.core.data.session.SessionStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/** The account offline check-in data belongs to: the signed-in user, or null when signed out. */
interface OfflineCheckInOwner {
    suspend fun currentUserId(): String?

    companion object {
        /** A fixed answer, for tests and previews. */
        fun of(userId: () -> String?): OfflineCheckInOwner = object : OfflineCheckInOwner {
            override suspend fun currentUserId(): String? = userId()
        }
    }
}

class SessionOfflineCheckInOwner @Inject constructor(
    private val sessionStore: SessionStore,
) : OfflineCheckInOwner {
    /** Loads the stored session first, so a background sync in a fresh process sees it too. */
    override suspend fun currentUserId(): String? = sessionStore.load()?.user?.id
}

@Module
@InstallIn(SingletonComponent::class)
abstract class OfflineCheckInOwnerModule {
    @Binds
    abstract fun bindsOfflineCheckInOwner(impl: SessionOfflineCheckInOwner): OfflineCheckInOwner
}
