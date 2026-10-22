package io.github.ptitjes.lava.ui.screens.access

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.CircuitContext
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.runtime.ui.Ui
import com.slack.circuit.runtime.ui.ui
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.oldui.workbench.TrashIcon
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.ext.access.AccessRole

@CircuitInject(RootAccessPolicyScreen::class, AppScope::class)
@Composable
public fun RootAccessPolicyUi(
    state: RootAccessPolicyUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .testTag("root_access_policy_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Share Root: ${state.rootId}",
                        style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Manage collaborator permissions and root encryption keys",
                        style = typography.bodySmall.copy(color = colors.textSecondary),
                    )
                }

                // Epoch Badge
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.accentSelected)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("active_key_epoch_badge"),
                ) {
                    Text(
                        text = "Key Epoch ${state.activeEpoch}",
                        style = typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = colors.accentPrimary,
                            fontSize = 11.sp,
                        ),
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            // Invite URI section
            Text(
                text = "Root Invite Link",
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                OutlinedTextField(
                    value = state.inviteUri,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("root_invite_uri_field"),
                    textStyle = typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceContainer,
                        unfocusedContainerColor = colors.surfaceContainer,
                    ),
                    shape = RoundedCornerShape(6.dp),
                )

                Button(
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.CopyInviteUri) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isInviteCopied) Color(0xFF4CAF50) else colors.accentPrimary,
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_copy_root_invite"),
                ) {
                    Text(
                        text = if (state.isInviteCopied) "Copied!" else "Copy",
                        style = typography.bodyMedium.copy(color = colors.textOnAccent),
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            // Collaborators List Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Collaborators (${state.members.size})",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
                )

                if (state.isOwner) {
                    Button(
                        onClick = { state.eventSink(RootAccessPolicyUiEvent.OpenAddMemberDialog) },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.testTag("btn_open_add_member_dialog"),
                    ) {
                        Text(text = "+ Add Collaborator", style = typography.bodySmall.copy(color = colors.textPrimary))
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            // Member list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                items(state.members, key = { it.userId }) { member ->
                    MemberRowItem(
                        member = member,
                        isOwner = state.isOwner,
                        onRoleChange = { role -> state.eventSink(RootAccessPolicyUiEvent.GrantRole(member.userId, role)) },
                        onRevoke = { state.eventSink(RootAccessPolicyUiEvent.RequestRevokeMember(member)) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            // Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = { /* Dismiss or close action handled by parent host/overlay */ },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_close_access_policy"),
                ) {
                    Text(text = "Done", style = typography.bodyMedium.copy(color = colors.textOnAccent))
                }
            }
        }

        // Add Collaborator Dialog
        if (state.isAddMemberDialogOpen) {
            AddCollaboratorDialog(
                contacts = state.availableContacts,
                selectedContact = state.selectedContactToAdd,
                userIdInput = state.addMemberUserIdInput,
                role = state.addMemberRole,
                onSelectContact = { state.eventSink(RootAccessPolicyUiEvent.SelectContactToAdd(it)) },
                onUserIdChange = { state.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberInput(it)) },
                onRoleChange = { state.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberRole(it)) },
                onSubmit = { userId, role -> state.eventSink(RootAccessPolicyUiEvent.AddMember(userId, role)) },
                onDismiss = { state.eventSink(RootAccessPolicyUiEvent.DismissAddMemberDialog) },
            )
        }

        // Access Revocation Confirmation Prompt
        state.revocationTarget?.let { target ->
            RevocationConfirmationDialog(
                target = target,
                explanation = state.revocationExplanation,
                isRevoking = state.isRevoking,
                onConfirm = { state.eventSink(RootAccessPolicyUiEvent.ConfirmRevokeMember(target.userId)) },
                onDismiss = { state.eventSink(RootAccessPolicyUiEvent.DismissRevokeConfirmation) },
            )
        }
    }
}

@ContributesIntoSet(AppScope::class)
@Inject
public class RootAccessPolicyUiFactory : Ui.Factory {
    override fun create(screen: Screen, context: CircuitContext): Ui<*>? = when (screen) {
        is RootAccessPolicyScreen -> ui<RootAccessPolicyUiState> { state, modifier ->
            RootAccessPolicyUi(state = state, modifier = modifier)
        }
        else -> null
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
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
            .padding(horizontal = spacing.md, vertical = spacing.sm)
            .testTag("member_item_${member.userId}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = member.displayName.take(1).uppercase(),
                        style = typography.bodySmall.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = member.displayName,
                            style = typography.bodySmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            ),
                        )
                        if (member.isCurrentMember) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "(You)",
                                style = typography.bodySmall.copy(color = colors.accentPrimary, fontSize = 10.sp),
                            )
                        }
                    }
                    Text(
                        text = member.formattedFingerprint,
                        style = typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                        ),
                    )
                }
            }

            // Role Selector & Revoke Action
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (isOwner && !member.isCurrentMember) {
                    RoleBadgeButton(
                        role = AccessRole.Owner,
                        isSelected = member.role == AccessRole.Owner,
                        onClick = { onRoleChange(AccessRole.Owner) },
                        userId = member.userId,
                    )
                    RoleBadgeButton(
                        role = AccessRole.Editor,
                        isSelected = member.role == AccessRole.Editor,
                        onClick = { onRoleChange(AccessRole.Editor) },
                        userId = member.userId,
                    )
                    RoleBadgeButton(
                        role = AccessRole.Viewer,
                        isSelected = member.role == AccessRole.Viewer,
                        onClick = { onRoleChange(AccessRole.Viewer) },
                        userId = member.userId,
                    )

                    Spacer(modifier = Modifier.width(4.dp))

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { onRevoke() }
                            .padding(4.dp)
                            .testTag("btn_revoke_member_${member.userId}"),
                    ) {
                        TrashIcon(tint = Color(0xFFE57373), size = 16.dp)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceElevated)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = member.role.name,
                            style = typography.bodySmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accentPrimary,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoleBadgeButton(
    role: AccessRole,
    isSelected: Boolean,
    onClick: () -> Unit,
    userId: String,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (isSelected) colors.accentSelected else colors.surfaceElevated)
            .border(
                1.dp,
                if (isSelected) colors.accentPrimary else Color.Transparent,
                RoundedCornerShape(4.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("btn_role_${role.name}_$userId"),
    ) {
        Text(
            text = role.name,
            style = typography.bodySmall.copy(
                fontSize = 10.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                color = if (isSelected) colors.accentPrimary else colors.textSecondary,
            ),
        )
    }
}

@Composable
private fun AddCollaboratorDialog(
    contacts: List<ContactCardItemState>,
    selectedContact: ContactCardItemState?,
    userIdInput: String,
    role: AccessRole,
    onSelectContact: (ContactCardItemState?) -> Unit,
    onUserIdChange: (String) -> Unit,
    onRoleChange: (AccessRole) -> Unit,
    onSubmit: (String, AccessRole) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable { onDismiss() }
            .testTag("add_member_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Text(
                text = "Add Collaborator",
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Select from trusted contacts or enter a user ID to grant root access permissions.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Contact Picker List (if available)
            if (contacts.isNotEmpty()) {
                Text(
                    text = "Pick from Keyring",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
                )
                Spacer(modifier = Modifier.height(spacing.xs))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(contacts, key = { it.userId }) { contact ->
                        val isSelected = selectedContact?.userId == contact.userId
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) colors.accentSelected else colors.surfaceContainer)
                                .clickable { onSelectContact(if (isSelected) null else contact) }
                                .padding(horizontal = spacing.sm, vertical = 6.dp)
                                .testTag("pick_contact_${contact.userId}"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${contact.displayName} (${contact.userId})",
                                    style = typography.bodySmall.copy(
                                        color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    ),
                                )
                                Text(
                                    text = contact.formattedFingerprint,
                                    style = typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = colors.textSecondary,
                                    ),
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(spacing.md))
            }

            // User ID Input
            Text(
                text = "User ID",
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            OutlinedTextField(
                value = userIdInput,
                onValueChange = onUserIdChange,
                placeholder = { Text("e.g. user-alice-123", style = typography.bodySmall) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_member_user_id_input"),
                textStyle = typography.bodySmall,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainer,
                    unfocusedContainerColor = colors.surfaceContainer,
                ),
                shape = RoundedCornerShape(6.dp),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Role Picker
            Text(
                text = "Role",
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                listOf(AccessRole.Editor, AccessRole.Viewer, AccessRole.Owner).forEach { candidateRole ->
                    val isSelected = role == candidateRole
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) colors.accentSelected else colors.surfaceContainer)
                            .border(
                                1.dp,
                                if (isSelected) colors.accentPrimary else colors.borderDefault,
                                RoundedCornerShape(6.dp),
                            )
                            .clickable { onRoleChange(candidateRole) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("role_option_${candidateRole.name}"),
                    ) {
                        Text(
                            text = candidateRole.name,
                            style = typography.bodySmall.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                            ),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_cancel_add_member"),
                ) {
                    Text(text = "Cancel", style = typography.bodyMedium.copy(color = colors.textPrimary))
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                Button(
                    onClick = { onSubmit(userIdInput.trim(), role) },
                    enabled = userIdInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_submit_add_member"),
                ) {
                    Text(text = "Grant Access", style = typography.bodyMedium.copy(color = colors.textOnAccent))
                }
            }
        }
    }
}

@Composable
private fun RevocationConfirmationDialog(
    target: MemberPolicyItemState,
    explanation: String,
    isRevoking: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(enabled = !isRevoking) { onDismiss() }
            .testTag("revoke_confirmation_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, Color(0xFFEF5350).copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Text(
                text = "Revoke Collaborator Access",
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = Color(0xFFEF5350)),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Are you sure you want to remove ${target.displayName} (${target.userId})?",
                style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Forward secrecy security explanation callout
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFEF5350).copy(alpha = 0.08f))
                    .border(1.dp, Color(0xFFEF5350).copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                    .padding(spacing.md),
            ) {
                Column {
                    Text(
                        text = "🔒 Cryptographic Forward Secrecy",
                        style = typography.bodySmall.copy(fontWeight = FontWeight.Bold, color = Color(0xFFEF5350)),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = explanation,
                        style = typography.bodySmall.copy(color = colors.textSecondary, fontSize = 11.sp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onDismiss,
                    enabled = !isRevoking,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_cancel_revoke"),
                ) {
                    Text(text = "Cancel", style = typography.bodyMedium.copy(color = colors.textPrimary))
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                Button(
                    onClick = onConfirm,
                    enabled = !isRevoking,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_confirm_revoke"),
                ) {
                    if (isRevoking) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(14.dp)
                                .padding(end = 6.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Text(
                            text = "Rotating Keys...",
                            style = typography.bodyMedium.copy(color = Color.White),
                        )
                    } else {
                        Text(
                            text = "Revoke & Rotate Keys",
                            style = typography.bodyMedium.copy(color = Color.White),
                        )
                    }
                }
            }
        }
    }
}
