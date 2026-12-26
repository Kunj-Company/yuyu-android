package com.twilighty.yuyu.feature.attendee.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.designsystem.component.YuyuAvatar
import com.twilighty.yuyu.core.designsystem.component.YuyuButton
import com.twilighty.yuyu.core.designsystem.component.YuyuButtonVariant
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuChip
import com.twilighty.yuyu.core.designsystem.component.YuyuChipStyle
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.designsystem.util.openInBrowser
import com.twilighty.yuyu.core.network.model.MyTeamDto
import com.twilighty.yuyu.core.network.model.TeamRole
import com.twilighty.yuyu.feature.attendee.agenda.AgendaItem
import com.twilighty.yuyu.feature.attendee.agenda.agendaWhen
import com.twilighty.yuyu.feature.attendee.agenda.clashLabel
import com.twilighty.yuyu.feature.attendee.agenda.nextAgendaItem
import com.twilighty.yuyu.feature.attendee.common.isSafeHttpUrl
import com.twilighty.yuyu.feature.attendee.event.delayLabel

/** "3 of 4 members" (or "3 members" with no maximum). */
internal fun teamSizeLabel(team: MyTeamDto): String {
    val noun = if (team.size == 1 && team.maxSize == null) "member" else "members"
    return if (team.maxSize != null) "${team.size} of ${team.maxSize} $noun" else "${team.size} $noun"
}

/** "Leader" / "Member" for the caller's own role. */
internal fun teamRoleLabel(role: String): String = if (role == TeamRole.LEADER) "Leader" else "Member"

/**
 * The caller's team on the ticket (docs/TEAMS.md): name, their role, size
 * against the maximum and the members (first name and last initial), with the
 * leader marked. Changing the team stays on the website: [manageUrl] is the
 * ticket's own web page, where leaders find "Manage team" and members "Leave team".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TicketTeamCard(team: MyTeamDto, manageUrl: String?) {
    val c = YuyuTheme.colors
    val context = LocalContext.current
    YuyuCard(Modifier.fillMaxWidth().testTag("ticket-team")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Groups, contentDescription = null, tint = YuyuTheme.accent.accentText)
                Column(Modifier.weight(1f)) {
                    Text("YOUR TEAM", style = YuyuTheme.typography.overline, color = c.textMuted)
                    Text(team.name.ifBlank { "Your team" }, style = YuyuTheme.typography.h4, color = c.text, modifier = Modifier.semantics { heading() })
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                YuyuChip("You: ${teamRoleLabel(team.role)}", style = if (team.role == TeamRole.LEADER) YuyuChipStyle.Accent else YuyuChipStyle.Neutral)
                YuyuChip(teamSizeLabel(team))
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                team.members.forEach { member ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        YuyuAvatar(member.displayName, size = 28.dp)
                        Text(member.displayName, style = YuyuTheme.typography.bodyUi, color = c.text, modifier = Modifier.weight(1f))
                        if (member.isLeader) YuyuChip("Leader", style = YuyuChipStyle.Accent)
                    }
                }
            }
            val url = manageUrl?.takeIf(::isSafeHttpUrl)
            if (url != null) {
                YuyuButton(
                    "Manage team on the web",
                    { openInBrowser(context, url) },
                    variant = YuyuButtonVariant.Quiet,
                    trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                )
            }
        }
    }
}

/**
 * "My agenda" on the ticket, while the event offers personal agendas: how many
 * sessions are starred, clashes, and the next one at its live time.
 * [onStarSessions] opens the event page's programme.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TicketAgendaCard(items: List<AgendaItem>, timezone: String, onOpenAgenda: () -> Unit, onStarSessions: (() -> Unit)?) {
    val c = YuyuTheme.colors
    val next = nextAgendaItem(items)
    YuyuCard(Modifier.fillMaxWidth().testTag("ticket-agenda")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.EventNote, contentDescription = null, tint = YuyuTheme.accent.accentText)
                Column(Modifier.weight(1f)) {
                    Text("My agenda", style = YuyuTheme.typography.h4, color = c.text, modifier = Modifier.semantics { heading() })
                    val clashing = items.count { it.clashes }
                    Text(
                        listOfNotNull(
                            if (items.size == 1) "1 starred session" else "${items.size} starred sessions",
                            clashing.takeIf { it > 0 }?.let { "$it clashing" },
                        ).joinToString(" · "),
                        style = YuyuTheme.typography.caption,
                        color = c.textMuted,
                    )
                }
            }
            if (items.isNotEmpty()) {
                if (next != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("NEXT UP", style = YuyuTheme.typography.overline, color = c.textMuted)
                    Text(agendaWhen(next, timezone), style = YuyuTheme.typography.label, color = c.textSecondary)
                    Text(next.title, style = YuyuTheme.typography.bodyUiMedium, color = c.text)
                    if (next.delayMinutes > 0 || next.clashes) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (next.delayMinutes > 0) StatusChip(delayLabel(next.delayMinutes), StatusTone.Warning)
                            if (next.clashes) StatusChip(clashLabel(next.clashesWith), StatusTone.Danger)
                        }
                    }
                }
                YuyuButton("Open my agenda", onOpenAgenda, variant = YuyuButtonVariant.Secondary, fullWidth = true)
            } else {
                Text("Star the sessions you want to catch in the programme to build your own agenda.", style = YuyuTheme.typography.bodyUi, color = c.textSecondary)
                if (onStarSessions != null) {
                    YuyuButton("Star sessions", onStarSessions, variant = YuyuButtonVariant.Secondary, leadingIcon = Icons.Outlined.StarOutline, fullWidth = true)
                }
            }
        }
    }
}
