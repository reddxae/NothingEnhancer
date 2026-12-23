package com.nothing.enhancer.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private val PredictiveBackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private const val PREDICTIVE_BACK_MIN_SCALE = 0.85f
private const val UNCLIPPED_SHIFT_FACTOR = 0.95f
private const val DIALOG_SCRIM_FADE_FRACTION = 0.35f
private val PredictiveBackMaxShift = 36.dp
private val PredictiveBackMinVerticalDragRange = 200.dp
private val PredictiveBackMaxVerticalDragRange = 400.dp

@Composable
internal fun PredictiveBackAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val state = rememberDialogPredictiveBackState()
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            DialogPredictiveBackEffect(
                enabled = true,
                state = state,
                onDismiss = onDismissRequest,
            )
            confirmButton()
        },
        modifier = Modifier.predictiveBackSurface(state),
        title = title,
        text = text,
    )
}

@Composable
internal fun PredictiveBackDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    content: @Composable () -> Unit,
) {
    val state = rememberDialogPredictiveBackState()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        DialogPredictiveBackEffect(
            enabled = properties.dismissOnBackPress,
            state = state,
            onDismiss = onDismissRequest,
        )
        Box(modifier = Modifier.predictiveBackSurface(state)) {
            content()
        }
    }
}

private class DialogPredictiveBackState(
    val progress: Animatable<Float, AnimationVector1D>,
) {
    var swipeEdge by mutableIntStateOf(BackEventCompat.EDGE_LEFT)
    var touchDeltaY by mutableFloatStateOf(0f)
}

@Composable
private fun rememberDialogPredictiveBackState(): DialogPredictiveBackState =
    remember { DialogPredictiveBackState(Animatable(0f)) }

@Composable
private fun Modifier.predictiveBackSurface(state: DialogPredictiveBackState): Modifier {
    val density = LocalDensity.current
    val maxShiftPx = with(density) { PredictiveBackMaxShift.toPx() }
    val minVerticalRangePx = with(density) { PredictiveBackMinVerticalDragRange.toPx() }
    val maxVerticalRangePx = with(density) { PredictiveBackMaxVerticalDragRange.toPx() }
    return graphicsLayer {
        val progress = state.progress.value
        if (progress <= 0f) return@graphicsLayer
        val clamped = progress.coerceIn(0f, 1f)
        val eased = PredictiveBackEasing.transform(clamped)
        val scale = lerp(1f, PREDICTIVE_BACK_MIN_SCALE, eased)
        val directionX = when (state.swipeEdge) {
            BackEventCompat.EDGE_LEFT -> 1f
            BackEventCompat.EDGE_RIGHT -> -1f
            else -> 0f
        }
        val halfShrinkFraction = (1f - PREDICTIVE_BACK_MIN_SCALE) / 2f * UNCLIPPED_SHIFT_FACTOR
        val fullShiftX = (size.width * halfShrinkFraction).coerceAtMost(maxShiftPx).coerceAtLeast(0f)
        val fullShiftY = (size.height * halfShrinkFraction).coerceAtMost(maxShiftPx).coerceAtLeast(0f)
        val verticalRange = size.height.coerceIn(minVerticalRangePx, maxVerticalRangePx).coerceAtLeast(1f)
        val verticalRatio = (abs(state.touchDeltaY) / verticalRange).coerceIn(0f, 1f)

        scaleX = scale
        scaleY = scale
        translationX = directionX * fullShiftX * eased
        translationY = sign(state.touchDeltaY) * PredictiveBackEasing.transform(verticalRatio) * fullShiftY * eased
    }
}

@Composable
private fun DialogPredictiveBackEffect(
    enabled: Boolean,
    state: DialogPredictiveBackState,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    val dialogWindow = remember(view) { (view.parent as? DialogWindowProvider)?.window }
    val resetScope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var baseDim by remember(dialogWindow) { mutableStateOf<Float?>(null) }
    var resetJob by remember { mutableStateOf<Job?>(null) }

    fun updateDim(progress: Float, originalDim: Float?) {
        if (dialogWindow != null && originalDim != null) {
            val eased = PredictiveBackEasing.transform(progress)
            dialogWindow.setDimAmount(originalDim * (1f - DIALOG_SCRIM_FADE_FRACTION * eased))
        }
    }

    PredictiveBackHandler(enabled = enabled) { backEvents ->
        resetJob?.cancel()
        val originalDim = baseDim ?: dialogWindow?.attributes?.dimAmount?.also { baseDim = it }
        var initialTouchY: Float? = null
        try {
            backEvents.collect { event ->
                val startY = initialTouchY ?: event.touchY.also { initialTouchY = it }
                state.swipeEdge = event.swipeEdge
                state.touchDeltaY = event.touchY - startY
                val clamped = event.progress.coerceIn(0f, 1f)
                state.progress.snapTo(clamped)
                updateDim(clamped, originalDim)
            }
            currentOnDismiss()
        } catch (cancelled: CancellationException) {
            resetJob = resetScope.launch {
                state.progress.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) {
                    updateDim(value, originalDim)
                }
            }
            throw cancelled
        }
    }
}
