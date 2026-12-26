package com.twilighty.yuyu.feature.checkin.lists

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.twilighty.yuyu.core.designsystem.brand.DotLoader
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.fadeThrough
import com.twilighty.yuyu.core.designsystem.theme.YuyuRadius
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.feature.checkin.domain.CheckInTime
import com.twilighty.yuyu.feature.checkin.domain.statusLabel
import com.twilighty.yuyu.feature.checkin.ui.OnSolid
import com.twilighty.yuyu.feature.checkin.ui.SolidPanel
import com.twilighty.yuyu.feature.checkin.ui.flashOnEnter
import com.twilighty.yuyu.feature.checkin.ui.instantSwap
import com.twilighty.yuyu.feature.checkin.ui.popOnEnter
import com.twilighty.yuyu.feature.checkin.ui.shakeOn
import com.twilighty.yuyu.feature.checkin.ui.statusTone

/**
 * The list and room desk's result: the same solid success / warning / danger
 * panels as entry, with the server's own message ("Checked in to Swag",
 * "Already checked in to Swag at 10:42") as the headline.
 */
@Composable
internal fun ListResultSheetContent(
    state: ListSheetState,
    onForce: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        AnimatedContent(
            targetState = state,
            contentKey = { it::class },
            transitionSpec = {
                when {
                    reduced -> instantSwap()
                    targetState.isResult ->
                        (scaleIn(YuyuSpecs.pop(), initialScale = 0.9f) + fadeIn(tween(120))) togetherWith
                            fadeOut(tween(90)) using SizeTransform(clip = false)
                    else -> fadeThrough(reduced = false)
                }
            },
            label = "listCheckInResult",
        ) { shown ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (shown) {
                    ListSheetState.Hidden -> Unit
                    is ListSheetState.Loading -> Box(Modifier.fillMaxWidth().heightIn(min = 180.dp), contentAlignment = Alignment.Center) {
                        DotLoader(size = 56.dp, label = shown.label)
                    }
                    is ListSheetState.Done -> DoneContent(shown, onUndo, onDismiss)
                    is ListSheetState.Already -> AlreadyContent(shown.result, onDismiss)
                    is ListSheetState.NeedsForce -> NeedsForceContent(shown, onForce, onDismiss)
                    is ListSheetState.Blocked -> SolidPanel(
                        background = YuyuTheme.colors.dangerSolid,
                        icon = Icons.Outlined.HighlightOff,
                        title = shown.title,
                        modifier = Modifier.shakeOn(Unit),
                    ) {
                        Text(shown.message, style = YuyuTheme.typography.bodyL, color = OnSolid)
                        YuyuButton(
                            "Scan again",
                            onDismiss,
                            variant = YuyuButtonVariant.Inverse,
                            size = YuyuButtonSize.Large,
                            fullWidth = true,
                            modifier = Modifier.padding(top = 8.dp).heightIn(min = 64.dp),
                        )
                    }
                    is ListSheetState.Undone -> {
                        Text(shown.displayName, style = YuyuTheme.typography.h1, color = YuyuTheme.colors.text)
                        Text(
                            "Removed from ${shown.listName}. They can be checked in to it again.",
                            style = YuyuTheme.typography.bodyUi,
                            color = YuyuTheme.colors.textSecondary,
                        )
                        YuyuButton("Next guest", onDismiss, size = YuyuButtonSize.Large, fullWidth = true)
                    }
                }
            }
        }
    }
}

private val ListSheetState.isResult: Boolean
    get() = this is ListSheetState.Done || this is ListSheetState.Already || this is ListSheetState.Blocked

@Composable
private fun DoneContent(state: ListSheetState.Done, onUndo: () -> Unit, onDismiss: () -> Unit) {
    val result = state.result
    SolidPanel(
        background = YuyuTheme.colors.successSolid,
        icon = Icons.Outlined.CheckCircle,
        title = result.message,
        modifier = Modifier.flashOnEnter(YuyuRadius.extraLarge),
    ) {
        Text(result.displayName, style = YuyuTheme.typography.displayM, color = OnSolid)
        GuestFacts(result, OnSolid)
        state.undoError?.let { Text(it, style = YuyuTheme.typography.bodyUiMedium, color = OnSolid, fontWeight = FontWeight.Bold) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            YuyuButton(
                "Next guest",
                onDismiss,
                variant = YuyuButtonVariant.Inverse,
                size = YuyuButtonSize.Large,
                enabled = !state.undoing,
                modifier = Modifier.weight(1f).heightIn(min = 64.dp),
            )
            YuyuButton(
                "Undo",
                onUndo,
                variant = YuyuButtonVariant.Secondary,
                size = YuyuButtonSize.Large,
                leadingIcon = Icons.Outlined.Undo,
                loading = state.undoing,
                modifier = Modifier.heightIn(min = 64.dp),
            )
        }
    }
}

@Composable
private fun AlreadyContent(result: ListCheckInResult, onDismiss: () -> Unit) {
    WarningPanel(title = result.message, modifier = Modifier.shakeOn(Unit, amplitude = 5.dp)) {
        Text(result.displayName, style = YuyuTheme.typography.displayM, color = YuyuTheme.colors.text)
        GuestFacts(result, YuyuTheme.colors.warningFg)
        Text("Nothing changed.", style = YuyuTheme.typography.bodyUi, color = YuyuTheme.colors.warningFg)
        YuyuButton("Next guest", onDismiss, size = YuyuButtonSize.Large, fullWidth = true, modifier = Modifier.padding(top = 8.dp).heightIn(min = 64.dp))
    }
}

@Composable
private fun NeedsForceContent(state: ListSheetState.NeedsForce, onForce: () -> Unit, onDismiss: () -> Unit) {
    val c = YuyuTheme.colors
    WarningPanel(title = "On the waitlist") {
        Text(state.message, style = YuyuTheme.typography.bodyUi, color = c.warningFg)
        state.error?.let { Text(it, style = YuyuTheme.typography.bodyUiMedium, color = c.dangerFg) }
    }
    YuyuButton(
        text = "Let in anyway",
        onClick = onForce,
        size = YuyuButtonSize.Large,
        variant = YuyuButtonVariant.Accent,
        loading = state.submitting,
        loadingText = "Checking in…",
        fullWidth = true,
        modifier = Modifier.heightIn(min = 64.dp),
    )
    YuyuButton("Scan again", onDismiss, variant = YuyuButtonVariant.Quiet, fullWidth = true, enabled = !state.submitting)
}

/** Session (room mode), status when not confirmed, and the entry check-in, which list check-ins never change. */
@Composable
private fun GuestFacts(result: ListCheckInResult, color: Color) {
    result.sessionTitle?.let { Text("Session: $it", style = YuyuTheme.typography.bodyUiMedium, color = color) }
    if (result.status != "CONFIRMED") StatusChip(statusLabel(result.status), statusTone(result.status))
    Text(
        CheckInTime.time(result.entryCheckedInAt)?.let { "Entry check-in at $it" } ?: "Not checked in at entry",
        style = YuyuTheme.typography.bodyUi,
        color = color,
    )
}

@Composable
private fun WarningPanel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = YuyuTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .background(c.warningBg, YuyuRadius.extraLarge)
            .border(BorderStroke(2.dp, c.warningSolid), YuyuRadius.extraLarge)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = c.warningFg, modifier = Modifier.size(28.dp).popOnEnter())
            Text(title, style = YuyuTheme.typography.h2, color = c.warningFg)
        }
        content()
    }
}
