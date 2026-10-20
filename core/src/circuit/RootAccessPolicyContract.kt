package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.InMemoryDurableStore

@Serializable
public data class RootAccessPolicyScreen(
    val rootId: String,
) : CircuitScreen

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

public class RootAccessPolicyPresenter @AssistedInject constructor(
    private val repository: AccessRepository,
    private val identityRepository: IdentityRepository,
    @Assisted private val screen: RootAccessPolicyScreen,
    @Assisted private val currentUserId: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<RootAccessPolicyUiState> {

    public constructor(
        repository: AccessRepository,
        screen: RootAccessPolicyScreen,
        currentUserId: String = "self",
    ) : this(repository, LavaIdentityRepository(InMemoryDurableStore()), screen, currentUserId, Dispatchers.Default)

    public constructor(
        repository: AccessRepository,
        identityRepository: IdentityRepository,
        screen: RootAccessPolicyScreen,
        currentUserId: String = "self",
    ) : this(repository, identityRepository, screen, currentUserId, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: RootAccessPolicyScreen,
            currentUserId: String,
        ): RootAccessPolicyPresenter
    }

    override fun present(scope: CoroutineScope): StateFlow<RootAccessPolicyUiState> {
        val isAddMemberDialogOpenFlow = MutableStateFlow(false)
        val addMemberUserIdFlow = MutableStateFlow("")
        val addMemberRoleFlow = MutableStateFlow(AccessRole.Editor)
        val selectedContactToAddFlow = MutableStateFlow<ContactCardItemState?>(null)
        val isInviteCopiedFlow = MutableStateFlow(false)
        val revocationTargetFlow = MutableStateFlow<MemberPolicyItemState?>(null)
        val isRevokingFlow = MutableStateFlow(false)
        val lastRatchetResultFlow = MutableStateFlow<KeyRatchetState?>(null)
        val inviteUriFlow = MutableStateFlow("")

        scope.launch(dispatcher) {
            val uri = repository.getRootInviteUri(screen.rootId) ?: "lava:root?id=${screen.rootId}&name=SharedRoot&addr=ws://127.0.0.1:8080&key=defaultKey"
            inviteUriFlow.value = uri
        }

        val eventSink: (RootAccessPolicyUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is RootAccessPolicyUiEvent.GrantRole -> {
                        repository.grantAccess(screen.rootId, event.userId, event.role)
                    }
                    is RootAccessPolicyUiEvent.RevokeRole -> {
                        repository.revokeAccess(screen.rootId, event.userId)
                    }
                    is RootAccessPolicyUiEvent.OpenAddMemberDialog -> {
                        addMemberUserIdFlow.value = ""
                        addMemberRoleFlow.value = AccessRole.Editor
                        selectedContactToAddFlow.value = null
                        isAddMemberDialogOpenFlow.value = true
                    }
                    is RootAccessPolicyUiEvent.DismissAddMemberDialog -> {
                        isAddMemberDialogOpenFlow.value = false
                        addMemberUserIdFlow.value = ""
                        selectedContactToAddFlow.value = null
                    }
                    is RootAccessPolicyUiEvent.UpdateAddMemberInput -> {
                        addMemberUserIdFlow.value = event.userId
                    }
                    is RootAccessPolicyUiEvent.UpdateAddMemberRole -> {
                        addMemberRoleFlow.value = event.role
                    }
                    is RootAccessPolicyUiEvent.SelectContactToAdd -> {
                        selectedContactToAddFlow.value = event.contact
                        if (event.contact != null) {
                            addMemberUserIdFlow.value = event.contact.userId
                        }
                    }
                    is RootAccessPolicyUiEvent.AddMember -> {
                        repository.grantAccess(screen.rootId, event.userId, event.role)
                        isAddMemberDialogOpenFlow.value = false
                        addMemberUserIdFlow.value = ""
                        selectedContactToAddFlow.value = null
                    }
                    is RootAccessPolicyUiEvent.CopyInviteUri -> {
                        isInviteCopiedFlow.value = true
                    }
                    is RootAccessPolicyUiEvent.RequestRevokeMember -> {
                        revocationTargetFlow.value = event.member
                    }
                    is RootAccessPolicyUiEvent.DismissRevokeConfirmation -> {
                        revocationTargetFlow.value = null
                    }
                    is RootAccessPolicyUiEvent.ConfirmRevokeMember -> {
                        isRevokingFlow.value = true
                        try {
                            val ratchet = repository.revokeAccess(screen.rootId, event.userId)
                            lastRatchetResultFlow.value = ratchet
                            revocationTargetFlow.value = null
                            val updatedUri = repository.getRootInviteUri(screen.rootId)
                            if (updatedUri != null) {
                                inviteUriFlow.value = updatedUri
                            }
                        } finally {
                            isRevokingFlow.value = false
                        }
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            RootAccessPolicyUiState(
                rootId = screen.rootId,
                eventSink = eventSink,
            )
        )

        data class AccessDialogTuple(
            val isAddOpen: Boolean,
            val addInput: String,
            val addRole: AccessRole,
            val selectedContact: ContactCardItemState?,
            val inviteUri: String,
            val isCopied: Boolean,
            val revTarget: MemberPolicyItemState?,
            val revoking: Boolean,
            val ratchet: KeyRatchetState?,
        )

        val dialogTupleFlow = combine(
            isAddMemberDialogOpenFlow,
            addMemberUserIdFlow,
            addMemberRoleFlow,
            selectedContactToAddFlow,
            inviteUriFlow,
            isInviteCopiedFlow,
            revocationTargetFlow,
            isRevokingFlow,
            lastRatchetResultFlow,
        ) { values ->
            AccessDialogTuple(
                isAddOpen = values[0] as Boolean,
                addInput = values[1] as String,
                addRole = values[2] as AccessRole,
                selectedContact = values[3] as? ContactCardItemState,
                inviteUri = values[4] as String,
                isCopied = values[5] as Boolean,
                revTarget = values[6] as? MemberPolicyItemState,
                revoking = values[7] as Boolean,
                ratchet = values[8] as? KeyRatchetState,
            )
        }

        scope.launch(dispatcher) {
            combine(
                repository.observePolicy(screen.rootId),
                identityRepository.trustedContacts,
                dialogTupleFlow,
            ) { policy, contacts, dialog ->
                val userMember = policy.members.firstOrNull { it.userId == currentUserId }
                val isOwner = userMember?.role == AccessRole.Owner || policy.members.isEmpty()

                val memberItems = policy.members.map { member ->
                    val matchedContact = contacts.firstOrNull { it.userId == member.userId }
                    MemberPolicyItemState(
                        userId = member.userId,
                        displayName = matchedContact?.displayName ?: member.userId,
                        role = member.role,
                        formattedFingerprint = formatFingerprint(matchedContact?.masterPublicKeyHex ?: member.userId),
                        addedAt = member.addedAt,
                        isRevoked = member.isRevoked,
                        isCurrentMember = member.userId == currentUserId,
                    )
                }

                val availableContacts = contacts.map { contact ->
                    ContactCardItemState(
                        userId = contact.userId,
                        displayName = contact.displayName,
                        masterPublicKeyHex = contact.masterPublicKeyHex,
                        encryptionPublicKeyHex = contact.encryptionPublicKeyHex,
                        rendezvousHint = contact.rendezvousHint,
                        formattedFingerprint = formatFingerprint(contact.masterPublicKeyHex),
                        verifiedAt = contact.verifiedAt,
                        isVerifiedInPerson = contact.verifiedAt > 0L,
                    )
                }

                RootAccessPolicyUiState(
                    rootId = screen.rootId,
                    rootName = screen.rootId,
                    inviteUri = dialog.inviteUri,
                    isInviteCopied = dialog.isCopied,
                    policy = policy,
                    members = memberItems,
                    availableContacts = availableContacts,
                    selectedContactToAdd = dialog.selectedContact,
                    isOwner = isOwner,
                    activeEpoch = policy.epoch,
                    isAddMemberDialogOpen = dialog.isAddOpen,
                    addMemberUserIdInput = dialog.addInput,
                    addMemberRole = dialog.addRole,
                    revocationTarget = dialog.revTarget,
                    isRevoking = dialog.revoking,
                    lastRatchetResult = dialog.ratchet,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
