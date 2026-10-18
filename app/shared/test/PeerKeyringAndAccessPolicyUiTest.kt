package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.ContactCardItemState
import io.github.ptitjes.lava.core.circuit.MemberPolicyItemState
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiEvent
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiState
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiEvent
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiState
import io.github.ptitjes.lava.core.circuit.formatFingerprint
import io.github.ptitjes.lava.core.circuit.generateContactCardUri
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.KeyRatchetState
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import us.tractat.kuilt.ext.access.AccessRole
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val PeerKeyringAndAccessPolicyUiTest by testSuite {

    testSuite("Peer Keyring UI State & Contact Card Sharing") {
        test("constructs Peer Keyring state with verified collaborators, formatted fingerprints, and search filtering.") {
            val events = mutableListOf<PeerKeyringUiEvent>()

            val contacts = listOf(
                ContactCardItemState(
                    userId = "user-alice",
                    displayName = "Alice Wonderland",
                    masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                    formattedFingerprint = "0102-0304-0506-0708",
                    verifiedAt = 1000L,
                    isVerifiedInPerson = true,
                ),
                ContactCardItemState(
                    userId = "user-bob",
                    displayName = "Bob Builder",
                    masterPublicKeyHex = "aabbccddeeff00112233445566778899",
                    formattedFingerprint = "AABB-CCDD-EEFF-0011",
                    verifiedAt = 0L,
                    isVerifiedInPerson = false,
                ),
            )

            val state = PeerKeyringUiState(
                localUser = UserIdentityState("user-me", "fedcba9876543210"),
                localFingerprint = "FEDC-BA98-7654-3210",
                localContactCardUri = generateContactCardUri("user-me", "My Device", "fedcba9876543210"),
                contactItems = contacts,
                filteredContacts = contacts,
                eventSink = { events.add(it) },
            )

            assertEquals("FEDC-BA98-7654-3210", state.localFingerprint)
            assertEquals("lava:user?id=user-me&name=My%20Device&key=fedcba9876543210", state.localContactCardUri)
            assertEquals(2, state.filteredContacts.size)

            val alice = state.filteredContacts.first { it.userId == "user-alice" }
            assertEquals("0102-0304-0506-0708", alice.formattedFingerprint)
            assertTrue(alice.isVerifiedInPerson)

            // Open Contact Card share dialog
            state.eventSink(PeerKeyringUiEvent.OpenShareDialog)
            assertEquals(1, events.size)
            assertEquals(PeerKeyringUiEvent.OpenShareDialog, events[0])

            // Open Contact Card import dialog
            state.eventSink(PeerKeyringUiEvent.OpenImportDialog)
            assertEquals(2, events.size)
            assertEquals(PeerKeyringUiEvent.OpenImportDialog, events[1])

            // Import contact payload
            val rawUri = "lava:user?id=user-carol&name=Carol&key=1122334455667788"
            state.eventSink(PeerKeyringUiEvent.ImportContact(rawUri))
            assertEquals(3, events.size)
            assertEquals(PeerKeyringUiEvent.ImportContact(rawUri), events[2])
        }
    }

    testSuite("Shared Root Access Policy UI State & Epoch Ratchet Dialog") {
        test("constructs Root Access Policy state with roles, epoch indicator, and revocation confirmation.") {
            val events = mutableListOf<RootAccessPolicyUiEvent>()

            val members = listOf(
                MemberPolicyItemState(
                    userId = "owner-alice",
                    displayName = "Alice (Owner)",
                    role = AccessRole.Owner,
                    formattedFingerprint = "1122-3344-5566-7788",
                    isCurrentMember = true,
                ),
                MemberPolicyItemState(
                    userId = "editor-bob",
                    displayName = "Bob (Editor)",
                    role = AccessRole.Editor,
                    formattedFingerprint = "AABB-CCDD-EEFF-0011",
                    isCurrentMember = false,
                ),
            )

            val state = RootAccessPolicyUiState(
                rootId = "shared-vault",
                policy = RootAccessPolicyState(rootId = "shared-vault", epoch = 3L),
                members = members,
                isOwner = true,
                activeEpoch = 3L,
                eventSink = { events.add(it) },
            )

            assertEquals("shared-vault", state.rootId)
            assertTrue(state.isOwner)
            assertEquals(3L, state.activeEpoch)
            assertEquals(2, state.members.size)

            // Request role change
            state.eventSink(RootAccessPolicyUiEvent.GrantRole("editor-bob", AccessRole.Viewer))
            assertEquals(1, events.size)
            assertEquals(RootAccessPolicyUiEvent.GrantRole("editor-bob", AccessRole.Viewer), events[0])

            // Request revoke member dialog
            val bobMember = state.members.first { it.userId == "editor-bob" }
            state.eventSink(RootAccessPolicyUiEvent.RequestRevokeMember(bobMember))
            assertEquals(2, events.size)
            assertEquals(RootAccessPolicyUiEvent.RequestRevokeMember(bobMember), events[1])

            // Confirm revoke with forward secrecy explanation
            state.eventSink(RootAccessPolicyUiEvent.ConfirmRevokeMember("editor-bob"))
            assertEquals(3, events.size)
            assertEquals(RootAccessPolicyUiEvent.ConfirmRevokeMember("editor-bob"), events[2])
        }
    }
}
