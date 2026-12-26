package com.twilighty.yuyu.feature.checkin.lists

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.StatTile
import com.twilighty.yuyu.core.designsystem.component.YuyuBottomSheet
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuCardTone
import com.twilighty.yuyu.core.designsystem.component.YuyuIconButton
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.network.model.CheckInListDto
import com.twilighty.yuyu.feature.checkin.ui.FindGuestPanel
import com.twilighty.yuyu.feature.checkin.ui.KeepScreenOn
import com.twilighty.yuyu.feature.checkin.ui.ResultFeedback

/** The desk for one check-in list or session. */
@Composable
internal fun ListDeskScreen(
    onBack: () -> Unit,
    onChooseTarget: (CheckInTarget) -> Unit,
    onOpenGuests: (listId: String, listName: String) -> Unit,
    viewModel: ListDeskViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    KeepScreenOn()
    ResultFeedback(viewModel.feedback)
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.pollList() }
    }

    val title = state.title.ifBlank { "Check-in list" }
    Scaffold(
        topBar = {
            YuyuTopBar(title, onBack = onBack, actions = {
                if (state.noAccessMessage == null) {
                    YuyuIconButton(Icons.Outlined.Groups, "Guests for $title", { onOpenGuests(viewModel.listId, title) })
                }
            })
        },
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
            CheckInTargetPicker(current = CheckInTarget.InList(viewModel.listId, title), onChoose = onChooseTarget)
            if (state.listGone) {
                NoticeCard(
                    "This list isn't open any more. It may have been archived on the website. " +
                        "Check-ins can't be added to it; choose another list or go back to entry.",
                )
            }
            ListHeader(state.list)
            FindGuestPanel(
                mode = state.mode,
                onModeChange = viewModel::setMode,
                cameraPaused = state.sheet != ListSheetState.Hidden,
                onScanned = viewModel::onScanned,
                onSubmitCode = viewModel::submitCode,
                lookup = state.lookup,
                onLookupQuery = viewModel::onLookupQuery,
                onPickGuest = viewModel::checkInGuest,
                fastMode = state.fastMode,
                onFastModeChange = viewModel::setFastMode,
                fastModeDescription = FAST_MODE_DESCRIPTION,
            )
            YuyuButton(
                "See guests for $title",
                { onOpenGuests(viewModel.listId, title) },
                variant = YuyuButtonVariant.Secondary,
                leadingIcon = Icons.Outlined.Groups,
                fullWidth = true,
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

internal const val FAST_MODE_DESCRIPTION = "Lists check guests in as soon as you scan. Fast mode also clears each result after a moment."

/** Collected / eligible with a progress bar, and what kind of list this is. */
@Composable
private fun ListHeader(list: CheckInListDto?) {
    val details = list?.let { ListText.listDetails(it) }
    val session = list?.session != null
    StatTile(
        label = if (session) "Attended" else "Collected",
        value = list?.progress?.value ?: "–",
        progress = list?.progress?.fraction,
        hint = list?.let {
            listOfNotNull(
                if (it.eligible > 0) "of ${it.eligible} eligible" else "No eligible guests yet",
                details?.takeIf { d -> d.isNotBlank() },
            ).joinToString(" · ")
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** List and room check-in are online only; say so plainly while offline. */
@Composable
internal fun ListsOfflineBanner(visible: Boolean) {
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = visible,
        enter = if (reduced) fadeIn(YuyuSpecs.quick()) else expandVertically(YuyuSpecs.standard()) + fadeIn(YuyuSpecs.standard(delayMillis = 60)),
        exit = if (reduced) fadeOut(YuyuSpecs.quick()) else fadeOut(YuyuSpecs.quick()) + shrinkVertically(YuyuSpecs.standard()),
    ) {
        val c = YuyuTheme.colors
        YuyuCard(tone = YuyuCardTone.Tint) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = c.warningFg)
                Column(Modifier.weight(1f)) {
                    Text("Offline — lists and rooms paused", style = YuyuTheme.typography.label, color = c.text)
                    Text(
                        "Check-in lists and room mode need a connection, and scans here aren't saved for later. " +
                            "Go back to entry to keep checking people in offline.",
                        style = YuyuTheme.typography.caption,
                        color = c.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun NoticeCard(text: String) {
    val c = YuyuTheme.colors
    YuyuCard(tone = YuyuCardTone.Subtle) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = c.textSecondary)
            Text(text, style = YuyuTheme.typography.bodyUi, color = c.textSecondary, modifier = Modifier.weight(1f))
        }
    }
}
