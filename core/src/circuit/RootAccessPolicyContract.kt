package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.KeyRatchetState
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
    public data class AddMember(val userId: String, val role: AccessRole) : RootAccessPolicyUiEvent
    public data class RequestRevokeMember(val member: MemberPolicyItemState) : RootAccessPolicyUiEvent
    public data object DismissRevokeConfirmation : RootAccessPolicyUiEvent
    public data class ConfirmRevokeMember(val userId: String) : RootAccessPolicyUiEvent
}

public data class RootAccessPolicyUiState(
    val rootId: String,
    val policy: RootAccessPolicyState = RootAccessPolicyState(rootId = ""),
    val members: List<MemberPolicyItemState> = emptyList(),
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
    @Assisted private val screen: RootAccessPolicyScreen,
    @Assisted private val currentUserId: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<RootAccessPolicyUiState> {

    public constructor(
        repository: AccessRepository,
        screen: RootAccessPolicyScreen,
    ) : this(repository, screen, "self", Dispatchers.Default)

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
        val revocationTargetFlow = MutableStateFlow<MemberPolicyItemState?>(null)
        val isRevokingFlow = MutableStateFlow(false)
        val lastRatchetResultFlow = MutableStateFlow<KeyRatchetState?>(null)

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
                        isAddMemberDialogOpenFlow.value = true
                    }
                    is RootAccessPolicyUiEvent.DismissAddMemberDialog -> {
                        isAddMemberDialogOpenFlow.value = false
                        addMemberUserIdFlow.value = ""
                    }
                    is RootAccessPolicyUiEvent.UpdateAddMemberInput -> {
                        addMemberUserIdFlow.value = event.userId
                    }
                    is RootAccessPolicyUiEvent.UpdateAddMemberRole -> {
                        addMemberRoleFlow.value = event.role
                    }
                    is RootAccessPolicyUiEvent.AddMember -> {
                        repository.grantAccess(screen.rootId, event.userId, event.role)
                        isAddMemberDialogOpenFlow.value = false
                        addMemberUserIdFlow.value = ""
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

        scope.launch(dispatcher) {
            combine(
                repository.observePolicy(screen.rootId),
                isAddMemberDialogOpenFlow,
                addMemberUserIdFlow,
                addMemberRoleFlow,
                revocationTargetFlow,
                isRevokingFlow,
                lastRatchetResultFlow,
            ) { values ->
                val policy = values[0] as RootAccessPolicyState
                val isAddOpen = values[1] as Boolean
                val addInput = values[2] as String
                val addRole = values[3] as AccessRole
                val revTarget = values[4] as? MemberPolicyItemState
                val revoking = values[5] as Boolean
                val ratchet = values[6] as? KeyRatchetState

                val userMember = policy.members.firstOrNull { it.userId == currentUserId }
                val isOwner = userMember?.role == AccessRole.Owner || policy.members.isEmpty()

                val memberItems = policy.members.map { member ->
                    MemberPolicyItemState(
                        userId = member.userId,
                        displayName = member.userId,
                        role = member.role,
                        formattedFingerprint = formatFingerprint(member.userId),
                        addedAt = member.addedAt,
                        isRevoked = member.isRevoked,
                        isCurrentMember = member.userId == currentUserId,
                    )
                }

                RootAccessPolicyUiState(
                    rootId = screen.rootId,
                    policy = policy,
                    members = memberItems,
                    isOwner = isOwner,
                    activeEpoch = policy.epoch,
                    isAddMemberDialogOpen = isAddOpen,
                    addMemberUserIdInput = addInput,
                    addMemberRole = addRole,
                    revocationTarget = revTarget,
                    isRevoking = revoking,
                    lastRatchetResult = ratchet,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
