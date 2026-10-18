package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.presence.PresenceBadgeState
import io.github.ptitjes.lava.core.presence.PresenceCaretMotion
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.theme.LavaTheme
import kotlin.math.roundToInt
import kotlin.time.Clock

/**
 * Isolated Compose overlay canvas rendering remote collaborator carets, selection highlights,
 * and auto-collapsing name badges with spring motion interpolation.
 *
 * This overlay renders above virtualized text blocks without invalidating text layout measurements.
 */
@Composable
public fun PresenceOverlay(
    carets: List<PresenceCaret>,
    modifier: Modifier = Modifier,
    caretPositions: Map<String, Offset> = emptyMap(),
    selectionBounds: Map<String, List<Pair<Offset, Size>>> = emptyMap(),
    currentTimeProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    val isDark = LavaTheme.colors.isDark
    val currentTime = currentTimeProvider()

    Box(modifier = modifier.fillMaxSize()) {
        // Selection Highlights Canvas Layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            for (caret in carets) {
                val color = CollaboratorThemeColors.colorForSlot(caret.colorIndex, isDark)
                val lifecycle = PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, currentTime)
                if (lifecycle == PresenceLifecycleState.Disconnected) continue

                val selectionAlpha = if (isDark) 0.24f else 0.18f
                val effectiveAlpha = selectionAlpha * lifecycle.opacity

                val bounds = selectionBounds[caret.peerId] ?: emptyList()
                for ((origin, size) in bounds) {
                    drawRoundRect(
                        color = color.copy(alpha = effectiveAlpha),
                        topLeft = origin,
                        size = size,
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
            }
        }

        // Animated Remote Carets & Badges
        for (caret in carets) {
            val targetPos = caretPositions[caret.peerId] ?: Offset.Zero
            RemoteCaretItem(
                caret = caret,
                targetPosition = targetPos,
                isDark = isDark,
                currentTime = currentTime,
            )
        }
    }
}

@Composable
private fun RemoteCaretItem(
    caret: PresenceCaret,
    targetPosition: Offset,
    isDark: Boolean,
    currentTime: Long,
) {
    val color = CollaboratorThemeColors.colorForSlot(caret.colorIndex, isDark)
    val typography = LavaTheme.typography

    // Four-state presence lifecycle opacity
    val lifecycle = PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, currentTime)
    val targetOpacity = lifecycle.opacity
    val animatedOpacity by animateFloatAsState(
        targetValue = targetOpacity,
        animationSpec = tween(durationMillis = 200),
    )

    if (lifecycle == PresenceLifecycleState.Disconnected && animatedOpacity <= 0.01f) {
        return
    }

    // Spring Motion Interpolation vs Cross-Fade for long jumps (>500dp)
    val animatedPosition = remember { Animatable(targetPosition, Offset.VectorConverter) }
    var crossFadeAlpha by remember { mutableStateOf(1.0f) }

    LaunchedEffect(targetPosition) {
        val currentPos = animatedPosition.value
        val transitionMode = PresenceCaretMotion.determineTransitionMode(
            startX = currentPos.x,
            startY = currentPos.y,
            targetX = targetPosition.x,
            targetY = targetPosition.y,
        )

        when (transitionMode) {
            PresenceCaretMotion.TransitionMode.SpringGlide -> {
                crossFadeAlpha = 1.0f
                animatedPosition.animateTo(
                    targetValue = targetPosition,
                    animationSpec = spring(
                        stiffness = Spring.StiffnessMediumLow,
                        dampingRatio = Spring.DampingRatioNoBouncy,
                    ),
                )
            }
            PresenceCaretMotion.TransitionMode.CrossFade -> {
                // Cross-fade smoothly over 150ms on large jumps
                crossFadeAlpha = 0.0f
                animatedPosition.snapTo(targetPosition)
                val anim = Animatable(0f)
                anim.animateTo(
                    targetValue = 1.0f,
                    animationSpec = tween(
                        durationMillis = PresenceCaretMotion.CROSS_FADE_DURATION_MS.toInt(),
                        easing = FastOutSlowInEasing,
                    ),
                ) {
                    crossFadeAlpha = this.value
                }
            }
        }
    }

    // Auto-collapsing badge state
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isExpanded = PresenceBadgeState.computeBadgeExpanded(
        lastMotionTimestamp = caret.lastActiveTimestamp,
        currentTimestamp = currentTime,
        isHovered = isHovered,
    )

    val currentOffset = animatedPosition.value
    val totalAlpha = animatedOpacity * crossFadeAlpha

    Box(
        modifier = Modifier
            .offset { IntOffset(currentOffset.x.roundToInt(), currentOffset.y.roundToInt()) }
            .alpha(totalAlpha)
    ) {
        // Caret Bar & Triangular Anchor Flag
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRemoteCaretBarAndFlag(color)
        }

        // Auto-collapsing Name Badge / Minimal Flag
        if (isExpanded) {
            Box(
                modifier = Modifier
                    .offset(x = 0.dp, y = (-22).dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(color)
                    .hoverable(interactionSource)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = caret.displayName.ifBlank { "Anonymous" },
                    style = typography.labelSmall,
                    color = Color.White,
                )
            }
        } else {
            // Collapsed 4dp flag
            Box(
                modifier = Modifier
                    .offset(x = 0.dp, y = (-8).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
                    .hoverable(interactionSource)
                    .padding(2.dp)
            )
        }
    }
}

private fun DrawScope.drawRemoteCaretBarAndFlag(color: Color) {
    val barWidth = 2.dp.toPx()
    val barHeight = 20.dp.toPx()

    // 2dp solid vertical bar with 1dp rounded caps
    drawLine(
        color = color,
        start = Offset(0f, 0f),
        end = Offset(0f, barHeight),
        strokeWidth = barWidth,
        cap = StrokeCap.Round,
    )

    // 4dp triangular anchor flag at the top
    val flagSize = 4.dp.toPx()
    val flagPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(flagSize, flagSize / 2f)
        lineTo(0f, flagSize)
        close()
    }
    drawPath(
        path = flagPath,
        color = color,
    )
}
