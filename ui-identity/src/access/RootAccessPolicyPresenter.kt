package io.github.ptitjes.lava.ui.identity.access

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
import io.github.ptitjes.lava.core.access.RootAccessPolicyState
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.MemberPolicyItemState
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import io.github.ptitjes.lava.ui.identity.keyring.ContactsStateProducer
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
                buildMemberItems(policy, contacts, currentUserId)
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
                handleEvent(
                    event = event,
                    scope = scope,
                    getDialog = { activeDialog },
                    setDialog = { activeDialog = it },
                    setInviteCopied = { isInviteCopied = it },
                    setRotationFeedback = { rotationFeedback = it },
                )
            },
        )
    }

    private fun buildMemberItems(
        policy: RootAccessPolicyState,
        contacts: List<ContactCardItemState>,
        currentUserId: String,
    ): List<MemberPolicyItemState> =
        policy.members.map { member ->
            val matchedContact = contacts.firstOrNull { it.personaId == member.userId }
            MemberPolicyItemState(
                userId = member.userId,
                displayName = matchedContact?.displayName ?: member.userId,
                role = member.role,
                formattedFingerprint =
                    matchedContact?.formattedFingerprint ?: formatFingerprint(member.userId),
                addedAt = member.addedAt,
                isRevoked = member.isRevoked,
                isCurrentMember = member.userId == currentUserId,
                verifiedDeviceCount = matchedContact?.activeDeviceSealAnnouncements?.size ?: 0,
            )
        }

    private fun handleEvent(
        event: RootAccessPolicyScreen.Event,
        scope: kotlinx.coroutines.CoroutineScope,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        setInviteCopied: (Boolean) -> Unit,
        setRotationFeedback: (RootAccessPolicyScreen.EpochRotationFeedback?) -> Unit,
    ) {
        when (event) {
            is RootAccessPolicyScreen.Event.GrantRole ->
                grantAccessAndDismiss(scope, event.userId, event.role, getDialog, setDialog)
            is RootAccessPolicyScreen.Event.AddMember ->
                grantAccessAndDismiss(scope, event.userId, event.role, getDialog, setDialog)
            is RootAccessPolicyScreen.Event.OpenAddMemberDialog ->
                setDialog(RootAccessPolicyScreen.Dialog.AddMember())
            is RootAccessPolicyScreen.Event.DismissAddMemberDialog,
            is RootAccessPolicyScreen.Event.DismissRevokeConfirmation,
            is RootAccessPolicyScreen.Event.DismissDialog -> setDialog(null)
            is RootAccessPolicyScreen.Event.UpdateAddMemberInput ->
                updateAddMemberDialog(getDialog, setDialog) { it.copy(userIdInput = event.userId) }
            is RootAccessPolicyScreen.Event.UpdateAddMemberRole ->
                updateAddMemberDialog(getDialog, setDialog) { it.copy(role = event.role) }
            is RootAccessPolicyScreen.Event.SelectContactToAdd ->
                updateAddMemberDialog(getDialog, setDialog) {
                    it.copy(
                        selectedContact = event.contact,
                        userIdInput = event.contact?.personaId ?: it.userIdInput,
                    )
                }
            is RootAccessPolicyScreen.Event.CopyInviteUri -> setInviteCopied(true)
            is RootAccessPolicyScreen.Event.RequestRevokeMember ->
                setDialog(RootAccessPolicyScreen.Dialog.ConfirmRevoke(target = event.member))
            is RootAccessPolicyScreen.Event.ConfirmRevokeMember ->
                confirmRevokeMember(scope, event.userId, getDialog, setDialog, setRotationFeedback)
            is RootAccessPolicyScreen.Event.Dismiss -> navigator?.pop()
        }
    }

    private fun grantAccessAndDismiss(
        scope: kotlinx.coroutines.CoroutineScope,
        userId: String,
        role: AccessRole,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
    ) {
        scope.launch { accessPolicyStore.grantAccess(screen.rootId.toRootId(), userId, role) }
        if (getDialog() is RootAccessPolicyScreen.Dialog.AddMember) {
            setDialog(null)
        }
    }

    private inline fun updateAddMemberDialog(
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        transform:
            (RootAccessPolicyScreen.Dialog.AddMember) -> RootAccessPolicyScreen.Dialog.AddMember,
    ) {
        val current = getDialog() as? RootAccessPolicyScreen.Dialog.AddMember ?: return
        setDialog(transform(current))
    }

    private fun confirmRevokeMember(
        scope: kotlinx.coroutines.CoroutineScope,
        userId: String,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        setRotationFeedback: (RootAccessPolicyScreen.EpochRotationFeedback?) -> Unit,
    ) {
        val current = getDialog() as? RootAccessPolicyScreen.Dialog.ConfirmRevoke
        if (current != null) {
            setDialog(current.copy(isRevoking = true))
        }
        scope.launch {
            try {
                val ratchet = accessPolicyStore.revokeAccess(screen.rootId.toRootId(), userId)
                if (ratchet != null) {
                    setRotationFeedback(RootAccessPolicyScreen.EpochRotationFeedback(ratchet))
                }
                setDialog(null)
            } finally {
                val active = getDialog() as? RootAccessPolicyScreen.Dialog.ConfirmRevoke
                if (active != null) {
                    setDialog(active.copy(isRevoking = false))
                }
            }
        }
    }
}
