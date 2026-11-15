package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.core.repository.RootId
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val LavaRendezvousTest by testSuite {

    testSuite("Root Invite URI formatting and parsing") {
        test("encodes and parses transport-agnostic id, name, and key with backward-compatible fallback for addr and peer") {
            val uri = LavaRendezvous.formatRootInviteUri(
                rootId = RootId("root-shared-1"),
                rootName = "Team Engineering Vault",
                roomKey = "deadbeef0123456789",
            )
            assertEquals("lava:root?id=root-shared-1&name=Team%20Engineering%20Vault&key=deadbeef0123456789", uri)

            val parsed = LavaRendezvous.parseRootInviteUri(uri)
            assertNotNull(parsed)
            assertEquals(RootId("root-shared-1"), parsed.rootId)
            assertEquals("Team Engineering Vault", parsed.name)
            assertEquals("Team Engineering Vault", parsed.rootName)
            assertEquals("deadbeef0123456789", parsed.roomKey)

            // Backward-compatible fallback when addr and peer are present in legacy URIs
            val legacyUri = "lava:root?id=root-legacy&name=Legacy%20Vault&addr=ws://127.0.0.1:8080/ws&key=legacykey123&peer=peer-legacy-1"
            val parsedLegacy = LavaRendezvous.parseRootInviteUri(legacyUri)
            assertNotNull(parsedLegacy)
            assertEquals(RootId("root-legacy"), parsedLegacy.rootId)
            assertEquals("Legacy Vault", parsedLegacy.name)
            assertEquals("ws://127.0.0.1:8080/ws", parsedLegacy.wsEndpoint)
            assertEquals("legacykey123", parsedLegacy.roomKey)
            assertEquals(ReplicaId("peer-legacy-1"), parsedLegacy.hostPeerId)

            assertNull(LavaRendezvous.parseRootInviteUri("https://example.com"))
        }

        test("createExistingRendezvous creates LavaTag for transport-agnostic invites and WebSocketAdvertisement for legacy addr") {
            val invite = LavaRendezvous.parseRootInviteUri(
                LavaRendezvous.formatRootInviteUri(
                    rootId = RootId("root-ws-test"),
                    rootName = "WS Test",
                    roomKey = "room-secret-xyz",
                )
            )
            assertNotNull(invite)

            val rendezvous = LavaRendezvous.createExistingRendezvous(invite)
            val lavaTag = assertIs<LavaTag>(rendezvous.tag)
            assertEquals("lava:root:root-ws-test", lavaTag.sessionName)
            assertEquals("room-secret-xyz", lavaTag.roomKey)

            // Legacy WebSocket fallback creates WebSocketAdvertisement
            val legacyInvite = LavaRendezvous.parseRootInviteUri(
                "lava:root?id=root-legacy-ws&name=LegacyWS&addr=ws://127.0.0.1:41234/ws&key=room-secret-xyz&peer=peer-host-abc"
            )
            assertNotNull(legacyInvite)
            val legacyRendezvous = LavaRendezvous.createExistingRendezvous(legacyInvite)
            val ad = assertIs<WebSocketAdvertisement>(legacyRendezvous.tag)
            assertEquals("ws://127.0.0.1:41234/ws", ad.url)
            assertEquals(PeerId("peer-host-abc"), ad.serverPeerId)
            assertEquals("lava:root:root-legacy-ws", ad.sessionName)
            assertEquals("room-secret-xyz", ad.roomKey)
        }
    }
}
