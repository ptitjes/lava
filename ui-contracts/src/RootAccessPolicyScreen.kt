package io.github.ptitjes.lava.ui.contracts

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.KeyRatchetState
import io.github.ptitjes.lava.core.access.RootAccessPolicyState
import io.github.ptitjes.lava.core.foundation.RootId

public const val DEFAULT_REVOCATION_EXPLANATION: String =
    "Revoking this collaborator will generate fresh security keys for this Shared Root. " +
        "They will immediately lose access to all future edits and additions, " +
        "while historical edits already synced will remain on their device."

@CircuitSerializable(AppScope::class)
public data class RootAccessPolicyScreen(
    val rootId: String,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class GrantRole(val userId: String, val role: AccessRole) : Event

        public data object OpenAddMemberDialog : Event

        public data object DismissAddMemberDialog : Event

        public data class UpdateAddMemberInput(val userId: String) : Event

        public data class UpdateAddMemberRole(val role: AccessRole) : Event

        public data class SelectContactToAdd(val contact: ContactCardItemState?) : Event

        public data class AddMember(val userId: String, val role: AccessRole) : Event

        public data object CopyInviteUri : Event

        public data class RequestRevokeMember(val member: MemberPolicyItemState) : Event

        public data object DismissRevokeConfirmation : Event

        public data class ConfirmRevokeMember(val userId: String) : Event

        public data object DismissDialog : Event

        public data object Dismiss : Event
    }

    public sealed interface Dialog {
        public data class AddMember(
            val userIdInput: String = "",
            val role: AccessRole = AccessRole.Editor,
            val selectedContact: ContactCardItemState? = null,
        ) : Dialog

        public data class ConfirmRevoke(
            val target: MemberPolicyItemState,
            val explanation: String = DEFAULT_REVOCATION_EXPLANATION,
            val isRevoking: Boolean = false,
        ) : Dialog
    }

    public data class EpochRotationFeedback(
        val newEpoch: Long,
        val previousEpoch: Long,
        val revokedUserId: String,
        val encapsulatedMembers: List<String> = emptyList(),
    ) {
        public constructor(
            ratchet: KeyRatchetState,
        ) : this(
            newEpoch = ratchet.newEpoch,
            previousEpoch = ratchet.previousEpoch,
            revokedUserId = ratchet.revokedUserId,
            encapsulatedMembers = ratchet.encapsulatedMembers,
        )
    }

    public data class State(
        val rootId: String,
        val rootName: String = "",
        val inviteUri: String = "",
        val isInviteCopied: Boolean = false,
        val policy: RootAccessPolicyState = RootAccessPolicyState(rootId = RootId("")),
        val members: List<MemberPolicyItemState> = emptyList(),
        val availableContacts: List<ContactCardItemState> = emptyList(),
        val isOwner: Boolean = true,
        val activeEpoch: Long = 1L,
        val dialog: Dialog? = null,
        val rotationFeedback: EpochRotationFeedback? = null,
        val revocationExplanation: String = DEFAULT_REVOCATION_EXPLANATION,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState {
        public val epochRotationFeedback: EpochRotationFeedback?
            get() = rotationFeedback

        public val isAddMemberDialogOpen: Boolean
            get() = dialog is Dialog.AddMember

        public val addMemberUserIdInput: String
            get() = (dialog as? Dialog.AddMember)?.userIdInput ?: ""

        public val addMemberRole: AccessRole
            get() = (dialog as? Dialog.AddMember)?.role ?: AccessRole.Editor

        public val selectedContactToAdd: ContactCardItemState?
            get() = (dialog as? Dialog.AddMember)?.selectedContact

        public val revocationTarget: MemberPolicyItemState?
            get() = (dialog as? Dialog.ConfirmRevoke)?.target

        public val isRevoking: Boolean
            get() = (dialog as? Dialog.ConfirmRevoke)?.isRevoking ?: false

        public val lastRatchetResult: KeyRatchetState?
            get() = rotationFeedback?.let {
                KeyRatchetState(
                    it.newEpoch,
                    it.previousEpoch,
                    it.revokedUserId,
                    it.encapsulatedMembers,
                )
            }
    }
}

public data class MemberPolicyItemState(
    val userId: String,
    val displayName: String,
    val role: AccessRole,
    val formattedFingerprint: String,
    val addedAt: Long = 0L,
    val isRevoked: Boolean = false,
    val isCurrentMember: Boolean = false,
    val verifiedDeviceCount: Int = 0,
) {
    public val personaId: String
        get() = userId
}
