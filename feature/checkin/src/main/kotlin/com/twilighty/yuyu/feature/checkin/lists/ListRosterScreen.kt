package com.twilighty.yuyu.feature.checkin.lists

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.component.ConfirmDialog
import com.twilighty.yuyu.core.designsystem.component.EmptyState
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuFilterChip
import com.twilighty.yuyu.core.designsystem.component.YuyuSearchField
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.rememberEntranceState
import com.twilighty.yuyu.core.designsystem.motion.staggeredEntrance
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.ListRosterGuestDto
import com.twilighty.yuyu.feature.checkin.domain.CheckInTime
import com.twilighty.yuyu.feature.checkin.domain.statusLabel
import com.twilighty.yuyu.feature.checkin.ui.statusTone

/** "Guests for Swag": filter, search, page, and check in or undo from the list. */
@Composable
internal fun ListRosterScreen(onBack: () -> Unit, viewModel: ListRosterViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        viewModel.messageShown()
    }

    Scaffold(
        topBar = { YuyuTopBar(if (state.title.isBlank()) "Guests" else "Guests for ${state.title}", onBack = onBack) },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        val noAccess = state.noAccessMessage
        if (noAccess != null) {
            ErrorState(noAccess, modifier = Modifier.padding(padding), title = "No check-in access")
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!state.online) {
                    Text(
                        "You're offline. Check-in lists need a connection.",
                        style = YuyuTheme.typography.caption,
                        color = YuyuTheme.colors.warningFg,
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RosterFilter.entries.forEach { filter ->
                        val count = state.counts?.let {
                            when (filter) {
                                RosterFilter.All -> it.all
                                RosterFilter.Collected -> it.collected
                                RosterFilter.NotCollected -> it.notCollected
                            }
                        }
                        YuyuFilterChip(
                            text = count?.let { "${filter.label} $it" } ?: filter.label,
                            selected = state.filter == filter,
                            onSelectedChange = { viewModel.setFilter(filter) },
                        )
                    }
                }
                YuyuSearchField(value = state.query, onValueChange = viewModel::onQuery, placeholder = "Filter by name or email")
            }
            Box(Modifier.weight(1f)) {
                val error = state.error
                when {
                    state.loading && state.guests.isEmpty() -> LoadingState(label = "Loading guests")
                    error != null && state.guests.isEmpty() ->
                        ErrorState(error, title = "Couldn't load guests", onRetry = viewModel::retry)
                    state.guests.isEmpty() -> EmptyState(
                        title = if (state.filter == RosterFilter.All && state.query.isBlank()) "No confirmed guests yet" else "No guests match this filter",
                    )
                    else -> RosterList(state, viewModel)
                }
            }
        }
    }

    state.confirmForce?.let { force ->
        ConfirmDialog(
            title = "Let ${force.displayName.ifBlank { "this guest" }} in anyway?",
            body = force.message,
            confirmLabel = "Let in anyway",
            onConfirm = viewModel::confirmForce,
            onDismiss = viewModel::dismissForce,
        )
    }
}

@Composable
private fun RosterList(state: ListRosterUiState, viewModel: ListRosterViewModel) {
    val entrance = rememberEntranceState(state.filter)
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                "Confirmed guests, plus anyone already in this list, in registration order.",
                style = YuyuTheme.typography.caption,
                color = YuyuTheme.colors.textMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        items(state.guests.size, key = { state.guests[it].rsvpId }) { index ->
            val guest = state.guests[index]
            RosterRow(
                guest = guest,
                busy = guest.rsvpId in state.busy,
                onCheckIn = { viewModel.checkIn(guest.rsvpId) },
                onUndo = { viewModel.undo(guest.rsvpId) },
                modifier = Modifier.staggeredEntrance(entrance, guest.rsvpId, index),
            )
        }
        if (state.nextCursor != null) {
            item {
                YuyuButton(
                    "Show more",
                    viewModel::loadMore,
                    variant = YuyuButtonVariant.Secondary,
                    loading = state.loadingMore,
                    loadingText = "Loading…",
                    fullWidth = true,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** Web wording: "Collected 10:42", "Not collected", "Not checked in at entry", "Not eligible". */
internal fun rosterSupporting(guest: ListRosterGuestDto): String {
    val inList = CheckInTime.time(guest.listCheckedInAt)
    val state = when {
        guest.listCheckedInAt != null -> "Collected${inList?.let { " $it" } ?: ""}"
        guest.eligible -> "Not collected"
        guest.entryCheckedInAt == null -> "Not checked in at entry"
        else -> "Not eligible"
    }
    return listOfNotNull(state, guest.email).joinToString(" · ")
}

@Composable
private fun RosterRow(
    guest: ListRosterGuestDto,
    busy: Boolean,
    onCheckIn: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inList = guest.listCheckedInAt != null
    ListRow(
        title = guest.displayName,
        supporting = rosterSupporting(guest),
        leadingIcon = if (inList) Icons.Outlined.CheckCircle else Icons.Outlined.Person,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (guest.status != "CONFIRMED") StatusChip(statusLabel(guest.status), statusTone(guest.status))
                if (inList) {
                    YuyuButton(
                        "Undo",
                        onUndo,
                        variant = YuyuButtonVariant.Quiet,
                        size = YuyuButtonSize.Small,
                        leadingIcon = Icons.Outlined.Undo,
                        loading = busy,
                    )
                } else {
                    YuyuButton("Check in", onCheckIn, variant = YuyuButtonVariant.Secondary, size = YuyuButtonSize.Small, loading = busy)
                }
            }
        },
        divider = true,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    )
}
