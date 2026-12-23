package com.nothing.enhancer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize

private const val OPTION_SIZE_MS = 250
private const val OPTION_FADE_MS = 100
private val OptionEnterEasing = Easing { fraction -> 1f - FastOutSlowInEasing.transform(1f - fraction) }

@Composable
internal fun AnimatedOptionContent(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val enterSize = tween<IntSize>(OPTION_SIZE_MS, easing = OptionEnterEasing)
    val exitSize = tween<IntSize>(OPTION_SIZE_MS)
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
        enter = expandVertically(enterSize, expandFrom = Alignment.Top) +
            fadeIn(tween(OPTION_FADE_MS, delayMillis = OPTION_SIZE_MS - OPTION_FADE_MS, easing = OptionEnterEasing)),
        exit = shrinkVertically(exitSize, shrinkTowards = Alignment.Top) +
            fadeOut(tween(OPTION_FADE_MS)),
        label = "optionContent",
    ) {
        content()
    }
}

@Composable
internal fun <T> rememberOptionValue(visible: Boolean, value: T): T {
    val retained = remember { OptionValue(value) }
    if (visible) retained.value = value
    return retained.value
}

private class OptionValue<T>(var value: T)
