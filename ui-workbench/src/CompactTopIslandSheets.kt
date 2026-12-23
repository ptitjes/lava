package io.github.ptitjes.lava.ui.workbench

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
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
import io.github.ptitjes.lava.ui.icons.EditorIcons
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.icons.TreeIcons
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetActionRow
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetContent
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetDefaults
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetDivider
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetGroupCard
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetHeader
import io.github.ptitjes.lava.ui.kit.LavaModalBottomSheet
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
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
 * island. Uses grouped rounded cards inspired by Obsidian mobile.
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
    val spacing = LavaTheme.spacing
    val activeTab = state.openTabs.firstOrNull { it.id == state.activeTabId }
    val groups =
        documentMenuGroups(
            activeTab = activeTab,
            isReadingView = isReadingView,
            isInspectorVisible = state.isInspectorVisible,
            eventSink = state.eventSink,
            onToggleReadingView = onToggleReadingView,
            onRenameDocument = onRenameDocument,
            onMoveDocument = onMoveDocument,
            onExportDocument = onExportDocument,
        )

    LavaModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { contentDescription = "Document Actions" },
    ) {
        LavaBottomSheetContent {
            groups.forEachIndexed { index, items ->
                if (index == 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                        LavaBottomSheetHeader(
                            title = state.activeDocumentTitle.ifBlank { "Untitled" },
                        )
                        DocumentMenuGroupCard(items = items, onDismiss = onDismiss)
                    }
                } else {
                    DocumentMenuGroupCard(items = items, onDismiss = onDismiss)
                }
            }
        }
    }
}

private fun documentMenuGroups(
    activeTab: EditorTab?,
    isReadingView: Boolean,
    isInspectorVisible: Boolean,
    eventSink: (WorkbenchScreen.Event) -> Unit,
    onToggleReadingView: () -> Unit,
    onRenameDocument: () -> Unit,
    onMoveDocument: () -> Unit,
    onExportDocument: () -> Unit,
): List<List<DocumentMenuItem>> {
    val isPinned = activeTab?.isPinned == true
    val pinAction: () -> Unit = {
        activeTab?.let {
            eventSink(
                if (isPinned) WorkbenchScreen.Event.UnpinTab(it.id)
                else WorkbenchScreen.Event.PinTab(it.id),
            )
        }
    }
    return listOf(
        listOf(
            DocumentMenuItem(
                label = "Close",
                icon = LavaIcons.close,
                enabled = activeTab != null,
                onClick = { activeTab?.let { eventSink(WorkbenchScreen.Event.CloseTab(it.id)) } },
            ),
        ),
        listOf(
            DocumentMenuItem(
                label = if (isReadingView) "Editing view" else "Reading view",
                icon = if (isReadingView) EditorIcons.visibilityOff else EditorIcons.visibility,
                highlighted = isReadingView,
                onClick = onToggleReadingView,
            ),
            DocumentMenuItem(
                label = "Inspector",
                icon = LavaIcons.inspectorToggle,
                highlighted = isInspectorVisible,
                onClick = { eventSink(WorkbenchScreen.Event.ToggleInspector) },
            ),
        ),
        listOf(
            DocumentMenuItem(
                label = if (isPinned) "Unpin" else "Pin",
                icon = LavaIcons.pin,
                enabled = activeTab != null,
                highlighted = isPinned,
                onClick = pinAction,
            ),
            DocumentMenuItem("Rename", EditorIcons.edit, onRenameDocument),
            DocumentMenuItem("Move to...", LavaIcons.explorer, onMoveDocument),
            DocumentMenuItem("Export", TreeIcons.share, onExportDocument),
        ),
        listOf(
            DocumentMenuItem(
                label = "Settings",
                icon = LavaIcons.settings,
                onClick = { eventSink(WorkbenchScreen.Event.OpenSettings) },
            ),
        ),
    )
}

private data class DocumentMenuItem(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val highlighted: Boolean = false,
)

@Composable
private fun DocumentMenuGroupCard(
    items: List<DocumentMenuItem>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LavaBottomSheetGroupCard(modifier = modifier) {
        items.forEachIndexed { index, item ->
            LavaBottomSheetActionRow(
                label = item.label,
                icon = item.icon,
                onClick = {
                    item.onClick()
                    onDismiss()
                },
                enabled = item.enabled,
                highlighted = item.highlighted,
            )
            if (index < items.lastIndex) {
                LavaBottomSheetDivider()
            }
        }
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
        LavaBottomSheetContent {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                LavaBottomSheetHeader(title = "Presence & collaborators")

                LavaBottomSheetGroupCard {
                    LocalPresenceToggleRow(
                        enabled = isLocalPresenceBroadcastEnabled,
                        onToggle = onToggleLocalPresenceBroadcast,
                    )
                    LavaBottomSheetDivider()
                    RemotePresenceDensitySelector(
                        selectedDensity = remotePresenceDensity,
                        onSelect = onSelectRemotePresenceDensity,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                LavaBottomSheetHeader(title = "Collaborators")

                LavaBottomSheetGroupCard {
                    if (collaborators.isEmpty()) {
                        LavaText(
                            text = "No other collaborators active on this document.",
                            style = typography.bodyMedium,
                            color = colors.textSecondary,
                            modifier =
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = spacing.xl, vertical = spacing.lg),
                        )
                    } else {
                        collaborators.forEachIndexed { index, collaborator ->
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
                            if (index < collaborators.lastIndex) {
                                LavaBottomSheetDivider()
                            }
                        }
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
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = LavaBottomSheetDefaults.RowMinHeight)
                .padding(horizontal = spacing.xl, vertical = spacing.md),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LavaText(
                text = "Broadcast my presence",
                style = typography.bodyLarge,
                color = colors.textPrimary,
            )
            LavaText(
                text = if (enabled) "Others can see your cursor" else "Incognito mode enabled",
                style = typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(spacing.md))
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
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xl, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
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
    val statusLabel =
        when (collaborator.lifecycleState) {
            PresenceLifecycleState.Active -> "Active"
            PresenceLifecycleState.Idle -> "Idle"
            PresenceLifecycleState.Away -> "Away"
            PresenceLifecycleState.Disconnected -> "Offline"
        }

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = LavaBottomSheetDefaults.RowMinHeight)
                .background(
                    if (collaborator.isFollowed) color.copy(alpha = 0.08f)
                    else colors.surface.copy(alpha = 0f),
                )
                .padding(horizontal = spacing.xl, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        CompactAvatarBadge(collaborator = collaborator)
        Column(modifier = Modifier.weight(1f)) {
            LavaText(
                text = collaborator.displayName,
                style = typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LavaText(
                text = statusLabel,
                style = typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        LavaOutlinedButton(onClick = onRevealCursor, compact = true) {
            LavaText(text = "Reveal", style = typography.labelSmall)
        }
        LavaOutlinedButton(onClick = onToggleFollow, compact = true) {
            LavaText(
                text = if (collaborator.isFollowed) "Unfollow" else "Follow",
                style = typography.labelSmall,
            )
        }
    }
}
