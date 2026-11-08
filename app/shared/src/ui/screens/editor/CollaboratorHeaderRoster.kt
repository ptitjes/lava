package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.StopFollowingCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleRosterPopover
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Avatar cluster hosting active collaborators with connection halos, ping metrics, single-click
 * jump, double-click follow, and overflow popover roster.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun CollaboratorHeaderRoster(
    collaborators: List<CollaboratorRosterItem>,
    isPopoverOpen: Boolean,
    eventSink: (DocumentEditorScreen.Event) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val visibleCollaborators = collaborators.take(4)
    val overflowCount = collaborators.size - visibleCollaborators.size

    Box(modifier = modifier) {
        Row(
            modifier =
                Modifier.clip(RoundedCornerShape(spacing.lg))
                    .background(colors.surfaceContainer.copy(alpha = 0.95f))
                    .border(
                        1.dp,
                        colors.borderSubtle.copy(alpha = 0.5f),
                        RoundedCornerShape(spacing.lg),
                    )
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            for (collaborator in visibleCollaborators) {
                CollaboratorAvatarChip(
                    collaborator = collaborator,
                    onJump = { eventSink(JumpToCollaborator(collaborator.peerId)) },
                    onFollow = { eventSink(FollowCollaborator(collaborator.peerId)) },
                )
            }

            if (overflowCount > 0) {
                Box(
                    modifier =
                        Modifier.size(24.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.borderDefault, CircleShape)
                            .combinedClickable(
                                onClick = { eventSink(ToggleRosterPopover) },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "+$overflowCount",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.textSecondary,
                    )
                }
            }
        }

        // Roster Popover
        if (isPopoverOpen) {
            CollaboratorRosterPopover(
                collaborators = collaborators,
                onClose = { eventSink(ToggleRosterPopover) },
                onJump = { peerId -> eventSink(JumpToCollaborator(peerId)) },
                onFollow = { peerId -> eventSink(FollowCollaborator(peerId)) },
                onStopFollow = { eventSink(StopFollowingCollaborator) },
                modifier = Modifier.align(Alignment.TopEnd).offset(y = 36.dp),
            )
        }
    }
}

/** Individual collaborator avatar chip with halo and follow indicator. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun CollaboratorAvatarChip(
    collaborator: CollaboratorRosterItem,
    onJump: () -> Unit,
    onFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = LavaTheme.colors.isDark
    val typography = LavaTheme.typography
    val color = CollaboratorThemeColors.colorForSlot(collaborator.colorSlot, isDark)
    val initials = collaborator.displayName.take(2).uppercase().ifEmpty { "P" }

    val haloBorder =
        if (collaborator.isFollowed) {
            BorderStroke(2.dp, color)
        } else {
            BorderStroke(1.dp, color.copy(alpha = 0.6f))
        }

    Box(
        modifier =
            modifier
                .size(26.dp)
                .clip(CircleShape)
                .border(haloBorder, CircleShape)
                .background(color.copy(alpha = 0.25f))
                .combinedClickable(
                    onClick = onJump,
                    onDoubleClick = onFollow,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            style = typography.labelSmall.copy(fontSize = 10.sp),
            color = color,
        )

        // Ping dot / connection indicator
        val pingDotColor =
            when (collaborator.lifecycleState) {
                PresenceLifecycleState.Active -> Color(0xFF4CAF50)
                PresenceLifecycleState.Idle -> Color(0xFFFFC107)
                PresenceLifecycleState.Away -> Color(0xFFFF9800)
                PresenceLifecycleState.Disconnected -> Color(0xFF9E9E9E)
            }

        Box(
            modifier =
                Modifier.align(Alignment.BottomEnd)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(pingDotColor)
                    .border(0.5.dp, Color.Black, CircleShape),
        )
    }
}

/** Expanded collaborator list popover with detailed metrics and follow controls. */
@Composable
public fun CollaboratorRosterPopover(
    collaborators: List<CollaboratorRosterItem>,
    onClose: () -> Unit,
    onJump: (String) -> Unit,
    onFollow: (String) -> Unit,
    onStopFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Surface(
        modifier =
            modifier
                .widthIn(min = 280.dp, max = 340.dp)
                .clip(RoundedCornerShape(spacing.md))
                .border(1.dp, colors.borderDefault, RoundedCornerShape(spacing.md)),
        color = colors.surfaceElevated,
        shadowElevation = 8.dp,
    ) {
        Column(modifier = Modifier.padding(spacing.md)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Active Collaborators (${collaborators.size})",
                    style = typography.labelMedium,
                    color = colors.textPrimary,
                )
                TextButton(onClick = onClose) {
                    Text("Close", style = typography.labelSmall, color = colors.textMuted)
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            if (collaborators.isEmpty()) {
                Text(
                    text = "No other collaborators connected",
                    style = typography.bodyMedium,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = spacing.md),
                )
            } else {
                for (collab in collaborators) {
                    CollaboratorRosterRow(
                        collaborator = collab,
                        onJump = { onJump(collab.peerId) },
                        onFollow = {
                            if (collab.isFollowed) onStopFollow() else onFollow(collab.peerId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CollaboratorRosterRow(
    collaborator: CollaboratorRosterItem,
    onJump: () -> Unit,
    onFollow: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val isDark = colors.isDark
    val slotColor = CollaboratorThemeColors.colorForSlot(collaborator.colorSlot, isDark)

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(spacing.xs))
                .background(
                    if (collaborator.isFollowed) slotColor.copy(alpha = 0.1f)
                    else Color.Transparent,
                )
                .padding(vertical = spacing.xs, horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Avatar circle
        Box(
            modifier =
                Modifier.size(24.dp)
                    .clip(CircleShape)
                    .background(slotColor.copy(alpha = 0.3f))
                    .border(1.dp, slotColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = collaborator.displayName.take(1).uppercase(),
                style = typography.labelSmall.copy(fontSize = 11.sp),
                color = slotColor,
            )
        }

        Spacer(modifier = Modifier.width(spacing.sm))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = collaborator.displayName,
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(
                    text = "${collaborator.pingLatencyMs}ms",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                val activeBlockId = collaborator.activeBlockId
                if (activeBlockId != null) {
                    Text(
                        text = "• block ${activeBlockId.take(6)}",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }
        }

        OutlinedButton(
            onClick = onJump,
            modifier = Modifier.height(26.dp),
            contentPadding =
                androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 8.dp,
                    vertical = 2.dp,
                ),
        ) {
            Text("Jump", style = typography.labelSmall.copy(fontSize = 10.sp))
        }

        Spacer(modifier = Modifier.width(spacing.xs))

        OutlinedButton(
            onClick = onFollow,
            modifier = Modifier.height(26.dp),
            colors =
                if (collaborator.isFollowed) {
                    ButtonDefaults.outlinedButtonColors(
                        containerColor = slotColor.copy(alpha = 0.2f),
                    )
                } else {
                    ButtonDefaults.outlinedButtonColors()
                },
            contentPadding =
                androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 8.dp,
                    vertical = 2.dp,
                ),
        ) {
            Text(
                text = if (collaborator.isFollowed) "Following" else "Follow",
                style = typography.labelSmall.copy(fontSize = 10.sp),
                color = if (collaborator.isFollowed) slotColor else colors.textPrimary,
            )
        }
    }
}

/** Visual awareness track rendering collaborator positions as color pips on the scrollbar. */
@Composable
public fun ScrollbarAwarenessTrack(
    markers: List<ScrollbarMarker>,
    modifier: Modifier = Modifier,
    onMarkerClick: ((String) -> Unit)? = null,
) {
    val isDark = LavaTheme.colors.isDark
    val colors = LavaTheme.colors

    BoxWithConstraints(
        modifier =
            modifier
                .width(8.dp)
                .fillMaxHeight()
                .background(colors.surfaceContainer.copy(alpha = 0.3f)),
    ) {
        val totalHeight = maxHeight

        for (marker in markers) {
            val color = CollaboratorThemeColors.colorForSlot(marker.colorSlot, isDark)
            val pipOffset = totalHeight * marker.normalizedPosition

            val blockId = marker.blockId
            Box(
                modifier =
                    Modifier.offset(y = pipOffset)
                        .size(width = 8.dp, height = 3.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(color)
                        .combinedClickable(
                            onClick = {
                                if (blockId != null) {
                                    onMarkerClick?.invoke(blockId)
                                }
                            },
                        ),
            )
        }
    }
}

/** Presence density toolbar controls for toggling collaborator visual levels. */
@Composable
public fun PresenceDensityToolbar(
    currentDensity: PresenceDensity,
    isIncognito: Boolean,
    onDensityChange: (PresenceDensity) -> Unit,
    onIncognitoToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(spacing.md))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(spacing.md))
                .padding(horizontal = spacing.xs, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        DensityButton(
            label = "Full",
            isActive = currentDensity == PresenceDensity.FullAwareness,
            onClick = { onDensityChange(PresenceDensity.FullAwareness) },
        )
        DensityButton(
            label = "Gutter",
            isActive = currentDensity == PresenceDensity.SubtleGutter,
            onClick = { onDensityChange(PresenceDensity.SubtleGutter) },
        )
        DensityButton(
            label = "Focus",
            isActive = currentDensity == PresenceDensity.DistractionFree,
            onClick = { onDensityChange(PresenceDensity.DistractionFree) },
        )

        Box(
            modifier = Modifier.height(14.dp).width(1.dp).background(colors.borderSubtle),
        )

        DensityButton(
            label = if (isIncognito) "🕶 Incognito" else "👁 Public",
            isActive = isIncognito,
            onClick = { onIncognitoToggle(!isIncognito) },
        )
    }
}

@Composable
private fun DensityButton(
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(if (isActive) colors.accentSelected else Color.Transparent)
                .combinedClickable(onClick = onClick)
                .padding(horizontal = spacing.sm, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.labelSmall,
            color = if (isActive) colors.accentPrimary else colors.textMuted,
        )
    }
}
