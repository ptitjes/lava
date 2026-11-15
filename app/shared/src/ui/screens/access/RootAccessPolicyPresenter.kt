package io.github.ptitjes.lava.ui.screens.access

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.ui.screens.keyring.ContactsStateProducer
import io.github.ptitjes.lava.ui.screens.keyring.formatFingerprint
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch

@AssistedInject
public class RootAccessPolicyPresenter(
    private val accessPolicyStore: AccessPolicyStore,
    private val contactsProducer: ContactsStateProducer,
    @Assisted private val screen: RootAccessPolicyScreen,
    @Assisted private val navigator: Navigator? = null,
) : Presenter<RootAccessPolicyScreen.State> {

    public constructor(
        accessPolicyStore: AccessPolicyStore,
        identityStore: IdentityStore,
        contactStore: ContactStore,
        screen: RootAccessPolicyScreen,
        navigator: Navigator? = null,
    ) : this(
        accessPolicyStore = accessPolicyStore,
        contactsProducer = ContactsStateProducer(identityStore, contactStore),
        screen = screen,
        navigator = navigator,
    )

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
        var isInviteCopied by retain { mutableStateOf(false) }
        var inviteUri by retain { mutableStateOf("") }
        var activeDialog by retain { mutableStateOf<RootAccessPolicyScreen.Dialog?>(null) }
        var rotationFeedback by retain {
            mutableStateOf<RootAccessPolicyScreen.EpochRotationFeedback?>(null)
        }

        val contactsState = contactsProducer()
        val currentUserId = contactsState.localUser?.userId ?: "self"
        val contacts = contactsState.contactItems

        val policy by
            accessPolicyStore
                .observePolicy(screen.rootId.toRootId())
                .collectAsRetainedState(
                    RootAccessPolicyState(rootId = screen.rootId.toRootId()),
                )

        LaunchedEffect(screen.rootId, policy.epoch) {
            val uri =
                accessPolicyStore.getRootInviteUri(screen.rootId.toRootId())
                    ?: "lava:root?id=${screen.rootId}&name=SharedRoot&addr=ws://127.0.0.1:8080&key=defaultKey"
            inviteUri = uri
        }

        val userMember = policy.members.firstOrNull { it.userId == currentUserId }
        val isOwner = userMember?.role == AccessRole.Owner || policy.members.isEmpty()

        val memberItems =
            remember(policy, contacts, currentUserId) {
                policy.members.map { member ->
                    val matchedContact = contacts.firstOrNull { it.userId == member.userId }
                    MemberPolicyItemState(
                        userId = member.userId,
                        displayName = matchedContact?.displayName ?: member.userId,
                        role = member.role,
                        formattedFingerprint =
                            matchedContact?.formattedFingerprint
                                ?: formatFingerprint(member.userId),
                        addedAt = member.addedAt,
                        isRevoked = member.isRevoked,
                        isCurrentMember = member.userId == currentUserId,
                    )
                }
            }

        return RootAccessPolicyScreen.State(
            rootId = screen.rootId,
            rootName = screen.rootId,
            inviteUri = inviteUri,
            isInviteCopied = isInviteCopied,
            policy = policy,
            members = memberItems,
            availableContacts = contacts,
            isOwner = isOwner,
            activeEpoch = policy.epoch,
            dialog = activeDialog,
            rotationFeedback = rotationFeedback,
            eventSink = { event ->
                when (event) {
                    is RootAccessPolicyScreen.Event.GrantRole -> {
                        scope.launch {
                            accessPolicyStore.grantAccess(
                                screen.rootId.toRootId(),
                                event.userId,
                                event.role,
                            )
                        }
                        if (activeDialog is RootAccessPolicyScreen.Dialog.AddMember) {
                            activeDialog = null
                        }
                    }
                    is RootAccessPolicyScreen.Event.AddMember -> {
                        scope.launch {
                            accessPolicyStore.grantAccess(
                                screen.rootId.toRootId(),
                                event.userId,
                                event.role,
                            )
                        }
                        if (activeDialog is RootAccessPolicyScreen.Dialog.AddMember) {
                            activeDialog = null
                        }
                    }
                    is RootAccessPolicyScreen.Event.OpenAddMemberDialog -> {
                        activeDialog = RootAccessPolicyScreen.Dialog.AddMember()
                    }
                    is RootAccessPolicyScreen.Event.DismissAddMemberDialog,
                    is RootAccessPolicyScreen.Event.DismissRevokeConfirmation,
                    is RootAccessPolicyScreen.Event.DismissDialog -> {
                        activeDialog = null
                    }
                    is RootAccessPolicyScreen.Event.UpdateAddMemberInput -> {
                        val current = activeDialog as? RootAccessPolicyScreen.Dialog.AddMember
                        if (current != null) {
                            activeDialog = current.copy(userIdInput = event.userId)
                        }
                    }
                    is RootAccessPolicyScreen.Event.UpdateAddMemberRole -> {
                        val current = activeDialog as? RootAccessPolicyScreen.Dialog.AddMember
                        if (current != null) {
                            activeDialog = current.copy(role = event.role)
                        }
                    }
                    is RootAccessPolicyScreen.Event.SelectContactToAdd -> {
                        val current = activeDialog as? RootAccessPolicyScreen.Dialog.AddMember
                        if (current != null) {
                            activeDialog =
                                current.copy(
                                    selectedContact = event.contact,
                                    userIdInput = event.contact?.userId ?: current.userIdInput,
                                )
                        }
                    }
                    is RootAccessPolicyScreen.Event.CopyInviteUri -> {
                        isInviteCopied = true
                    }
                    is RootAccessPolicyScreen.Event.RequestRevokeMember -> {
                        activeDialog =
                            RootAccessPolicyScreen.Dialog.ConfirmRevoke(target = event.member)
                    }
                    is RootAccessPolicyScreen.Event.ConfirmRevokeMember -> {
                        val current = activeDialog as? RootAccessPolicyScreen.Dialog.ConfirmRevoke
                        if (current != null) {
                            activeDialog = current.copy(isRevoking = true)
                        }
                        scope.launch {
                            try {
                                val ratchet =
                                    accessPolicyStore.revokeAccess(
                                        screen.rootId.toRootId(),
                                        event.userId,
                                    )
                                if (ratchet != null) {
                                    rotationFeedback =
                                        RootAccessPolicyScreen.EpochRotationFeedback(ratchet)
                                }
                                activeDialog = null
                            } finally {
                                val active =
                                    activeDialog as? RootAccessPolicyScreen.Dialog.ConfirmRevoke
                                if (active != null) {
                                    activeDialog = active.copy(isRevoking = false)
                                }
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
