package com.twilighty.yuyu.feature.attendee.agenda

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.designsystem.component.StatusChip
import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuCardTone
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs
import com.twilighty.yuyu.core.designsystem.motion.pressScale
import com.twilighty.yuyu.core.designsystem.theme.YuyuRadius
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.feature.attendee.event.delayLabel

/**
 * The star beside a session: a toggle named after the session (as on the
 * website's `aria-pressed` stars), 48dp to tap.
 */
@Composable
internal fun StarToggle(starred: Boolean, sessionTitle: String, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val a = YuyuTheme.accent
    val c = YuyuTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(48.dp)
            .clip(YuyuRadius.pill)
            .pressScale(interaction)
            .toggleable(value = starred, interactionSource = interaction, indication = androidx.compose.material3.ripple(), role = Role.Switch, onValueChange = { onToggle() })
            .semantics { contentDescription = "Star $sessionTitle" }
            .testTag("star-toggle"),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(starred, animationSpec = if (LocalReducedMotion.current) snap() else YuyuSpecs.quick(), label = "star") { on ->
            Icon(
                if (on) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                contentDescription = null,
                tint = if (on) a.accentText else c.textMuted,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** "Sat 4 May · 10:15 – 11:15 AM" at live times in the event's timezone. */
internal fun agendaWhen(item: AgendaItem, timezone: String): String {
    val start = item.start ?: return ""
    return "${EventTimeFormatter.dayShort(start, timezone)} · ${EventTimeFormatter.timeRange(start, item.end, timezone, withZone = false)}"
}

/** A starred session in "My agenda": live time, title, track and type, speakers, late and clash chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgendaSessionCard(item: AgendaItem, timezone: String, onUnstar: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = YuyuTheme.colors
    YuyuCard(
        modifier.fillMaxWidth().testTag("agenda-${item.id}"),
        // Clashing sessions get the danger outline as well as the chip (never colour alone).
        tone = if (item.clashes) YuyuCardTone.Danger else YuyuCardTone.Default,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(agendaWhen(item, timezone), style = YuyuTheme.typography.label, color = c.textSecondary)
                Text(item.title, style = YuyuTheme.typography.h4, color = c.text)
                listOfNotNull(item.trackName, item.type).takeIf { it.isNotEmpty() }?.let {
                    Text(it.joinToString(" · "), style = YuyuTheme.typography.caption, color = c.textMuted)
                }
                if (item.speakers.isNotEmpty()) {
                    Text(item.speakers.joinToString(", "), style = YuyuTheme.typography.bodyUi, color = c.textSecondary)
                }
                if (item.delayMinutes > 0 || item.clashes) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (item.delayMinutes > 0) StatusChip(delayLabel(item.delayMinutes), StatusTone.Warning)
                        if (item.clashes) StatusChip(clashLabel(item.clashesWith), StatusTone.Danger)
                    }
                }
            }
            if (onUnstar != null) StarToggle(starred = true, sessionTitle = item.title, onToggle = onUnstar)
        }
    }
}
