package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaHorizontalDivider
import io.github.ptitjes.lava.ui.kit.LavaModalBottomSheet
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.kit.LavaSwitch
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Filters collaborators for the compact top-right avatar stack.
 *
 * Only includes entries representing the local user when multiple devices of the local user are
 * actively editing the same document.
 */
public fun visibleTopIslandCollaborators(
    collaborators: List<CollaboratorRosterItem>,
    localUsername: String,
): List<CollaboratorRosterItem> {
    val localName = localUsername.trim()
    val localCount =
        if (localName.isEmpty()) 0
        else
            collaborators.count {
                it.displayName.equals(localName, ignoreCase = true) &&
                    it.lifecycleState != PresenceLifecycleState.Disconnected
            }
    val includeSelf = localCount > 1
    return collaborators.filter { item ->
        val isDisconnected = item.lifecycleState == PresenceLifecycleState.Disconnected
        if (isDisconnected) return@filter false
        val isSelf = localName.isNotEmpty() && item.displayName.equals(localName, ignoreCase = true)
        !isSelf || includeSelf
    }
}

private val CompactTopIslandDiameter: Dp = 40.dp
private val FloatingAvatarDiameter: Dp = 36.dp
private val FloatingAvatarOverlap: Dp = 12.dp
private val SheetAvatarDiameter: Dp = 28.dp
private val CompactSheetMaxWidth: Dp = 520.dp

/**
 * Floating overlapping avatar stack displayed to the left of the compact top-right actions island.
 */
@Composable
public fun CompactCollaboratorAvatarStack(
    collaborators: List<CollaboratorRosterItem>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (collaborators.isEmpty()) return

    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val visible = collaborators.take(3)
    val overflowCount = collaborators.size - visible.size
    val avatarSize = FloatingAvatarDiameter
    val overlap = FloatingAvatarOverlap
    val totalSlots = visible.size + if (overflowCount > 0) 1 else 0
    val stackWidth = avatarSize + (avatarSize - overlap) * (totalSlots - 1).coerceAtLeast(0)
    val floatingBadgeStyle = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)

    Box(
        modifier =
            modifier
                .height(CompactTopIslandDiameter)
                .width(stackWidth)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = "Active collaborators (${collaborators.size})"
                },
        contentAlignment = Alignment.CenterStart,
    ) {
        visible.forEachIndexed { index, collaborator ->
            CompactAvatarBadge(
                collaborator = collaborator,
                size = avatarSize,
                style = floatingBadgeStyle,
                modifier = Modifier.offset(x = (avatarSize - overlap) * index),
            )
        }
        if (overflowCount > 0) {
            Box(
                modifier =
                    Modifier.offset(x = (avatarSize - overlap) * visible.size)
                        .size(avatarSize)
                        .clip(CircleShape)
                        .background(colors.surfaceContainer)
                        .border(2.dp, colors.surfaceElevated, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = "+$overflowCount",
                    style = floatingBadgeStyle,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun CompactAvatarBadge(
    collaborator: CollaboratorRosterItem,
    modifier: Modifier = Modifier,
    size: Dp = SheetAvatarDiameter,
    style: TextStyle =
        LavaTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        ),
) {
    val colors = LavaTheme.colors
    val color = CollaboratorThemeColors.colorForSlot(collaborator.colorSlot, colors.isDark)
    val initials = collaborator.displayName.take(2).uppercase().ifEmpty { "P" }
    val ringColor = if (collaborator.isFollowed) color else colors.surfaceElevated
    val badgeBackground = color.copy(alpha = 0.25f).compositeOver(colors.surfaceElevated)
    Box(
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(badgeBackground)
                .border(2.dp, ringColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = initials,
            style = style,
            color = color,
        )
    }
}

/**
 * Bottom sheet context menu for the active document, opened from the compact top-right three-dots
 * island.
 */
@Composable
public fun DocumentContextMenuSheet(
    state: WorkbenchScreen.State,
    isReadingView: Boolean,
    onToggleReadingView: () -> Unit,
    onDismiss: () -> Unit,
    onRenameDocument: () -> Unit = {},
    onMoveDocument: () -> Unit = {},
    onExportDocument: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val activeTab = state.openTabs.firstOrNull { it.id == state.activeTabId }

    LavaModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { contentDescription = "Document Actions" },
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = CompactSheetMaxWidth)
                    .align(Alignment.CenterHorizontally)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.lg)
                    .padding(bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            LavaText(
                text = state.activeDocumentTitle.ifBlank { "Untitled" },
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            DocumentQuickActionsRow(
                activeTab = activeTab,
                isReadingView = isReadingView,
                eventSink = state.eventSink,
                onToggleReadingView = onToggleReadingView,
                onDismiss = onDismiss,
            )

            LavaHorizontalDivider()

            DocumentMenuRow(label = "Rename") {
                onRenameDocument()
                onDismiss()
            }
            DocumentMenuRow(label = "Move to...") {
                onMoveDocument()
                onDismiss()
            }
            DocumentMenuRow(label = "Export") {
                onExportDocument()
                onDismiss()
            }

            LavaHorizontalDivider()

            DocumentMenuRow(label = "Inspector") {
                state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                onDismiss()
            }
            DocumentMenuRow(label = "Settings") {
                state.eventSink(WorkbenchScreen.Event.OpenSettings)
                onDismiss()
            }
        }
    }
}

@Composable
private fun DocumentQuickActionsRow(
    activeTab: EditorTab?,
    isReadingView: Boolean,
    eventSink: (WorkbenchScreen.Event) -> Unit,
    onToggleReadingView: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LavaTheme.spacing
    val isPinned = activeTab?.isPinned == true
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        DocumentQuickActionButton(
            label = "Close",
            modifier = Modifier.weight(1f),
            enabled = activeTab != null,
            onClick = {
                if (activeTab != null) eventSink(WorkbenchScreen.Event.CloseTab(activeTab.id))
                onDismiss()
            },
        )
        DocumentQuickActionButton(
            label = if (isReadingView) "Editing view" else "Reading view",
            modifier = Modifier.weight(1f),
            highlighted = isReadingView,
            onClick = {
                onToggleReadingView()
                onDismiss()
            },
        )
        DocumentQuickActionButton(
            label = if (isPinned) "Unpin" else "Pin",
            modifier = Modifier.weight(1f),
            enabled = activeTab != null,
            highlighted = isPinned,
            onClick = {
                if (activeTab != null) {
                    val event =
                        if (isPinned) WorkbenchScreen.Event.UnpinTab(activeTab.id)
                        else WorkbenchScreen.Event.PinTab(activeTab.id)
                    eventSink(event)
                }
                onDismiss()
            },
        )
    }
}

@Composable
private fun DocumentQuickActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val bgColor =
        when {
            !enabled -> colors.surfaceContainer.copy(alpha = 0.5f)
            highlighted -> colors.accentPrimary.copy(alpha = 0.16f)
            else -> colors.surfaceContainer
        }
    val borderColor = if (highlighted && enabled) colors.accentPrimary else colors.borderSubtle
    val textColor =
        when {
            !enabled -> colors.textSecondary.copy(alpha = 0.5f)
            highlighted -> colors.accentPrimary
            else -> colors.textPrimary
        }

    Box(
        modifier =
            modifier
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(bgColor)
                .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = label,
            style = typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DocumentMenuRow(
    label: String,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaText(
            text = label,
            style = typography.bodyMedium,
            color = colors.textPrimary,
        )
    }
}

/**
 * Bottom sheet for local/remote presence mode toggles and per-collaborator actions (reveal cursor,
 * follow / stop following), opened from the collapsed collaborator avatars.
 */
@Suppress("LongMethod")
@Composable
public fun CollaboratorPresenceSheet(
    collaborators: List<CollaboratorRosterItem>,
    isLocalPresenceBroadcastEnabled: Boolean,
    remotePresenceDensity: PresenceDensity,
    onToggleLocalPresenceBroadcast: (Boolean) -> Unit,
    onSelectRemotePresenceDensity: (PresenceDensity) -> Unit,
    onRevealCursor: (ReplicaId) -> Unit,
    onFollowCollaborator: (ReplicaId) -> Unit,
    onStopFollowingCollaborator: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    LavaModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { contentDescription = "Presence and Collaborators" },
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = CompactSheetMaxWidth)
                    .align(Alignment.CenterHorizontally)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.lg)
                    .padding(bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            LavaText(
                text = "Presence & collaborators",
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )

            LocalPresenceToggleRow(
                enabled = isLocalPresenceBroadcastEnabled,
                onToggle = onToggleLocalPresenceBroadcast,
            )

            RemotePresenceDensitySelector(
                selectedDensity = remotePresenceDensity,
                onSelect = onSelectRemotePresenceDensity,
            )

            LavaHorizontalDivider()

            if (collaborators.isEmpty()) {
                LavaText(
                    text = "No other collaborators active on this document.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    for (collaborator in collaborators) {
                        CollaboratorPresenceRow(
                            collaborator = collaborator,
                            onRevealCursor = {
                                onRevealCursor(collaborator.peerId)
                                onDismiss()
                            },
                            onToggleFollow = {
                                if (collaborator.isFollowed) {
                                    onStopFollowingCollaborator()
                                } else {
                                    onFollowCollaborator(collaborator.peerId)
                                }
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalPresenceToggleRow(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LavaText(
                text = "Broadcast my presence",
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
            LavaText(
                text = if (enabled) "Others can see your cursor" else "Incognito mode enabled",
                style = typography.labelSmall,
                color = colors.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(spacing.sm))
        LavaSwitch(checked = enabled, onCheckedChange = onToggle)
    }
}

@Composable
private fun RemotePresenceDensitySelector(
    selectedDensity: PresenceDensity,
    onSelect: (PresenceDensity) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val segments =
        listOf(
            LavaSegment(value = PresenceDensity.FullAwareness, label = "Full"),
            LavaSegment(value = PresenceDensity.SubtleGutter, label = "Subtle"),
            LavaSegment(value = PresenceDensity.DistractionFree, label = "Hidden"),
        )
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        LavaText(
            text = "Remote presence",
            style = typography.labelMedium,
            color = colors.textSecondary,
        )
        LavaSegmentedControl(
            segments = segments,
            selected = selectedDensity,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CollaboratorPresenceRow(
    collaborator: CollaboratorRosterItem,
    onRevealCursor: () -> Unit,
    onToggleFollow: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val color = CollaboratorThemeColors.colorForSlot(collaborator.colorSlot, colors.isDark)
    val initials = collaborator.displayName.take(2).uppercase().ifEmpty { "P" }
    val statusLabel =
        when (collaborator.lifecycleState) {
            PresenceLifecycleState.Active -> "Active"
            PresenceLifecycleState.Idle -> "Idle"
            PresenceLifecycleState.Away -> "Away"
            PresenceLifecycleState.Disconnected -> "Offline"
        }

    LavaSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceContainer,
        border = if (collaborator.isFollowed) BorderStroke(1.dp, color) else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            CompactAvatarBadge(collaborator = collaborator)
            Column(modifier = Modifier.weight(1f)) {
                LavaText(
                    text = collaborator.displayName,
                    style = typography.bodyMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                LavaText(
                    text = statusLabel,
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
            LavaOutlinedButton(onClick = onRevealCursor) {
                LavaText(text = "Reveal", style = typography.labelSmall)
            }
            LavaOutlinedButton(onClick = onToggleFollow) {
                LavaText(
                    text = if (collaborator.isFollowed) "Unfollow" else "Follow",
                    style = typography.labelSmall,
                )
            }
        }
    }
}
