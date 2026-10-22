package io.github.ptitjes.lava.access

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.access.MemberPolicyItemState
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyPresenter
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyUi
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyUiEvent
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyUiState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.ext.access.AccessRole
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val RootAccessPolicyCircuitTest by testSuite {

    testSuite("Circuit DI resolution") {
        test("AppGraph.circuit resolves both RootAccessPolicyPresenter and RootAccessPolicyUi.") {
            val graph = getPlatformAppGraph()
            try {
                val circuit = graph.circuit
                assertNotNull(circuit)

                val screen = RootAccessPolicyScreen("test-root")
                val presenter = circuit.presenter(screen, FakeNavigator(screen))
                assertNotNull(presenter, "Circuit must resolve RootAccessPolicyPresenter from Metro multibindings")

                val ui = circuit.ui(screen)
                assertNotNull(ui, "Circuit must resolve RootAccessPolicyUi from Metro multibindings")
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("resolves local identity reactively and manages member grants, roles, and revocation key rotation.") {
            val graph = getPlatformAppGraph()
            try {
                val accessRepo = graph.accessRepository
                val identityRepo = graph.identityRepository
                val rootId = "vault-root"
                val screen = RootAccessPolicyScreen(rootId)

                // Bootstrap root in engine and access policy with local identity as owner
                graph.engine.createRoot(rootId, rootId = rootId)
                val localIdentity = identityRepo.getOrCreateIdentity()
                accessRepo.grantAccess(rootId, localIdentity.userId, AccessRole.Owner)

                val presenter = RootAccessPolicyPresenter(
                    accessRepository = accessRepo,
                    identityRepository = identityRepo,
                    screen = screen,
                )

                presenter.test {
                    // Initial state emission
                    var initial = awaitItem()
                    while (initial.members.isEmpty() || initial.inviteUri.isBlank()) {
                        initial = awaitItem()
                    }

                    assertEquals(rootId, initial.rootId)
                    assertTrue(initial.isOwner)
                    assertEquals(1L, initial.activeEpoch)
                    assertEquals(1, initial.members.size)
                    assertEquals(localIdentity.userId, initial.members.first().userId)
                    assertTrue(initial.members.first().isCurrentMember)
                    assertEquals(AccessRole.Owner, initial.members.first().role)
                    assertFalse(initial.isInviteCopied)
                    assertFalse(initial.isAddMemberDialogOpen)
                    assertNull(initial.revocationTarget)

                    // Copy invite URI
                    initial.eventSink(RootAccessPolicyUiEvent.CopyInviteUri)
                    val inviteCopied = awaitItem()
                    assertTrue(inviteCopied.isInviteCopied)

                    // Open and dismiss Add Member dialog
                    inviteCopied.eventSink(RootAccessPolicyUiEvent.OpenAddMemberDialog)
                    val addOpen = awaitItem()
                    assertTrue(addOpen.isAddMemberDialogOpen)
                    assertEquals("", addOpen.addMemberUserIdInput)
                    assertEquals(AccessRole.Editor, addOpen.addMemberRole)

                    addOpen.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberInput("user-bob"))
                    val inputUpdated = awaitItem()
                    assertEquals("user-bob", inputUpdated.addMemberUserIdInput)

                    inputUpdated.eventSink(RootAccessPolicyUiEvent.UpdateAddMemberRole(AccessRole.Viewer))
                    val roleUpdated = awaitItem()
                    assertEquals(AccessRole.Viewer, roleUpdated.addMemberRole)

                    roleUpdated.eventSink(RootAccessPolicyUiEvent.DismissAddMemberDialog)
                    val addDismissed = awaitItem()
                    assertFalse(addDismissed.isAddMemberDialogOpen)

                    // Add collaborator member (Editor)
                    addDismissed.eventSink(RootAccessPolicyUiEvent.AddMember("user-bob", AccessRole.Editor))

                    // Consume until Bob is added
                    var withBob = awaitItem()
                    while (withBob.members.none { it.userId == "user-bob" }) {
                        withBob = awaitItem()
                    }
                    assertEquals(2, withBob.members.size)
                    val bobMember = withBob.members.first { it.userId == "user-bob" }
                    assertEquals(AccessRole.Editor, bobMember.role)
                    assertFalse(bobMember.isCurrentMember)

                    // Update role: grant Viewer
                    withBob.eventSink(RootAccessPolicyUiEvent.GrantRole("user-bob", AccessRole.Viewer))
                    var bobViewer = awaitItem()
                    while (bobViewer.members.first { it.userId == "user-bob" }.role != AccessRole.Viewer) {
                        bobViewer = awaitItem()
                    }
                    assertEquals(AccessRole.Viewer, bobViewer.members.first { it.userId == "user-bob" }.role)

                    // Request revocation confirmation
                    val targetBob = bobViewer.members.first { it.userId == "user-bob" }
                    bobViewer.eventSink(RootAccessPolicyUiEvent.RequestRevokeMember(targetBob))
                    val revokeTargeted = awaitItem()
                    assertEquals("user-bob", revokeTargeted.revocationTarget?.userId)

                    // Dismiss revocation
                    revokeTargeted.eventSink(RootAccessPolicyUiEvent.DismissRevokeConfirmation)
                    val revokeDismissed = awaitItem()
                    assertNull(revokeDismissed.revocationTarget)

                    // Request revocation again and confirm
                    revokeDismissed.eventSink(RootAccessPolicyUiEvent.RequestRevokeMember(targetBob))
                    val revokeRequestedAgain = awaitItem()

                    revokeRequestedAgain.eventSink(RootAccessPolicyUiEvent.ConfirmRevokeMember("user-bob"))

                    // Transition through revocation and key rotation
                    var postRevoke = awaitItem()
                    while (postRevoke.isRevoking || postRevoke.lastRatchetResult == null) {
                        postRevoke = awaitItem()
                    }

                    assertFalse(postRevoke.isRevoking)
                    assertNull(postRevoke.revocationTarget)
                    val ratchet = postRevoke.lastRatchetResult
                    assertNotNull(ratchet)
                    assertEquals(2L, ratchet.newEpoch)
                    assertEquals(2L, postRevoke.activeEpoch)

                    // Verify Bob is marked revoked or removed
                    val bobAfter = postRevoke.members.firstOrNull { it.userId == "user-bob" }
                    assertTrue(bobAfter == null || bobAfter.isRevoked)
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches UI events for copy invite, add member, role change, and revocation confirmation.") {
            val events = TestEventSink<RootAccessPolicyUiEvent>()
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

            val state = RootAccessPolicyUiState(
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
                onNodeWithTag("btn_copy_root_invite").performClick()
                events.assertEvent(RootAccessPolicyUiEvent.CopyInviteUri)

                // Open add collaborator dialog
                onNodeWithTag("btn_open_add_member_dialog").performClick()
                events.assertEvents(
                    RootAccessPolicyUiEvent.CopyInviteUri,
                    RootAccessPolicyUiEvent.OpenAddMemberDialog,
                )

                // Role change
                onNodeWithTag("btn_role_Viewer_user-bob").performClick()
                events.assertEvents(
                    RootAccessPolicyUiEvent.CopyInviteUri,
                    RootAccessPolicyUiEvent.OpenAddMemberDialog,
                    RootAccessPolicyUiEvent.GrantRole("user-bob", AccessRole.Viewer),
                )

                // Request revoke member
                onNodeWithTag("btn_revoke_member_user-bob").performClick()
                events.assertEvents(
                    RootAccessPolicyUiEvent.CopyInviteUri,
                    RootAccessPolicyUiEvent.OpenAddMemberDialog,
                    RootAccessPolicyUiEvent.GrantRole("user-bob", AccessRole.Viewer),
                    RootAccessPolicyUiEvent.RequestRevokeMember(editorMember),
                )
            }
        }
    }
}
