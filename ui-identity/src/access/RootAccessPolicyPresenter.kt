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
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.access.RootAccessPolicyState
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.ui.contracts.DelegationLifetimePreset
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.identity.keyring.ContactsStateProducer
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlin.time.Clock
import kotlinx.coroutines.launch

@AssistedInject
internal class RootAccessPolicyPresenter(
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
    internal fun interface Factory {
        fun create(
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
        val rootId = screen.rootId.toRootId()
        val policy by
            accessPolicyStore
                .observePolicy(rootId)
                .collectAsRetainedState(RootAccessPolicyState(rootId = rootId))

        LaunchedEffect(screen.rootId, policy.epoch) {
            inviteUri =
                accessPolicyStore.getRootInviteUri(rootId)
                    ?: "lava:root?id=${screen.rootId}&name=SharedRoot&addr=ws://127.0.0.1:8080&key=defaultKey"
        }

        val (isOwner, canDelegateRead, canDelegateEdit) = resolvePermissions(policy, currentUserId)
        val memberItems =
            remember(policy, contacts, currentUserId) {
                buildMemberItems(policy, contacts, currentUserId)
            }
        val delegationItems =
            remember(policy, contacts, currentUserId, isOwner) {
                val now = Clock.System.now().toEpochMilliseconds()
                buildDelegationItems(policy, contacts, currentUserId, isOwner, now)
            }

        return RootAccessPolicyScreen.State(
            rootId = screen.rootId,
            rootName = screen.rootId,
            inviteUri = inviteUri,
            isInviteCopied = isInviteCopied,
            policy = policy,
            members = memberItems,
            delegations = delegationItems,
            availableContacts = contacts,
            isOwner = isOwner,
            canDelegateRead = canDelegateRead,
            canDelegateEdit = canDelegateEdit,
            activeEpoch = policy.epoch,
            dialog = activeDialog,
            rotationFeedback = rotationFeedback,
            eventSink = { event ->
                handleEvent(
                    event = event,
                    scope = scope,
                    canDelegateRead = canDelegateRead,
                    canDelegateEdit = canDelegateEdit,
                    getDialog = { activeDialog },
                    setDialog = { activeDialog = it },
                    setInviteCopied = { isInviteCopied = it },
                    setRotationFeedback = { rotationFeedback = it },
                )
            },
        )
    }

    private fun handleEvent(
        event: RootAccessPolicyScreen.Event,
        scope: kotlinx.coroutines.CoroutineScope,
        canDelegateRead: Boolean,
        canDelegateEdit: Boolean,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        setInviteCopied: (Boolean) -> Unit,
        setRotationFeedback: (RootAccessPolicyScreen.EpochRotationFeedback?) -> Unit,
    ) {
        when (event) {
            is RootAccessPolicyScreen.Event.DismissAddMemberDialog,
            is RootAccessPolicyScreen.Event.DismissRevokeConfirmation,
            is RootAccessPolicyScreen.Event.DismissIssueDelegationDialog,
            is RootAccessPolicyScreen.Event.DismissRevokeDelegationConfirmation,
            is RootAccessPolicyScreen.Event.DismissDialog -> setDialog(null)
            is RootAccessPolicyScreen.Event.CopyInviteUri -> setInviteCopied(true)
            is RootAccessPolicyScreen.Event.Dismiss -> navigator?.pop()
            is RootAccessPolicyScreen.Event.GrantRole,
            is RootAccessPolicyScreen.Event.AddMember,
            is RootAccessPolicyScreen.Event.OpenAddMemberDialog,
            is RootAccessPolicyScreen.Event.UpdateAddMemberInput,
            is RootAccessPolicyScreen.Event.UpdateAddMemberRole,
            is RootAccessPolicyScreen.Event.SelectContactToAdd,
            is RootAccessPolicyScreen.Event.RequestRevokeMember,
            is RootAccessPolicyScreen.Event.ConfirmRevokeMember ->
                handleMemberEvent(event, scope, getDialog, setDialog, setRotationFeedback)
            else ->
                handleDelegationEvent(
                    event = event,
                    scope = scope,
                    canDelegateRead = canDelegateRead,
                    canDelegateEdit = canDelegateEdit,
                    getDialog = getDialog,
                    setDialog = setDialog,
                    setRotationFeedback = setRotationFeedback,
                )
        }
    }

    private fun handleMemberEvent(
        event: RootAccessPolicyScreen.Event,
        scope: kotlinx.coroutines.CoroutineScope,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        setRotationFeedback: (RootAccessPolicyScreen.EpochRotationFeedback?) -> Unit,
    ) {
        when (event) {
            is RootAccessPolicyScreen.Event.GrantRole ->
                grantAccessAndDismiss(scope, event.userId, event.role, getDialog, setDialog)
            is RootAccessPolicyScreen.Event.AddMember ->
                grantAccessAndDismiss(scope, event.userId, event.role, getDialog, setDialog)
            is RootAccessPolicyScreen.Event.OpenAddMemberDialog ->
                setDialog(RootAccessPolicyScreen.Dialog.AddMember())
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
            is RootAccessPolicyScreen.Event.RequestRevokeMember ->
                setDialog(RootAccessPolicyScreen.Dialog.ConfirmRevoke(target = event.member))
            is RootAccessPolicyScreen.Event.ConfirmRevokeMember ->
                confirmRevokeMember(scope, event.userId, getDialog, setDialog, setRotationFeedback)
            else -> Unit
        }
    }

    private fun handleDelegationEvent(
        event: RootAccessPolicyScreen.Event,
        scope: kotlinx.coroutines.CoroutineScope,
        canDelegateRead: Boolean,
        canDelegateEdit: Boolean,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        setRotationFeedback: (RootAccessPolicyScreen.EpochRotationFeedback?) -> Unit,
    ) {
        when (event) {
            is RootAccessPolicyScreen.Event.OpenIssueDelegationDialog ->
                if (canDelegateRead) {
                    setDialog(RootAccessPolicyScreen.Dialog.IssueDelegation())
                }
            is RootAccessPolicyScreen.Event.UpdateIssueDelegationInput ->
                updateIssueDelegationDialog(getDialog, setDialog) {
                    it.copy(agentPersonaIdInput = event.agentPersonaId, errorMessage = null)
                }
            is RootAccessPolicyScreen.Event.SelectContactToDelegate ->
                updateIssueDelegationDialog(getDialog, setDialog) {
                    it.copy(
                        selectedContact = event.contact,
                        agentPersonaIdInput = event.contact?.personaId ?: it.agentPersonaIdInput,
                        errorMessage = null,
                    )
                }
            is RootAccessPolicyScreen.Event.UpdateIssueDelegationScope ->
                updateIssueDelegationDialog(getDialog, setDialog) {
                    val effectiveScope = clampScope(event.scopeLevel, canDelegateEdit)
                    it.copy(scopeLevel = effectiveScope, errorMessage = null)
                }
            is RootAccessPolicyScreen.Event.UpdateIssueDelegationLifetime ->
                updateIssueDelegationDialog(getDialog, setDialog) {
                    it.copy(lifetimePreset = event.preset, errorMessage = null)
                }
            is RootAccessPolicyScreen.Event.IssueDelegation ->
                issueAgentDelegation(
                    scope = scope,
                    agentPersonaId = event.agentPersonaId,
                    requestedScope = event.scopeLevel,
                    preset = event.preset,
                    canDelegateRead = canDelegateRead,
                    canDelegateEdit = canDelegateEdit,
                    getDialog = getDialog,
                    setDialog = setDialog,
                )
            is RootAccessPolicyScreen.Event.RequestRevokeDelegation ->
                setDialog(
                    RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation(
                        target = event.delegation,
                    ),
                )
            is RootAccessPolicyScreen.Event.ConfirmRevokeDelegation ->
                confirmRevokeDelegation(
                    scope = scope,
                    agentPersonaId = event.agentPersonaId,
                    getDialog = getDialog,
                    setDialog = setDialog,
                    setRotationFeedback = setRotationFeedback,
                )
            else -> Unit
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

    private inline fun updateIssueDelegationDialog(
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        transform:
            (
                RootAccessPolicyScreen.Dialog.IssueDelegation,
            ) -> RootAccessPolicyScreen.Dialog.IssueDelegation,
    ) {
        val current = getDialog() as? RootAccessPolicyScreen.Dialog.IssueDelegation ?: return
        setDialog(transform(current))
    }

    private fun issueAgentDelegation(
        scope: kotlinx.coroutines.CoroutineScope,
        agentPersonaId: String,
        requestedScope: DelegatedScopeLevel,
        preset: DelegationLifetimePreset,
        canDelegateRead: Boolean,
        canDelegateEdit: Boolean,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
    ) {
        if (!canDelegateRead) return
        val effectiveScope =
            if (!canDelegateEdit && requestedScope == DelegatedScopeLevel.EDIT) {
                DelegatedScopeLevel.READ
            } else {
                requestedScope
            }
        val current = getDialog() as? RootAccessPolicyScreen.Dialog.IssueDelegation
        if (current != null) {
            setDialog(current.copy(isIssuing = true, errorMessage = null))
        }
        scope.launch {
            runSuspendCatching {
                accessPolicyStore.issueAgentDelegation(
                    rootId = screen.rootId.toRootId(),
                    agentPersonaId = agentPersonaId.trim(),
                    scopeLevel = effectiveScope,
                    lifetimeMillis = preset.durationMillis,
                )
            }
                .onSuccess { setDialog(null) }
                .onFailure { e ->
                    val active = getDialog() as? RootAccessPolicyScreen.Dialog.IssueDelegation
                    if (active != null) {
                        setDialog(
                            active.copy(
                                isIssuing = false,
                                errorMessage = e.message ?: "Failed to issue agent delegation",
                            ),
                        )
                    }
                }
        }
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

    private fun confirmRevokeDelegation(
        scope: kotlinx.coroutines.CoroutineScope,
        agentPersonaId: String,
        getDialog: () -> RootAccessPolicyScreen.Dialog?,
        setDialog: (RootAccessPolicyScreen.Dialog?) -> Unit,
        setRotationFeedback: (RootAccessPolicyScreen.EpochRotationFeedback?) -> Unit,
    ) {
        val current = getDialog() as? RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation
        if (current != null) {
            setDialog(current.copy(isRevoking = true))
        }
        scope.launch {
            try {
                val ratchet =
                    accessPolicyStore.revokeAgentDelegation(
                        rootId = screen.rootId.toRootId(),
                        agentPersonaId = agentPersonaId,
                    )
                if (ratchet != null) {
                    setRotationFeedback(RootAccessPolicyScreen.EpochRotationFeedback(ratchet))
                }
                setDialog(null)
            } finally {
                val active = getDialog() as? RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation
                if (active != null) {
                    setDialog(active.copy(isRevoking = false))
                }
            }
        }
    }
}
