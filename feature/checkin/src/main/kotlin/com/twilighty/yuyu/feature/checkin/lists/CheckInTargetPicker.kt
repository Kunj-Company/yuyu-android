package com.twilighty.yuyu.feature.checkin.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DoorFront
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.component.ListRow
import com.twilighty.yuyu.core.designsystem.component.SectionHeader
import com.twilighty.yuyu.core.designsystem.component.YuyuBottomSheet
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuCardTone
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme

/**
 * "Checking in to: Entry · Change". Shown on the organiser desk only when the
 * server has check-in lists and the event has a list or a room (always on a
 * list or room desk, so you can get back to entry). Choosing calls [onChoose].
 */
@Composable
internal fun CheckInTargetPicker(
    current: CheckInTarget,
    onChoose: (CheckInTarget) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CheckInTargetsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    if (!state.available && current == CheckInTarget.Entry) return
    var open by rememberSaveable { mutableStateOf(false) }

    val c = YuyuTheme.colors
    YuyuCard(tone = YuyuCardTone.Subtle, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(current.icon, contentDescription = null, tint = c.textSecondary)
            Column(Modifier.weight(1f)) {
                Text("Checking in to", style = YuyuTheme.typography.caption, color = c.textMuted)
                Text(current.label, style = YuyuTheme.typography.h4, color = c.text, maxLines = 2)
            }
            YuyuButton(
                "Change",
                onClick = {
                    open = true
                    viewModel.refresh()
                },
                variant = YuyuButtonVariant.Secondary,
                size = YuyuButtonSize.Small,
            )
        }
    }

    if (open) {
        YuyuBottomSheet(onDismiss = { open = false }, title = "Check people in to") {
            TargetChoices(
                state = state,
                current = current,
                onChoose = { target ->
                    open = false
                    if (target != current) onChoose(target)
                },
            )
        }
    }
}

private val CheckInTarget.label: String
    get() = when (this) {
        CheckInTarget.Entry -> "Entry"
        is CheckInTarget.InList -> name
        is CheckInTarget.InRoom -> "$name (room mode)"
    }

private val CheckInTarget.icon: ImageVector
    get() = when (this) {
        CheckInTarget.Entry -> Icons.Outlined.DoorFront
        is CheckInTarget.InList -> Icons.Outlined.Checklist
        is CheckInTarget.InRoom -> Icons.Outlined.MeetingRoom
    }

@Composable
internal fun TargetChoices(state: CheckInTargetsUiState, current: CheckInTarget, onChoose: (CheckInTarget) -> Unit) {
    val c = YuyuTheme.colors
    val targets = state.targets
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        if (!state.online) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = c.warningFg)
                Text(
                    "You're offline. Lists and rooms need a connection; entry check-in keeps working offline.",
                    style = YuyuTheme.typography.caption,
                    color = c.textSecondary,
                )
            }
        }
        state.error?.let { Text(it, style = YuyuTheme.typography.caption, color = c.dangerFg) }
        Choice(
            title = "Entry",
            supporting = "The door: check-in for the event, also offline",
            icon = Icons.Outlined.DoorFront,
            selected = current == CheckInTarget.Entry,
            onClick = { onChoose(CheckInTarget.Entry) },
        )
        if (targets.lists.isNotEmpty()) {
            SectionHeader("Lists")
            targets.lists.forEach { list ->
                Choice(
                    title = list.name,
                    supporting = listOf("${ListText.collected(list)} collected", ListText.listDetails(list))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    icon = Icons.Outlined.Checklist,
                    selected = current is CheckInTarget.InList && current.listId == list.id,
                    onClick = { onChoose(CheckInTarget.InList(list.id, list.name)) },
                )
            }
        }
        if (targets.sessions.isNotEmpty()) {
            SectionHeader("Sessions")
            targets.sessions.forEach { list ->
                Choice(
                    title = list.name,
                    supporting = listOf(ListText.listDetails(list), "${ListText.collected(list)} attended")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    icon = Icons.Outlined.Event,
                    selected = current is CheckInTarget.InList && current.listId == list.id,
                    onClick = { onChoose(CheckInTarget.InList(list.id, list.name)) },
                )
            }
        }
        if (targets.rooms.isNotEmpty()) {
            SectionHeader("Room mode")
            Text(
                "Set the phone to a room: each scan goes to the session open there.",
                style = YuyuTheme.typography.caption,
                color = c.textMuted,
            )
            targets.rooms.forEach { room ->
                Choice(
                    title = room.name,
                    supporting = ListText.roomNow(room),
                    icon = Icons.Outlined.MeetingRoom,
                    selected = current is CheckInTarget.InRoom && current.trackId == room.id,
                    onClick = { onChoose(CheckInTarget.InRoom(room.id, room.name)) },
                )
            }
        }
        if (state.loading && targets.isEmpty) {
            Text("Loading lists…", style = YuyuTheme.typography.caption, color = c.textMuted)
        }
    }
}

@Composable
private fun Choice(title: String, supporting: String?, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    ListRow(
        title = title,
        supporting = supporting,
        leadingIcon = icon,
        trailing = if (selected) {
            { Icon(Icons.Outlined.CheckCircle, contentDescription = "Selected", tint = YuyuTheme.colors.successFg) }
        } else {
            null
        },
        onClick = onClick,
        divider = true,
    )
}
