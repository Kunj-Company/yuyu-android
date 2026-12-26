package com.twilighty.yuyu.feature.judging.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.motion.staggeredEntrance
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.JudgingEventDto
import com.twilighty.yuyu.feature.judging.common.judgingStatusChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JudgingEventsScreen(
    onBack: () -> Unit,
    onOpenEvent: (orgSlug: String, eventId: String, eventTitle: String) -> Unit,
    viewModel: JudgingEventsViewModel = hiltViewModel(),
) {
    LaunchedEffect(Unit) { viewModel.start() }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        viewModel.messageShown()
        snackbar.showSnackbar(message)
    }

    Scaffold(
        topBar = { YuyuTopBar("Judging", onBack = onBack) },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            YuyuStateTransition(state, Modifier.fillMaxSize(), contentKey = { it.phase() }, label = "judgingEvents") { shown ->
                when (shown.phase()) {
                    Phase.Loading -> LoadingState(label = "Loading the events you judge")
                    Phase.Error -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        ErrorState(shown.error.orEmpty(), onRetry = viewModel::retry)
                    }
                    Phase.Empty -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        EmptyState(
                            title = "No projects to judge",
                            body = "When organisers invite you to judge a hackathon and it takes project submissions, it shows up here.",
                        )
                    }
                    Phase.List -> EventsList(shown.events, onOpenEvent)
                }
            }
        }
    }
}

private enum class Phase { Loading, Error, Empty, List }

private fun JudgingEventsUiState.phase(): Phase = when {
    loading && events.isEmpty() -> Phase.Loading
    error != null && events.isEmpty() -> Phase.Error
    events.isEmpty() -> Phase.Empty
    else -> Phase.List
}

@Composable
private fun EventsList(events: List<JudgingEventDto>, onOpenEvent: (String, String, String) -> Unit) {
    val c = YuyuTheme.colors
    val entrance = rememberEntranceState()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(events, key = { _, event -> event.eventId }) { index, event ->
            JudgingEventCard(
                event = event,
                onClick = { event.organisation?.let { org -> onOpenEvent(org.slug, event.eventId, event.eventTitle) } },
                modifier = Modifier.staggeredEntrance(entrance, event.eventId, index),
            )
        }
        item(key = "footnote") {
            Text(
                "Owners and admins score from the event's page in Organise.",
                style = YuyuTheme.typography.caption,
                color = c.textMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun JudgingEventCard(event: JudgingEventDto, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val (statusLabel, tone) = judgingStatusChip(event.judgingStatus)
    YuyuCard(modifier = modifier.fillMaxWidth(), onClick = onClick, onClickLabel = "Judge projects") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(event.eventTitle, style = t.h4, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                event.organisation?.name?.let { Text(it, style = t.caption, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                dateLine(event)?.let { Text(it, style = t.bodyUi, color = c.textSecondary) }
                StatusChip(statusLabel, tone, modifier = Modifier.padding(top = 4.dp))
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.textMuted, modifier = Modifier.size(24.dp))
        }
    }
}

private fun dateLine(event: JudgingEventDto): String? {
    val start = EventTimeFormatter.parseInstant(event.startDateTime) ?: return null
    val end = EventTimeFormatter.parseInstant(event.endDateTime)
    val sameDay = end == null ||
        EventTimeFormatter.zoned(start, event.timezone).toLocalDate() == EventTimeFormatter.zoned(end, event.timezone).toLocalDate()
    return if (sameDay) {
        EventTimeFormatter.dayLong(start, event.timezone) + " · " + EventTimeFormatter.timeRange(start, end, event.timezone)
    } else {
        EventTimeFormatter.timeRange(start, end, event.timezone)
    }
}
