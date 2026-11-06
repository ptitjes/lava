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
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.CommitAuthorizationResult
import io.github.ptitjes.lava.core.access.EncryptedKeyBox
import io.github.ptitjes.lava.core.access.InviteService
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.identity.UserIdentity
import io.github.ptitjes.lava.core.identity.toState
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
import io.github.ptitjes.lava.ui.screens.keyring.formatFingerprint
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.LWWMap

@AssistedInject
public class RootAccessPolicyPresenter(
    private val accessPolicyStore: AccessPolicyStore,
    private val keyManagementService: KeyManagementService,
    private val inviteService: InviteService,
    private val identityStore: IdentityStore,
    private val contactStore: ContactStore,
    @Assisted private val screen: RootAccessPolicyScreen,
    @Assisted private val navigator: Navigator? = null,
) : Presenter<RootAccessPolicyScreen.State> {

    @CircuitInject(RootAccessPolicyScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            @Assisted screen: RootAccessPolicyScreen,
            @Assisted navigator: Navigator?,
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

        val identityState by identityStore.identityState.collectAsRetainedState(null)
        val currentUserId = identityState?.userId ?: "self"

        val policy by accessPolicyStore.observePolicy(screen.rootId).collectAsRetainedState(
            RootAccessPolicyState(rootId = screen.rootId)
        )
        val contacts by contactStore.trustedContacts.collectAsRetainedState(emptyList())

        LaunchedEffect(screen.rootId) {
            val uri = accessPolicyStore.getRootInviteUri(screen.rootId)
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
                            accessPolicyStore.grantAccess(screen.rootId, event.userId, event.role)
                        }
                    }
                    is RootAccessPolicyScreen.Event.RevokeRole -> {
                        scope.launch {
                            accessPolicyStore.revokeAccess(screen.rootId, event.userId)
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
                            accessPolicyStore.grantAccess(screen.rootId, event.userId, event.role)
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
                                val ratchet = accessPolicyStore.revokeAccess(screen.rootId, event.userId)
                                lastRatchetResult = ratchet
                                revocationTarget = null
                                val updatedUri = accessPolicyStore.getRootInviteUri(screen.rootId)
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
