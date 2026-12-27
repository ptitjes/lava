package io.github.ptitjes.lava.ui.identity.access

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.MemberPolicyItemState
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaProgressIndicator
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.workbench.LockIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun OwnerSharingGuidanceBanner(hasCollaborators: Boolean) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val text =
        if (hasCollaborators) {
            "Collaborators added from Peer Keyring have their verified devices sealed offline. " +
                "Share the Root Invite Link below so they can join."
        } else {
            "Step 1: Add a collaborator from your Peer Keyring first so their verified " +
                "devices receive root keys offline. Step 2: Share the Root Invite Link."
        }
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accentSelected)
                .border(1.dp, colors.accentPrimary.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(spacing.sm),
    ) {
        LavaText(
            text,
            style = typography.bodySmall.copy(color = colors.textPrimary, fontSize = 11.sp),
        )
    }
}

@Composable
internal fun AddCollaboratorDialog(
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

    val userIdState =
        rememberSyncedTextFieldState(
            value = userIdInput,
            onValueChange = onUserIdChange,
        )

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Add Collaborator",
        subtitle =
            "Pick a contact from Peer Keyring to seal root keys for their verified devices " +
                "offline, or enter a Persona ID.",
    ) {
        if (contacts.isNotEmpty()) {
            ContactPickerSection(
                contacts = contacts,
                selectedContact = selectedContact,
                onSelectContact = onSelectContact,
            )
            Spacer(modifier = Modifier.height(spacing.md))
        } else {
            EmptyKeyringGuidanceCallout()
            Spacer(modifier = Modifier.height(spacing.md))
        }

        LavaText(
            text = "Persona ID",
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaTextField(
            state = userIdState,
            placeholder = { LavaText("e.g. persona:...", style = typography.bodySmall) },
            onKeyboardAction = {
                if (userIdInput.isNotBlank()) {
                    onSubmit(userIdInput.trim(), role)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(spacing.md))

        RolePickerSection(role = role, onRoleChange = onRoleChange)

        Spacer(modifier = Modifier.height(spacing.lg))

        AddCollaboratorActions(
            canSubmit = userIdInput.isNotBlank(),
            onDismiss = onDismiss,
            onSubmit = { onSubmit(userIdInput.trim(), role) },
        )
    }
}

@Composable
internal fun EmptyKeyringGuidanceCallout() {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
                .padding(spacing.sm),
    ) {
        LavaText(
            text =
                "No contacts in Peer Keyring yet. Import your collaborator's Contact Card in " +
                    "Peer Keyring first so their verified devices receive root keys offline.",
            style = typography.bodySmall.copy(color = colors.textSecondary, fontSize = 11.sp),
        )
    }
}

@Composable
internal fun LongLivedDelegationGuidanceCallout() {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.warning.copy(alpha = 0.10f))
                .border(1.dp, colors.warning.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                .padding(spacing.sm),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            LavaText(
                text = "Revocation sync required (>7 days)",
                style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.warning,
            )
            LavaText(
                text =
                    "Long-lived delegations rely on PublishedRevocations gossip over the " +
                        "Shared Root or Hub before collaborators accept this agent (otherwise " +
                        "rejected as unrevocable).",
                style = typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
internal fun ContactPickerSection(
    contacts: List<ContactCardItemState>,
    selectedContact: ContactCardItemState?,
    onSelectContact: (ContactCardItemState?) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaText(
        text = "Pick from Peer Keyring",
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
        items(contacts, key = { it.personaId }) { contact ->
            val isSelected = selectedContact?.personaId == contact.personaId
            ContactPickerItem(
                contact = contact,
                isSelected = isSelected,
                onClick = { onSelectContact(if (isSelected) null else contact) },
            )
        }
    }
}

@Composable
private fun ContactPickerItem(
    contact: ContactCardItemState,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) colors.accentSelected else colors.surfaceContainer)
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.sm, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaText(
                text = "${contact.displayName} (${contact.personaId})",
                style =
                    typography.bodySmall.copy(
                        color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    ),
            )
            LavaText(
                text =
                    if (contact.activeDeviceSealAnnouncements.isNotEmpty()) {
                        "${contact.formattedFingerprint} (${contact.activeDeviceSealAnnouncements.size} dev)"
                    } else {
                        contact.formattedFingerprint
                    },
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

@Composable
private fun RolePickerSection(
    role: AccessRole,
    onRoleChange: (AccessRole) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaText(
        text = "Role",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    val roles = listOf(AccessRole.Editor, AccessRole.Viewer, AccessRole.Owner)
    LavaSegmentedControl(
        segments = roles.map { LavaSegment(value = it, label = it.name) },
        selected = role,
        onSelect = onRoleChange,
    )
}

@Composable
private fun AddCollaboratorActions(
    canSubmit: Boolean,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        LavaOutlinedButton(onClick = onDismiss) {
            LavaText(
                text = "Cancel",
                style = typography.bodyMedium.copy(color = colors.textPrimary),
            )
        }

        Spacer(modifier = Modifier.width(spacing.sm))

        LavaButton(
            onClick = onSubmit,
            enabled = canSubmit,
        ) {
            LavaText(
                text = "Grant Access",
                style = typography.bodyMedium.copy(color = colors.textOnAccent),
            )
        }
    }
}

@Composable
internal fun RevocationConfirmationDialog(
    target: MemberPolicyItemState,
    explanation: String,
    isRevoking: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LavaTheme.spacing

    LavaDialog(
        onDismissRequest = { if (!isRevoking) onDismiss() },
        title = "Revoke Collaborator Access",
        subtitle = "Are you sure you want to remove ${target.displayName} (${target.userId})?",
        width = 460.dp,
    ) {
        ForwardSecrecyCallout(explanation = explanation)

        Spacer(modifier = Modifier.height(spacing.lg))

        RevocationConfirmationActions(
            isRevoking = isRevoking,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun ForwardSecrecyCallout(explanation: String) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LockIcon(
                    tint = Color(0xFFEF5350),
                    size = 14.dp,
                )
                LavaText(
                    text = "Cryptographic Forward Secrecy",
                    style =
                        typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFEF5350),
                        ),
                )
            }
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
}

@Composable
internal fun RevocationConfirmationActions(
    isRevoking: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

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
