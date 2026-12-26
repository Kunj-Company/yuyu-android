package com.twilighty.yuyu.feature.attendee.following

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.data.repository.FollowOutcome
import com.twilighty.yuyu.core.data.repository.FollowingRepository
import com.twilighty.yuyu.core.network.model.FollowedOrganisationDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class FollowingUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val organisations: List<FollowedOrganisationDto> = emptyList(),
    /** Slugs being unfollowed. */
    val busy: Set<String> = emptySet(),
    val error: String? = null,
    val offline: Boolean = false,
    val message: String? = null,
)

/** Account → Following: the organisations this account follows, with Unfollow. */
@HiltViewModel
class FollowingViewModel @Inject constructor(private val repository: FollowingRepository) : ViewModel() {
    private val state = MutableStateFlow(FollowingUiState())
    val uiState: StateFlow<FollowingUiState> = state.asStateFlow()

    init {
        load()
    }

    fun load() {
        if (state.value.refreshing) return
        state.update { it.copy(refreshing = !it.loading, error = null) }
        viewModelScope.launch {
            when (val result = repository.following()) {
                is AppResult.Success -> state.update {
                    // Most recent follow first.
                    it.copy(loading = false, refreshing = false, offline = false, organisations = result.data.sortedByDescending { o -> o.followingSince })
                }
                is AppResult.Failure -> state.update {
                    val hasList = it.organisations.isNotEmpty()
                    it.copy(
                        loading = false,
                        refreshing = false,
                        offline = result.error is AppError.Network,
                        error = if (hasList) null else result.error.message,
                        message = if (hasList) failureMessage(result.error) else it.message,
                    )
                }
            }
        }
    }

    fun unfollow(organisation: FollowedOrganisationDto) {
        if (organisation.slug in state.value.busy) return
        state.update { it.copy(busy = it.busy + organisation.slug) }
        viewModelScope.launch {
            when (val result = repository.unfollow(organisation.slug)) {
                is AppResult.Success -> state.update {
                    it.copy(
                        busy = it.busy - organisation.slug,
                        organisations = it.organisations.filterNot { o -> o.slug == organisation.slug },
                        message = "You no longer follow ${organisation.name}.",
                    )
                }
                is AppResult.Failure -> state.update { it.copy(busy = it.busy - organisation.slug, message = failureMessage(result.error)) }
            }
        }
    }

    fun onMessageShown() = state.update { it.copy(message = null) }
}

/** A follow or unfollow failure, worded for a snackbar (a rate limit says how long to wait). */
internal fun failureMessage(error: AppError): String = when (error) {
    is AppError.Network -> "You're offline. Try again when you're connected."
    else -> error.displayMessage
}

/** What to tell the person after a follow request. */
internal fun followMessage(outcome: FollowOutcome, organisationName: String): String = when (outcome) {
    FollowOutcome.Following -> "You're following $organisationName. We'll email you when they announce a new event."
    FollowOutcome.ConfirmationSent -> "We've emailed you a confirmation link. Open it to start following $organisationName."
}
