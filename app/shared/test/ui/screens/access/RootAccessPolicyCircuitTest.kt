package io.github.ptitjes.lava.access

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.access.MemberPolicyItemState
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyPresenter
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.AddMember
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.ConfirmRevokeMember
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.CopyInviteUri
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.DismissAddMemberDialog
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.DismissRevokeConfirmation
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.GrantRole
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.OpenAddMemberDialog
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.RequestRevokeMember
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.SelectContactToAdd
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.UpdateAddMemberInput
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen.Event.UpdateAddMemberRole
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val RootAccessPolicyCircuitTest by testSuite {

    testSuite("Presenter state emissions and intents") {
        test("resolves local identity reactively and manages member grants, roles, and revocation key rotation.") {
            val graph = getPlatformAppGraph()
            try {
                val accessPolicyStore = graph.accessPolicyStore
                val keyManagementService = graph.keyManagementService
                val inviteService = graph.inviteService
                val identityStore = graph.identityStore
                val contactStore = graph.contactStore
                val rootId = "vault-root"
                val screen = RootAccessPolicyScreen(rootId)

                // Bootstrap root in engine and access policy with local identity as owner
                graph.treeStore.createRoot(rootId, rootId = rootId)
                val localIdentity = identityStore.getOrCreateIdentity()
                accessPolicyStore.grantAccess(rootId, localIdentity.userId, AccessRole.Owner)

                // Pre-populate keyring with a trusted contact
                val bobContact = ContactCardState(
                    userId = "user-bob",
                    displayName = "Bob",
                    masterPublicKeyHex = "0123456789ABCDEF",
                )
                contactStore.addContact(bobContact)

                val presenter = RootAccessPolicyPresenter(
                    accessPolicyStore = accessPolicyStore,
                    keyManagementService = keyManagementService,
                    inviteService = inviteService,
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
                    val bobContactItem = addOpen.availableContacts.first { it.userId == "user-bob" }
                    addOpen.eventSink(SelectContactToAdd(bobContactItem))
                    val contactSelected = awaitItem()
                    val dialogWithContact = contactSelected.dialog as RootAccessPolicyScreen.Dialog.AddMember
                    assertEquals("user-bob", dialogWithContact.userIdInput)
                    assertEquals("user-bob", dialogWithContact.selectedContact?.userId)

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
                    addDismissed.eventSink(AddMember("user-bob", AccessRole.Editor))

                    // Consume until Bob is added
                    var withBob = awaitItem()
                    while (withBob.members.none { it.userId == "user-bob" }) {
                        withBob = awaitItem()
                    }
                    assertEquals(2, withBob.members.size)
                    val bobMember = withBob.members.first { it.userId == "user-bob" }
                    assertEquals("Bob", bobMember.displayName)
                    assertEquals(AccessRole.Editor, bobMember.role)
                    assertFalse(bobMember.isCurrentMember)

                    // In-place role assignment: grant Viewer
                    withBob.eventSink(GrantRole("user-bob", AccessRole.Viewer))
                    var bobViewer = awaitItem()
                    while (bobViewer.members.first { it.userId == "user-bob" }.role != AccessRole.Viewer) {
                        bobViewer = awaitItem()
                    }
                    assertEquals(AccessRole.Viewer, bobViewer.members.first { it.userId == "user-bob" }.role)

                    // Request revocation confirmation (opens ConfirmRevoke dialog)
                    val targetBob = bobViewer.members.first { it.userId == "user-bob" }
                    bobViewer.eventSink(RequestRevokeMember(targetBob))
                    val revokeTargeted = awaitItem()
                    val confirmRevokeDialog = revokeTargeted.dialog as RootAccessPolicyScreen.Dialog.ConfirmRevoke
                    assertEquals("user-bob", confirmRevokeDialog.target.userId)
                    assertFalse(confirmRevokeDialog.isRevoking)

                    // Dismiss revocation
                    revokeTargeted.eventSink(DismissRevokeConfirmation)
                    val revokeDismissed = awaitItem()
                    assertNull(revokeDismissed.dialog)

                    // Request revocation again and confirm
                    revokeDismissed.eventSink(RequestRevokeMember(targetBob))
                    val revokeRequestedAgain = awaitItem()
                    assertTrue(revokeRequestedAgain.dialog is RootAccessPolicyScreen.Dialog.ConfirmRevoke)

                    revokeRequestedAgain.eventSink(ConfirmRevokeMember("user-bob"))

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
                    assertEquals("user-bob", rotation.revokedUserId)
                    assertEquals(2L, postRevoke.activeEpoch)

                    // Verify Root Invite capability URI automatically refreshed across Key Epoch rotation
                    assertNotEquals(initialInviteUri, postRevoke.inviteUri)
                    assertTrue(postRevoke.inviteUri.startsWith("lava:root?id=$rootId"))

                    // Verify Bob is marked revoked or removed
                    val bobAfter = postRevoke.members.firstOrNull { it.userId == "user-bob" }
                    assertTrue(bobAfter == null || bobAfter.isRevoked)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches UI events for copy invite, add member, role change, and revocation confirmation.") {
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

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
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
        }

        test("dispatches dialog events for AddMember submission and ConfirmRevoke confirmation.") {
            val addMemberEvents = TestEventSink<RootAccessPolicyScreen.Event>()
            val addMemberState = RootAccessPolicyScreen.State(
                rootId = "shared-vault",
                dialog = RootAccessPolicyScreen.Dialog.AddMember(
                    userIdInput = "user-charlie",
                    role = AccessRole.Viewer,
                ),
                eventSink = addMemberEvents::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        RootAccessPolicyUi(state = addMemberState)
                    }
                }

                onNodeWithText("Grant Access").performClick()
                addMemberEvents.assertEvent(AddMember("user-charlie", AccessRole.Viewer))
            }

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

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        RootAccessPolicyUi(state = confirmRevokeState)
                    }
                }

                onNodeWithText("Revoke & Rotate Keys").performClick()
                confirmRevokeEvents.assertEvent(ConfirmRevokeMember("user-bob"))
            }
        }
    }
}
