package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import us.tractat.kuilt.crdt.ReplicaId

val InviteServiceTest by testSuite {
    val inviteService = LavaInviteService()

    testSuite("Root invite URI formatting and parsing") {
        test("formats and parses standard root invite URI") {
            val uri = inviteService.formatRootInviteUri(
                rootId = RootId("root-123"),
                rootName = "My Vault",
                roomKey = "secret-room-key",
            )
            assertEquals("lava:root?id=root-123&name=My%20Vault&key=secret-room-key", uri)

            val parsed = inviteService.parseRootInviteUri(uri)
            assertNotNull(parsed)
            assertEquals(RootId("root-123"), parsed.rootId)
            assertEquals("My Vault", parsed.name)
            assertEquals("secret-room-key", parsed.roomKey)
            assertNull(parsed.wsEndpoint)
            assertNull(parsed.hostPeerId)
        }

        test("formats and parses root invite with endpoint and host peer") {
            val uri = inviteService.formatRootInviteUri(
                rootId = RootId("root-456"),
                rootName = "Collab",
                roomKey = "key-abc",
                wsEndpoint = "ws://127.0.0.1:8080/ws",
                hostPeerId = ReplicaId("peer-host-1"),
            )
            val parsed = inviteService.parseRootInviteUri(uri)
            assertNotNull(parsed)
            assertEquals(RootId("root-456"), parsed.rootId)
            assertEquals("Collab", parsed.name)
            assertEquals("key-abc", parsed.roomKey)
            assertEquals("ws://127.0.0.1:8080/ws", parsed.wsEndpoint)
            assertEquals(ReplicaId("peer-host-1"), parsed.hostPeerId)
        }

        test("rejects invalid invite URI") {
            assertNull(inviteService.parseRootInviteUri("invalid:uri"))
            assertNull(inviteService.parseRootInviteUri("lava:root?name=NoId"))
        }
    }

    testSuite("Pairing payload formatting and parsing") {
        test("formats and parses pairing payload correctly") {
            val payload = PairingPayload(
                rendezvousToken = "token-xyz",
                ephemeralPublicKeyHex = "aabbccdd",
                expiresAt = 1234567890L,
                sasCode = "123-456",
                deviceFingerprint = "FP-789",
            )
            val uri = inviteService.formatPairingPayload(payload)
            assertEquals("lava:pair?token=token-xyz&key=aabbccdd&exp=1234567890&sas=123-456&fp=FP-789", uri)

            val parsed = inviteService.parsePairingPayload(uri)
            assertNotNull(parsed)
            assertEquals("token-xyz", parsed.rendezvousToken)
            assertEquals("aabbccdd", parsed.ephemeralPublicKeyHex)
            assertEquals(1234567890L, parsed.expiresAt)
            assertEquals("123-456", parsed.sasCode)
            assertEquals("FP-789", parsed.deviceFingerprint)
        }

        test("rejects invalid pairing URI") {
            assertNull(inviteService.parsePairingPayload("invalid:uri"))
            assertNull(inviteService.parsePairingPayload("lava:pair?token=onlyToken"))
        }
    }
}
