package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val LavaRendezvousTest by testSuite {

    testSuite("Root Invite URI formatting and parsing") {
        test("encodes and parses peer=hostPeerId alongside id, name, addr, and key with backward-compatible fallback") {
            val uriWithPeer = LavaRendezvous.formatRootInviteUri(
                rootId = "root-shared-1",
                rootName = "Team Engineering Vault",
                wsEndpoint = "ws://127.0.0.1:54321/ws",
                roomKey = "deadbeef0123456789",
                hostPeerId = "peer-host-uuid-99",
            )

            val parsed = LavaRendezvous.parseRootInviteUri(uriWithPeer)
            assertNotNull(parsed)
            assertEquals("root-shared-1", parsed.rootId)
            assertEquals("Team Engineering Vault", parsed.name)
            assertEquals("Team Engineering Vault", parsed.rootName)
            assertEquals("ws://127.0.0.1:54321/ws", parsed.wsEndpoint)
            assertEquals("deadbeef0123456789", parsed.roomKey)
            assertEquals("peer-host-uuid-99", parsed.hostPeerId)

            // Backward-compatible fallback when peer is omitted
            val legacyUri = "lava:root?id=root-legacy&name=Legacy%20Vault&addr=ws://127.0.0.1:8080/ws&key=legacykey123"
            val parsedLegacy = LavaRendezvous.parseRootInviteUri(legacyUri)
            assertNotNull(parsedLegacy)
            assertEquals("root-legacy", parsedLegacy.rootId)
            assertEquals("Legacy Vault", parsedLegacy.name)
            assertEquals("ws://127.0.0.1:8080/ws", parsedLegacy.wsEndpoint)
            assertEquals("legacykey123", parsedLegacy.roomKey)
            assertEquals("", parsedLegacy.hostPeerId)

            assertNull(LavaRendezvous.parseRootInviteUri("https://example.com"))
        }

        test("createExistingRendezvous populates WebSocketAdvertisement with host PeerId and roomKey") {
            val invite = LavaRendezvous.parseRootInviteUri(
                LavaRendezvous.formatRootInviteUri(
                    rootId = "root-ws-test",
                    rootName = "WS Test",
                    wsEndpoint = "ws://127.0.0.1:41234/ws",
                    roomKey = "room-secret-xyz",
                    hostPeerId = "peer-host-abc",
                )
            )
            assertNotNull(invite)

            val rendezvous = LavaRendezvous.createExistingRendezvous(invite)
            val ad = assertIs<WebSocketAdvertisement>(rendezvous.tag)
            assertEquals("ws://127.0.0.1:41234/ws", ad.url)
            assertEquals(PeerId("peer-host-abc"), ad.serverPeerId)
            assertEquals("lava:root:root-ws-test", ad.sessionName)
            assertEquals("room-secret-xyz", ad.roomKey)

            // Non-WebSocket fallback creates LavaTag
            val nonWs = LavaRendezvous.createExistingRendezvous(
                rootId = "root-lan",
                wsEndpoint = "",
                roomKey = "room-secret-lan",
                hostPeerId = "peer-host-lan",
            )
            val lavaTag = assertIs<LavaTag>(nonWs.tag)
            assertEquals("lava:root:root-lan", lavaTag.sessionName)
            assertEquals("peer-host-lan", lavaTag.peerKey)
            assertEquals("room-secret-lan", lavaTag.roomKey)
        }
    }
}
