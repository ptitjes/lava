package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.presence.PresenceBadgeState
import io.github.ptitjes.lava.core.presence.PresenceCaretMotion
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.sync.PresenceCaret
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.editor.canvas.DEFAULT_CARET_MIN_HEIGHT_DP
import io.github.ptitjes.lava.ui.editor.canvas.DEFAULT_CARET_WIDTH_DP
import io.github.ptitjes.lava.ui.editor.canvas.computeCaretLineGeometry
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.roundToInt
import kotlin.time.Clock
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Isolated Compose overlay canvas rendering remote collaborator carets, selection highlights, and
 * auto-collapsing name badges with spring motion interpolation.
 *
 * This overlay renders above virtualized text blocks without invalidating text layout measurements.
 */
@Composable
public fun PresenceOverlay(
    carets: List<PresenceCaret>,
    modifier: Modifier = Modifier,
    caretPositions: Map<ReplicaId, Offset> = emptyMap(),
    caretRects: Map<ReplicaId, Rect> = emptyMap(),
    selectionBounds: Map<ReplicaId, List<Pair<Offset, Size>>> = emptyMap(),
    currentTimeProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    val isDark = LavaTheme.colors.isDark
    val currentTime = currentTimeProvider()

    Box(modifier = modifier.fillMaxSize()) {
        // Selection Highlights Canvas Layer
        Canvas(modifier = Modifier.fillMaxSize()) {
            for (caret in carets) {
                val color = CollaboratorThemeColors.colorForSlot(caret.colorIndex, isDark)
                val lifecycle =
                    PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, currentTime)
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
            val rect = caretRects[caret.peerId]
            val targetPos = rect?.topLeft ?: caretPositions[caret.peerId] ?: Offset.Zero
            val targetHeightPx = rect?.height
            RemoteCaretItem(
                caret = caret,
                targetPosition = targetPos,
                targetHeightPx = targetHeightPx,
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
    targetHeightPx: Float?,
    isDark: Boolean,
    currentTime: Long,
) {
    val color = CollaboratorThemeColors.colorForSlot(caret.colorIndex, isDark)
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val actingForName =
        caret.actingForDisplayName?.takeIf { it.isNotBlank() }
            ?: caret.actingForPersonaId?.takeIf { it.isNotBlank() }

    val lifecycle = PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, currentTime)
    if (lifecycle == PresenceLifecycleState.Disconnected) return

    val animatedPos = remember { Animatable(targetPosition, Offset.VectorConverter) }
    var lastLogicalPosition by remember { mutableStateOf(caret.offset to caret.caretAnchor) }

    LaunchedEffect(targetPosition, caret.offset, caret.caretAnchor) {
        val currentLogicalPosition = caret.offset to caret.caretAnchor
        val logicalChanged = currentLogicalPosition != lastLogicalPosition
        lastLogicalPosition = currentLogicalPosition

        if (!logicalChanged) {
            // Viewport scroll moved the block without the remote caret moving: snap immediately
            // so the remote caret stays strictly in sync with the document content.
            animatedPos.snapTo(targetPosition)
        } else {
            val dist =
                kotlin.math
                    .hypot(
                        (targetPosition.x - animatedPos.value.x).toDouble(),
                        (targetPosition.y - animatedPos.value.y).toDouble(),
                    )
                    .toFloat()
            if (dist > PresenceCaretMotion.JUMP_CROSS_FADE_THRESHOLD_DP) {
                animatedPos.snapTo(targetPosition)
            } else {
                animatedPos.animateTo(
                    targetValue = targetPosition,
                    animationSpec =
                        spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                )
            }
        }
    }

    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    var isBadgeExpanded by remember { mutableStateOf(true) }

    LaunchedEffect(caret.offset, caret.caretAnchor, isHovered) {
        if (isHovered) {
            isBadgeExpanded = true
        } else {
            isBadgeExpanded = true
            kotlinx.coroutines.delay(PresenceBadgeState.AUTO_COLLAPSE_TIMEOUT_MS)
            isBadgeExpanded = false
        }
    }

    val badgeExpansion by
        animateFloatAsState(
            targetValue = if (isBadgeExpanded || isHovered) 1f else 0f,
            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        )

    val currentOffset = animatedPos.value

    Box(
        modifier =
            Modifier.offset {
                    IntOffset(currentOffset.x.roundToInt(), currentOffset.y.roundToInt())
                }
                .alpha(lifecycle.opacity),
    ) {
        // Caret Vertical Line & Top Anchor
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCaretFlag(color = color, heightPx = targetHeightPx)
        }

        // Name Tag Bubble blowing out and in from the caret top anchor point
        Box(
            modifier =
                Modifier.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val anchorOffsetX = -(DEFAULT_CARET_WIDTH_DP.dp.toPx() / 2f).roundToInt()
                        val anchorOffsetY = -CARET_TOP_ANCHOR_RADIUS_DP.dp.toPx().roundToInt()
                        layout(placeable.width, placeable.height) {
                            placeable.place(anchorOffsetX, -placeable.height + anchorOffsetY)
                        }
                    }
                    .graphicsLayer {
                        scaleX = badgeExpansion
                        scaleY = badgeExpansion
                        alpha = badgeExpansion
                        transformOrigin = TransformOrigin(0f, 1f)
                    }
                    .hoverable(interactionSource)
                    .clip(
                        RoundedCornerShape(
                            topStart = 4.dp,
                            topEnd = 4.dp,
                            bottomEnd = 4.dp,
                            bottomStart = 1.dp,
                        ),
                    )
                    .background(color)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                LavaText(
                    text = caret.displayName,
                    style = typography.labelSmall.copy(color = colors.textOnAccent),
                )
                if (actingForName != null) {
                    StatusBadge(
                        text = "acting for $actingForName",
                        textColor = colors.textOnAccent,
                        backgroundColor = colors.surface.copy(alpha = 0.25f),
                        style = typography.labelSmall,
                        cornerRadius = 3.dp,
                        horizontalPadding = spacing.xs,
                        verticalPadding = 0.dp,
                    )
                }
            }
        }
    }
}

private const val CARET_TOP_ANCHOR_RADIUS_DP: Float = 3f

private fun DrawScope.drawCaretFlag(
    color: Color,
    heightPx: Float?,
) {
    val geometry =
        computeCaretLineGeometry(
            cursorRect = Rect(Offset.Zero, Size(0f, heightPx ?: 20.dp.toPx())),
            strokeWidth = DEFAULT_CARET_WIDTH_DP.dp.toPx(),
            minHeight = DEFAULT_CARET_MIN_HEIGHT_DP.dp.toPx(),
        )

    // Caret vertical stroke using the same geometry as the user caret
    drawLine(
        color = color,
        start = Offset(geometry.x, geometry.top),
        end = Offset(geometry.x, geometry.bottom),
        strokeWidth = geometry.strokeWidth,
    )

    // Compact top anchor diamond centered directly on the caret top
    val r = CARET_TOP_ANCHOR_RADIUS_DP.dp.toPx()
    val anchorPath =
        Path().apply {
            moveTo(geometry.x, geometry.top - r)
            lineTo(geometry.x + r, geometry.top)
            lineTo(geometry.x, geometry.top + r)
            lineTo(geometry.x - r, geometry.top)
            close()
        }
    drawPath(anchorPath, color)
}
