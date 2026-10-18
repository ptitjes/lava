package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.theme.LavaTheme

/**
 * Avatar cluster hosting active collaborators with connection halos, ping metrics,
 * single-click jump, double-click follow, and overflow popover roster.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun CollaboratorHeaderRoster(
    collaborators: List<CollaboratorRosterItem>,
    isPopoverOpen: Boolean,
    eventSink: (DocumentEditorUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val visibleCollaborators = collaborators.take(4)
    val overflowCount = collaborators.size - visibleCollaborators.size

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(spacing.lg))
                .background(colors.surfaceContainer.copy(alpha = 0.95f))
                .border(1.dp, colors.borderSubtle.copy(alpha = 0.5f), RoundedCornerShape(spacing.lg))
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            for (collaborator in visibleCollaborators) {
                CollaboratorAvatarChip(
                    collaborator = collaborator,
                    onJump = { eventSink(DocumentEditorUiEvent.JumpToCollaborator(collaborator.peerId)) },
                    onFollow = { eventSink(DocumentEditorUiEvent.FollowCollaborator(collaborator.peerId)) },
                )
            }

            if (overflowCount > 0) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.borderDefault, CircleShape)
                        .combinedClickable(
                            onClick = { eventSink(DocumentEditorUiEvent.ToggleRosterPopover) },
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
                onClose = { eventSink(DocumentEditorUiEvent.ToggleRosterPopover) },
                onJump = { peerId -> eventSink(DocumentEditorUiEvent.JumpToCollaborator(peerId)) },
                onFollow = { peerId -> eventSink(DocumentEditorUiEvent.FollowCollaborator(peerId)) },
                onStopFollow = { eventSink(DocumentEditorUiEvent.StopFollowingCollaborator) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(y = 36.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun CollaboratorAvatarChip(
    collaborator: CollaboratorRosterItem,
    onJump: () -> Unit,
    onFollow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val color = CollaboratorThemeColors.colorForSlot(collaborator.colorSlot, colors.isDark)
    val initial = collaborator.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "U"
    val haloAlpha = collaborator.lifecycleState.opacity

    val haloBorder = if (collaborator.isFollowed) {
        BorderStroke(2.dp, colors.accentPrimary)
    } else {
        BorderStroke(1.5.dp, color.copy(alpha = haloAlpha))
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onJump,
                onDoubleClick = onFollow,
            )
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .border(haloBorder, CircleShape)
                .padding(2.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = if (collaborator.lifecycleState == PresenceLifecycleState.Away) 0.4f else 1.0f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                style = typography.labelSmall.copy(fontSize = 11.sp),
                color = colors.textOnAccent,
            )
        }

        if (collaborator.pingLatencyMs > 0) {
            Text(
                text = "${collaborator.pingLatencyMs}ms",
                style = typography.labelSmall.copy(fontSize = 9.sp),
                color = colors.textMuted,
                modifier = Modifier.padding(start = spacing.xs, end = 2.dp),
            )
        }

        if (collaborator.isFollowed) {
            Box(
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(6.dp)
                    .background(colors.accentPrimary, CircleShape),
            )
        }
    }
}

/**
 * Full Collaborator Roster Popover displaying active participants with ping metrics and follow actions.
 */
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
        modifier = modifier
            .widthIn(min = 260.dp, max = 320.dp)
            .clip(RoundedCornerShape(spacing.md))
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(spacing.md)),
        color = colors.surfaceContainer,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier.padding(spacing.md),
        ) {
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
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.height(24.dp),
                ) {
                    Text(
                        text = "✕",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            if (collaborators.isEmpty()) {
                Text(
                    text = "No other collaborators in session",
                    style = typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = spacing.md),
                )
            } else {
                for (item in collaborators) {
                    val color = CollaboratorThemeColors.colorForSlot(item.colorSlot, colors.isDark)
                    val statusText = when (item.lifecycleState) {
                        PresenceLifecycleState.Active -> "Active"
                        PresenceLifecycleState.Idle -> "Idle"
                        PresenceLifecycleState.Away -> "Away"
                        PresenceLifecycleState.Disconnected -> "Offline"
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .background(color, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = item.displayName.firstOrNull()?.uppercaseChar()?.toString() ?: "U",
                                    style = typography.labelSmall.copy(fontSize = 9.sp),
                                    color = colors.textOnAccent,
                                )
                            }

                            Spacer(modifier = Modifier.width(spacing.xs))

                            Column {
                                Text(
                                    text = item.displayName,
                                    style = typography.labelMedium,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "$statusText · ${item.pingLatencyMs}ms",
                                    style = typography.labelSmall.copy(fontSize = 10.sp),
                                    color = colors.textMuted,
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onJump(item.peerId) },
                                modifier = Modifier.height(28.dp),
                                contentPadding = ButtonDefaults.TextButtonContentPadding,
                            ) {
                                Text("Jump", style = typography.labelSmall.copy(fontSize = 10.sp))
                            }

                            if (item.isFollowed) {
                                TextButton(
                                    onClick = onStopFollow,
                                    modifier = Modifier.height(28.dp),
                                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                                ) {
                                    Text("Unfollow", style = typography.labelSmall.copy(fontSize = 10.sp), color = colors.accentPrimary)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onFollow(item.peerId) },
                                    modifier = Modifier.height(28.dp),
                                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                                ) {
                                    Text("Follow", style = typography.labelSmall.copy(fontSize = 10.sp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Three-tier cognitive presence density controls and Incognito reading toggle.
 */
@Composable
public fun PresenceDensityToolbar(
    currentDensity: PresenceDensity,
    isIncognito: Boolean,
    eventSink: (DocumentEditorUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(spacing.md))
            .background(colors.surfaceContainer.copy(alpha = 0.95f))
            .border(1.dp, colors.borderSubtle.copy(alpha = 0.5f), RoundedCornerShape(spacing.md))
            .padding(horizontal = spacing.xs, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        DensityModeButton(
            title = "Full",
            isSelected = currentDensity == PresenceDensity.FullAwareness,
            onClick = { eventSink(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.FullAwareness)) },
        )

        DensityModeButton(
            title = "Gutter",
            isSelected = currentDensity == PresenceDensity.SubtleGutter,
            onClick = { eventSink(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.SubtleGutter)) },
        )

        DensityModeButton(
            title = "Focus",
            isSelected = currentDensity == PresenceDensity.DistractionFree,
            onClick = { eventSink(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.DistractionFree)) },
        )

        Box(
            modifier = Modifier
                .width(1.dp)
                .height(14.dp)
                .background(colors.borderSubtle),
        )

        IncognitoToggleButton(
            isIncognito = isIncognito,
            onClick = { eventSink(DocumentEditorUiEvent.ToggleIncognito(!isIncognito)) },
        )
    }
}

@Composable
private fun DensityModeButton(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val bg = if (isSelected) colors.surfaceElevated else Color.Transparent
    val textColor = if (isSelected) colors.accentPrimary else colors.textMuted

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(spacing.sm))
            .background(bg)
            .combinedClickable(onClick = onClick)
            .padding(horizontal = spacing.sm, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = typography.labelSmall.copy(fontSize = 11.sp),
            color = textColor,
        )
    }
}

@Composable
private fun IncognitoToggleButton(
    isIncognito: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val bg = if (isIncognito) colors.warning.copy(alpha = 0.2f) else Color.Transparent
    val textColor = if (isIncognito) colors.warning else colors.textMuted

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(spacing.sm))
            .background(bg)
            .combinedClickable(onClick = onClick)
            .padding(horizontal = spacing.sm, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (isIncognito) "Incognito (On)" else "Incognito",
            style = typography.labelSmall.copy(fontSize = 11.sp),
            color = textColor,
        )
    }
}

/**
 * Scrollbar awareness markers displaying collaborator positions along the length of the document.
 */
@Composable
public fun ScrollbarAwarenessTrack(
    markers: List<ScrollbarMarker>,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors

    BoxWithConstraints(
        modifier = modifier
            .width(6.dp)
            .fillMaxHeight(),
    ) {
        val trackHeight = maxHeight

        for (marker in markers) {
            val color = CollaboratorThemeColors.colorForSlot(marker.colorSlot, colors.isDark)
            val topOffset = trackHeight * marker.normalizedPosition

            Box(
                modifier = Modifier
                    .offset(y = topOffset)
                    .size(width = 6.dp, height = 4.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(color),
            )
        }
    }
}

/**
 * Subtle Gutter presence indicator rendered beside blocks in SubtleGutter density mode.
 */
@Composable
public fun GutterPresenceDot(
    colorSlot: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val color = CollaboratorThemeColors.colorForSlot(colorSlot, colors.isDark)

    Box(
        modifier = modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(color),
    )
}
