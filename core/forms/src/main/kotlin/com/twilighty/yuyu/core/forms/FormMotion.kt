package com.twilighty.yuyu.core.forms

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.twilighty.yuyu.core.designsystem.motion.LocalReducedMotion
import com.twilighty.yuyu.core.designsystem.motion.YuyuSpecs

/**
 * Expands and fades form content in and out (questions revealed by a "show
 * only if" rule, field errors). Instant under reduced motion.
 */
@Composable
internal fun AnimatedReveal(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduced) EnterTransition.None else expandVertically(YuyuSpecs.standard()) + fadeIn(YuyuSpecs.standard(delayMillis = 60)),
        exit = if (reduced) ExitTransition.None else shrinkVertically(YuyuSpecs.standard()) + fadeOut(YuyuSpecs.quick()),
        label = "reveal",
    ) { content() }
}

/**
 * [AnimatedReveal] for an optional value (a field error): shows while [value]
 * is non-null and keeps the last value on screen while it animates out.
 */
@Composable
internal fun <T : Any> AnimatedRevealValue(value: T?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    AnimatedReveal(visible = value != null, modifier = modifier) {
        @Suppress("UNCHECKED_CAST")
        (last[0] as T?)?.let { content(it) }
    }
}
