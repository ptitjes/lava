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
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaProgressIndicator
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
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
    Box(
        modifier =
            modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable {
                state.eventSink(RootAccessPolicyScreen.Event.Dismiss)
            },
        contentAlignment = Alignment.Center,
    ) {
        RootAccessPolicyContent(state = state)
    }
}

@Composable
public fun RootAccessPolicyContent(
    state: RootAccessPolicyScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier.width(520.dp)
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
                    LavaText(
                        text = "Share Root: ${state.rootId}",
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

                // Epoch Badge
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(colors.accentSelected)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    LavaText(
                        text = "Key Epoch ${state.activeEpoch}",
                        style =
                            typography.bodySmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = colors.accentPrimary,
                                fontSize = 11.sp,
                            ),
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.md))

            // Invite URI section
            LavaText(
                text = "Root Invite Link",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    ),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                LavaTextField(
                    value = state.inviteUri,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.weight(1f),
                )

                LavaButton(
                    onClick = {
                        if (state.inviteUri.isNotBlank()) {
                            coroutineScope.launch {
                                clipboard.setClipEntry(createClipEntry(state.inviteUri))
                            }
                        }
                        state.eventSink(RootAccessPolicyScreen.Event.CopyInviteUri)
                    },
                ) {
                    LavaText(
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
                LavaText(
                    text = "Collaborators (${state.members.size})",
                    style =
                        typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary,
                        ),
                )

                if (state.isOwner) {
                    LavaButton(
                        onClick = {
                            state.eventSink(RootAccessPolicyScreen.Event.OpenAddMemberDialog)
                        },
                    ) {
                        LavaText(
                            text = "+ Add Collaborator",
                            style = typography.bodySmall.copy(color = colors.textPrimary),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(spacing.sm))

            // Member list
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(160.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                items(state.members, key = { it.userId }) { member ->
                    MemberRowItem(
                        member = member,
                        isOwner = state.isOwner,
                        onRoleChange = { role ->
                            state.eventSink(
                                RootAccessPolicyScreen.Event.GrantRole(member.userId, role),
                            )
                        },
                        onRevoke = {
                            state.eventSink(
                                RootAccessPolicyScreen.Event.RequestRevokeMember(member),
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(spacing.lg))

            // Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                LavaButton(
                    onClick = { state.eventSink(RootAccessPolicyScreen.Event.Dismiss) },
                ) {
                    LavaText(
                        text = "Done",
                        style = typography.bodyMedium.copy(color = colors.textOnAccent),
                    )
                }
            }
        }

        // Dialogs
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
            null -> {}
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
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier =
                        Modifier.size(32.dp).clip(CircleShape).background(colors.surfaceElevated),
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
                        text = member.formattedFingerprint,
                        style =
                            typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                color = colors.textSecondary,
                                fontSize = 10.sp,
                            ),
                    )
                }
            }

            // Role Selector & Revoke Action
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
        modifier =
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable {
                onDismiss()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier.width(440.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                    .clickable(enabled = false) {}
                    .padding(spacing.xl),
        ) {
            LavaText(
                text = "Add Collaborator",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            LavaText(
                text =
                    "Select from trusted contacts or enter a user ID to grant root access permissions.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Contact Picker List (if available)
            if (contacts.isNotEmpty()) {
                LavaText(
                    text = "Pick from Keyring",
                    style =
                        typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary,
                        ),
                )
                Spacer(modifier = Modifier.height(spacing.xs))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(100.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(contacts, key = { it.userId }) { contact ->
                        val isSelected = selectedContact?.userId == contact.userId
                        Box(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isSelected) colors.accentSelected
                                        else colors.surfaceContainer,
                                    )
                                    .clickable {
                                        onSelectContact(if (isSelected) null else contact)
                                    }
                                    .padding(horizontal = spacing.sm, vertical = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LavaText(
                                    text = "${contact.displayName} (${contact.userId})",
                                    style =
                                        typography.bodySmall.copy(
                                            color =
                                                if (isSelected) colors.accentPrimary
                                                else colors.textPrimary,
                                            fontWeight =
                                                if (isSelected) FontWeight.Bold
                                                else FontWeight.Normal,
                                        ),
                                )
                                LavaText(
                                    text = contact.formattedFingerprint,
                                    style =
                                        typography.bodySmall.copy(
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
            LavaText(
                text = "User ID",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    ),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaTextField(
                value = userIdInput,
                onValueChange = onUserIdChange,
                placeholder = { LavaText("e.g. user-alice-123", style = typography.bodySmall) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Role Picker
            LavaText(
                text = "Role",
                style =
                    typography.bodySmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    ),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                listOf(AccessRole.Editor, AccessRole.Viewer, AccessRole.Owner).forEach {
                    candidateRole ->
                    val isSelected = role == candidateRole
                    Box(
                        modifier =
                            Modifier.clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isSelected) colors.accentSelected
                                    else colors.surfaceContainer,
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) colors.accentPrimary else colors.borderDefault,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable { onRoleChange(candidateRole) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        LavaText(
                            text = candidateRole.name,
                            style =
                                typography.bodySmall.copy(
                                    fontWeight =
                                        if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color =
                                        if (isSelected) colors.accentPrimary
                                        else colors.textPrimary,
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
                LavaOutlinedButton(
                    onClick = onDismiss,
                ) {
                    LavaText(
                        text = "Cancel",
                        style = typography.bodyMedium.copy(color = colors.textPrimary),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                LavaButton(
                    onClick = { onSubmit(userIdInput.trim(), role) },
                    enabled = userIdInput.isNotBlank(),
                ) {
                    LavaText(
                        text = "Grant Access",
                        style = typography.bodyMedium.copy(color = colors.textOnAccent),
                    )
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
        modifier =
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(
                enabled = !isRevoking,
            ) {
                onDismiss()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier.width(460.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, Color(0xFFEF5350).copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .clickable(enabled = false) {}
                    .padding(spacing.xl),
        ) {
            LavaText(
                text = "Revoke Collaborator Access",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFEF5350),
                    ),
            )
            Spacer(modifier = Modifier.height(2.dp))
            LavaText(
                text = "Are you sure you want to remove ${target.displayName} (${target.userId})?",
                style =
                    typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            // Forward secrecy security explanation callout
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFEF5350).copy(alpha = 0.08f))
                        .border(
                            1.dp,
                            Color(0xFFEF5350).copy(alpha = 0.2f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(spacing.md),
            ) {
                Column {
                    LavaText(
                        text = "🔒 Cryptographic Forward Secrecy",
                        style =
                            typography.bodySmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFEF5350),
                            ),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LavaText(
                        text = explanation,
                        style =
                            typography.bodySmall.copy(
                                color = colors.textSecondary,
                                fontSize = 11.sp,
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
                LavaOutlinedButton(
                    onClick = onDismiss,
                    enabled = !isRevoking,
                ) {
                    LavaText(
                        text = "Cancel",
                        style = typography.bodyMedium.copy(color = colors.textPrimary),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                LavaButton(
                    onClick = onConfirm,
                    enabled = !isRevoking,
                ) {
                    if (isRevoking) {
                        LavaProgressIndicator(
                            modifier = Modifier.size(14.dp).padding(end = 6.dp),
                        )
                        LavaText(
                            text = "Rotating Keys...",
                            style = typography.bodyMedium.copy(color = Color.White),
                        )
                    } else {
                        LavaText(
                            text = "Revoke & Rotate Keys",
                            style = typography.bodyMedium.copy(color = Color.White),
                        )
                    }
                }
            }
        }
    }
}
