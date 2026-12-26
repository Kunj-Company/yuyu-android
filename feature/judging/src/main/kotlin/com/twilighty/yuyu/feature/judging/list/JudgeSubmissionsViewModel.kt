package com.twilighty.yuyu.feature.judging.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.data.repository.JudgingRepository
import com.twilighty.yuyu.core.data.repository.JudgingRepositoryImpl
import com.twilighty.yuyu.core.network.model.JudgeCountsDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionFilter
import com.twilighty.yuyu.core.network.model.JudgingStatus
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The web judge list's filters, in display order. */
enum class JudgeFilter(val label: String, val apiValue: String) {
    All("All", JudgeSubmissionFilter.ALL),
    ToScore("To score", JudgeSubmissionFilter.TODO),
    InProgress("In progress", JudgeSubmissionFilter.IN_PROGRESS),
    Reviewed("Reviewed", JudgeSubmissionFilter.REVIEWED),
    ;

    fun count(counts: JudgeCountsDto): Int = when (this) {
        All -> counts.all
        ToScore -> counts.todo
        InProgress -> counts.inProgress
        Reviewed -> counts.reviewed
    }
}

/** Why the list can't show: the event isn't a judging event for this person, or no permission. */
enum class ListBlock { NotFound, Forbidden }

data class JudgeSubmissionsUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val judgingStatus: String? = null,
    /** Rubric size, for "2 of 4 scored"; null until the rubric loads. */
    val criteriaCount: Int? = null,
    val counts: JudgeCountsDto = JudgeCountsDto(),
    val filter: JudgeFilter = JudgeFilter.All,
    val query: String = "",
    val submissions: List<JudgeSubmissionDto> = emptyList(),
    val nextCursor: String? = null,
    val error: String? = null,
    val blocked: ListBlock? = null,
    val message: String? = null,
) {
    val hasMore: Boolean get() = nextCursor != null

    /** Scoring is possible: judging is open and there is a rubric. */
    val canScore: Boolean get() = judgingStatus == JudgingStatus.OPEN && (criteriaCount ?: 0) > 0

    /** "Score next project" shows while something is left to score. */
    val showScoreNext: Boolean get() = canScore && counts.todo > 0

    /** Every project this judge may score has a submitted review. */
    val allReviewed: Boolean get() = canScore && counts.all > 0 && counts.todo == 0

    val searching: Boolean get() = query.isNotBlank()

    fun emptyText(): String = when {
        searching -> "No projects match that search."
        filter == JudgeFilter.ToScore -> "Nothing left to score. Every review is submitted."
        filter == JudgeFilter.InProgress -> "No reviews in progress."
        filter == JudgeFilter.Reviewed -> "You haven't submitted any reviews yet."
        else -> "No projects in this view."
    }
}

/**
 * The judge's list of projects: the server's filters with their totals, a
 * search, 25 a page by cursor, and this judge's own progress on each project.
 * Only this judge's own work is ever loaded; nothing is cached.
 */
@HiltViewModel
class JudgeSubmissionsViewModel @Inject constructor(
    private val repository: JudgingRepository,
) : ViewModel() {
    private val state = MutableStateFlow(JudgeSubmissionsUiState())
    val uiState: StateFlow<JudgeSubmissionsUiState> = state.asStateFlow()

    private var orgSlug = ""
    private var eventId = ""
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var generation = 0

    fun start(orgSlug: String, eventId: String) {
        if (this.orgSlug == orgSlug && this.eventId == eventId) return
        this.orgSlug = orgSlug
        this.eventId = eventId
        reload(withRubric = true)
    }

    fun setFilter(filter: JudgeFilter) {
        if (filter == state.value.filter) return
        state.update { it.copy(filter = filter) }
        reload()
    }

    /** Search waits for typing to pause, as on the web. */
    fun onQueryChange(query: String) {
        val text = query.take(JudgingRepositoryImpl.MAX_QUERY_LENGTH)
        if (text == state.value.query) return
        state.update { it.copy(query = text) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            reload()
        }
    }

    /** Pull to refresh, and coming back from scoring: progress and totals change. */
    fun refresh() = reload(refreshing = true, withRubric = true)

    fun retry() = reload(withRubric = true)

    fun loadMore() {
        val s = state.value
        val cursor = s.nextCursor ?: return
        if (s.loadingMore || s.loading) return
        val gen = generation
        state.update { it.copy(loadingMore = true) }
        loadJob = viewModelScope.launch {
            val result = repository.submissions(orgSlug, eventId, s.filter.apiValue, s.query, cursor)
            if (gen != generation) return@launch
            state.update {
                when (result) {
                    is AppResult.Success -> {
                        val known = it.submissions.map(JudgeSubmissionDto::id).toSet()
                        it.copy(
                            loadingMore = false,
                            submissions = it.submissions + result.data.submissions.filterNot { row -> row.id in known },
                            nextCursor = result.data.nextCursor,
                            counts = result.data.counts,
                            judgingStatus = result.data.judgingStatus,
                        )
                    }
                    is AppResult.Failure -> it.copy(loadingMore = false, message = result.error.displayMessage)
                }
            }
        }
    }

    fun messageShown() = state.update { it.copy(message = null) }

    private fun reload(refreshing: Boolean = false, withRubric: Boolean = false) {
        if (orgSlug.isEmpty()) return
        loadJob?.cancel()
        val gen = ++generation
        val s = state.value
        state.update {
            if (refreshing) it.copy(refreshing = true, loadingMore = false) else it.copy(loading = true, loadingMore = false, error = null)
        }
        loadJob = viewModelScope.launch {
            val rubric = if (withRubric) async { repository.criteria(orgSlug, eventId) } else null
            val result = repository.submissions(orgSlug, eventId, s.filter.apiValue, s.query, cursor = null)
            val criteria = rubric?.await()
            if (gen != generation) return@launch
            state.update { current ->
                val withCriteria = (criteria as? AppResult.Success)?.data?.let {
                    current.copy(criteriaCount = it.criteria.size, judgingStatus = it.judgingStatus)
                } ?: current
                when (result) {
                    is AppResult.Success -> withCriteria.withPage(result.data)
                    is AppResult.Failure -> withCriteria.failed(result.error, refreshing)
                }
            }
        }
    }

    private fun JudgeSubmissionsUiState.withPage(page: JudgeSubmissionPageDto) = copy(
        loading = false,
        refreshing = false,
        judgingStatus = page.judgingStatus,
        counts = page.counts,
        submissions = page.submissions.distinctBy { it.id },
        nextCursor = page.nextCursor,
        error = null,
        blocked = null,
    )

    private fun JudgeSubmissionsUiState.failed(error: AppError, refreshing: Boolean): JudgeSubmissionsUiState {
        val blocked = when (error) {
            is AppError.NotFound -> ListBlock.NotFound
            is AppError.Forbidden -> ListBlock.Forbidden
            else -> null
        }
        return if (refreshing && submissions.isNotEmpty() && blocked == null) {
            copy(refreshing = false, message = error.displayMessage)
        } else {
            copy(
                loading = false,
                refreshing = false,
                submissions = emptyList(),
                nextCursor = null,
                error = error.displayMessage,
                blocked = blocked,
            )
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}
