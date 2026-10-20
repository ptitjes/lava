package io.github.ptitjes.lava.ui.access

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.ContactCardItemState
import io.github.ptitjes.lava.core.circuit.MemberPolicyItemState
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiEvent
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiState
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.workbench.TrashIcon
import us.tractat.kuilt.ext.access.AccessRole

@Composable
public fun RootAccessPolicyView(
    state: RootAccessPolicyUiState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable { onDismiss() }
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
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_close_access_policy"),
                ) {
                    Text(text = "Done", style = typography.bodyMedium.copy(color = colors.textOnAccent))
                }
            }
        }

        // Add Member Dialog
        if (state.isAddMemberDialogOpen) {
            AddMemberDialog(state = state)
        }

        // Key Epoch Rotation Confirmation Dialog (Forward Secrecy Ratchet)
        state.revocationTarget?.let { target ->
            KeyEpochRotationDialog(
                target = target,
                state = state,
            )
        }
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
            .padding(horizontal = spacing.md, vertical = spacing.xs)
            .testTag("member_row_${member.userId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = member.displayName,
                    style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
                )
                if (member.isCurrentMember) {
                    Spacer(modifier = Modifier.width(spacing.xs))
                    Text(text = "(You)", style = typography.bodySmall.copy(color = colors.accentPrimary, fontSize = 11.sp))
                }
            }
            Text(
                text = member.formattedFingerprint,
                style = typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                ),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (member.role == AccessRole.Owner) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.accentSelected)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "Owner",
                        style = typography.bodySmall.copy(fontWeight = FontWeight.Bold, color = colors.accentPrimary, fontSize = 11.sp),
                    )
                }
            } else if (isOwner) {
                // Role Toggle Buttons
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceElevated)
                        .padding(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (member.role == AccessRole.Editor) colors.accentPrimary else Color.Transparent)
                            .clickable { onRoleChange(AccessRole.Editor) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("btn_set_editor_${member.userId}"),
                    ) {
                        Text(
                            text = "Editor",
                            style = typography.bodySmall.copy(
                                color = if (member.role == AccessRole.Editor) colors.textOnAccent else colors.textPrimary,
                                fontSize = 10.sp,
                            ),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (member.role == AccessRole.Viewer) colors.accentPrimary else Color.Transparent)
                            .clickable { onRoleChange(AccessRole.Viewer) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("btn_set_viewer_${member.userId}"),
                    ) {
                        Text(
                            text = "Viewer",
                            style = typography.bodySmall.copy(
                                color = if (member.role == AccessRole.Viewer) colors.textOnAccent else colors.textPrimary,
                                fontSize = 10.sp,
                            ),
                        )
                    }
                }

                // Revoke Action
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onRevoke() }
                        .padding(spacing.xs)
                        .testTag("btn_revoke_member_${member.userId}"),
                    contentAlignment = Alignment.Center,
                ) {
                    TrashIcon(tint = colors.error, size = 15.dp)
                }
            } else {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceElevated)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (member.role == AccessRole.Editor) "Editor" else "Viewer",
                        style = typography.bodySmall.copy(color = colors.textPrimary, fontSize = 11.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddMemberDialog(
    state: RootAccessPolicyUiState,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable { state.eventSink(RootAccessPolicyUiEvent.DismissAddMemberDialog) }
            .testTag("add_member_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Text(
                text = "Grant Root Access",
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = "Select a contact from your Keyring or enter their user ID.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Keyring contact picker
            if (state.availableContacts.isNotEmpty()) {
                Text(
                    text = "Keyring Contacts",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
                )
                Spacer(modifier = Modifier.height(spacing.xs))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(state.availableContacts, key = { it.userId }) { contact ->
                        val isSelected = state.selectedContactToAdd?.userId == contact.userId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) colors.accentSelected else colors.surfaceContainer)
                                .border(1.dp, if (isSelected) colors.accentPrimary else colors.borderDefault, RoundedCornerShape(6.dp))
                                .clickable { state.eventSink(RootAccessPolicyUiEvent.SelectContactToAdd(contact)) }
                                .padding(horizontal = spacing.md, vertical = spacing.xs)
                                .testTag("select_keyring_contact_${contact.userId}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(text = contact.displayName, style = typography.bodyMedium.copy(color = colors.textPrimary))
                            Text(
                                text = contact.formattedFingerprint,
                                style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = colors.textSecondary, fontSize = 11.sp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(spacing.sm))
            }

            OutlinedTextField(
                value = state.addMemberUserIdInput,
                onValueChange = { state.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberInput(it)) },
                placeholder = { Text("Collaborator user ID / key", style = typography.bodySmall) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_member_user_id_field"),
                textStyle = typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainer,
                    unfocusedContainerColor = colors.surfaceContainer,
                    focusedBorderColor = colors.accentPrimary,
                    unfocusedBorderColor = colors.borderDefault,
                ),
                shape = RoundedCornerShape(6.dp),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Role selection
            Text(
                text = "Access Role",
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                Button(
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberRole(AccessRole.Editor)) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.addMemberRole == AccessRole.Editor) colors.accentPrimary else colors.surfaceElevated,
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_select_role_editor"),
                ) {
                    Text(
                        text = "Editor (Writer)",
                        style = typography.bodySmall.copy(
                            color = if (state.addMemberRole == AccessRole.Editor) colors.textOnAccent else colors.textPrimary,
                        ),
                    )
                }

                Button(
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberRole(AccessRole.Viewer)) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.addMemberRole == AccessRole.Viewer) colors.accentPrimary else colors.surfaceElevated,
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_select_role_viewer"),
                ) {
                    Text(
                        text = "Viewer (Reader)",
                        style = typography.bodySmall.copy(
                            color = if (state.addMemberRole == AccessRole.Viewer) colors.textOnAccent else colors.textPrimary,
                        ),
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
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.DismissAddMemberDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = spacing.sm),
                ) {
                    Text(text = "Cancel", style = typography.bodyMedium.copy(color = colors.textPrimary))
                }

                Button(
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.AddMember(state.addMemberUserIdInput, state.addMemberRole)) },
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
private fun KeyEpochRotationDialog(
    target: MemberPolicyItemState,
    state: RootAccessPolicyUiState,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable { state.eventSink(RootAccessPolicyUiEvent.DismissRevokeConfirmation) }
            .testTag("key_epoch_rotation_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.error.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrashIcon(tint = colors.error, size = 20.dp)
                Spacer(modifier = Modifier.width(spacing.sm))
                Text(
                    text = "Revoke Collaborator & Rotate Keys",
                    style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.error),
                )
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            Text(
                text = "Target: ${target.displayName} (${target.formattedFingerprint})",
                style = typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
            )

            Spacer(modifier = Modifier.height(spacing.sm))

            // Forward Secrecy Explanation
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceContainer)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(spacing.md),
            ) {
                Text(
                    text = state.revocationExplanation,
                    style = typography.bodySmall.copy(color = colors.textSecondary, lineHeight = 16.sp),
                    modifier = Modifier.testTag("revocation_explanation_text"),
                )
            }

            Spacer(modifier = Modifier.height(spacing.md))

            Text(
                text = "Key Epoch will increment to ${state.activeEpoch + 1L}. Remaining members will receive re-encapsulated root content keys.",
                style = typography.bodySmall.copy(color = colors.accentPrimary, fontWeight = FontWeight.Medium),
            )

            Spacer(modifier = Modifier.height(spacing.lg))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.DismissRevokeConfirmation) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = spacing.sm),
                ) {
                    Text(text = "Cancel", style = typography.bodyMedium.copy(color = colors.textPrimary))
                }

                Button(
                    onClick = { state.eventSink(RootAccessPolicyUiEvent.ConfirmRevokeMember(target.userId)) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_confirm_key_rotation_revoke"),
                ) {
                    Text(text = "Revoke & Rotate Keys", style = typography.bodyMedium.copy(color = Color.White))
                }
            }
        }
    }
}
