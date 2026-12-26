package com.twilighty.yuyu.feature.attendee.following

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.designsystem.brand.DotFaceMood
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.MessageState
import com.twilighty.yuyu.core.designsystem.component.YuyuAvatar
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.theme.YuyuSpacing
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.FollowedOrganisationDto
import com.twilighty.yuyu.feature.attendee.common.listItemMotion
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun FollowingRoute(onBack: () -> Unit, viewModel: FollowingViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    FollowingScreen(state, onBack, viewModel::load, viewModel::unfollow, viewModel::onMessageShown)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowingScreen(
    state: FollowingUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onUnfollow: (FollowedOrganisationDto) -> Unit,
    onMessageShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        onMessageShown()
    }
    Scaffold(
        topBar = { YuyuTopBar("Following", onBack = onBack) },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
            YuyuStateTransition(targetState = state, modifier = Modifier.fillMaxSize(), contentKey = { it.phase }, label = "following") { shown ->
                when (shown.phase) {
                    FollowingPhase.Loading -> LoadingState(label = "Loading the organisations you follow")
                    FollowingPhase.Error -> LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            MessageState(
                                mood = if (shown.offline) DotFaceMood.Sleepy else DotFaceMood.Sad,
                                title = if (shown.offline) "You're offline" else "Couldn't load who you follow",
                                body = shown.error,
                                actionLabel = "Try again",
                                onAction = onRefresh,
                            )
                        }
                    }
                    FollowingPhase.Empty -> LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            EmptyState(
                                title = "You don't follow anyone yet",
                                body = "Choose Follow next to the organiser's name on an event page to get an email when they announce a new event.",
                            )
                        }
                    }
                    FollowingPhase.Content -> FollowingList(shown, onUnfollow)
                }
            }
        }
    }
}

private enum class FollowingPhase { Loading, Error, Empty, Content }

private val FollowingUiState.phase: FollowingPhase
    get() = when {
        loading -> FollowingPhase.Loading
        organisations.isEmpty() && error != null -> FollowingPhase.Error
        organisations.isEmpty() -> FollowingPhase.Empty
        else -> FollowingPhase.Content
    }

@Composable
private fun FollowingList(state: FollowingUiState, onUnfollow: (FollowedOrganisationDto) -> Unit) {
    val c = YuyuTheme.colors
    val entrance = rememberEntranceState()
    LazyColumn(
        Modifier.fillMaxSize().testTag("following-list"),
        contentPadding = PaddingValues(horizontal = YuyuSpacing.gutter, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("intro") {
            Text(
                "You get one email when one of these organisations announces a new event. Organisers see how many people follow them, never who.",
                style = YuyuTheme.typography.bodyUi,
                color = c.textSecondary,
            )
        }
        items(state.organisations, key = { it.slug }) { org ->
            val index = state.organisations.indexOf(org)
            Box(Modifier.listItemMotion(this, entrance, org.slug, index)) {
                YuyuCard(Modifier.fillMaxWidth().testTag("following-${org.slug}"), contentPadding = PaddingValues(0.dp)) {
                    ListRow(
                        title = org.name,
                        supporting = followingSinceLabel(org.followingSince),
                        leading = { YuyuAvatar(org.name, imageUrl = org.logoUrl, size = 44.dp) },
                        trailing = {
                            YuyuButton(
                                "Unfollow",
                                { onUnfollow(org) },
                                variant = YuyuButtonVariant.Quiet,
                                loading = org.slug in state.busy,
                                loadingText = "Unfollowing…",
                            )
                        },
                    )
                }
            }
        }
    }
}

private val SinceFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

/** "Following since 2 Nov 2026" (UTC, as on the website); null when the date is unreadable. */
internal fun followingSinceLabel(iso: String): String? =
    EventTimeFormatter.parseInstant(iso)?.let { "Following since ${SinceFormat.format(it.atZone(EventTimeFormatter.zone("UTC")))}" }
