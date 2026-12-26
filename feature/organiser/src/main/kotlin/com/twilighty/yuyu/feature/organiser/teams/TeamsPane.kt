package com.twilighty.yuyu.feature.organiser.teams

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.twilighty.yuyu.core.designsystem.component.ConfirmDialog
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.YuyuAvatar
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuChip
import com.twilighty.yuyu.core.designsystem.component.YuyuChipStyle
import com.twilighty.yuyu.core.designsystem.component.YuyuFilterChip
import com.twilighty.yuyu.core.designsystem.component.YuyuSearchField
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.motion.staggeredEntrance
import com.twilighty.yuyu.core.designsystem.theme.YuyuRadius
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.core.network.model.OrganiserTeamMemberDto
import com.twilighty.yuyu.feature.organiser.common.AnimatedStatusChip
import com.twilighty.yuyu.feature.organiser.common.RevealVisibility
import com.twilighty.yuyu.feature.organiser.common.guestStatusLabel
import com.twilighty.yuyu.feature.organiser.common.listItemMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.runtime.snapshotFlow

/**
 * Guests → Teams: chips with whole-event counts, search, and team cards. Shown
 * in place of the guest list on `TEAM` events. Tapping a member opens their
 * guest detail ([onOpenMember]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamsPane(
    state: TeamsUiState,
    viewModel: TeamsViewModel,
    selectedMemberId: String?,
    onOpenMember: (rsvpId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = YuyuTheme.colors
    Column(modifier) {
        YuyuSearchField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            placeholder = "Search team or member",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TeamFilter.entries.forEach { filter ->
                val count = state.counts?.let(filter::count)
                YuyuFilterChip(
                    text = if (count != null) "${filter.label} $count" else filter.label,
                    selected = state.filter == filter,
                    onSelectedChange = { viewModel.setFilter(filter) },
                )
            }
        }
        Text(
            "Each team counts as one place. Approve, decline or give a place to a whole team at once.",
            style = YuyuTheme.typography.caption,
            color = c.textMuted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        HorizontalDivider(color = c.border, modifier = Modifier.padding(top = 8.dp))

        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize()) {
            YuyuStateTransition(state, Modifier.fillMaxSize(), contentKey = { it.phase() }, label = "teamList") { shown ->
                when (shown.phase()) {
                    TeamsPhase.Loading -> LoadingState(label = "Loading teams")
                    TeamsPhase.Forbidden -> ScrollableMessage {
                        EmptyState(
                            title = "Teams are for organisers who manage registrations",
                            body = "You can still find and check in guests. Ask an organisation admin, or a co-organiser with the Registrations permission, to approve or decline teams.",
                        )
                    }
                    TeamsPhase.Error -> ScrollableMessage { ErrorState(shown.error.orEmpty(), onRetry = viewModel::retry) }
                    TeamsPhase.Empty -> ScrollableMessage {
                        EmptyState(
                            title = if (shown.filtersActive) "No teams match" else "No teams yet",
                            body = if (shown.filtersActive) "Try another filter or search." else "Teams appear here when someone signs up and creates one.",
                        )
                    }
                    TeamsPhase.List -> TeamList(shown, viewModel, selectedMemberId, onOpenMember)
                }
            }
        }
    }

    state.confirm?.let { (team, action) ->
        val copy = confirmCopy(team, action)
        ConfirmDialog(
            title = copy.title,
            body = copy.body,
            confirmLabel = copy.confirmLabel,
            onConfirm = viewModel::confirmAction,
            onDismiss = viewModel::dismissConfirm,
            danger = copy.danger,
        )
    }
}

private enum class TeamsPhase { Loading, Forbidden, Error, Empty, List }

private fun TeamsUiState.phase(): TeamsPhase = when {
    forbidden -> TeamsPhase.Forbidden
    loading && teams.isEmpty() -> TeamsPhase.Loading
    error != null && teams.isEmpty() -> TeamsPhase.Error
    teams.isEmpty() -> TeamsPhase.Empty
    else -> TeamsPhase.List
}

@Composable
private fun ScrollableMessage(content: @Composable () -> Unit) {
    // Scrollable so pull-to-refresh still works on an empty or failed list.
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { content() }
}

@Composable
private fun TeamList(state: TeamsUiState, viewModel: TeamsViewModel, selectedMemberId: String?, onOpenMember: (String) -> Unit) {
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(listState, state.hasMore, state.teams.size) {
        snapshotFlow { nearEnd }.distinctUntilChanged().filter { it }.collect { viewModel.loadMore() }
    }
    val entrance = rememberEntranceState(state.filter)
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(state.teams, key = { _, team -> team.id }) { index, team ->
            TeamCard(
                team = team,
                busy = team.id in state.busyIds,
                selectedMemberId = selectedMemberId,
                onAction = { action -> viewModel.ask(team, action) },
                onOpenMember = onOpenMember,
                modifier = listItemMotion().staggeredEntrance(entrance, team.id, index),
            )
        }
        if (state.loadingMore) {
            item(key = "loading-more") {
                Box(listItemMotion().fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = YuyuTheme.colors.text)
                }
            }
        }
    }
}

/** One team: name, status, size against the limits, labels, leader, actions and members. */
@Composable
fun TeamCard(
    team: OrganiserTeamDto,
    busy: Boolean,
    selectedMemberId: String?,
    onAction: (TeamAction) -> Unit,
    onOpenMember: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val actions = teamActions(team)
    val status = guestStatusLabel(team.status)
    YuyuCard(
        modifier.semantics {
            customActions = actions.map { action ->
                CustomAccessibilityAction(actionLabel(action, team)) { onAction(action); true }
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        team.name,
                        style = t.bodyUiMedium,
                        color = c.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    val sub = listOfNotNull(team.sizeLabel(), team.checkInLabel()).joinToString(" · ")
                    Text(sub, style = t.caption, color = c.textMuted)
                    team.leaderDisplayName?.let { Text("Led by $it", style = t.caption, color = c.textMuted) }
                }
                AnimatedStatusChip(status.text, status.tone)
            }
            if (team.incomplete || team.lookingForMembers) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (team.incomplete) YuyuChip("Incomplete", style = YuyuChipStyle.Neutral)
                    if (team.lookingForMembers) YuyuChip("Looking for members", style = YuyuChipStyle.Accent)
                }
            }
            RevealVisibility(team.incomplete && TeamAction.Approve in actions) {
                Text(team.incompleteReason(), style = t.caption, color = c.textMuted)
            }
            RevealVisibility(actions.isNotEmpty()) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    actions.forEach { action ->
                        when (action) {
                            TeamAction.Approve -> YuyuButton(
                                "Approve",
                                { onAction(action) },
                                variant = YuyuButtonVariant.Secondary,
                                size = YuyuButtonSize.Small,
                                enabled = !busy,
                                loading = busy,
                            )
                            TeamAction.Promote -> YuyuButton(
                                "Give a place",
                                { onAction(action) },
                                variant = YuyuButtonVariant.Secondary,
                                size = YuyuButtonSize.Small,
                                enabled = !busy,
                                loading = busy,
                            )
                            TeamAction.Decline -> YuyuButton(
                                if (team.status == "WAITLISTED") "Decline team" else "Decline",
                                { onAction(action) },
                                variant = YuyuButtonVariant.DangerQuiet,
                                size = YuyuButtonSize.Small,
                                enabled = !busy,
                            )
                        }
                    }
                }
            }
            if (team.members.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(YuyuRadius.medium)
                        .background(c.bgSubtle),
                ) {
                    team.members.forEachIndexed { index, member ->
                        if (index > 0) HorizontalDivider(color = c.border)
                        MemberRow(member, selected = member.rsvpId == selectedMemberId, onClick = { onOpenMember(member.rsvpId) })
                    }
                }
            }
        }
    }
}

private fun actionLabel(action: TeamAction, team: OrganiserTeamDto) = when (action) {
    TeamAction.Approve -> "Approve team ${team.name}"
    TeamAction.Decline -> "Decline team ${team.name}"
    TeamAction.Promote -> "Give team ${team.name} a place"
}

@Composable
private fun MemberRow(member: OrganiserTeamMemberDto, selected: Boolean, onClick: () -> Unit) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val bg by animateColorAsState(if (selected) c.bgMuted else c.bgSubtle, YuyuSpecs.quick(), label = "memberSelected")
    Row(
        Modifier
            .fillMaxWidth()
            .background(bg)
            .clickable(onClickLabel = "Open ${member.displayName}", onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        YuyuAvatar(member.displayName, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    member.displayName,
                    style = t.bodyUiMedium,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (member.isLeader) {
                    Icon(Icons.Outlined.Star, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
                    Text("Leader", style = t.caption, color = c.textSecondary)
                }
            }
            Text(
                if (member.checkedIn) "Checked in" else "Not checked in",
                style = t.caption,
                color = if (member.checkedIn) c.successFg else c.textMuted,
            )
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.textMuted, modifier = Modifier.size(20.dp))
    }
}
