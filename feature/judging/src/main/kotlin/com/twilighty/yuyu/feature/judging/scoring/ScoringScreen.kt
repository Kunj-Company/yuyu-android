package com.twilighty.yuyu.feature.judging.scoring

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.twilighty.yuyu.core.designsystem.brand.DotFaceMood
import com.twilighty.yuyu.core.designsystem.component.ConfirmDialog
import com.twilighty.yuyu.core.designsystem.component.ErrorState
import com.twilighty.yuyu.core.designsystem.component.LoadingState
import com.twilighty.yuyu.core.designsystem.component.MessageState
import com.twilighty.yuyu.core.designsystem.component.SectionHeader
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonSize
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuChip
import com.twilighty.yuyu.core.designsystem.component.YuyuIconButton
import com.twilighty.yuyu.core.designsystem.component.YuyuSnackbarHost
import com.twilighty.yuyu.core.designsystem.component.YuyuTextField
import com.twilighty.yuyu.core.designsystem.component.YuyuTopBar
import com.twilighty.yuyu.core.designsystem.motion.AnimatedCounterText
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.YuyuStateTransition
import com.twilighty.yuyu.core.designsystem.motion.appearOnEnter
import com.twilighty.yuyu.core.designsystem.theme.YuyuRadius
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.designsystem.util.openInBrowser
import com.twilighty.yuyu.core.data.repository.JudgingRepositoryImpl
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDetailDto
import com.twilighty.yuyu.core.network.model.JudgingCriterionDto
import com.twilighty.yuyu.feature.judging.common.JudgingStatusNotice
import com.twilighty.yuyu.feature.judging.common.NoRubricNotice
import com.twilighty.yuyu.feature.judging.common.Notice
import com.twilighty.yuyu.feature.judging.common.NoticeCard
import com.twilighty.yuyu.feature.judging.common.leftToScore
import com.twilighty.yuyu.feature.judging.common.linkHost

/** Above this, a criterion uses a stepper instead of one chip per score. */
private const val MAX_CHIPS = 10

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoringScreen(
    orgSlug: String,
    eventId: String,
    submissionId: String?,
    onBack: () -> Unit,
    viewModel: ScoringViewModel = hiltViewModel(),
) {
    LaunchedEffect(orgSlug, eventId, submissionId) { viewModel.start(orgSlug, eventId, submissionId) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val leave = { if (viewModel.onLeave()) onBack() }
    BackHandler(enabled = state.hasUnsavedChanges && !state.readOnly) { leave() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        viewModel.messageShown()
        snackbar.showSnackbar(message)
    }

    Scaffold(
        topBar = { YuyuTopBar(if (state.submitted) "Your review" else "Score project", onBack = leave) },
        bottomBar = {
            if (state.detail != null && state.phase() == Phase.Content && state.canSubmit) {
                ScoringBottomBar(state, onSubmit = viewModel::submit, onRetrySave = viewModel::retrySave)
            }
        },
        snackbarHost = { YuyuSnackbarHost(snackbar) },
        containerColor = YuyuTheme.colors.bgCanvas,
    ) { padding ->
        YuyuStateTransition(state, Modifier.fillMaxSize().padding(padding), contentKey = { it.phase() to it.detail?.submission?.id }, label = "scoring") { shown ->
            when (shown.phase()) {
                Phase.Loading -> LoadingState(label = if (submissionId == null) "Finding the next project" else "Loading project")
                Phase.Error -> ErrorState(shown.error.orEmpty(), onRetry = viewModel::retry)
                Phase.NotFound -> MessageState(
                    mood = DotFaceMood.Sad,
                    title = "Project not available",
                    body = "This project isn't one you can score. It may have been withdrawn or assigned to other judges, or the event stopped taking submissions.",
                    actionLabel = "Back to the list",
                    onAction = onBack,
                )
                Phase.NothingToScore -> if (shown.nothingToScore?.judgingOpen == false) {
                    MessageState(
                        mood = DotFaceMood.Sleepy,
                        title = "Judging isn't open",
                        body = "Scores are frozen, so there's nothing to score right now.",
                        actionLabel = "Back to the list",
                        onAction = onBack,
                    )
                } else {
                    MessageState(
                        mood = DotFaceMood.Done,
                        title = "Nothing left to score",
                        body = "Every review is submitted. You can still open any project from the list to update your review while judging is open.",
                        actionLabel = "Back to the list",
                        onAction = onBack,
                    )
                }
                Phase.AllDone -> MessageState(
                    mood = DotFaceMood.Cheering,
                    title = "You're all caught up",
                    body = "You've submitted a review for every project you can score.",
                    actionLabel = "Back to the list",
                    onAction = onBack,
                )
                Phase.Content -> shown.detail?.let { detail -> ScoringContent(shown, detail, viewModel) }
            }
        }
    }

    if (state.confirmLeave) {
        val submitted = state.submitted
        ConfirmDialog(
            title = "Leave without saving?",
            body = if (submitted) {
                "Your changes to this review aren't saved. Choose Update review to keep them."
            } else {
                "Your latest scores aren't saved yet."
            },
            confirmLabel = "Leave",
            dismissLabel = "Stay",
            danger = true,
            onConfirm = {
                viewModel.discardChanges()
                onBack()
            },
            onDismiss = viewModel::dismissLeave,
        )
    }
}

private enum class Phase { Loading, Error, NotFound, NothingToScore, AllDone, Content }

private fun ScoringUiState.phase(): Phase = when {
    notFound -> Phase.NotFound
    allDone -> Phase.AllDone
    nothingToScore != null -> Phase.NothingToScore
    loading -> Phase.Loading
    detail == null -> Phase.Error
    else -> Phase.Content
}

@Composable
private fun ScoringContent(state: ScoringUiState, detail: JudgeSubmissionDetailDto, viewModel: ScoringViewModel) {
    // A new project (after "Submit review") starts at the top.
    val listState = key(detail.submission.id) { rememberLazyListState() }
    val criteria = detail.criteria
    val leading = buildList {
        add("project")
        add("rubric")
    }
    LaunchedEffect(state.scrollToCriterion) {
        val target = state.scrollToCriterion ?: return@LaunchedEffect
        val index = criteria.indexOfFirst { it.id == target }
        if (index >= 0) listState.animateScrollToItem(leading.size + index)
        viewModel.scrolledToCriterion()
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "project") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val remaining = state.remaining
                if (remaining != null && remaining > 0 && !state.readOnly && !state.submitted) {
                    Text(leftToScore(remaining), style = YuyuTheme.typography.overline, color = YuyuTheme.colors.textMuted)
                }
                val frozen = state.frozenMessage
                if (frozen != null) {
                    NoticeCard(Notice("Scores are frozen", frozen), icon = Icons.Outlined.Lock)
                } else {
                    JudgingStatusNotice(detail.judgingStatus)
                }
                ProjectCard(detail, submitted = state.submitted)
            }
        }
        item(key = "rubric") {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionHeader("Rubric")
                if (criteria.isEmpty()) {
                    NoticeCard(NoRubricNotice)
                } else {
                    Text(
                        "Score each criterion from 0 to its maximum. A higher weight counts for more.",
                        style = YuyuTheme.typography.caption,
                        color = YuyuTheme.colors.textMuted,
                    )
                }
            }
        }
        itemsIndexed(criteria, key = { _, c -> "c-" + c.id }) { _, criterion ->
            CriterionCard(
                criterion = criterion,
                value = state.sheet.scores[criterion.id],
                readOnly = state.readOnly,
                highlight = state.showUnscored && criterion.id !in state.sheet.scores,
                onScore = { viewModel.setScore(criterion.id, it) },
            )
        }
        item(key = "comment") {
            YuyuTextField(
                value = state.comment,
                onValueChange = viewModel::setComment,
                label = "Private comment",
                optional = true,
                helper = "Only organisers see this. ${state.comment.length} / ${JudgingRepositoryImpl.MAX_COMMENT_LENGTH}",
                singleLine = false,
                minLines = 4,
                readOnly = state.readOnly,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (state.readOnly && criteria.isNotEmpty()) {
            item(key = "total") { ReadOnlyTotal(state.sheet) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectCard(detail: JudgeSubmissionDetailDto, submitted: Boolean) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val context = LocalContext.current
    val submission = detail.submission
    val links = listOfNotNull(
        submission.links.repo?.let { "Code" to it },
        submission.links.demo?.let { "Demo" to it },
        submission.links.video?.let { "Video" to it },
    )
    YuyuCard(modifier = Modifier.appearOnEnter()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (submission.teamName != null || submitted) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (submission.teamName != null) YuyuChip("Team", icon = Icons.Outlined.Groups)
                    if (submitted) StatusChip("Review submitted", StatusTone.Success)
                }
            }
            Text(submission.title, style = t.h2, color = c.text, modifier = Modifier.semantics { heading() })
            Text(submission.entrantName, style = t.bodyUi, color = c.textMuted)
            if (submission.summary.isNotBlank()) {
                Text(submission.summary, style = t.body, color = c.textSecondary)
            }
            if (links.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    links.forEach { (label, url) ->
                        YuyuButton(
                            "$label · ${linkHost(url)}",
                            onClick = { openInBrowser(context, url) },
                            variant = YuyuButtonVariant.Secondary,
                            size = YuyuButtonSize.Small,
                            trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                            modifier = Modifier.widthIn(max = 320.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CriterionCard(
    criterion: JudgingCriterionDto,
    value: Int?,
    readOnly: Boolean,
    highlight: Boolean,
    onScore: (Int) -> Unit,
) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val border by animateColorAsState(if (highlight) c.dangerFg else c.border, YuyuSpecs.quick(), label = "criterionBorder")
    Column(
        Modifier
            .fillMaxWidth()
            .clip(YuyuRadius.large)
            .border(if (highlight) 1.5.dp else 1.dp, border, YuyuRadius.large)
            .background(c.bgCanvas)
            .padding(16.dp)
            .semantics(mergeDescendants = false) { if (highlight) error("Score this criterion") },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(criterion.name, style = t.label, color = c.text, modifier = Modifier.weight(1f).semantics { heading() })
            Text(
                (if (value == null) "Not scored" else "$value / ${criterion.maxScore}") + " · weight ${criterion.weight}",
                style = t.caption,
                color = if (highlight) c.dangerFg else c.textMuted,
            )
        }
        if (criterion.description.isNotBlank()) Text(criterion.description, style = t.bodyUi, color = c.textSecondary)
        if (criterion.maxScore <= MAX_CHIPS) {
            ScoreChips(criterion, value, readOnly, onScore)
        } else {
            ScoreStepper(criterion, value, readOnly, onScore)
        }
        if (highlight) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = c.dangerFg, modifier = Modifier.size(16.dp))
                Text("Score this criterion", style = t.caption, color = c.dangerFg)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScoreChips(criterion: JudgingCriterionDto, value: Int?, readOnly: Boolean, onScore: (Int) -> Unit) {
    FlowRow(
        Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        (0..criterion.maxScore).forEach { score ->
            ScoreChip(score, criterion.maxScore, selected = value == score, enabled = !readOnly, onClick = { onScore(score) })
        }
    }
}

@Composable
private fun ScoreChip(score: Int, max: Int, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = YuyuTheme.colors
    val bg by animateColorAsState(if (selected) c.primary else c.bgCanvas, YuyuSpecs.quick(), label = "scoreBg")
    val fg by animateColorAsState(if (selected) c.onPrimary else c.text, YuyuSpecs.quick(), label = "scoreFg")
    Box(
        Modifier
            .size(48.dp)
            .alpha(if (enabled || selected) 1f else 0.6f)
            .clip(CircleShape)
            .background(bg, CircleShape)
            .border(1.dp, if (selected) c.primary else c.borderStrong, CircleShape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "$score out of $max" },
        contentAlignment = Alignment.Center,
    ) {
        Text(score.toString(), style = YuyuTheme.typography.label, color = fg)
    }
}

/** For a criterion scored out of more than [MAX_CHIPS]: minus, the score, plus. */
@Composable
private fun ScoreStepper(criterion: JudgingCriterionDto, value: Int?, readOnly: Boolean, onScore: (Int) -> Unit) {
    val c = YuyuTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        YuyuIconButton(
            Icons.Outlined.Remove,
            "Lower ${criterion.name}",
            onClick = { onScore(((value ?: 0) - 1).coerceAtLeast(0)) },
            enabled = !readOnly && (value ?: 0) > 0,
        )
        AnimatedCounterText(
            value?.toString() ?: "–",
            style = YuyuTheme.typography.h3,
            color = c.text,
            modifier = Modifier.widthIn(min = 48.dp).semantics {
                stateDescription = value?.let { "$it out of ${criterion.maxScore}" } ?: "Not scored"
            },
        )
        YuyuIconButton(
            Icons.Outlined.Add,
            "Raise ${criterion.name}",
            onClick = { onScore(if (value == null) 0 else (value + 1).coerceAtMost(criterion.maxScore)) },
            enabled = !readOnly && (value ?: -1) < criterion.maxScore,
        )
        Text("of ${criterion.maxScore}", style = YuyuTheme.typography.caption, color = c.textMuted)
    }
}

@Composable
private fun ReadOnlyTotal(sheet: ScoreSheet) {
    val c = YuyuTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Your total", style = YuyuTheme.typography.label, color = c.text, modifier = Modifier.weight(1f))
        Text("${sheet.total} / ${sheet.maxTotal}", style = YuyuTheme.typography.label, color = c.text)
    }
}

@Composable
private fun ScoringBottomBar(state: ScoringUiState, onSubmit: () -> Unit, onRetrySave: () -> Unit) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    val sheet = state.sheet
    Column(Modifier.fillMaxWidth().background(c.bgCanvas).navigationBarsPadding()) {
        HorizontalDivider(color = c.border)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnimatedCounterText("${sheet.total} / ${sheet.maxTotal}", style = t.h4, color = c.text)
                    Text("${sheet.scoredCount} of ${sheet.criteria.size} scored", style = t.caption, color = c.textMuted)
                }
                SaveStatusLine(state, onRetrySave)
            }
            YuyuButton(
                if (state.submitted) "Update review" else "Submit review",
                onSubmit,
                loading = state.submitting || state.advancing,
                loadingText = if (state.advancing) "Opening next…" else "Submitting…",
            )
        }
    }
}

@Composable
private fun SaveStatusLine(state: ScoringUiState, onRetrySave: () -> Unit) {
    val c = YuyuTheme.colors
    val save = state.save
    val (icon: ImageVector?, text: String, color) = when (save) {
        SaveState.Idle -> if (state.submitted) {
            Triple(Icons.Outlined.CheckCircle, "Review submitted", c.successFg)
        } else {
            Triple(null, if (state.sheet.scoredCount == 0) "Scores save as you go" else "Draft saved", c.textMuted)
        }
        SaveState.Pending, SaveState.Saving -> Triple(null, "Saving…", c.textMuted)
        SaveState.Saved -> Triple(Icons.Outlined.CheckCircle, if (state.submitted) "Review saved" else "Draft saved", c.textMuted)
        is SaveState.Failed -> Triple(if (save.offline) Icons.Outlined.CloudOff else Icons.Outlined.ErrorOutline, save.message, c.dangerFg)
        SaveState.Unsaved -> Triple(null, "Changes not saved. Choose Update review.", c.warningFg)
    }
    Row(
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(text, style = YuyuTheme.typography.caption, color = color, modifier = Modifier.weight(1f, fill = false), maxLines = 2)
        if (save is SaveState.Failed) {
            YuyuButton("Try again", onRetrySave, variant = YuyuButtonVariant.Quiet, size = YuyuButtonSize.Small)
        }
    }
}
