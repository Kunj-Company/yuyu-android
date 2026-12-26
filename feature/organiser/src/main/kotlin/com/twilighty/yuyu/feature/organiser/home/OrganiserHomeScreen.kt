package com.twilighty.yuyu.feature.organiser.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.SectionHeader
import com.twilighty.yuyu.core.designsystem.component.SegmentedControl
import com.twilighty.yuyu.core.designsystem.component.YuyuAvatar
import com.twilighty.yuyu.core.designsystem.component.YuyuBottomSheet
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.motion.EntranceState
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.motion.staggeredEntrance
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.designsystem.util.openInBrowser
import com.twilighty.yuyu.feature.organiser.common.OrgEventCard
import com.twilighty.yuyu.feature.organiser.common.listItemMotion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganiserHomeScreen(
    requestedOrg: String?,
    onOpenEvent: (orgSlug: String, eventId: String) -> Unit,
    onOpenJudging: () -> Unit = {},
    viewModel: OrganiserHomeViewModel = hiltViewModel(),
) {
    LaunchedEffect(requestedOrg) { viewModel.start(requestedOrg) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val c = YuyuTheme.colors
    val openDashboard: () -> Unit = { viewModel.dashboardUrl()?.let { openInBrowser(context, it) } }

    Scaffold(
        containerColor = c.bgCanvas,
        topBar = {
            OrgSwitcherBar(
                org = state.selectedOrg,
                canSwitch = state.orgs.size > 1,
                onClick = { viewModel.openSwitcher(true) },
            )
        },
    ) { padding ->
        YuyuStateTransition(
            targetState = state,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentKey = { it.homePhase() },
            label = "organiserHome",
        ) { shown ->
            Column(Modifier.fillMaxSize()) {
                when (shown.homePhase()) {
                    HomePhase.Loading -> LoadingState(label = "Loading your organisations")
                    HomePhase.Error -> ErrorState(shown.error.orEmpty(), onRetry = viewModel::retry)
                    HomePhase.Empty -> if (shown.judgingEvents > 0) {
                        // Judges who only judge have no organisation here: their way in is GET /me `judging`.
                        EmptyState(
                            title = "Ready to judge",
                            body = if (shown.judgingEvents == 1) "You're a judge for 1 event." else "You're a judge for ${shown.judgingEvents} events.",
                            actionLabel = "Judge projects",
                            onAction = onOpenJudging,
                        )
                    } else {
                        EmptyState(
                            title = "Nothing to organise yet",
                            body = "When you join an organisation or are invited to help with an event on the website, it shows up here.",
                        )
                    }
                    HomePhase.Content -> {
                        if (shown.judgingEvents > 0) JudgingEntry(shown.judgingEvents, onOpenJudging)
                        SegmentedControl(
                            options = EventsFilter.entries.map { it.label },
                            selectedIndex = shown.filter.ordinal,
                            onSelect = { viewModel.selectFilter(EventsFilter.entries[it]) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        PullToRefreshBox(
                            isRefreshing = shown.refreshing,
                            onRefresh = viewModel::refresh,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            EventsList(shown, onOpenEvent, openDashboard, viewModel::retry)
                        }
                    }
                }
            }
        }
    }

    if (state.switcherOpen) {
        OrgSwitcherSheet(
            state = state,
            onSelect = viewModel::selectOrg,
            onDismiss = { viewModel.openSwitcher(false) },
        )
    }
}

private enum class HomePhase { Loading, Error, Empty, Content }

private fun OrganiserHomeUiState.homePhase(): HomePhase = when {
    loadingOrgs -> HomePhase.Loading
    orgs.isEmpty() && error != null -> HomePhase.Error
    orgs.isEmpty() -> HomePhase.Empty
    else -> HomePhase.Content
}

private enum class EventsPhase { Loading, Error, Empty, List }

private fun OrganiserHomeUiState.eventsPhase(): EventsPhase = when {
    loadingEvents && events.isEmpty() -> EventsPhase.Loading
    error != null && events.isEmpty() -> EventsPhase.Error
    events.isEmpty() -> EventsPhase.Empty
    else -> EventsPhase.List
}

@Composable
private fun EventsList(
    state: OrganiserHomeUiState,
    onOpenEvent: (String, String) -> Unit,
    openDashboard: () -> Unit,
    onRetry: () -> Unit,
) {
    val org = state.selectedOrg ?: return
    // One entrance per organisation and filter, so a new list rises in once.
    val entrance = key(org.slug, state.filter) { rememberEntranceState() }
    YuyuStateTransition(
        targetState = state,
        modifier = Modifier.fillMaxSize(),
        // Switching filter or organisation cross-fades the list instead of swapping it.
        contentKey = { it.eventsPhase() to (it.selectedOrg?.slug to it.filter) },
        label = "events",
    ) { shown ->
        EventsListBody(shown, org, entrance, onOpenEvent, openDashboard, onRetry)
    }
}

@Composable
private fun EventsListBody(
    state: OrganiserHomeUiState,
    org: OrgOption,
    entrance: EntranceState,
    onOpenEvent: (String, String) -> Unit,
    openDashboard: () -> Unit,
    onRetry: () -> Unit,
) {
    when (state.eventsPhase()) {
        EventsPhase.Loading -> LoadingState(label = "Loading events")
        EventsPhase.Error -> LazyColumn(Modifier.fillMaxSize()) {
            item { ErrorState(state.error.orEmpty(), onRetry = onRetry) }
        }
        EventsPhase.Empty -> LazyColumn(Modifier.fillMaxSize()) {
            item {
                EmptyState(
                    title = when (state.filter) {
                        EventsFilter.Upcoming -> "No upcoming events"
                        EventsFilter.Past -> "No past events"
                        EventsFilter.All -> "No events yet"
                    },
                    body = if (org.isCollaboration) {
                        "Events you're invited to help with appear here."
                    } else {
                        "Events are created on the website. Create one in your dashboard and it will show up here."
                    },
                    actionLabel = if (org.isCollaboration) null else "Open dashboard on the web",
                    onAction = if (org.isCollaboration) null else openDashboard,
                )
            }
        }
        EventsPhase.List -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (org.isCollaboration) {
                item(key = "header") { SectionHeader("Events you help with") }
            }
            itemsIndexed(state.events, key = { _, event -> event.id }) { index, event ->
                OrgEventCard(
                    title = event.title,
                    startDateTime = event.startDateTime,
                    endDateTime = event.endDateTime,
                    timezone = event.timezone,
                    accentColor = event.accentColor,
                    status = event.status,
                    location = event.location,
                    isOnline = event.isOnline,
                    counts = event.counts,
                    onClick = { onOpenEvent(event.organisation.slug, event.id) },
                    modifier = listItemMotion().staggeredEntrance(entrance, event.id, index),
                )
            }
            if (!org.isCollaboration) {
                item(key = "dashboard") {
                    YuyuButton(
                        "Open dashboard on the web",
                        openDashboard,
                        variant = YuyuButtonVariant.Quiet,
                        trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                        fullWidth = true,
                        modifier = listItemMotion().staggeredEntrance(entrance, "dashboard", state.events.size),
                    )
                }
            }
        }
    }
}

/** Events judged through a Judge invitation, which the organisation's event list doesn't include. */
@Composable
private fun JudgingEntry(count: Int, onClick: () -> Unit) {
    ListRow(
        title = "Judge projects",
        supporting = if (count == 1) "You're a judge for 1 event" else "You're a judge for $count events",
        leadingIcon = Icons.Outlined.EmojiEvents,
        showChevron = true,
        onClick = onClick,
        divider = true,
    )
}

@Composable
private fun OrgSwitcherBar(org: OrgOption?, canSwitch: Boolean, onClick: () -> Unit) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    // A custom top bar, so it must keep clear of the status bar itself (TopAppBar would).
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 4.dp)) {
        Text("Organise", style = t.overline, color = c.textMuted)
        Row(
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .then(
                    if (canSwitch) {
                        Modifier.clickable(role = Role.Button, onClickLabel = "Switch organisation", onClick = onClick)
                    } else {
                        Modifier
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (org != null) YuyuAvatar(org.name, imageUrl = org.logoUrl, size = 32.dp)
            Text(
                org?.name ?: "Organise",
                style = t.h3,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (canSwitch) Icon(Icons.Outlined.UnfoldMore, contentDescription = null, tint = c.textMuted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun OrgSwitcherSheet(state: OrganiserHomeUiState, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val c = YuyuTheme.colors
    YuyuBottomSheet(onDismiss = onDismiss, title = "Switch organisation") {
        LazyColumn(Modifier.widthIn(max = 640.dp)) {
            if (state.memberships.isNotEmpty()) {
                item { SectionHeader("Your organisations") }
                items(state.memberships, key = { "m-" + it.slug }) { org ->
                    OrgRow(org, selected = org.slug == state.selectedOrg?.slug, onSelect = onSelect)
                }
            }
            if (state.collaborations.isNotEmpty()) {
                item { SectionHeader("Events you help with") }
                items(state.collaborations, key = { "c-" + it.slug }) { org ->
                    OrgRow(org, selected = org.slug == state.selectedOrg?.slug, onSelect = onSelect)
                }
            }
        }
        Text(
            "Organisations and events are created on the website.",
            style = YuyuTheme.typography.caption,
            color = c.textMuted,
        )
    }
}

@Composable
private fun OrgRow(org: OrgOption, selected: Boolean, onSelect: (String) -> Unit) {
    ListRow(
        title = org.name,
        supporting = if (org.isCollaboration) org.collaboratedEvents.joinToString(" · ") else org.roleLabel,
        leading = { YuyuAvatar(org.name, imageUrl = org.logoUrl, size = 36.dp) },
        trailing = if (selected) {
            { Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = YuyuTheme.colors.text) }
        } else {
            null
        },
        onClick = { onSelect(org.slug) },
    )
}
