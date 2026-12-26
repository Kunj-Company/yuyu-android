package com.twilighty.yuyu.feature.checkin.lists

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.StatTile
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.designsystem.component.YuyuBottomSheet
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.RoomSessionDto
import com.twilighty.yuyu.feature.checkin.domain.CheckInTime
import com.twilighty.yuyu.feature.checkin.domain.DeskMode
import com.twilighty.yuyu.feature.checkin.flow.LookupState
import com.twilighty.yuyu.feature.checkin.ui.FindGuestPanel
import com.twilighty.yuyu.feature.checkin.ui.KeepScreenOn
import com.twilighty.yuyu.feature.checkin.ui.ResultFeedback

/** Room mode: scan or type codes; the server sends each to the session open in the room. */
@Composable
internal fun RoomDeskScreen(
    onBack: () -> Unit,
    onChooseTarget: (CheckInTarget) -> Unit,
    viewModel: RoomDeskViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    KeepScreenOn()
    ResultFeedback(viewModel.feedback)
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.pollRoom() }
    }

    val title = state.title.ifBlank { "Room" }
    Scaffold(
        topBar = { YuyuTopBar(title, onBack = onBack) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        val noAccess = state.noAccessMessage
        if (noAccess != null) {
            ErrorState(noAccess, modifier = Modifier.padding(padding), title = "No check-in access")
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ListsOfflineBanner(visible = !state.online)
            CheckInTargetPicker(current = CheckInTarget.InRoom(viewModel.trackId, title), onChoose = onChooseTarget)
            if (state.roomGone) {
                NoticeCard("This room has no sessions to check in to any more. The programme may have changed on the website.")
            }
            NowAndNext(state)
            state.currentList?.let { list ->
                StatTile(
                    label = "Attended now",
                    value = list.progress.value,
                    progress = list.progress.fraction,
                    hint = if (list.eligible > 0) "of ${list.eligible} eligible for ${list.name}" else "No eligible guests yet",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            FindGuestPanel(
                mode = state.mode,
                onModeChange = viewModel::setMode,
                cameraPaused = state.sheet != ListSheetState.Hidden,
                onScanned = viewModel::onScanned,
                onSubmitCode = viewModel::submitCode,
                lookup = LookupState(),
                onLookupQuery = {},
                onPickGuest = {},
                fastMode = state.fastMode,
                onFastModeChange = viewModel::setFastMode,
                modes = ROOM_MODES,
                fastModeDescription = FAST_MODE_DESCRIPTION,
            )
        }
    }

    if (state.sheet != ListSheetState.Hidden) {
        YuyuBottomSheet(onDismiss = viewModel::dismissSheet) {
            ListResultSheetContent(
                state = state.sheet,
                onForce = viewModel::force,
                onUndo = viewModel::undo,
                onDismiss = viewModel::dismissSheet,
            )
        }
    }
}

private val ROOM_MODES = listOf(DeskMode.Scan, DeskMode.Code)

/** What's on now and next, from the server's answer (never the phone's clock). */
@Composable
private fun NowAndNext(state: RoomDeskUiState) {
    val c = YuyuTheme.colors
    val room = state.room
    val current = room?.current
    YuyuCard(modifier = Modifier.fillMaxWidth().animateContentSize(YuyuSpecs.standard())) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusChip(if (current != null) "Now" else "Nothing open", if (current != null) StatusTone.Success else StatusTone.Neutral)
                when {
                    room == null && state.loadError != null -> Text(state.loadError, style = YuyuTheme.typography.bodyUi, color = c.dangerFg)
                    room == null -> Text("Loading the programme…", style = YuyuTheme.typography.bodyUi, color = c.textMuted)
                    current != null -> SessionLines(current)
                    else -> Text(
                        "Scans are refused until the next session opens, 15 minutes before it starts.",
                        style = YuyuTheme.typography.bodyUi,
                        color = c.textSecondary,
                    )
                }
            }
            room?.next?.let { next ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("NEXT", style = YuyuTheme.typography.overline, color = c.textMuted)
                    SessionLines(next)
                    CheckInTime.time(next.opensAt)?.let {
                        Text("Check-in opens at $it", style = YuyuTheme.typography.caption, color = c.textMuted)
                    }
                }
            }
            Text(
                listOfNotNull(
                    "Each scan goes to the session the server finds open in this room, including any delays.",
                    CheckInTime.time(state.generatedAt)?.let { "Updated $it." },
                ).joinToString(" "),
                style = YuyuTheme.typography.caption,
                color = c.textMuted,
            )
        }
    }
}

@Composable
private fun SessionLines(session: RoomSessionDto) {
    Text(session.title, style = YuyuTheme.typography.h3, color = YuyuTheme.colors.text)
    ListText.timeRange(session.startDateTime, session.endDateTime)?.let {
        Text(it, style = YuyuTheme.typography.bodyUi, color = YuyuTheme.colors.textSecondary)
    }
}
