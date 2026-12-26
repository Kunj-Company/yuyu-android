package com.twilighty.yuyu.feature.judging.list

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.MessageState
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuFilterChip
import com.twilighty.yuyu.core.designsystem.component.YuyuProgressBar
import com.twilighty.yuyu.core.designsystem.component.YuyuSearchField
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.brand.DotFaceMood
import com.twilighty.yuyu.core.designsystem.motion.AnimatedCounterText
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.motion.staggeredEntrance
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDto
import com.twilighty.yuyu.feature.judging.common.JudgingStatusNotice
import com.twilighty.yuyu.feature.judging.common.NoRubricNotice
import com.twilighty.yuyu.feature.judging.common.NoticeCard
import com.twilighty.yuyu.feature.judging.common.leftToScore
import com.twilighty.yuyu.feature.judging.common.reviewChip
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JudgeSubmissionsScreen(
    orgSlug: String,
    eventId: String,
    eventTitle: String?,
    onBack: () -> Unit,
    onOpenSubmission: (submissionId: String) -> Unit,
    onScoreNext: () -> Unit,
    viewModel: JudgeSubmissionsViewModel = hiltViewModel(),
) {
    LaunchedEffect(orgSlug, eventId) { viewModel.start(orgSlug, eventId) }
    // Coming back from scoring: progress, totals and the "To score" list have changed.
    var resumedOnce by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (resumedOnce) viewModel.refresh() else resumedOnce = true
        onPauseOrDispose { }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        viewModel.messageShown()
        snackbar.showSnackbar(message)
    }

    Scaffold(
        topBar = { YuyuTopBar(eventTitle ?: "Judge projects", onBack = onBack) },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            YuyuStateTransition(state, Modifier.fillMaxSize(), contentKey = { it.screenPhase() }, label = "judgeList") { shown ->
                when (shown.screenPhase()) {
                    ScreenPhase.Loading -> LoadingState(label = "Loading projects")
                    ScreenPhase.Blocked -> LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            MessageState(
                                mood = DotFaceMood.Sad,
                                title = if (shown.blocked == ListBlock.Forbidden) "You can't judge this event" else "No judging here",
                                body = if (shown.blocked == ListBlock.Forbidden) {
                                    shown.error ?: "Only organisation owners and admins, and people invited as judges, score projects."
                                } else {
                                    "This event isn't taking project submissions, or you aren't one of its judges."
                                },
                                actionLabel = "Try again",
                                onAction = viewModel::retry,
                            )
                        }
                    }
                    ScreenPhase.Error -> LazyColumn(Modifier.fillMaxSize()) {
                        item { ErrorState(shown.error.orEmpty(), onRetry = viewModel::retry) }
                    }
                    ScreenPhase.Content -> SubmissionsContent(shown, viewModel, onOpenSubmission, onScoreNext)
                }
            }
        }
    }
}

private enum class ScreenPhase { Loading, Blocked, Error, Content }

/** The first load decides the screen; filters and search change only the list inside it. */
private fun JudgeSubmissionsUiState.screenPhase(): ScreenPhase = when {
    blocked != null -> ScreenPhase.Blocked
    loading && judgingStatus == null -> ScreenPhase.Loading
    error != null && judgingStatus == null -> ScreenPhase.Error
    else -> ScreenPhase.Content
}

@Composable
private fun SubmissionsContent(
    state: JudgeSubmissionsUiState,
    viewModel: JudgeSubmissionsViewModel,
    onOpenSubmission: (String) -> Unit,
    onScoreNext: () -> Unit,
) {
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 5
        }
    }
    LaunchedEffect(listState, state.hasMore, state.submissions.size) {
        snapshotFlow { nearEnd }.distinctUntilChanged().filter { it }.collect { viewModel.loadMore() }
    }
    val entrance = rememberEntranceState(state.filter)
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        header(state, viewModel, onScoreNext)
        when {
            state.loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = YuyuTheme.colors.text)
                }
            }
            state.error != null && state.submissions.isEmpty() -> item(key = "error") {
                ErrorState(state.error, onRetry = viewModel::retry)
            }
            state.counts.all == 0 && !state.searching -> item(key = "none") {
                EmptyState(
                    title = "No projects to score",
                    body = "Submitted projects you're asked to judge appear here. Projects from a team or registration you belong to are never shown to you.",
                )
            }
            state.submissions.isEmpty() -> item(key = "empty") { EmptyState(title = state.emptyText()) }
            else -> itemsIndexed(state.submissions, key = { _, row -> row.id }) { index, row ->
                SubmissionRow(
                    row = row,
                    criteriaCount = state.criteriaCount,
                    onClick = { onOpenSubmission(row.id) },
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .staggeredEntrance(entrance, row.id, index),
                )
            }
        }
        if (state.loadingMore) {
            item(key = "loading-more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = YuyuTheme.colors.text)
                }
            }
        }
    }
}

private fun LazyListScope.header(state: JudgeSubmissionsUiState, viewModel: JudgeSubmissionsViewModel, onScoreNext: () -> Unit) {
    item(key = "intro") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Read each project, score it against the rubric and submit your review. Your comments are private to the organisers.",
                style = YuyuTheme.typography.bodyUi,
                color = YuyuTheme.colors.textSecondary,
            )
            JudgingStatusNotice(state.judgingStatus)
            if (state.criteriaCount == 0) NoticeCard(NoRubricNotice)
            if (state.counts.all > 0) ProgressCard(state, onScoreNext)
            if (state.allReviewed) AllCaughtUp()
        }
    }
    item(key = "filters") {
        Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                JudgeFilter.entries.forEach { filter ->
                    YuyuFilterChip(
                        "${filter.label} ${filter.count(state.counts)}",
                        selected = state.filter == filter,
                        onSelectedChange = { viewModel.setFilter(filter) },
                    )
                }
            }
            YuyuSearchField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = "Search project or team",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun ProgressCard(state: JudgeSubmissionsUiState, onScoreNext: () -> Unit) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val counts = state.counts
    YuyuCard {
        Row(verticalAlignment = Alignment.Bottom) {
            AnimatedCounterText(
                "${counts.reviewed} of ${counts.all} ${if (counts.all == 1) "review" else "reviews"} submitted",
                style = t.label,
                color = c.text,
                modifier = Modifier.weight(1f),
            )
            if (counts.inProgress > 0) Text("${counts.inProgress} in progress", style = t.caption, color = c.textMuted)
        }
        YuyuProgressBar(
            progress = if (counts.all > 0) counts.reviewed.toFloat() / counts.all else 0f,
            color = c.successSolid,
            modifier = Modifier.padding(vertical = 10.dp),
        )
        if (state.showScoreNext) {
            Text(
                "${leftToScore(counts.todo)}. Picks a project you started, or the one with the fewest reviews so far.",
                style = t.caption,
                color = c.textMuted,
            )
            YuyuButton(
                "Score next project",
                onScoreNext,
                trailingIcon = Icons.AutoMirrored.Outlined.ArrowForward,
                fullWidth = true,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun AllCaughtUp() {
    val c = YuyuTheme.colors
    YuyuCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = c.successFg, modifier = Modifier.size(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("You're all caught up", style = YuyuTheme.typography.h4, color = c.text, modifier = Modifier.semantics { heading() })
                Text(
                    "You've submitted a review for every project you can score. You can still open any project to update your review while judging is open.",
                    style = YuyuTheme.typography.bodyUi,
                    color = c.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun SubmissionRow(row: JudgeSubmissionDto, criteriaCount: Int?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val (label, tone) = reviewChip(row.myReview, criteriaCount)
    YuyuCard(modifier = modifier.fillMaxWidth(), onClick = onClick, onClickLabel = "Score ${row.title}") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.title, style = t.h4, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (row.teamName != null) {
                        Icon(Icons.Outlined.Groups, contentDescription = "Team", tint = c.textMuted, modifier = Modifier.size(16.dp))
                    }
                    Text(row.entrantName, style = t.caption, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (row.summary.isNotBlank()) {
                    Text(row.summary, style = t.bodyUi, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                StatusChip(label, tone, modifier = Modifier.padding(top = 4.dp))
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.textMuted, modifier = Modifier.size(24.dp))
        }
    }
}
