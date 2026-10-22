package io.github.ptitjes.lava.ui.screens.access

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.access.AccessRole

@Serializable
public data class RootAccessPolicyScreen(
    val rootId: String,
) : Screen

public data class MemberPolicyItemState(
    val userId: String,
    val displayName: String,
    val role: AccessRole,
    val formattedFingerprint: String,
    val addedAt: Long = 0L,
    val isRevoked: Boolean = false,
    val isCurrentMember: Boolean = false,
)

public sealed interface RootAccessPolicyUiEvent : CircuitUiEvent {
    public data class GrantRole(val userId: String, val role: AccessRole) : RootAccessPolicyUiEvent
    public data class RevokeRole(val userId: String) : RootAccessPolicyUiEvent
    public data object OpenAddMemberDialog : RootAccessPolicyUiEvent
    public data object DismissAddMemberDialog : RootAccessPolicyUiEvent
    public data class UpdateAddMemberInput(val userId: String) : RootAccessPolicyUiEvent
    public data class UpdateAddMemberRole(val role: AccessRole) : RootAccessPolicyUiEvent
    public data class SelectContactToAdd(val contact: ContactCardItemState?) : RootAccessPolicyUiEvent
    public data class AddMember(val userId: String, val role: AccessRole) : RootAccessPolicyUiEvent
    public data object CopyInviteUri : RootAccessPolicyUiEvent
    public data class RequestRevokeMember(val member: MemberPolicyItemState) : RootAccessPolicyUiEvent
    public data object DismissRevokeConfirmation : RootAccessPolicyUiEvent
    public data class ConfirmRevokeMember(val userId: String) : RootAccessPolicyUiEvent
}

public data class RootAccessPolicyUiState(
    val rootId: String,
    val rootName: String = "",
    val inviteUri: String = "",
    val isInviteCopied: Boolean = false,
    val policy: RootAccessPolicyState = RootAccessPolicyState(rootId = ""),
    val members: List<MemberPolicyItemState> = emptyList(),
    val availableContacts: List<ContactCardItemState> = emptyList(),
    val selectedContactToAdd: ContactCardItemState? = null,
    val isOwner: Boolean = true,
    val activeEpoch: Long = 1L,
    val isAddMemberDialogOpen: Boolean = false,
    val addMemberUserIdInput: String = "",
    val addMemberRole: AccessRole = AccessRole.Editor,
    val revocationTarget: MemberPolicyItemState? = null,
    val revocationExplanation: String = "Revoking this collaborator will generate fresh security keys for this Shared Root. They will immediately lose access to all future edits and additions, while historical edits already synced will remain on their device.",
    val isRevoking: Boolean = false,
    val lastRatchetResult: KeyRatchetState? = null,
    val eventSink: (RootAccessPolicyUiEvent) -> Unit,
) : CircuitUiState
