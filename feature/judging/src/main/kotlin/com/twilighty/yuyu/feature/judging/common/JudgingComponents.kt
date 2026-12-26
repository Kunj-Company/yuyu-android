package com.twilighty.yuyu.feature.judging.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.twilighty.yuyu.core.designsystem.component.YuyuCard
import com.twilighty.yuyu.core.designsystem.component.YuyuCardTone
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme

/** A quiet panel with an icon, a title and a body: judging status, an empty rubric. */
@Composable
fun NoticeCard(notice: Notice, modifier: Modifier = Modifier, icon: ImageVector = Icons.Outlined.Info) {
    val c = YuyuTheme.colors
    val t = YuyuTheme.typography
    YuyuCard(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        tone = YuyuCardTone.Subtle,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(notice.title, style = t.label, color = c.text)
                Text(notice.body, style = t.bodyUi, color = c.textSecondary)
            }
        }
    }
}

/** The judging-status notice, with a lock when scores are frozen. */
@Composable
fun JudgingStatusNotice(status: String?, modifier: Modifier = Modifier) {
    val notice = judgingStatusNotice(status) ?: return
    NoticeCard(notice, modifier, icon = Icons.Outlined.Lock)
}
