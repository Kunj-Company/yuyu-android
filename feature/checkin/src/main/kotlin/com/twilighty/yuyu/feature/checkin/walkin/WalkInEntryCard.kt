package com.twilighty.yuyu.feature.checkin.walkin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.motion.AnimatedCounterText
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme

/**
 * "Walk-ins" on the organiser desk: places taken and Add walk-in. Shows
 * nothing unless the server, the caller's permission and the event all allow
 * walk-ins ([WalkInEntryViewModel]); it refreshes whenever the desk resumes.
 */
@Composable
internal fun WalkInEntry(onAddWalkIn: () -> Unit, viewModel: WalkInEntryViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reduced = LocalReducedMotion.current
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.refresh() }
    }
    AnimatedVisibility(
        visible = state.visible,
        enter = if (reduced) EnterTransition.None else expandVertically(YuyuSpecs.standard()) + fadeIn(YuyuSpecs.standard(delayMillis = 60)),
        exit = if (reduced) ExitTransition.None else fadeOut(YuyuSpecs.quick()) + shrinkVertically(YuyuSpecs.standard()),
    ) {
        WalkInEntryCard(state, onAddWalkIn)
    }
}

@Composable
internal fun WalkInEntryCard(state: WalkInEntryState, onAddWalkIn: () -> Unit, modifier: Modifier = Modifier) {
    val c = YuyuTheme.colors
    YuyuCard(modifier = modifier.animateContentSize(YuyuSpecs.standard()).testTag("walk-in-entry")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Walk-ins", style = YuyuTheme.typography.h4, color = c.text)
                AnimatedCounterText(
                    WalkInRules.placesLabel(state.placesTaken, state.capacity),
                    style = YuyuTheme.typography.bodyUi,
                    color = c.textSecondary,
                )
            }
            if (state.full) StatusChip("Full", StatusTone.Warning)
        }
        val note = when {
            !state.online -> "Walk-ins need a connection. People who registered still check in offline."
            state.full && state.canOverride -> "The event is full. You can still add someone over capacity; it's recorded."
            state.full -> "The event is full. ${WalkInRules.ASK_A_MANAGER}"
            else -> "Register someone at the door and check them in at once."
        }
        Text(note, style = YuyuTheme.typography.caption, color = c.textMuted, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
        YuyuButton(
            "Add walk-in",
            onAddWalkIn,
            variant = YuyuButtonVariant.Secondary,
            leadingIcon = Icons.Outlined.PersonAdd,
            enabled = state.canAdd,
            fullWidth = true,
            modifier = Modifier.testTag("add-walk-in"),
        )
    }
}
