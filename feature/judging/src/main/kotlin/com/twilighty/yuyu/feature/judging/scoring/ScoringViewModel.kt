package com.twilighty.yuyu.feature.judging.scoring

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.data.repository.JudgingRepository
import com.twilighty.yuyu.core.data.repository.JudgingRepositoryImpl
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDetailDto
import com.twilighty.yuyu.core.network.model.JudgingStatus
import com.twilighty.yuyu.feature.judging.common.NoRubricNotice
import com.twilighty.yuyu.feature.judging.common.scoreNextMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where the judge's latest changes are. */
sealed interface SaveState {
    /** Nothing changed since the project opened. */
    data object Idle : SaveState

    /** A change is waiting for typing or tapping to pause. */
    data object Pending : SaveState

    data object Saving : SaveState

    /** Every change is saved as a draft (or in the submitted review). */
    data object Saved : SaveState

    /** The latest changes aren't saved; [offline] when there was no connection. */
    data class Failed(val message: String, val offline: Boolean) : SaveState

    /** A submitted review was changed on the phone and waits for "Update review" (as on the web). */
    data object Unsaved : SaveState
}

/** "Score next project" found nothing: every review is submitted, or judging isn't open. */
data class NothingToScore(val judgingOpen: Boolean)

data class ScoringUiState(
    val loading: Boolean = true,
    /** Loading failed; retry. */
    val error: String? = null,
    /** The project isn't one this judge may score (NOT_VISIBLE), or the event stopped taking submissions. */
    val notFound: Boolean = false,
    val nothingToScore: NothingToScore? = null,
    /** A submitted review moved on and nothing is left. */
    val allDone: Boolean = false,
    val detail: JudgeSubmissionDetailDto? = null,
    val sheet: ScoreSheet = ScoreSheet(emptyList()),
    val comment: String = "",
    val save: SaveState = SaveState.Idle,
    val submitting: Boolean = false,
    /** The next project is loading after a submitted review. */
    val advancing: Boolean = false,
    /** Mark criteria without a score (after trying to submit too early). */
    val showUnscored: Boolean = false,
    /** The server said judging closed after this project loaded (JUDGING_CLOSED). */
    val frozenMessage: String? = null,
    /** Projects left to score, from "Score next project" (this one included). */
    val remaining: Int? = null,
    val message: String? = null,
    /** A criterion to scroll to (the first unscored one); consumed by the screen. */
    val scrollToCriterion: String? = null,
    val confirmLeave: Boolean = false,
) {
    val judgingStatus: String? get() = detail?.judgingStatus

    /** Scores are frozen: judging isn't OPEN (or closed meanwhile), or the rubric is empty. */
    val readOnly: Boolean
        get() = detail == null || detail.judgingStatus != JudgingStatus.OPEN || frozenMessage != null

    val submitted: Boolean get() = detail?.mySubmittedAt != null

    val canSubmit: Boolean get() = !readOnly && detail?.criteria?.isNotEmpty() == true

    /** Changes that leaving the screen would lose. */
    val hasUnsavedChanges: Boolean get() = save is SaveState.Unsaved || save is SaveState.Failed
}

/**
 * One project to score. Draft scores and the private comment autosave a
 * moment after each change (`PUT …/scores`), one request at a time; a failed
 * save keeps the changes on screen with a retry. "Submit review" sends every
 * score and the comment (`POST …/review`) and then, as on the web, opens the
 * next project the server picks. While judging is open a submitted review can
 * still be changed, but only with "Update review", never by autosave.
 *
 * Opened without a project id, it starts with "Score next project".
 * Nothing is cached: the project and the judge's scores live only here.
 */
@HiltViewModel
class ScoringViewModel @Inject constructor(
    private val repository: JudgingRepository,
    @param:ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {
    private val state = MutableStateFlow(ScoringUiState())
    val uiState: StateFlow<ScoringUiState> = state.asStateFlow()

    private var orgSlug = ""
    private var eventId = ""
    private var requestedId: String? = null
    private var started = false

    /** The project on screen. */
    @Volatile private var currentId: String? = null

    /** The comment the server has, so autosave sends it only when it changed. */
    @Volatile private var lastSavedComment = ""

    /** Local changes not yet sent. */
    @Volatile private var dirty = false
    private var debounceJob: Job? = null

    /** One write at a time, so saves and the submit reach the server in order. */
    private val writes = Mutex()

    fun start(orgSlug: String, eventId: String, submissionId: String?) {
        if (started) return
        started = true
        this.orgSlug = orgSlug
        this.eventId = eventId
        this.requestedId = submissionId
        load()
    }

    fun retry() {
        state.update { it.copy(loading = true, error = null) }
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val id = requestedId
            if (id != null) loadProject(id) else loadNext()
        }
    }

    private suspend fun loadProject(id: String) {
        when (val result = repository.submission(orgSlug, eventId, id)) {
            is AppResult.Success -> show(result.data)
            is AppResult.Failure -> loadFailed(result.error)
        }
    }

    private suspend fun loadNext() {
        when (val result = repository.next(orgSlug, eventId)) {
            is AppResult.Success -> {
                val next = result.data.next
                if (next != null) {
                    show(next)
                    state.update { it.copy(remaining = result.data.remaining) }
                } else {
                    showNothingToScore()
                }
            }
            is AppResult.Failure -> loadFailed(result.error)
        }
    }

    /** `next` is null when nothing is left or judging isn't open; the rubric read says which. */
    private suspend fun showNothingToScore() {
        val status = (repository.criteria(orgSlug, eventId) as? AppResult.Success)?.data?.judgingStatus
        currentId = null
        state.update {
            it.copy(
                loading = false,
                error = null,
                detail = null,
                nothingToScore = NothingToScore(judgingOpen = status == null || status == JudgingStatus.OPEN),
            )
        }
    }

    private fun show(detail: JudgeSubmissionDetailDto) {
        currentId = detail.submission.id
        lastSavedComment = detail.myComment.orEmpty()
        dirty = false
        debounceJob?.cancel()
        state.update {
            it.copy(
                loading = false,
                error = null,
                notFound = false,
                nothingToScore = null,
                allDone = false,
                detail = detail,
                sheet = ScoreSheet.from(detail.criteria, detail.myScores),
                comment = detail.myComment.orEmpty(),
                save = SaveState.Idle,
                showUnscored = false,
                frozenMessage = null,
                scrollToCriterion = null,
                confirmLeave = false,
            )
        }
    }

    private fun loadFailed(error: AppError) {
        state.update {
            when (error) {
                is AppError.NotFound -> it.copy(loading = false, notFound = true, detail = null)
                else -> it.copy(loading = false, error = error.displayMessage)
            }
        }
    }

    // ---- Editing -------------------------------------------------------------------------

    fun setScore(criterionId: String, score: Int) {
        val s = state.value
        if (s.readOnly || s.submitting || s.advancing) return
        val sheet = s.sheet.with(criterionId, score)
        if (sheet == s.sheet) return
        state.update { it.copy(sheet = sheet) }
        edited()
    }

    fun setComment(text: String) {
        val s = state.value
        if (s.readOnly || s.submitting || s.advancing) return
        val comment = text.take(JudgingRepositoryImpl.MAX_COMMENT_LENGTH)
        if (comment == s.comment) return
        state.update { it.copy(comment = comment) }
        edited()
    }

    private fun edited() {
        if (state.value.submitted) {
            state.update { it.copy(save = SaveState.Unsaved) }
            return
        }
        dirty = true
        state.update { it.copy(save = SaveState.Pending) }
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch {
            delay(AUTOSAVE_DELAY_MS)
            // Not a child of this wait, so a newer change never cancels a save in flight, and a
            // save that has started finishes even if the screen closes meanwhile.
            appScope.launch { persist() }
        }
    }

    /** Saves now (the "Try again" on a failed save). */
    fun retrySave() {
        if (state.value.save !is SaveState.Failed || state.value.submitted) return
        dirty = true
        debounceJob?.cancel()
        appScope.launch { persist() }
    }

    private suspend fun persist() = writes.withLock {
        val id = currentId ?: return@withLock
        val s = state.value
        if (!dirty || s.readOnly || s.submitted) return@withLock
        dirty = false
        val scores = s.sheet.toDtos()
        val comment = s.comment.takeIf { it != lastSavedComment }
        if (scores.isEmpty() && comment == null) {
            state.update { it.copy(save = SaveState.Saved) }
            return@withLock
        }
        state.update { it.copy(save = SaveState.Saving) }
        val result = repository.saveScores(orgSlug, eventId, id, scores, comment)
        if (currentId != id) return@withLock
        when (result) {
            is AppResult.Success -> {
                if (comment != null) lastSavedComment = comment
                state.update {
                    val detail = it.detail?.let { d ->
                        d.copy(submission = d.submission.copy(myReview = result.data.myReview), myScores = scores, myComment = lastSavedComment)
                    }
                    it.copy(detail = detail, save = if (dirty) SaveState.Pending else SaveState.Saved)
                }
            }
            is AppResult.Failure -> {
                dirty = true
                writeFailed(result.error, offlineMessage = "You're offline, so your latest scores aren't saved yet.")
            }
        }
    }

    /** Shared handling for a refused save or submit. */
    private fun writeFailed(error: AppError, offlineMessage: String) {
        when {
            error is AppError.Conflict && error.code == ApiErrorCode.JUDGING_CLOSED -> {
                dirty = false
                debounceJob?.cancel()
                state.update { it.copy(frozenMessage = error.message, save = SaveState.Idle, showUnscored = false, message = error.message) }
            }
            error is AppError.NotFound -> {
                dirty = false
                debounceJob?.cancel()
                state.update { it.copy(notFound = true, detail = null, save = SaveState.Idle) }
            }
            error is AppError.Network -> state.update {
                it.copy(save = if (it.submitted) SaveState.Unsaved else SaveState.Failed(offlineMessage, offline = true))
            }
            else -> state.update {
                it.copy(save = if (it.submitted) SaveState.Unsaved else SaveState.Failed(error.displayMessage, offline = false))
            }
        }
    }

    // ---- Submitting ----------------------------------------------------------------------

    /** "Submit review" (or "Update review" for a submitted one). */
    fun submit() {
        val s = state.value
        if (!s.canSubmit || s.submitting || s.advancing) {
            if (s.detail != null && s.detail.criteria.isEmpty()) state.update { it.copy(message = NoRubricNotice.body) }
            return
        }
        if (!s.sheet.complete) {
            pointAtUnscored("Score every criterion before submitting your review.")
            return
        }
        debounceJob?.cancel()
        state.update { it.copy(submitting = true) }
        viewModelScope.launch {
            var advance = false
            writes.withLock {
                val id = currentId ?: return@withLock
                val current = state.value
                val wasSubmitted = current.submitted
                val comment = current.comment
                val result = repository.submitReview(orgSlug, eventId, id, current.sheet.toDtos(), comment)
                if (currentId != id) return@withLock
                when (result) {
                    is AppResult.Success -> {
                        dirty = false
                        lastSavedComment = comment
                        val detail = result.data
                        state.update {
                            it.copy(
                                submitting = false,
                                detail = detail,
                                sheet = ScoreSheet.from(detail.criteria, detail.myScores),
                                save = SaveState.Saved,
                                showUnscored = false,
                                message = if (wasSubmitted) "Review updated." else null,
                            )
                        }
                        advance = !wasSubmitted && detail.mySubmittedAt != null
                    }
                    is AppResult.Failure -> submitFailed(result.error)
                }
            }
            if (advance) advanceToNext()
        }
    }

    private suspend fun submitFailed(error: AppError) {
        state.update { it.copy(submitting = false) }
        if (error is AppError.Conflict && error.code == ApiErrorCode.INCOMPLETE_SCORES) {
            // The scores sent are saved. If every criterion looked scored here, the rubric changed: re-read it.
            if (state.value.sheet.complete) refreshRubric()
            pointAtUnscored(error.message)
            return
        }
        if (!state.value.submitted) dirty = true
        writeFailed(error, offlineMessage = "You're offline, so your review isn't submitted yet.")
        if (error is AppError.Network) {
            state.update { it.copy(message = "You're offline. Submit again when you're back online.") }
        } else if (error !is AppError.NotFound && !(error is AppError.Conflict && error.code == ApiErrorCode.JUDGING_CLOSED)) {
            state.update { it.copy(message = error.displayMessage) }
        }
    }

    /** Re-reads the project after INCOMPLETE_SCORES, keeping the comment typed here. */
    private suspend fun refreshRubric() {
        val id = currentId ?: return
        val typed = state.value.comment
        val result = repository.submission(orgSlug, eventId, id)
        if (result is AppResult.Success && currentId == id) {
            show(result.data)
            if (typed != state.value.comment) {
                state.update { it.copy(comment = typed) }
                edited()
            }
        }
    }

    private fun pointAtUnscored(message: String) {
        state.update { it.copy(showUnscored = true, scrollToCriterion = it.sheet.unscored.firstOrNull()?.id, message = message) }
    }

    /** After a fresh review: open the next project, as the web does. */
    private suspend fun advanceToNext() {
        state.update { it.copy(advancing = true) }
        when (val result = repository.next(orgSlug, eventId)) {
            is AppResult.Success -> {
                val next = result.data.next
                if (next != null && next.submission.id != currentId) {
                    show(next)
                    state.update {
                        it.copy(advancing = false, remaining = result.data.remaining, message = scoreNextMessage(next.submission.title, result.data.remaining))
                    }
                } else {
                    state.update { it.copy(advancing = false, allDone = true, remaining = 0, message = scoreNextMessage(null, 0)) }
                }
            }
            is AppResult.Failure -> state.update { it.copy(advancing = false, message = "Review submitted.") }
        }
    }

    // ---- Leaving -------------------------------------------------------------------------

    /**
     * Called on back. Returns true when the screen may close now (a draft
     * change still waiting is saved as the screen closes). Unsaved changes to
     * a submitted review, or changes a failed save couldn't keep, ask first.
     */
    fun onLeave(): Boolean {
        val s = state.value
        if (s.hasUnsavedChanges && !s.readOnly && s.detail != null) {
            state.update { it.copy(confirmLeave = true) }
            return false
        }
        return true
    }

    fun dismissLeave() = state.update { it.copy(confirmLeave = false) }

    /** The person chose to leave without their changes. */
    fun discardChanges() {
        dirty = false
        debounceJob?.cancel()
        state.update { it.copy(confirmLeave = false) }
    }

    fun messageShown() = state.update { it.copy(message = null) }

    fun scrolledToCriterion() = state.update { it.copy(scrollToCriterion = null) }

    override fun onCleared() {
        debounceJob?.cancel()
        // Tapping back straight after a change still saves it: the save outlives the screen.
        val s = state.value
        if (dirty && !s.readOnly && !s.submitted) appScope.launch { persist() }
        super.onCleared()
    }

    internal companion object {
        const val AUTOSAVE_DELAY_MS = 800L
    }
}
