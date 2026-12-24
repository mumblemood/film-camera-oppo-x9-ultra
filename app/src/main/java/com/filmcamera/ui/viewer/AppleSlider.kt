package com.filmcamera.ui.viewer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.round

/**
 * The one slider used everywhere in the re-develop sheet, drawn in the iOS
 * visual language: a 4dp #39393D track, an accent fill from zero (or from the
 * centre for bipolar controls) to the thumb, and a white 28dp thumb with a soft
 * shadow and hairline edge. The thumb springs up slightly while dragging, snaps
 * exactly to the finger, and value changes animate with a critically damped
 * spring when they come from taps or programmatic resets.
 *
 * [steps] is the number of quantised intervals (0 = continuous). [bipolar]
 * fills from the centre (EV / balance style) and draws a centre notch.
 */
@Composable
internal fun AppleSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValue: (Float) -> Unit,
    accent: Color,
    hapticsOn: Boolean,
    description: String,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    bipolar: Boolean = false,
    reduceMotion: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    // pointerInput(Unit) never relaunches: always read the latest value/callback,
    // or returning a slider to its initial value compares against the stale
    // first-composition value and never fires.
    val currentValue by rememberUpdatedState(value)
    val currentOnValue by rememberUpdatedState(onValue)
    var dragging by remember { mutableStateOf(false) }

    val start = valueRange.start
    val end = valueRange.endInclusive
    val range = (end - start).takeIf { it > 0f } ?: 1f
    val intervals = steps.coerceAtLeast(0)

    fun quantize(fraction: Float): Float {
        val f = fraction.coerceIn(0f, 1f)
        return if (intervals <= 0) start + range * f
        else start + range * round(f * intervals) / intervals
    }

    fun emit(newValue: Float) {
        if (newValue != currentValue) {
            currentOnValue(newValue)
            if (hapticsOn) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun applyFraction(fraction: Float) = emit(quantize(fraction))

    fun step(delta: Int) {
        if (intervals > 0) {
            val currentStep = round(((currentValue - start) / range).coerceIn(0f, 1f) * intervals).toInt()
            val newStep = (currentStep + delta).coerceIn(0, intervals)
            emit(start + range * newStep / intervals)
        } else {
            emit((currentValue + delta * range / 20f).coerceIn(start, end))
        }
    }

    val targetFraction = ((value - start) / range).coerceIn(0f, 1f)
    val fraction by animateFloatAsState(
        targetValue = targetFraction,
        // While a finger is down the thumb must track it exactly; only taps and
        // programmatic resets animate.
        animationSpec = if (dragging || reduceMotion) snap() else spring(dampingRatio = 0.9f, stiffness = 700f),
        label = "appleSliderFraction",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.12f else 1f,
        animationSpec = if (reduceMotion) tween(80) else spring(dampingRatio = 0.65f, stiffness = 600f),
        label = "appleSliderThumb",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, intervals)
                customActions = listOf(
                    CustomAccessibilityAction("Increase") { step(1); true },
                    CustomAccessibilityAction("Decrease") { step(-1); true },
                )
            },
    ) {
        // Track
        Box(
            Modifier.align(Alignment.CenterStart)
                .fillMaxWidth()
                .height(4.dp)
                .background(Color(0xFF39393D), RoundedCornerShape(50)),
        )
        // Fill: from zero for unipolar, from the centre for bipolar.
        val fillStart = if (bipolar) minOf(fraction, 0.5f) else 0f
        val fillWidth = if (bipolar) abs(fraction - 0.5f) else fraction
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset(x = maxWidth * fillStart)
                .width(maxWidth * fillWidth)
                .height(4.dp)
                .background(accent, RoundedCornerShape(50)),
        )
        // Centre-zero notch (bipolar only)
        if (bipolar) {
            Box(
                Modifier.align(Alignment.CenterStart)
                    .offset(x = maxWidth * 0.5f - 1.dp)
                    .width(2.dp)
                    .height(10.dp)
                    .background(Color.White.copy(alpha = 0.55f), RoundedCornerShape(50)),
            )
        }
        // Thumb
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset(x = maxWidth * fraction - 14.dp)
                .size(28.dp)
                .graphicsLayer { scaleX = thumbScale; scaleY = thumbScale }
                .shadow(3.dp, CircleShape)
                .background(Color.White, CircleShape)
                .border(0.5.dp, Color.Black.copy(alpha = 0.06f), CircleShape),
        )
        // Gesture surface: drag or tap anywhere on the track (position = value).
        Box(
            Modifier.matchParentSize()
                .pointerInput(Unit) {
                    fun setFromX(x: Float) {
                        applyFraction(x / size.width.coerceAtLeast(1))
                    }
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragging = true
                            setFromX(it.x)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            setFromX(change.position.x)
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        applyFraction(offset.x / size.width.coerceAtLeast(1))
                    }
                },
        )
    }
}
