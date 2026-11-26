package com.prince.clearit.core.ui

import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** True when the user turned system animations off ("Remove animations" / animator scale 0). */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

fun <T> motionSpec(reduced: Boolean, durationMs: Int = 400, delayMs: Int = 0): AnimationSpec<T> =
    if (reduced) snap() else tween(durationMs, delayMs, FastOutSlowInEasing)

/** Staggered fade + slide-up entrance; [index] controls the delay. No-op when motion is reduced. */
@Composable
fun StaggeredEntrance(index: Int, reduced: Boolean, content: @Composable () -> Unit) {
    var visible by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { visible = true }
    val delay = (index * 60).coerceAtMost(480)
    AnimatedVisibility(
        visible = visible,
        enter = if (reduced) EnterTransition.None
        else fadeIn(tween(300, delay)) + slideInVertically(tween(300, delay, FastOutSlowInEasing)) { it / 6 },
    ) { content() }
}
