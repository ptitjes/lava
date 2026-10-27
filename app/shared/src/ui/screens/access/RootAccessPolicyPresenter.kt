package io.github.ptitjes.lava.ui.screens.access

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
import io.github.ptitjes.lava.ui.screens.keyring.formatFingerprint
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch
import us.tractat.kuilt.ext.access.AccessRole

@AssistedInject
public class RootAccessPolicyPresenter(
    private val accessRepository: AccessRepository,
    private val identityRepository: IdentityRepository,
    private val syncRepository: SyncRepository,
    @Assisted private val screen: RootAccessPolicyScreen,
    @Assisted private val navigator: Navigator? = null,
) : Presenter<RootAccessPolicyScreen.State> {

    public constructor(
        accessRepository: AccessRepository,
        identityRepository: IdentityRepository,
        screen: RootAccessPolicyScreen,
        navigator: Navigator? = null,
    ) : this(
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        syncRepository = (accessRepository as? LavaAccessRepository)?.engine?.let { LavaSyncRepository(it) }
            ?: io.github.ptitjes.lava.core.repository.NoOpSyncRepository,
        screen = screen,
        navigator = navigator,
    )

    @CircuitInject(RootAccessPolicyScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: RootAccessPolicyScreen,
            navigator: Navigator?,
        ): RootAccessPolicyPresenter
    }

    @Composable
    override fun present(): RootAccessPolicyScreen.State {
        val scope = rememberStableCoroutineScope()
        var isAddMemberDialogOpen by retain { mutableStateOf(false) }
        var addMemberUserIdInput by retain { mutableStateOf("") }
        var addMemberRole by retain { mutableStateOf(AccessRole.Editor) }
        var selectedContactToAdd by retain { mutableStateOf<ContactCardItemState?>(null) }
        var isInviteCopied by retain { mutableStateOf(false) }
        var revocationTarget by retain { mutableStateOf<MemberPolicyItemState?>(null) }
        var isRevoking by retain { mutableStateOf(false) }
        var lastRatchetResult by retain { mutableStateOf<KeyRatchetState?>(null) }
        var inviteUri by retain { mutableStateOf("") }

        val identityState by identityRepository.identityState.collectAsRetainedState(null)
        val currentUserId = identityState?.userId ?: "self"

        val policy by accessRepository.observePolicy(screen.rootId).collectAsRetainedState(
            RootAccessPolicyState(rootId = screen.rootId)
        )
        val contacts by identityRepository.trustedContacts.collectAsRetainedState(emptyList())

        LaunchedEffect(screen.rootId) {
            val hostedUri = syncRepository.hostSharedRoot(screen.rootId).takeIf { it.isNotBlank() }
            val uri = hostedUri
                ?: accessRepository.getRootInviteUri(screen.rootId)
                ?: "lava:root?id=${screen.rootId}&name=SharedRoot&addr=ws://127.0.0.1:8080&key=defaultKey"
            inviteUri = uri
        }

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

        return RootAccessPolicyScreen.State(
            rootId = screen.rootId,
            rootName = screen.rootId,
            inviteUri = inviteUri,
            isInviteCopied = isInviteCopied,
            policy = policy,
            members = memberItems,
            availableContacts = availableContacts,
            selectedContactToAdd = selectedContactToAdd,
            isOwner = isOwner,
            activeEpoch = policy.epoch,
            isAddMemberDialogOpen = isAddMemberDialogOpen,
            addMemberUserIdInput = addMemberUserIdInput,
            addMemberRole = addMemberRole,
            revocationTarget = revocationTarget,
            isRevoking = isRevoking,
            lastRatchetResult = lastRatchetResult,
            eventSink = { event ->
                when (event) {
                    is RootAccessPolicyScreen.Event.GrantRole -> {
                        scope.launch {
                            accessRepository.grantAccess(screen.rootId, event.userId, event.role)
                        }
                    }
                    is RootAccessPolicyScreen.Event.RevokeRole -> {
                        scope.launch {
                            accessRepository.revokeAccess(screen.rootId, event.userId)
                        }
                    }
                    is RootAccessPolicyScreen.Event.OpenAddMemberDialog -> {
                        addMemberUserIdInput = ""
                        addMemberRole = AccessRole.Editor
                        selectedContactToAdd = null
                        isAddMemberDialogOpen = true
                    }
                    is RootAccessPolicyScreen.Event.DismissAddMemberDialog -> {
                        isAddMemberDialogOpen = false
                        addMemberUserIdInput = ""
                        selectedContactToAdd = null
                    }
                    is RootAccessPolicyScreen.Event.UpdateAddMemberInput -> {
                        addMemberUserIdInput = event.userId
                    }
                    is RootAccessPolicyScreen.Event.UpdateAddMemberRole -> {
                        addMemberRole = event.role
                    }
                    is RootAccessPolicyScreen.Event.SelectContactToAdd -> {
                        selectedContactToAdd = event.contact
                        if (event.contact != null) {
                            addMemberUserIdInput = event.contact.userId
                        }
                    }
                    is RootAccessPolicyScreen.Event.AddMember -> {
                        scope.launch {
                            accessRepository.grantAccess(screen.rootId, event.userId, event.role)
                            isAddMemberDialogOpen = false
                            addMemberUserIdInput = ""
                            selectedContactToAdd = null
                        }
                    }
                    is RootAccessPolicyScreen.Event.CopyInviteUri -> {
                        isInviteCopied = true
                    }
                    is RootAccessPolicyScreen.Event.RequestRevokeMember -> {
                        revocationTarget = event.member
                    }
                    is RootAccessPolicyScreen.Event.DismissRevokeConfirmation -> {
                        revocationTarget = null
                    }
                    is RootAccessPolicyScreen.Event.ConfirmRevokeMember -> {
                        scope.launch {
                            isRevoking = true
                            try {
                                val ratchet = accessRepository.revokeAccess(screen.rootId, event.userId)
                                lastRatchetResult = ratchet
                                revocationTarget = null
                                val updatedUri = syncRepository.hostSharedRoot(screen.rootId).takeIf { it.isNotBlank() }
                                    ?: accessRepository.getRootInviteUri(screen.rootId)
                                if (updatedUri != null) {
                                    inviteUri = updatedUri
                                }
                            } finally {
                                isRevoking = false
                            }
                        }
                    }
                    is RootAccessPolicyScreen.Event.Dismiss -> {
                        navigator?.pop()
                    }
                }
            },
        )
    }
}
