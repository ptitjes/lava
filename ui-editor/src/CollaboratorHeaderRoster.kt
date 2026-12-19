package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.StopFollowingCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.ToggleRosterPopover
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.editor.toolbar.IncognitoIcon
import io.github.ptitjes.lava.ui.editor.toolbar.PresenceDensityIcon
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextButton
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

    Box(modifier = modifier.zIndex(100f)) {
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
                    LavaText(
                        text = "+$overflowCount",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.textSecondary,
                    )
                }
            }
        }

        // Roster Popover
        if (isPopoverOpen) {
            val density = LocalDensity.current
            val yOffset = with(density) { 36.dp.roundToPx() }
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, yOffset),
                onDismissRequest = { eventSink(ToggleRosterPopover) },
                properties = PopupProperties(focusable = true),
            ) {
                CollaboratorRosterPopover(
                    collaborators = collaborators,
                    onClose = { eventSink(ToggleRosterPopover) },
                    onJump = { peerId -> eventSink(JumpToCollaborator(peerId)) },
                    onFollow = { peerId -> eventSink(FollowCollaborator(peerId)) },
                    onStopFollow = { eventSink(StopFollowingCollaborator) },
                )
            }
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
        LavaText(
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
    onJump: (us.tractat.kuilt.crdt.ReplicaId) -> Unit,
    onFollow: (us.tractat.kuilt.crdt.ReplicaId) -> Unit,
    onStopFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val popoverShape = RoundedCornerShape(spacing.md)
    LavaSurface(
        modifier =
            modifier
                .widthIn(min = 280.dp, max = 340.dp)
                .shadow(elevation = 8.dp, shape = popoverShape),
        color = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        shape = popoverShape,
        border = BorderStroke(1.dp, colors.borderDefault),
    ) {
        Column(modifier = Modifier.padding(spacing.md)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaText(
                    text = "Active Collaborators (${collaborators.size})",
                    style = typography.labelMedium,
                    color = colors.textPrimary,
                )
                LavaTextButton(onClick = onClose) {
                    LavaText("Close", style = typography.labelSmall, color = colors.textMuted)
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            if (collaborators.isEmpty()) {
                LavaText(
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
    val slotColor = CollaboratorThemeColors.colorForSlot(collaborator.colorSlot, colors.isDark)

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
        Box(
            modifier =
                Modifier.size(24.dp)
                    .clip(CircleShape)
                    .background(slotColor.copy(alpha = 0.3f))
                    .border(1.dp, slotColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            LavaText(
                text = collaborator.displayName.take(1).uppercase(),
                style = typography.labelSmall.copy(fontSize = 11.sp),
                color = slotColor,
            )
        }

        Spacer(modifier = Modifier.width(spacing.sm))

        CollaboratorRosterRowInfo(
            collaborator = collaborator,
            modifier = Modifier.weight(1f),
        )

        LavaOutlinedButton(onClick = onJump, compact = true) {
            LavaText("Jump", style = typography.labelSmall.copy(fontSize = 10.sp))
        }

        Spacer(modifier = Modifier.width(spacing.xs))

        CollaboratorFollowControl(
            isFollowed = collaborator.isFollowed,
            slotColor = slotColor,
            onFollow = onFollow,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollaboratorRosterRowInfo(
    collaborator: CollaboratorRosterItem,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val actingForName =
        collaborator.actingForDisplayName?.takeIf { it.isNotBlank() }
            ?: collaborator.actingForPersonaId?.takeIf { it.isNotBlank() }

    Column(modifier = modifier) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            LavaText(
                text = collaborator.displayName,
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (actingForName != null) {
                StatusBadge(
                    text = "acting for $actingForName",
                    textColor = colors.accentPrimary,
                    backgroundColor = colors.accentSelected,
                    style = typography.labelSmall,
                    cornerRadius = 4.dp,
                    horizontalPadding = spacing.xs,
                    verticalPadding = 1.dp,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            LavaText(
                text = "${collaborator.pingLatencyMs}ms",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
            val activeBlockId = collaborator.activeBlockId
            if (activeBlockId != null) {
                LavaText(
                    text = "• block ${activeBlockId.take(6)}",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun CollaboratorFollowControl(
    isFollowed: Boolean,
    slotColor: Color,
    onFollow: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    if (isFollowed) {
        LavaSurface(
            modifier =
                Modifier.clip(RoundedCornerShape(4.dp))
                    .clickable(role = Role.Button, onClick = onFollow),
            color = slotColor.copy(alpha = 0.2f),
            contentColor = slotColor,
            shape = RoundedCornerShape(4.dp),
            border = BorderStroke(1.dp, slotColor),
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = "Following",
                    style = typography.labelSmall.copy(fontSize = 10.sp),
                    color = slotColor,
                )
            }
        }
    } else {
        LavaOutlinedButton(onClick = onFollow, compact = true) {
            LavaText(
                text = "Follow",
                style = typography.labelSmall.copy(fontSize = 10.sp),
                color = colors.textPrimary,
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
    val nextDensity =
        when (currentDensity) {
            PresenceDensity.FullAwareness -> PresenceDensity.SubtleGutter
            PresenceDensity.SubtleGutter -> PresenceDensity.DistractionFree
            PresenceDensity.DistractionFree -> PresenceDensity.FullAwareness
        }
    val densityTooltip =
        when (currentDensity) {
            PresenceDensity.FullAwareness -> "Presence: Full Awareness (click to cycle)"
            PresenceDensity.SubtleGutter -> "Presence: Subtle Gutter (click to cycle)"
            PresenceDensity.DistractionFree -> "Presence: Distraction Free (click to cycle)"
        }
    val incognitoTooltip =
        if (isIncognito) "Incognito Mode (Click to make public)"
        else "Public Presence (Click to go incognito)"

    Row(
        modifier =
            modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(4.dp))
                .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        EditorToolbarButton(
            icon = { PresenceDensityIcon(currentDensity) },
            tooltip = densityTooltip,
            testTag = "toolbar_presence_density",
            onClick = { onDensityChange(nextDensity) },
        )
        EditorToolbarButton(
            icon = { IncognitoIcon(isIncognito) },
            tooltip = incognitoTooltip,
            isActive = isIncognito,
            testTag = "toolbar_presence_incognito",
            onClick = { onIncognitoToggle(!isIncognito) },
        )
    }
}
