package io.github.ptitjes.lava.access

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.access.AgentDelegationState
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.access.KeyRatchetState
import io.github.ptitjes.lava.core.access.MemberPolicyState
import io.github.ptitjes.lava.core.access.RootAccessPolicyState
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCardState
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.ui.contracts.AgentDelegationItemState
import io.github.ptitjes.lava.ui.contracts.DelegationLifetimePreset
import io.github.ptitjes.lava.ui.contracts.MemberPolicyItemState
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.AddMember
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.ConfirmRevokeDelegation
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.ConfirmRevokeMember
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.CopyInviteUri
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.DismissAddMemberDialog
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.DismissRevokeConfirmation
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.GrantRole
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.IssueDelegation
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.OpenAddMemberDialog
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.OpenIssueDelegationDialog
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.RequestRevokeDelegation
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.RequestRevokeMember
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.SelectContactToAdd
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.SelectContactToDelegate
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.UpdateAddMemberRole
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.UpdateIssueDelegationLifetime
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen.Event.UpdateIssueDelegationScope
import io.github.ptitjes.lava.ui.identity.access.RootAccessPolicyPresenter
import io.github.ptitjes.lava.ui.identity.access.RootAccessPolicyUi
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import us.tractat.kuilt.identity.Grant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val RootAccessPolicyCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Presenter state emissions and intents") {
        test("resolves local identity reactively and manages member grants, roles, and revocation key rotation.") {
            val rootId = "vault-root"
            val screen = RootAccessPolicyScreen(rootId)
            val localIdentity = UserIdentityState(
                userId = "persona:alice",
                deviceEncryptionPublicKeyHex = "ffeeddccbbaa00998877665544332211",
            )
            val bobContact = ContactCardState(
                personaId = "persona:bob",
                compactInceptionHex = "abcd",
                displayName = "Bob",
            )

            val policyFlow = MutableStateFlow(
                RootAccessPolicyState(
                    rootId = RootId(rootId),
                    epoch = 1L,
                    members = listOf(
                        MemberPolicyState(
                            userId = localIdentity.userId,
                            role = AccessRole.Owner,
                            addedAt = 0L,
                        ),
                    ),
                ),
            )

            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
                everySuspend { getInceptionBundle() } returns null
                everySuspend { getDeviceSealAnnouncement() } returns null
            }
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns MutableStateFlow(listOf(bobContact))
            }
            val accessPolicyStore = mock<AccessPolicyStore> {
                every { observePolicy(RootId(rootId)) } returns policyFlow
                everySuspend { getRootInviteUri(RootId(rootId)) } calls {
                    "lava:root?id=$rootId&key=epoch${policyFlow.value.epoch}Key"
                }
                everySuspend { grantAccess(RootId(rootId), any(), any()) } calls { args ->
                    val userId = args.arg<String>(1)
                    val role = args.arg<AccessRole>(2)
                    val current = policyFlow.value
                    val updatedMembers = current.members.filterNot { it.userId == userId } +
                        MemberPolicyState(userId = userId, role = role, addedAt = 0L)
                    policyFlow.value = current.copy(members = updatedMembers)
                }
                everySuspend { revokeAccess(RootId(rootId), any()) } calls { args ->
                    val userId = args.arg<String>(1)
                    val current = policyFlow.value
                    val newEpoch = current.epoch + 1L
                    val updatedMembers = current.members.map {
                        if (it.userId == userId) it.copy(isRevoked = true) else it
                    }
                    policyFlow.value = current.copy(epoch = newEpoch, members = updatedMembers)
                    KeyRatchetState(
                        newEpoch = newEpoch,
                        previousEpoch = current.epoch,
                        revokedUserId = userId,
                    )
                }
            }

            val presenter = RootAccessPolicyPresenter(
                accessPolicyStore = accessPolicyStore,
                identityStore = identityStore,
                contactStore = contactStore,
                screen = screen,
            )

            presenter.test(timeout = 15.seconds) {
                    // Initial state emission
                    var initial = awaitItem()
                    while (initial.members.isEmpty() || initial.inviteUri.isBlank() || initial.availableContacts.isEmpty()) {
                        initial = awaitItem()
                    }

                    val initialInviteUri = initial.inviteUri
                    assertEquals(rootId, initial.rootId)
                    assertTrue(initial.inviteUri.startsWith("lava:root?id=$rootId"))
                    assertTrue(initial.inviteUri.contains("key="))
                    assertTrue(initial.isOwner)
                    assertEquals(1L, initial.activeEpoch)
                    assertEquals(1, initial.members.size)
                    assertEquals(localIdentity.userId, initial.members.first().userId)
                    assertTrue(initial.members.first().isCurrentMember)
                    assertEquals(AccessRole.Owner, initial.members.first().role)
                    assertFalse(initial.isInviteCopied)
                    assertNull(initial.dialog)
                    assertNull(initial.rotationFeedback)

                    // Copy invite URI
                    initial.eventSink(CopyInviteUri)
                    val inviteCopied = awaitItem()
                    assertTrue(inviteCopied.isInviteCopied)

                    // Open Add Member dialog
                    inviteCopied.eventSink(OpenAddMemberDialog)
                    val addOpen = awaitItem()
                    val addDialog = addOpen.dialog as RootAccessPolicyScreen.Dialog.AddMember
                    assertEquals("", addDialog.userIdInput)
                    assertEquals(AccessRole.Editor, addDialog.role)
                    assertNull(addDialog.selectedContact)

                    // Select contact from keyring
                    val bobContactItem = addOpen.availableContacts.first { it.personaId == "persona:bob" }
                    addOpen.eventSink(SelectContactToAdd(bobContactItem))
                    val contactSelected = awaitItem()
                    val dialogWithContact = contactSelected.dialog as RootAccessPolicyScreen.Dialog.AddMember
                    assertEquals("persona:bob", dialogWithContact.userIdInput)
                    assertEquals("persona:bob", dialogWithContact.selectedContact?.personaId)

                    // Update role assignment in dialog
                    contactSelected.eventSink(UpdateAddMemberRole(AccessRole.Viewer))
                    val roleUpdated = awaitItem()
                    val dialogWithRole = roleUpdated.dialog as RootAccessPolicyScreen.Dialog.AddMember
                    assertEquals(AccessRole.Viewer, dialogWithRole.role)

                    // Dismiss Add Member dialog
                    roleUpdated.eventSink(DismissAddMemberDialog)
                    val addDismissed = awaitItem()
                    assertNull(addDismissed.dialog)

                    // Add collaborator member (Editor)
                    addDismissed.eventSink(AddMember("persona:bob", AccessRole.Editor))

                    // Consume until Bob is added
                    var withBob = awaitItem()
                    while (withBob.members.none { it.userId == "persona:bob" }) {
                        withBob = awaitItem()
                    }
                    assertEquals(2, withBob.members.size)
                    val bobMember = withBob.members.first { it.userId == "persona:bob" }
                    assertEquals("Bob", bobMember.displayName)
                    assertEquals(AccessRole.Editor, bobMember.role)
                    assertFalse(bobMember.isCurrentMember)

                    // In-place role assignment: grant Viewer
                    withBob.eventSink(GrantRole("persona:bob", AccessRole.Viewer))
                    var bobViewer = awaitItem()
                    while (bobViewer.members.first { it.userId == "persona:bob" }.role != AccessRole.Viewer) {
                        bobViewer = awaitItem()
                    }
                    assertEquals(AccessRole.Viewer, bobViewer.members.first { it.userId == "persona:bob" }.role)

                    // Request revocation confirmation (opens ConfirmRevoke dialog)
                    val targetBob = bobViewer.members.first { it.userId == "persona:bob" }
                    bobViewer.eventSink(RequestRevokeMember(targetBob))
                    val revokeTargeted = awaitItem()
                    val confirmRevokeDialog = revokeTargeted.dialog as RootAccessPolicyScreen.Dialog.ConfirmRevoke
                    assertEquals("persona:bob", confirmRevokeDialog.target.userId)
                    assertFalse(confirmRevokeDialog.isRevoking)

                    // Dismiss revocation
                    revokeTargeted.eventSink(DismissRevokeConfirmation)
                    val revokeDismissed = awaitItem()
                    assertNull(revokeDismissed.dialog)

                    // Request revocation again and confirm
                    revokeDismissed.eventSink(RequestRevokeMember(targetBob))
                    val revokeRequestedAgain = awaitItem()
                    assertTrue(revokeRequestedAgain.dialog is RootAccessPolicyScreen.Dialog.ConfirmRevoke)

                    revokeRequestedAgain.eventSink(ConfirmRevokeMember("persona:bob"))

                    // Transition through revocation, key rotation, and automatic Root Invite URI refresh
                    var postRevoke = awaitItem()
                    while (postRevoke.dialog != null || postRevoke.rotationFeedback == null || postRevoke.inviteUri == initialInviteUri) {
                        postRevoke = awaitItem()
                    }

                    assertNull(postRevoke.dialog)
                    val rotation = postRevoke.rotationFeedback
                    assertNotNull(rotation)
                    assertEquals(2L, rotation.newEpoch)
                    assertEquals(1L, rotation.previousEpoch)
                    assertEquals("persona:bob", rotation.revokedUserId)
                    assertEquals(2L, postRevoke.activeEpoch)

                    // Verify Root Invite capability URI automatically refreshed across Key Epoch rotation
                    assertNotEquals(initialInviteUri, postRevoke.inviteUri)
                    assertTrue(postRevoke.inviteUri.startsWith("lava:root?id=$rootId"))

                    // Verify Bob is marked revoked or removed
                    val bobAfter = postRevoke.members.firstOrNull { it.userId == "persona:bob" }
                    assertTrue(bobAfter == null || bobAfter.isRevoked)

                    cancelAndIgnoreRemainingEvents()
                }
        }

        test("issues and revokes agent delegations with 24h/7d presets and enforces Viewer read-only scope ceiling.") {
            val rootId = "vault-delegation"
            val screen = RootAccessPolicyScreen(rootId)
            val localIdentity = UserIdentityState(
                userId = "persona:viewer-bob",
                deviceEncryptionPublicKeyHex = "00112233445566778899aabbccddeeff",
            )
            val agentContact = ContactCardState(
                personaId = "persona:agent-bot",
                compactInceptionHex = "beef",
                displayName = "SummarizeBot",
            )

            val policyFlow = MutableStateFlow(
                RootAccessPolicyState(
                    rootId = RootId(rootId),
                    epoch = 1L,
                    members = listOf(
                        MemberPolicyState(userId = "persona:owner", role = AccessRole.Owner, addedAt = 0L),
                        MemberPolicyState(userId = localIdentity.userId, role = AccessRole.Viewer, addedAt = 1L),
                    ),
                ),
            )

            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
                everySuspend { getInceptionBundle() } returns null
                everySuspend { getDeviceSealAnnouncement() } returns null
            }
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns MutableStateFlow(listOf(agentContact))
            }
            val accessPolicyStore = mock<AccessPolicyStore> {
                every { observePolicy(RootId(rootId)) } returns policyFlow
                everySuspend { getRootInviteUri(RootId(rootId)) } returns "lava:root?id=$rootId&key=k1"
                everySuspend { issueAgentDelegation(RootId(rootId), any(), any(), any()) } calls { args ->
                    val agentId = args.arg<String>(1)
                    val scope = args.arg<DelegatedScopeLevel>(2)
                    val lifetime = args.arg<Long>(3)
                    val rec = AgentDelegationState(
                        delegationId = "del-1",
                        issuerPersonaId = localIdentity.userId,
                        agentPersonaId = agentId,
                        scopeLevel = scope,
                        issuedAtMillis = 1_000L,
                        notAfterMillis = 1_000L + lifetime,
                        isRevoked = false,
                    )
                    policyFlow.value = policyFlow.value.copy(delegations = listOf(rec))
                    rec
                }
                everySuspend { revokeAgentDelegation(RootId(rootId), any()) } calls { args ->
                    val agentId = args.arg<String>(1)
                    val current = policyFlow.value
                    val newEpoch = current.epoch + 1L
                    policyFlow.value = current.copy(
                        epoch = newEpoch,
                        delegations = current.delegations.map {
                            if (it.agentPersonaId == agentId) it.copy(isRevoked = true) else it
                        },
                    )
                    KeyRatchetState(
                        newEpoch = newEpoch,
                        previousEpoch = current.epoch,
                        revokedUserId = agentId,
                    )
                }
            }

            val presenter = RootAccessPolicyPresenter(
                accessPolicyStore = accessPolicyStore,
                identityStore = identityStore,
                contactStore = contactStore,
                screen = screen,
            )

            presenter.test(timeout = 15.seconds) {
                var initial = awaitItem()
                while (initial.members.size < 2 || initial.availableContacts.isEmpty()) {
                    initial = awaitItem()
                }
                assertFalse(initial.isOwner)
                assertTrue(initial.canDelegateRead)
                assertFalse(initial.canDelegateEdit)

                initial.eventSink(OpenIssueDelegationDialog)
                val openState = awaitItem()
                val dialog = openState.dialog as RootAccessPolicyScreen.Dialog.IssueDelegation
                assertEquals(DelegatedScopeLevel.READ, dialog.scopeLevel)
                assertEquals(DelegationLifetimePreset.DAYS_7, dialog.lifetimePreset)

                val botContactItem = openState.availableContacts.first { it.personaId == "persona:agent-bot" }
                openState.eventSink(SelectContactToDelegate(botContactItem))
                val selectedState = awaitItem()
                val selectedDialog = selectedState.dialog as RootAccessPolicyScreen.Dialog.IssueDelegation
                assertEquals("persona:agent-bot", selectedDialog.agentPersonaIdInput)

                // Attempt to set EDIT scope as Viewer -> clamped to READ
                selectedState.eventSink(UpdateIssueDelegationScope(DelegatedScopeLevel.EDIT))
                selectedState.eventSink(UpdateIssueDelegationLifetime(DelegationLifetimePreset.HOURS_24))
                val presetUpdated = awaitItem()
                val updatedDialog = presetUpdated.dialog as RootAccessPolicyScreen.Dialog.IssueDelegation
                assertEquals(DelegatedScopeLevel.READ, updatedDialog.scopeLevel)
                assertEquals(DelegationLifetimePreset.HOURS_24, updatedDialog.lifetimePreset)

                // Even submitting IssueDelegation(EDIT, HOURS_24) clamps to READ
                presetUpdated.eventSink(
                    IssueDelegation(
                        agentPersonaId = "persona:agent-bot",
                        scopeLevel = DelegatedScopeLevel.EDIT,
                        preset = DelegationLifetimePreset.HOURS_24,
                    ),
                )
                var issuedState = awaitItem()
                while (issuedState.delegations.isEmpty() || issuedState.dialog != null) {
                    issuedState = awaitItem()
                }
                val item = issuedState.delegations.single()
                assertEquals("SummarizeBot", item.displayName)
                assertEquals(DelegatedScopeLevel.READ, item.scopeLevel)
                assertEquals(DelegationLifetimePreset.HOURS_24.durationMillis, item.notAfterMillis - item.issuedAtMillis)
                assertTrue(item.canRevoke)

                // Request and confirm revocation of the delegation -> rotates epoch
                issuedState.eventSink(RequestRevokeDelegation(item))
                val confirmOpen = awaitItem()
                assertTrue(confirmOpen.dialog is RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation)

                confirmOpen.eventSink(ConfirmRevokeDelegation("persona:agent-bot"))
                var revokedState = awaitItem()
                while (revokedState.activeEpoch < 2L || revokedState.dialog != null) {
                    revokedState = awaitItem()
                }
                assertEquals(2L, revokedState.activeEpoch)
                assertTrue(revokedState.delegations.single().isRevoked)
                assertFalse(revokedState.delegations.single().canRevoke)
                assertEquals("persona:agent-bot", revokedState.rotationFeedback?.revokedUserId)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("issues 30d and Until revoked long-lived delegations with isLongLived and non-expired Grant.NO_EXPIRY.") {
            val rootId = "vault-long-lived"
            val screen = RootAccessPolicyScreen(rootId)
            val localIdentity = UserIdentityState(
                userId = "persona:owner-alice",
                deviceEncryptionPublicKeyHex = "00112233445566778899aabbccddeeff",
            )
            val agentContact = ContactCardState(
                personaId = "persona:agent-long",
                compactInceptionHex = "cafe",
                displayName = "LongBot",
            )
            val policyFlow = MutableStateFlow(
                RootAccessPolicyState(
                    rootId = RootId(rootId),
                    epoch = 1L,
                    members = listOf(
                        MemberPolicyState(userId = localIdentity.userId, role = AccessRole.Owner, addedAt = 0L),
                    ),
                ),
            )
            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
                everySuspend { getInceptionBundle() } returns null
                everySuspend { getDeviceSealAnnouncement() } returns null
            }
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns MutableStateFlow(listOf(agentContact))
            }
            val accessPolicyStore = mock<AccessPolicyStore> {
                every { observePolicy(RootId(rootId)) } returns policyFlow
                everySuspend { getRootInviteUri(RootId(rootId)) } returns "lava:root?id=$rootId&key=k1"
                everySuspend { issueAgentDelegation(RootId(rootId), any(), any(), any()) } calls { args ->
                    val agentId = args.arg<String>(1)
                    val scope = args.arg<DelegatedScopeLevel>(2)
                    val lifetime = args.arg<Long>(3)
                    val issuedAt = kotlin.time.Clock.System.now().toEpochMilliseconds()
                    val notAfter = if (lifetime == Grant.NO_EXPIRY) Grant.NO_EXPIRY else issuedAt + lifetime
                    val rec = AgentDelegationState(
                        delegationId = "del-$lifetime",
                        issuerPersonaId = localIdentity.userId,
                        agentPersonaId = agentId,
                        scopeLevel = scope,
                        issuedAtMillis = issuedAt,
                        notAfterMillis = notAfter,
                        isRevoked = false,
                        isLongLived = true,
                    )
                    policyFlow.value = policyFlow.value.copy(delegations = policyFlow.value.delegations + rec)
                    rec
                }
            }

            val presenter = RootAccessPolicyPresenter(
                accessPolicyStore = accessPolicyStore,
                identityStore = identityStore,
                contactStore = contactStore,
                screen = screen,
            )

            presenter.test(timeout = 15.seconds) {
                var initial = awaitItem()
                while (initial.members.isEmpty() || initial.availableContacts.isEmpty()) {
                    initial = awaitItem()
                }

                initial.eventSink(
                    IssueDelegation(
                        agentPersonaId = "persona:agent-long",
                        scopeLevel = DelegatedScopeLevel.EDIT,
                        preset = DelegationLifetimePreset.DAYS_30,
                    ),
                )
                var with30d = awaitItem()
                while (with30d.delegations.isEmpty()) {
                    with30d = awaitItem()
                }
                val del30d = with30d.delegations.single()
                assertTrue(del30d.isLongLived)
                assertFalse(del30d.isExpired)
                assertEquals(DelegationLifetimePreset.DAYS_30.durationMillis, del30d.notAfterMillis - del30d.issuedAtMillis)

                with30d.eventSink(
                    IssueDelegation(
                        agentPersonaId = "persona:agent-long",
                        scopeLevel = DelegatedScopeLevel.EDIT,
                        preset = DelegationLifetimePreset.UNTIL_REVOKED,
                    ),
                )
                var withUntilRevoked = awaitItem()
                while (withUntilRevoked.delegations.size < 2) {
                    withUntilRevoked = awaitItem()
                }
                val delUntilRevoked = withUntilRevoked.delegations.last()
                assertTrue(delUntilRevoked.isLongLived)
                assertFalse(delUntilRevoked.isExpired)
                assertEquals(Grant.NO_EXPIRY, delUntilRevoked.notAfterMillis)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches UI events for copy invite, add member, role change, and revocation confirmation.") {
            val events = TestEventSink<RootAccessPolicyScreen.Event>()
            val ownerMember = MemberPolicyItemState(
                userId = "user-alice",
                displayName = "Alice",
                role = AccessRole.Owner,
                formattedFingerprint = "1122-3344-5566-7788",
                isCurrentMember = true,
            )
            val editorMember = MemberPolicyItemState(
                userId = "user-bob",
                displayName = "Bob",
                role = AccessRole.Editor,
                formattedFingerprint = "AABB-CCDD-EEFF-0011",
                isCurrentMember = false,
            )

            val state = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                rootName = "Shared Vault",
                inviteUri = "lava:root?id=shared-vault&name=SharedVault&addr=ws://127.0.0.1:8080&key=testKey",
                members = listOf(ownerMember, editorMember),
                isOwner = true,
                activeEpoch = 1L,
                eventSink = events::invoke,
            )

            
                setContent {
                    LavaTheme {
                        RootAccessPolicyUi(state = state)
                    }
                }

                // Copy invite
                onNodeWithText("Copy").performClick()
                events.assertEvent(CopyInviteUri)

                // Open add collaborator dialog
                onNodeWithText("+ Add Collaborator").performClick()
                events.assertEvents(
                    CopyInviteUri,
                    OpenAddMemberDialog,
                )

                // Role change
                onNodeWithText("Viewer").performClick()
                events.assertEvents(
                    CopyInviteUri,
                    OpenAddMemberDialog,
                    GrantRole("user-bob", AccessRole.Viewer),
                )

                // Request revoke member
                onNodeWithContentDescription("Revoke Bob").performClick()
                events.assertEvents(
                    CopyInviteUri,
                    OpenAddMemberDialog,
                    GrantRole("user-bob", AccessRole.Viewer),
                    RequestRevokeMember(editorMember),
                )
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches dialog event for AddMember submission.") {
            val addMemberEvents = TestEventSink<RootAccessPolicyScreen.Event>()
            val addMemberState = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                dialog = RootAccessPolicyScreen.Dialog.AddMember(
                    userIdInput = "user-charlie",
                    role = AccessRole.Viewer,
                ),
                eventSink = addMemberEvents::invoke,
            )

            setContent {
                LavaTheme {
                    RootAccessPolicyUi(state = addMemberState)
                }
            }

            onNodeWithText("Grant Access").performClick()
            addMemberEvents.assertEvent(AddMember("user-charlie", AccessRole.Viewer))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches dialog event for ConfirmRevoke confirmation.") {
            val confirmRevokeEvents = TestEventSink<RootAccessPolicyScreen.Event>()
            val editorMember = MemberPolicyItemState(
                userId = "user-bob",
                displayName = "Bob",
                role = AccessRole.Editor,
                formattedFingerprint = "AABB-CCDD-EEFF-0011",
                isCurrentMember = false,
            )
            val confirmRevokeState = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                dialog = RootAccessPolicyScreen.Dialog.ConfirmRevoke(
                    target = editorMember,
                ),
                eventSink = confirmRevokeEvents::invoke,
            )

            setContent {
                LavaTheme {
                    RootAccessPolicyUi(state = confirmRevokeState)
                }
            }

            onNodeWithText("Revoke & Rotate Keys").performClick()
            confirmRevokeEvents.assertEvent(ConfirmRevokeMember("user-bob"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders Agent Delegations section and dispatches IssueDelegation and ConfirmRevokeDelegation events.") {
            val events = TestEventSink<RootAccessPolicyScreen.Event>()
            val delegationItem = AgentDelegationItemState(
                delegationId = "del-1",
                agentPersonaId = "persona:agent-1",
                displayName = "ReviewBot",
                issuerPersonaId = "user-alice",
                issuerDisplayName = "You",
                scopeLevel = DelegatedScopeLevel.EDIT,
                issuedAtMillis = 0L,
                notAfterMillis = Long.MAX_VALUE / 2,
                isRevoked = false,
                isExpired = false,
                canRevoke = true,
            )
            val state = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                delegations = listOf(delegationItem),
                canDelegateRead = true,
                canDelegateEdit = true,
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    RootAccessPolicyUi(state = state)
                }
            }

            onNodeWithText("Agent Delegations (1)").assertExists()
            onNodeWithText("ReviewBot").assertExists()
            onNodeWithText("Edit").assertExists()
            onNodeWithText("+ Delegate to Agent").performClick()
            events.assertEvent(OpenIssueDelegationDialog)

            onNodeWithContentDescription("Revoke delegation ReviewBot").performClick()
            events.assertEvents(
                OpenIssueDelegationDialog,
                RequestRevokeDelegation(delegationItem),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches IssueDelegation and ConfirmRevokeDelegation dialog events and shows Viewer ceiling note.") {
            val issueEvents = TestEventSink<RootAccessPolicyScreen.Event>()
            val issueState = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                canDelegateRead = true,
                canDelegateEdit = false,
                dialog = RootAccessPolicyScreen.Dialog.IssueDelegation(
                    agentPersonaIdInput = "persona:agent-2",
                    scopeLevel = DelegatedScopeLevel.READ,
                    lifetimePreset = DelegationLifetimePreset.DAYS_7,
                ),
                eventSink = issueEvents::invoke,
            )

            setContent {
                LavaTheme {
                    RootAccessPolicyUi(state = issueState)
                }
            }

            onNodeWithText("Viewer role can only delegate Read access.").assertExists()
            onNodeWithText("24h").performClick()
            onNodeWithText("Issue Delegation").performClick()
            issueEvents.assertEvents(
                UpdateIssueDelegationLifetime(DelegationLifetimePreset.HOURS_24),
                IssueDelegation(
                    agentPersonaId = "persona:agent-2",
                    scopeLevel = DelegatedScopeLevel.READ,
                    preset = DelegationLifetimePreset.DAYS_7,
                ),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches ConfirmRevokeDelegation confirmation event.") {
            val revokeEvents = TestEventSink<RootAccessPolicyScreen.Event>()
            val target = AgentDelegationItemState(
                delegationId = "del-2",
                agentPersonaId = "persona:agent-2",
                displayName = "ReadBot",
                issuerPersonaId = "user-alice",
                issuerDisplayName = "You",
                scopeLevel = DelegatedScopeLevel.READ,
                issuedAtMillis = 0L,
                notAfterMillis = Long.MAX_VALUE / 2,
                canRevoke = true,
            )
            val revokeState = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                dialog = RootAccessPolicyScreen.Dialog.ConfirmRevokeDelegation(target = target),
                eventSink = revokeEvents::invoke,
            )

            setContent {
                LavaTheme {
                    RootAccessPolicyUi(state = revokeState)
                }
            }

            onNodeWithText("Revoke Agent Delegation").assertExists()
            onNodeWithText("Revoke & Rotate Keys").performClick()
            revokeEvents.assertEvent(ConfirmRevokeDelegation("persona:agent-2"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shows revocation sync guidance for 30d and Until revoked presets and renders Long-lived delegation badge.") {
            val events = TestEventSink<RootAccessPolicyScreen.Event>()
            val longLivedDelegation = AgentDelegationItemState(
                delegationId = "del-long",
                agentPersonaId = "persona:agent-long",
                displayName = "LongBot",
                issuerPersonaId = "user-alice",
                issuerDisplayName = "You",
                scopeLevel = DelegatedScopeLevel.EDIT,
                issuedAtMillis = 1_000L,
                notAfterMillis = Grant.NO_EXPIRY,
                isRevoked = false,
                isExpired = false,
                isLongLived = true,
                canRevoke = true,
            )
            val state = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                delegations = listOf(longLivedDelegation),
                canDelegateRead = true,
                canDelegateEdit = true,
                dialog = RootAccessPolicyScreen.Dialog.IssueDelegation(
                    agentPersonaIdInput = "persona:agent-long",
                    scopeLevel = DelegatedScopeLevel.EDIT,
                    lifetimePreset = DelegationLifetimePreset.DAYS_30,
                ),
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    RootAccessPolicyUi(state = state)
                }
            }

            onNodeWithText("Long-lived").assertExists()
            onNodeWithText("Issued by You · Until revoked").assertExists()
            onNodeWithText("Revocation sync required (>7 days)").assertExists()
            onNodeWithText("Until revoked").performClick()
            onNodeWithText("30d").assertExists()
            events.assertEvent(UpdateIssueDelegationLifetime(DelegationLifetimePreset.UNTIL_REVOKED))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders cleanly without overflow at compact phone width.") {
            val state = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                eventSink = {},
            )

            setContent {
                LavaTheme {
                    Box(modifier = Modifier.size(360.dp, 640.dp)) {
                        RootAccessPolicyUi(state = state)
                    }
                }
            }

            onNodeWithText("Share Root: shared-vault").assertExists()
            onNodeWithText("Done").assertExists()
        }
    }
}
