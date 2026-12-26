package com.twilighty.yuyu.feature.attendee.agenda

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.StarOutline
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.designsystem.brand.DotFaceMood
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.MessageState
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.theme.YuyuRadius
import com.twilighty.yuyu.core.designsystem.theme.YuyuSpacing
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.feature.attendee.common.listItemMotion

@Composable
internal fun MyAgendaRoute(
    onBack: () -> Unit,
    onOpenEvent: () -> Unit,
    viewModel: MyAgendaViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    MyAgendaScreen(state, onBack, onOpenEvent, viewModel::refresh, viewModel::unstar, viewModel::onMessageShown)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MyAgendaScreen(
    state: MyAgendaUiState,
    onBack: () -> Unit,
    onOpenEvent: () -> Unit,
    onRefresh: () -> Unit,
    onUnstar: (String) -> Unit,
    onMessageShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        onMessageShown()
    }
    Scaffold(
        topBar = { YuyuTopBar("My agenda", onBack = onBack) },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            YuyuStateTransition(targetState = state, modifier = Modifier.fillMaxSize(), contentKey = { it.phase }, label = "myAgenda") { shown ->
                when (shown.phase) {
                    AgendaPhase.Loading -> LoadingState(label = "Loading your agenda")
                    AgendaPhase.Error -> LazyColumn(Modifier.fillMaxSize()) {
                        item { ErrorState(shown.error.orEmpty(), title = "Couldn't load your agenda", onRetry = onRefresh) }
                    }
                    // Agendas are off, or the event isn't live: a quiet note, nothing to star.
                    AgendaPhase.Closed -> LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            MessageState(
                                mood = DotFaceMood.Sleepy,
                                title = "No personal agenda here",
                                body = "This event doesn't offer personal agendas right now.",
                                actionLabel = "Event page",
                                onAction = onOpenEvent,
                            )
                        }
                    }
                    AgendaPhase.Content -> AgendaList(shown, onOpenEvent, onUnstar)
                }
            }
        }
    }
}

private enum class AgendaPhase { Loading, Error, Closed, Content }

private val MyAgendaUiState.phase: AgendaPhase
    get() = when {
        loading -> AgendaPhase.Loading
        agenda == null -> AgendaPhase.Error
        !open -> AgendaPhase.Closed
        else -> AgendaPhase.Content
    }

@Composable
private fun AgendaList(state: MyAgendaUiState, onOpenEvent: () -> Unit, onUnstar: (String) -> Unit) {
    val c = YuyuTheme.colors
    val items = state.items
    val entrance = rememberEntranceState()
    LazyColumn(
        Modifier.fillMaxSize().testTag("agenda-list"),
        contentPadding = PaddingValues(horizontal = YuyuSpacing.gutter, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        var position = 0
        fun LazyListScope.motionItem(key: String, content: @Composable LazyItemScope.() -> Unit) {
            val index = position++
            item(key) { Box(Modifier.listItemMotion(this, entrance, key, index)) { content() } }
        }
        motionItem("header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.eventTitle, style = YuyuTheme.typography.h3, color = c.text, modifier = Modifier.semantics { heading() })
                val first = items.firstNotNullOfOrNull { it.start }
                val clashes = items.count { it.clashes }
                val summary = listOfNotNull(
                    if (items.size == 1) "1 starred session" else "${items.size} starred sessions",
                    clashes.takeIf { it > 0 }?.let { "$it clashing" },
                ).joinToString(" · ")
                Text(summary, style = YuyuTheme.typography.bodyUi, color = c.textSecondary)
                first?.let {
                    Text("All times ${EventTimeFormatter.zoneLabel(it, state.timezone)}, including live delays", style = YuyuTheme.typography.caption, color = c.textMuted)
                }
            }
        }
        if (state.offline) motionItem("offline") { OfflineNote() }
        if (items.isEmpty()) {
            motionItem("empty") {
                EmptyState(
                    title = "No starred sessions yet",
                    body = "Star the talks and workshops you want to catch in the event's programme. They'll show here at their live times.",
                    actionLabel = "Star sessions",
                    onAction = onOpenEvent,
                )
            }
        } else {
            items.forEach { item ->
                motionItem(item.id) { AgendaSessionCard(item, state.timezone, onUnstar = { onUnstar(item.id) }) }
            }
            motionItem("more") {
                YuyuButton(
                    "Star more sessions",
                    onOpenEvent,
                    variant = YuyuButtonVariant.Secondary,
                    leadingIcon = Icons.Outlined.StarOutline,
                    fullWidth = true,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun OfflineNote() {
    val c = YuyuTheme.colors
    Row(
        Modifier.fillMaxWidth().background(c.warningBg, YuyuRadius.large).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = c.warningFg)
        Text("You're offline. This is your saved agenda; live times may have changed.", style = YuyuTheme.typography.bodyUi, color = c.warningFg)
    }
}
