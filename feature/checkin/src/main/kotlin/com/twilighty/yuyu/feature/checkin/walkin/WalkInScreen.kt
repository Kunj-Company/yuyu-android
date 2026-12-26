package com.twilighty.yuyu.feature.checkin.walkin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.brand.DotFaceMood
import com.twilighty.yuyu.core.designsystem.component.ConfirmDialog
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.MessageState
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuCardTone
import com.twilighty.yuyu.core.designsystem.component.YuyuTextField
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.AnimatedCounterText
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.appearOnEnter
import com.twilighty.yuyu.core.designsystem.theme.YuyuSpacing
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.forms.AnswerState
import com.twilighty.yuyu.core.forms.DynamicForm
import com.twilighty.yuyu.feature.checkin.flow.SheetState
import com.twilighty.yuyu.feature.checkin.ui.KeepScreenOn
import com.twilighty.yuyu.feature.checkin.ui.ResultFeedback
import com.twilighty.yuyu.feature.checkin.ui.ResultSheetContent

/**
 * Add walk-in: a name, an optional email and the Ask at the door questions,
 * then the same result as an entry check-in. [onOpenGuest] goes back to the
 * desk and opens an existing registration (for an email already registered).
 */
@Composable
internal fun WalkInScreen(onBack: () -> Unit, onOpenGuest: (String) -> Unit, viewModel: WalkInViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    KeepScreenOn()
    ResultFeedback(viewModel.feedback)
    WalkInContent(
        state = state,
        onBack = onBack,
        onRetry = viewModel::load,
        onNameChange = viewModel::onNameChange,
        onEmailChange = viewModel::onEmailChange,
        onAnswersChange = viewModel::onAnswersChange,
        onSubmit = viewModel::submit,
        onConfirmOverride = viewModel::confirmOverride,
        onDismissOverride = viewModel::dismissOverride,
        onUndo = viewModel::undo,
        onAddAnother = viewModel::addAnother,
        onOpenGuest = onOpenGuest,
    )
}

@Composable
internal fun WalkInContent(
    state: WalkInUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onAnswersChange: (AnswerState) -> Unit,
    onSubmit: () -> Unit,
    onConfirmOverride: () -> Unit,
    onDismissOverride: () -> Unit,
    onUndo: () -> Unit,
    onAddAnother: () -> Unit,
    onOpenGuest: (String) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    Scaffold(
        topBar = { YuyuTopBar("Add walk-in", onBack = onBack) },
        bottomBar = {
            AnimatedVisibility(
                visible = state.phase == WalkInPhase.Form,
                enter = if (reduced) EnterTransition.None else slideInVertically(YuyuSpecs.standard(delayMillis = 120)) { it } + fadeIn(YuyuSpecs.standard(delayMillis = 120)),
                exit = if (reduced) ExitTransition.None else slideOutVertically(YuyuSpecs.standard()) { it } + fadeOut(YuyuSpecs.quick()),
                label = "walkInSubmitBar",
            ) { SubmitBar(state, onSubmit, onOpenGuest) }
        },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            YuyuStateTransition(targetState = state, modifier = Modifier.fillMaxSize(), contentKey = { it.phase }, label = "walkIn") { shown ->
                when (shown.phase) {
                    WalkInPhase.Loading -> LoadingState(label = "Loading the walk-in form")
                    WalkInPhase.LoadError -> MessageState(
                        mood = if (shown.loadErrorOffline) DotFaceMood.Sleepy else DotFaceMood.Sad,
                        title = if (shown.loadErrorOffline) "Walk-ins need a connection" else "Couldn't load the walk-in form",
                        body = if (shown.loadErrorOffline) {
                            "Connect to the internet to add someone at the door. People who registered still check in offline."
                        } else {
                            shown.loadError
                        },
                        actionLabel = "Try again",
                        onAction = onRetry,
                        secondaryLabel = "Back to the desk",
                        onSecondary = onBack,
                    )
                    WalkInPhase.Unavailable -> MessageState(
                        mood = DotFaceMood.Thinking,
                        title = "Walk-ins are off",
                        body = "This event doesn't take walk-ins at the door right now. An organisation admin can turn them on in the event's check-in settings on the web.",
                        actionLabel = "Back to the desk",
                        onAction = onBack,
                    )
                    WalkInPhase.Form -> WalkInForm(shown, onNameChange, onEmailChange, onAnswersChange)
                    WalkInPhase.Added -> shown.added?.let { AddedView(it, shown, onUndo, onAddAnother, onBack) }
                    WalkInPhase.Removed -> MessageState(
                        mood = DotFaceMood.Happy,
                        title = "Walk-in removed",
                        body = "${shown.removedName}'s check-in was undone and their registration removed, so the place is free again. ${shown.placesLabel}.",
                        actionLabel = "Add another walk-in",
                        onAction = onAddAnother,
                        secondaryLabel = "Back to the desk",
                        onSecondary = onBack,
                    )
                }
            }
        }
    }

    if (state.confirmOverride) {
        val who = state.name.trim().ifEmpty { "This person" }
        ConfirmDialog(
            title = "Add over capacity?",
            body = "The event is full (${state.placesLabel}). $who will be registered and checked in anyway. Adding over capacity is recorded in the audit log.",
            confirmLabel = "Add over capacity",
            onConfirm = onConfirmOverride,
            onDismiss = onDismissOverride,
            danger = true,
        )
    }
}

@Composable
private fun WalkInForm(
    state: WalkInUiState,
    onNameChange: (String) -> Unit,
    onEmailChange: (String) -> Unit,
    onAnswersChange: (AnswerState) -> Unit,
) {
    val c = YuyuTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = YuyuSpacing.gutter, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(YuyuSpacing.sectionGap),
    ) {
        AnimatedVisibility(visible = !state.online) {
            YuyuCard(tone = YuyuCardTone.Tint) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = c.warningFg)
                    Text(
                        "You're offline. Walk-ins need a connection and aren't saved on this phone: add them when you're back online.",
                        style = YuyuTheme.typography.bodyUi,
                        color = c.text,
                    )
                }
            }
        }
        Column(Modifier.appearOnEnter(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedCounterText(state.placesLabel, style = YuyuTheme.typography.label, color = c.text, modifier = Modifier.weight(1f))
                if (state.full) StatusChip("Full", StatusTone.Warning)
            }
            Text(
                "They're registered, confirmed and checked in now. With an email they also get their ticket.",
                style = YuyuTheme.typography.bodyUi,
                color = c.textSecondary,
            )
        }
        YuyuTextField(
            value = state.name,
            onValueChange = onNameChange,
            label = "Name",
            error = state.nameError,
            enabled = !state.submitting,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.appearOnEnter(delayMillis = 60).testTag("walk-in-name"),
        )
        YuyuTextField(
            value = state.email,
            onValueChange = onEmailChange,
            label = "Email",
            optional = true,
            helper = "With an email they get their ticket by email too.",
            error = state.emailError,
            enabled = !state.submitting,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.appearOnEnter(delayMillis = 90).testTag("walk-in-email"),
        )
        if (state.questions.isNotEmpty()) {
            DynamicForm(
                fields = state.questions,
                state = state.answers,
                errors = state.errors,
                onStateChange = onAnswersChange,
                enabled = !state.submitting,
                modifier = Modifier.appearOnEnter(delayMillis = 120),
            )
        }
    }
}

@Composable
private fun SubmitBar(state: WalkInUiState, onSubmit: () -> Unit, onOpenGuest: (String) -> Unit) {
    val c = YuyuTheme.colors
    Column(Modifier.fillMaxWidth().background(c.bgCanvas).navigationBarsPadding().imePadding()) {
        HorizontalDivider(color = c.border)
        Column(
            Modifier.padding(horizontal = YuyuSpacing.gutter, vertical = 12.dp).animateContentSize(YuyuSpecs.standard()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val problem = state.formError ?: when (state.problemCount) {
                0 -> null
                1 -> "One answer needs a quick fix."
                else -> "${state.problemCount} answers need a quick fix."
            }
            if (problem != null) {
                Row(
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("walk-in-problem"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tint = if (state.full || state.alreadyRegistered) c.warningFg else c.dangerFg
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = tint)
                    Text(problem, style = YuyuTheme.typography.caption, color = tint)
                }
            }
            state.existingGuest?.let { guest ->
                YuyuButton(
                    "Open ${guest.displayName}'s registration",
                    { onOpenGuest(guest.rsvpId) },
                    variant = YuyuButtonVariant.Secondary,
                    leadingIcon = Icons.Outlined.PersonSearch,
                    fullWidth = true,
                    modifier = Modifier.testTag("walk-in-open-existing"),
                )
            }
            YuyuButton(
                state.submitLabel,
                onSubmit,
                variant = if (state.full) YuyuButtonVariant.Danger else YuyuButtonVariant.Primary,
                size = YuyuButtonSize.Large,
                enabled = state.canSubmit,
                loading = state.submitting,
                loadingText = "Adding…",
                fullWidth = true,
                modifier = Modifier.testTag("walk-in-submit"),
            )
        }
    }
}

@Composable
private fun AddedView(added: AddedWalkIn, state: WalkInUiState, onUndo: () -> Unit, onAddAnother: () -> Unit, onBack: () -> Unit) {
    val c = YuyuTheme.colors
    Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
        // The entry check-in result: "Checked in", the name and time, Next guest (back to the desk) and Undo.
        ResultSheetContent(
            state = SheetState.Admitted(added.guest, added.checkedInAt, offline = false, undoing = added.undoing, undoError = added.undoError),
            onConfirm = {},
            onUndo = onUndo,
            onDismiss = onBack,
            modifier = Modifier.weight(1f, fill = false),
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (added.emailed) Icon(Icons.Outlined.MarkEmailRead, contentDescription = null, tint = c.textSecondary)
                Text(
                    when {
                        added.emailed -> "Ticket emailed to ${added.email}."
                        added.email != null -> "No ticket email was sent."
                        else -> "No email given, so no ticket was sent."
                    },
                    style = YuyuTheme.typography.bodyUi,
                    color = c.textSecondary,
                    modifier = Modifier.testTag("walk-in-emailed"),
                )
            }
            AnimatedCounterText(state.placesLabel, style = YuyuTheme.typography.label, color = c.text)
            Text(
                "Undo also removes their registration, so the place is free again.",
                style = YuyuTheme.typography.caption,
                color = c.textMuted,
            )
            YuyuButton(
                "Add another walk-in",
                onAddAnother,
                variant = YuyuButtonVariant.Secondary,
                enabled = !added.undoing,
                fullWidth = true,
                modifier = Modifier.testTag("walk-in-add-another"),
            )
        }
    }
}
