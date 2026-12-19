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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.contracts.AgentDelegationItemState
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.DelegationLifetimePreset
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaProgressIndicator
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.time.Clock
import us.tractat.kuilt.identity.Grant

@Composable
internal fun AgentDelegationsSection(
    delegations: List<AgentDelegationItemState>,
    canDelegateRead: Boolean,
    onOpenIssueDialog: () -> Unit,
    onRequestRevoke: (AgentDelegationItemState) -> Unit,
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
            text = "Agent Delegations (${delegations.size})",
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                ),
        )
        if (canDelegateRead) {
            LavaButton(onClick = onOpenIssueDialog) {
                LavaText(
                    text = "+ Delegate to Agent",
                    style = typography.bodySmall.copy(color = colors.textOnAccent),
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(spacing.xs))
    if (delegations.isEmpty()) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceContainer)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(spacing.sm),
        ) {
            LavaText(
                text = "No agent delegations yet.",
                style = typography.bodySmall.copy(color = colors.textMuted, fontSize = 11.sp),
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().height(110.dp),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            items(delegations, key = { it.delegationId }) { delegation ->
                AgentDelegationRowItem(
                    delegation = delegation,
                    onRevoke = { onRequestRevoke(delegation) },
                )
            }
        }
    }
}

@Composable
private fun AgentDelegationRowItem(
    delegation: AgentDelegationItemState,
    onRevoke: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val scopeLabel = if (delegation.scopeLevel == DelegatedScopeLevel.EDIT) "Edit" else "Read"
    val statusText = formatDelegationStatus(delegation)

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
            Column(modifier = Modifier.weight(1f)) {
                LavaText(
                    text = delegation.displayName,
                    style =
                        typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        ),
                )
                LavaText(
                    text = "Issued by ${delegation.issuerDisplayName} · $statusText",
                    style =
                        typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            color = colors.textSecondary,
                            fontSize = 10.sp,
                        ),
                )
            }
            AgentDelegationBadges(
                scopeLabel = scopeLabel,
                isLongLived = delegation.isLongLived,
                canRevoke = delegation.canRevoke,
                displayName = delegation.displayName,
                onRevoke = onRevoke,
            )
        }
    }
}

@Composable
private fun AgentDelegationBadges(
    scopeLabel: String,
    isLongLived: Boolean,
    canRevoke: Boolean,
    displayName: String,
    onRevoke: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        if (isLongLived) {
            StatusBadge(
                text = "Long-lived",
                textColor = colors.warning,
                backgroundColor = colors.warning.copy(alpha = 0.14f),
                style = typography.labelSmall,
                cornerRadius = 4.dp,
                horizontalPadding = spacing.xs,
                verticalPadding = 2.dp,
            )
        }
        StatusBadge(
            text = scopeLabel,
            textColor = colors.accentPrimary,
            backgroundColor = colors.surfaceElevated,
            style = typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            cornerRadius = 4.dp,
            horizontalPadding = spacing.sm,
            verticalPadding = 2.dp,
        )
        if (canRevoke) {
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onRevoke)
                        .semantics { contentDescription = "Revoke delegation $displayName" }
                        .padding(4.dp),
            ) {
                TrashIcon(tint = Color(0xFFE57373), size = 16.dp)
            }
        }
    }
}

private fun formatDelegationStatus(delegation: AgentDelegationItemState): String {
    if (delegation.isRevoked) return "Revoked"
    if (delegation.isExpired) return "Expired"
    if (delegation.notAfterMillis == Grant.NO_EXPIRY) return "Until revoked"
    val nowMillis = Clock.System.now().toEpochMilliseconds()
    val remainingMillis = (delegation.notAfterMillis - nowMillis).coerceAtLeast(0L)
    val remainingHours = remainingMillis / (60L * 60L * 1000L)
    return if (remainingHours >= 24L) {
        "Expires in ${remainingHours / 24L}d"
    } else if (remainingHours >= 1L) {
        "Expires in ${remainingHours}h"
    } else {
        "Expires soon"
    }
}

@Composable
internal fun IssueDelegationDialog(
    contacts: List<ContactCardItemState>,
    selectedContact: ContactCardItemState?,
    agentPersonaIdInput: String,
    scopeLevel: DelegatedScopeLevel,
    lifetimePreset: DelegationLifetimePreset,
    canDelegateEdit: Boolean,
    isIssuing: Boolean,
    errorMessage: String?,
    onSelectContact: (ContactCardItemState?) -> Unit,
    onInputChange: (String) -> Unit,
    onScopeChange: (DelegatedScopeLevel) -> Unit,
    onLifetimeChange: (DelegationLifetimePreset) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaDialog(
        onDismissRequest = { if (!isIssuing) onDismiss() },
        title = "Delegate to Agent",
        subtitle = "Grant root-scoped Read or Edit access to an agent Persona.",
        width = 480.dp,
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

        AgentPersonaIdField(
            agentPersonaIdInput = agentPersonaIdInput,
            isIssuing = isIssuing,
            onInputChange = onInputChange,
            onSubmit = onSubmit,
        )
        Spacer(modifier = Modifier.height(spacing.md))

        DelegationScopeAndLifetimeControls(
            scopeLevel = scopeLevel,
            lifetimePreset = lifetimePreset,
            canDelegateEdit = canDelegateEdit,
            onScopeChange = onScopeChange,
            onLifetimeChange = onLifetimeChange,
        )

        if (errorMessage != null) {
            Spacer(modifier = Modifier.height(spacing.sm))
            LavaText(
                text = errorMessage,
                style = typography.bodySmall.copy(color = Color(0xFFEF5350), fontSize = 11.sp),
            )
        }

        Spacer(modifier = Modifier.height(spacing.lg))
        IssueDelegationActions(
            canSubmit = agentPersonaIdInput.isNotBlank() && !isIssuing,
            isIssuing = isIssuing,
            onDismiss = onDismiss,
            onSubmit = onSubmit,
        )
    }
}

@Composable
private fun AgentPersonaIdField(
    agentPersonaIdInput: String,
    isIssuing: Boolean,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val inputState =
        rememberSyncedTextFieldState(value = agentPersonaIdInput, onValueChange = onInputChange)

    LavaText(
        text = "Agent Persona ID",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    LavaTextField(
        state = inputState,
        placeholder = { LavaText("e.g. persona:...", style = typography.bodySmall) },
        onKeyboardAction = {
            if (agentPersonaIdInput.isNotBlank() && !isIssuing) onSubmit()
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DelegationScopeAndLifetimeControls(
    scopeLevel: DelegatedScopeLevel,
    lifetimePreset: DelegationLifetimePreset,
    canDelegateEdit: Boolean,
    onScopeChange: (DelegatedScopeLevel) -> Unit,
    onLifetimeChange: (DelegationLifetimePreset) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaText(
        text = "Scope",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    LavaSegmentedControl(
        segments =
            listOf(
                LavaSegment(value = DelegatedScopeLevel.READ, label = "Read", enabled = true),
                LavaSegment(
                    value = DelegatedScopeLevel.EDIT,
                    label = "Edit",
                    enabled = canDelegateEdit,
                ),
            ),
        selected = scopeLevel,
        onSelect = onScopeChange,
    )
    if (!canDelegateEdit) {
        Spacer(modifier = Modifier.height(4.dp))
        LavaText(
            text = "Viewer role can only delegate Read access.",
            style = typography.bodySmall.copy(color = colors.textMuted, fontSize = 10.sp),
        )
    }

    Spacer(modifier = Modifier.height(spacing.md))
    LavaText(
        text = "Lifetime",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    LavaSegmentedControl(
        segments =
            DelegationLifetimePreset.entries.map { preset ->
                LavaSegment(value = preset, label = preset.label)
            },
        selected = lifetimePreset,
        onSelect = onLifetimeChange,
    )
    if (lifetimePreset.isLongLived) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LongLivedDelegationGuidanceCallout()
    }
}

@Composable
private fun IssueDelegationActions(
    canSubmit: Boolean,
    isIssuing: Boolean,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        LavaOutlinedButton(onClick = onDismiss, enabled = !isIssuing) {
            LavaText(
                text = "Cancel",
                style = typography.bodyMedium.copy(color = colors.textPrimary),
            )
        }
        Spacer(modifier = Modifier.width(spacing.sm))
        LavaButton(onClick = onSubmit, enabled = canSubmit) {
            if (isIssuing) {
                LavaProgressIndicator(modifier = Modifier.size(14.dp).padding(end = 6.dp))
            }
            LavaText(
                text = if (isIssuing) "Delegating..." else "Issue Delegation",
                style = typography.bodyMedium.copy(color = colors.textOnAccent),
            )
        }
    }
}

@Composable
internal fun IssueDelegationDialogFromState(
    state: RootAccessPolicyScreen.State,
    dialog: RootAccessPolicyScreen.Dialog.IssueDelegation,
) {
    IssueDelegationDialog(
        contacts = state.availableContacts,
        selectedContact = dialog.selectedContact,
        agentPersonaIdInput = dialog.agentPersonaIdInput,
        scopeLevel = dialog.scopeLevel,
        lifetimePreset = dialog.lifetimePreset,
        canDelegateEdit = state.canDelegateEdit,
        isIssuing = dialog.isIssuing,
        errorMessage = dialog.errorMessage,
        onSelectContact = {
            state.eventSink(RootAccessPolicyScreen.Event.SelectContactToDelegate(it))
        },
        onInputChange = {
            state.eventSink(RootAccessPolicyScreen.Event.UpdateIssueDelegationInput(it))
        },
        onScopeChange = {
            state.eventSink(RootAccessPolicyScreen.Event.UpdateIssueDelegationScope(it))
        },
        onLifetimeChange = {
            state.eventSink(RootAccessPolicyScreen.Event.UpdateIssueDelegationLifetime(it))
        },
        onSubmit = {
            state.eventSink(
                RootAccessPolicyScreen.Event.IssueDelegation(
                    agentPersonaId = dialog.agentPersonaIdInput.trim(),
                    scopeLevel = dialog.scopeLevel,
                    preset = dialog.lifetimePreset,
                ),
            )
        },
        onDismiss = {
            state.eventSink(RootAccessPolicyScreen.Event.DismissIssueDelegationDialog)
        },
    )
}

@Composable
internal fun RevokeDelegationDialogFromState(
    state: RootAccessPolicyScreen.State,
    dialog: RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation,
) {
    RevokeDelegationConfirmationDialog(
        target = dialog.target,
        explanation = dialog.explanation,
        isRevoking = dialog.isRevoking,
        onConfirm = {
            state.eventSink(
                RootAccessPolicyScreen.Event.ConfirmRevokeDelegation(
                    dialog.target.agentPersonaId,
                ),
            )
        },
        onDismiss = {
            state.eventSink(
                RootAccessPolicyScreen.Event.DismissRevokeDelegationConfirmation,
            )
        },
    )
}

@Composable
internal fun RevokeDelegationConfirmationDialog(
    target: AgentDelegationItemState,
    explanation: String,
    isRevoking: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LavaTheme.spacing

    LavaDialog(
        onDismissRequest = { if (!isRevoking) onDismiss() },
        title = "Revoke Agent Delegation",
        subtitle =
            "Are you sure you want to revoke ${target.displayName} (${target.agentPersonaId})?",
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
