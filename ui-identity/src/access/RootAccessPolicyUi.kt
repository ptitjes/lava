package io.github.ptitjes.lava.ui.identity.access

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.ui.contracts.MemberPolicyItemState
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import kotlinx.coroutines.launch

@CircuitInject(RootAccessPolicyScreen::class, AppScope::class)
@Inject
@Composable
public fun RootAccessPolicyUi(
    state: RootAccessPolicyScreen.State,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val isCompact = maxWidth < 600.dp || LavaTheme.capabilities.isCompact
        Box(
            modifier =
                if (isCompact) Modifier.fillMaxSize().background(LavaTheme.colors.surface)
                else
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable {
                        state.eventSink(RootAccessPolicyScreen.Event.Dismiss)
                    },
            contentAlignment = Alignment.Center,
        ) {
            RootAccessPolicyContent(state = state)
        }
    }
}

@Composable
private fun RootAccessPolicyContent(
    state: RootAccessPolicyScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val isCompact = maxWidth < 600.dp || LavaTheme.capabilities.isCompact

        Column(
            modifier =
                Modifier.widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .then(
                        if (isCompact) Modifier.padding(spacing.md)
                        else
                            Modifier.clip(RoundedCornerShape(12.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                                .padding(spacing.xl),
                    )
                    .background(colors.surface)
                    .clickable(enabled = false) {}
                    .verticalScroll(rememberScrollState()),
        ) {
            RootAccessPolicySections(state = state)
        }
        RootAccessPolicyDialogs(state = state)
    }
}

@Composable
private fun RootAccessPolicySections(
    state: RootAccessPolicyScreen.State,
) {
    val spacing = LavaTheme.spacing
    RootAccessPolicyHeader(rootId = state.rootId, activeEpoch = state.activeEpoch)
    Spacer(modifier = Modifier.height(spacing.md))
    CollaboratorsSection(
        members = state.members,
        isOwner = state.isOwner,
        onAddMember = { state.eventSink(RootAccessPolicyScreen.Event.OpenAddMemberDialog) },
        onRoleChange = { userId, role ->
            state.eventSink(RootAccessPolicyScreen.Event.GrantRole(userId, role))
        },
        onRevoke = { member ->
            state.eventSink(RootAccessPolicyScreen.Event.RequestRevokeMember(member))
        },
    )
    Spacer(modifier = Modifier.height(spacing.md))
    AgentDelegationsSection(
        delegations = state.delegations,
        canDelegateRead = state.canDelegateRead,
        onOpenIssueDialog = {
            state.eventSink(RootAccessPolicyScreen.Event.OpenIssueDelegationDialog)
        },
        onRequestRevoke = { delegation ->
            state.eventSink(
                RootAccessPolicyScreen.Event.RequestRevokeDelegation(delegation),
            )
        },
    )
    Spacer(modifier = Modifier.height(spacing.lg))
    InviteUriSection(
        inviteUri = state.inviteUri,
        isInviteCopied = state.isInviteCopied,
        isOwner = state.isOwner,
        hasCollaborators = state.members.any { !it.isCurrentMember && !it.isRevoked },
        onCopy = { state.eventSink(RootAccessPolicyScreen.Event.CopyInviteUri) },
    )
    Spacer(modifier = Modifier.height(spacing.lg))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        LavaButton(onClick = { state.eventSink(RootAccessPolicyScreen.Event.Dismiss) }) {
            LavaText(
                "Done",
                style = LavaTheme.typography.bodyMedium.copy(color = LavaTheme.colors.textOnAccent),
            )
        }
    }
}

@Composable
private fun RootAccessPolicyHeader(
    rootId: String,
    activeEpoch: Long,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            LavaText(
                text = "Share Root: $rootId",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            LavaText(
                text = "Manage collaborator permissions and root encryption keys",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )
        }

        Box(
            modifier =
                Modifier.clip(RoundedCornerShape(6.dp))
                    .background(colors.accentSelected)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            LavaText(
                text = "Key Epoch $activeEpoch",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.accentPrimary,
                        fontSize = 11.sp,
                    ),
            )
        }
    }
}

@Composable
private fun InviteUriSection(
    inviteUri: String,
    isInviteCopied: Boolean,
    isOwner: Boolean,
    hasCollaborators: Boolean,
    onCopy: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    if (isOwner) {
        OwnerSharingGuidanceBanner(hasCollaborators = hasCollaborators)
        Spacer(modifier = Modifier.height(spacing.sm))
    }
    LavaText(
        "Root Invite Link",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    LavaText(
        "Share after adding each collaborator from Peer Keyring.",
        style = typography.bodySmall.copy(color = colors.textMuted, fontSize = 11.sp),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        val inviteUriState = rememberSyncedTextFieldState(value = inviteUri, onValueChange = {})
        LavaTextField(state = inviteUriState, readOnly = true, modifier = Modifier.weight(1f))
        LavaButton(
            onClick = {
                if (inviteUri.isNotBlank()) {
                    coroutineScope.launch {
                        runSuspendCatching { clipboard.setClipEntry(createClipEntry(inviteUri)) }
                    }
                }
                onCopy()
            },
        ) {
            LavaText(
                if (isInviteCopied) "Copied!" else "Copy",
                style = typography.bodyMedium.copy(color = colors.textOnAccent),
            )
        }
    }
}

@Composable
private fun CollaboratorsSection(
    members: List<MemberPolicyItemState>,
    isOwner: Boolean,
    onAddMember: () -> Unit,
    onRoleChange: (String, AccessRole) -> Unit,
    onRevoke: (MemberPolicyItemState) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        LavaText(
            text = "Collaborators (${members.size})",
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                ),
        )
        if (isOwner) {
            LavaButton(onClick = onAddMember) {
                LavaText(
                    text = "+ Add Collaborator",
                    style = typography.bodySmall.copy(color = colors.textPrimary),
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(spacing.sm))
    LazyColumn(
        modifier = Modifier.fillMaxWidth().height(130.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        items(members, key = { it.userId }) { member ->
            MemberRowItem(
                member = member,
                isOwner = isOwner,
                onRoleChange = { role -> onRoleChange(member.userId, role) },
                onRevoke = { onRevoke(member) },
            )
        }
    }
}

@Composable
private fun RootAccessPolicyDialogs(state: RootAccessPolicyScreen.State) {
    when (val dialog = state.dialog) {
        is RootAccessPolicyScreen.Dialog.AddMember -> {
            AddCollaboratorDialog(
                contacts = state.availableContacts,
                selectedContact = dialog.selectedContact,
                userIdInput = dialog.userIdInput,
                role = dialog.role,
                onSelectContact = {
                    state.eventSink(RootAccessPolicyScreen.Event.SelectContactToAdd(it))
                },
                onUserIdChange = {
                    state.eventSink(RootAccessPolicyScreen.Event.UpdateAddMemberInput(it))
                },
                onRoleChange = {
                    state.eventSink(RootAccessPolicyScreen.Event.UpdateAddMemberRole(it))
                },
                onSubmit = { userId, role ->
                    state.eventSink(RootAccessPolicyScreen.Event.AddMember(userId, role))
                },
                onDismiss = {
                    state.eventSink(RootAccessPolicyScreen.Event.DismissAddMemberDialog)
                },
            )
        }
        is RootAccessPolicyScreen.Dialog.ConfirmRevoke -> {
            RevocationConfirmationDialog(
                target = dialog.target,
                explanation = dialog.explanation,
                isRevoking = dialog.isRevoking,
                onConfirm = {
                    state.eventSink(
                        RootAccessPolicyScreen.Event.ConfirmRevokeMember(dialog.target.userId),
                    )
                },
                onDismiss = {
                    state.eventSink(RootAccessPolicyScreen.Event.DismissRevokeConfirmation)
                },
            )
        }
        is RootAccessPolicyScreen.Dialog.IssueDelegation -> {
            IssueDelegationDialogFromState(state = state, dialog = dialog)
        }
        is RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation -> {
            RevokeDelegationDialogFromState(state = state, dialog = dialog)
        }
        null -> {}
    }
}

@Composable
private fun MemberRowItem(
    member: MemberPolicyItemState,
    isOwner: Boolean,
    onRoleChange: (AccessRole) -> Unit,
    onRevoke: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                .padding(horizontal = spacing.md, vertical = spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MemberIdentityInfo(member = member, modifier = Modifier.weight(1f))

            MemberRoleControls(
                member = member,
                isOwner = isOwner,
                onRoleChange = onRoleChange,
                onRevoke = onRevoke,
            )
        }
    }
}

@Composable
private fun MemberIdentityInfo(
    member: MemberPolicyItemState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Box(
            modifier = Modifier.size(32.dp).clip(CircleShape).background(colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            LavaText(
                text = member.displayName.take(1).uppercase(),
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
        }

        Spacer(modifier = Modifier.width(spacing.sm))

        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LavaText(
                    text = member.displayName,
                    style =
                        typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        ),
                )
                if (member.isCurrentMember) {
                    Spacer(modifier = Modifier.width(4.dp))
                    LavaText(
                        text = "(You)",
                        style =
                            typography.bodySmall.copy(
                                color = colors.accentPrimary,
                                fontSize = 10.sp,
                            ),
                    )
                }
            }
            LavaText(
                text =
                    if (member.verifiedDeviceCount > 0) {
                        "${member.formattedFingerprint} · ${member.verifiedDeviceCount} verified device(s)"
                    } else {
                        member.formattedFingerprint
                    },
                style =
                    typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        color = colors.textSecondary,
                        fontSize = 10.sp,
                    ),
            )
        }
    }
}

@Composable
private fun MemberRoleControls(
    member: MemberPolicyItemState,
    isOwner: Boolean,
    onRoleChange: (AccessRole) -> Unit,
    onRevoke: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isOwner && !member.isCurrentMember) {
            RoleBadgeButton(
                role = AccessRole.Owner,
                isSelected = member.role == AccessRole.Owner,
                onClick = { onRoleChange(AccessRole.Owner) },
            )
            RoleBadgeButton(
                role = AccessRole.Editor,
                isSelected = member.role == AccessRole.Editor,
                onClick = { onRoleChange(AccessRole.Editor) },
            )
            RoleBadgeButton(
                role = AccessRole.Viewer,
                isSelected = member.role == AccessRole.Viewer,
                onClick = { onRoleChange(AccessRole.Viewer) },
            )

            Spacer(modifier = Modifier.width(4.dp))

            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(4.dp))
                        .clickable { onRevoke() }
                        .semantics { contentDescription = "Revoke ${member.displayName}" }
                        .padding(4.dp),
            ) {
                TrashIcon(tint = Color(0xFFE57373), size = 16.dp)
            }
        } else {
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceElevated)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                LavaText(
                    text = member.role.name,
                    style =
                        typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accentPrimary,
                            fontSize = 11.sp,
                        ),
                )
            }
        }
    }
}

@Composable
private fun RoleBadgeButton(
    role: AccessRole,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(if (isSelected) colors.accentSelected else colors.surfaceElevated)
                .border(
                    1.dp,
                    if (isSelected) colors.accentPrimary else Color.Transparent,
                    RoundedCornerShape(4.dp),
                )
                .clickable { onClick() }
                .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        LavaText(
            text = role.name,
            style =
                typography.bodySmall.copy(
                    fontSize = 10.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) colors.accentPrimary else colors.textSecondary,
                ),
        )
    }
}
