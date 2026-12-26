package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.map
import com.twilighty.yuyu.core.common.result.onSuccess
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.error.apiCallUnit
import com.twilighty.yuyu.core.network.model.FollowStatus
import com.twilighty.yuyu.core.network.model.FollowedOrganisationDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What a follow request did. */
enum class FollowOutcome {
    /** A verified account follows at once. */
    Following,

    /** A confirmation link went to the account's address; nothing changes until it is opened. */
    ConfirmationSent,
}

/**
 * Following organisations (docs/MOBILE_API.md "GET /me/following", docs/FOLLOWERS.md),
 * on servers since the release with contract 1.10.0: check [isAvailable]
 * first. Follow and unfollow are idempotent and rate limited per user.
 */
interface FollowingRepository {
    /** True only when the server is known to have following; asked again when it couldn't tell. */
    suspend fun isAvailable(): Boolean

    /** Slugs this account follows, from the last successful [following] in this session; null before that. */
    val followedSlugs: StateFlow<Set<String>?>

    /** `GET /me/following`: newest last, as the server sends them. */
    suspend fun following(): AppResult<List<FollowedOrganisationDto>>

    /** Whether the account follows [orgSlug], loading the list once per session. */
    suspend fun isFollowing(orgSlug: String): AppResult<Boolean>

    suspend fun follow(orgSlug: String): AppResult<FollowOutcome>

    suspend fun unfollow(orgSlug: String): AppResult<Unit>
}

@Singleton
class FollowingRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
    private val capabilities: ServerCapabilities,
) : FollowingRepository {
    private val slugs = MutableStateFlow<Set<String>?>(null)
    override val followedSlugs: StateFlow<Set<String>?> = slugs.asStateFlow()

    override suspend fun isAvailable(): Boolean = capabilities.supports(MobileFeature.FOLLOWING)

    override suspend fun following(): AppResult<List<FollowedOrganisationDto>> =
        apiCall { api.following() }.map { it.organisations }.onSuccess { list -> slugs.value = list.map { it.slug }.toSet() }

    override suspend fun isFollowing(orgSlug: String): AppResult<Boolean> {
        slugs.value?.let { return AppResult.Success(orgSlug in it) }
        return following().map { list -> list.any { it.slug == orgSlug } }
    }

    override suspend fun follow(orgSlug: String): AppResult<FollowOutcome> =
        apiCall { api.follow(orgSlug) }.map { result ->
            // An answer this app doesn't know changed nothing it can show.
            if (result.status == FollowStatus.FOLLOWING) FollowOutcome.Following else FollowOutcome.ConfirmationSent
        }.onSuccess { outcome ->
            if (outcome == FollowOutcome.Following) slugs.update { it?.plus(orgSlug) }
        }

    override suspend fun unfollow(orgSlug: String): AppResult<Unit> =
        apiCallUnit { api.unfollow(orgSlug) }.onSuccess { slugs.update { it?.minus(orgSlug) } }

    internal fun clear() {
        slugs.value = null
    }

    /** Forgets the follows when the account's local data is cleared (sign-out, server change). */
    class Cleaner @Inject constructor(private val repository: FollowingRepositoryImpl) : LocalDataCleaner {
        override suspend fun clear() = repository.clear()
    }
}
