package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.presence.PresenceBadgeState
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.sync.PresenceCaret
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.editor.canvas.CARET_TOP_ANCHOR_RADIUS_DP
import io.github.ptitjes.lava.ui.editor.canvas.DEFAULT_CARET_WIDTH_DP
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.roundToInt
import kotlin.time.Clock
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Lightweight Compose overlay rendering auto-collapsing remote collaborator name tag bubbles above
 * their carets.
 *
 * Caret vertical strokes, top anchor diamonds, and selection highlights are drawn directly inside
 * each scrollable `BlockTextCanvas` so they stay locked to text glyphs during scrolling.
 */
@Composable
internal fun PresenceOverlay(
    carets: List<PresenceCaret>,
    modifier: Modifier = Modifier,
    caretPositions: Map<ReplicaId, Offset> = emptyMap(),
    caretRects: Map<ReplicaId, Rect> = emptyMap(),
    @Suppress("UNUSED_PARAMETER")
    selectionBounds: Map<ReplicaId, List<Pair<Offset, Size>>> = emptyMap(),
    currentTimeProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    val isDark = LavaTheme.colors.isDark
    val currentTime = currentTimeProvider()

    Box(modifier = modifier.fillMaxSize()) {
        for (caret in carets) {
            val rect = caretRects[caret.peerId]
            val targetPos = rect?.topLeft ?: caretPositions[caret.peerId] ?: continue
            RemoteCaretBadge(
                caret = caret,
                targetPosition = targetPos,
                isDark = isDark,
                currentTime = currentTime,
            )
        }
    }
}

@Composable
private fun RemoteCaretBadge(
    caret: PresenceCaret,
    targetPosition: Offset,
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

    Box(
        modifier =
            Modifier.offset {
                    IntOffset(targetPosition.x.roundToInt(), targetPosition.y.roundToInt())
                }
                .alpha(lifecycle.opacity),
    ) {
        NameTagBubble(
            displayName = caret.displayName,
            actingForName = actingForName,
            backgroundColor = color,
            badgeExpansion = badgeExpansion,
            interactionSource = interactionSource,
        )
    }
}

@Composable
private fun NameTagBubble(
    displayName: String,
    actingForName: String?,
    backgroundColor: androidx.compose.ui.graphics.Color,
    badgeExpansion: Float,
    interactionSource: MutableInteractionSource,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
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
                .background(backgroundColor)
                .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            LavaText(
                text = displayName,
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
