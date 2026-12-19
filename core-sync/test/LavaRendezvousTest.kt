package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.LavaTag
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

            val pinUri = LavaRendezvous.formatRootInviteUri(
                rootId = RootId("root-tls-1"),
                rootName = "Secure Vault",
                roomKey = "tlsroomkey123",
                wsEndpoint = "wss://127.0.0.1:443/ws",
                tlsPin = "AA:BB:CC:DD",
            )
            assertEquals("lava:root?id=root-tls-1&name=Secure%20Vault&key=tlsroomkey123&addr=wss://127.0.0.1:443/ws&pin=AA:BB:CC:DD", pinUri)

            val parsedPin = LavaRendezvous.parseRootInviteUri(pinUri)
            assertNotNull(parsedPin)
            assertEquals(RootId("root-tls-1"), parsedPin.rootId)
            assertEquals("Secure Vault", parsedPin.name)
            assertEquals("wss://127.0.0.1:443/ws", parsedPin.wsEndpoint)
            assertEquals("tlsroomkey123", parsedPin.roomKey)
            assertEquals("AA:BB:CC:DD", parsedPin.tlsPin)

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

        test("formatPairingUri and parsePairingUri support tlsPin parameters") {
            val pairingUri = LavaRendezvous.formatPairingUri(
                rendezvousToken = "token-pair-123",
                publicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                expiresAt = 1234567890L,
                deviceFingerprint = "0102-0304-0506-0708",
                sasCode = "0102-0304",
                wsEndpoint = "wss://127.0.0.1:443/ws",
                tlsPin = "11:22:33:44:55:66",
            )
            assertEquals(
                "lava:pair?r=token-pair-123&k=0102030405060708090a0b0c0d0e0f10&exp=1234567890&fp=0102-0304-0506-0708&sas=0102-0304&addr=wss://127.0.0.1:443/ws&pin=11:22:33:44:55:66",
                pairingUri,
            )

            val parsedPairing = LavaRendezvous.parsePairingUri(pairingUri)
            assertNotNull(parsedPairing)
            assertEquals("token-pair-123", parsedPairing.rendezvousToken)
            assertEquals("0102030405060708090a0b0c0d0e0f10", parsedPairing.ephemeralPublicKeyHex)
            assertEquals(1234567890L, parsedPairing.expiresAt)
            assertEquals("0102-0304-0506-0708", parsedPairing.deviceFingerprint)
            assertEquals("0102-0304", parsedPairing.sasCode)
            assertEquals("11:22:33:44:55:66", parsedPairing.tlsPin)
        }

        test("round-trips base64 TLS pin values containing +, /, =, and whitespace") {
            val base64Pin = "sha256/Ab+Cd/Ef== with space"
            val rootUri = LavaRendezvous.formatRootInviteUri(
                rootId = RootId("root-b64"),
                rootName = "Base64 Vault",
                roomKey = "room-key-b64",
                wsEndpoint = "wss://127.0.0.1:443/ws",
                tlsPin = base64Pin,
            )
            assertEquals(
                "lava:root?id=root-b64&name=Base64%20Vault&key=room-key-b64&addr=wss://127.0.0.1:443/ws&pin=sha256%2FAb%2BCd%2FEf%3D%3D%20with%20space",
                rootUri,
            )
            val parsedRoot = LavaRendezvous.parseRootInviteUri(rootUri)
            assertNotNull(parsedRoot)
            assertEquals(base64Pin, parsedRoot.tlsPin)

            val pairingUri = LavaRendezvous.formatPairingUri(
                rendezvousToken = "token-b64",
                publicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                expiresAt = 1234567890L,
                wsEndpoint = "wss://127.0.0.1:443/ws",
                tlsPin = base64Pin,
            )
            val parsedPairing = LavaRendezvous.parsePairingUri(pairingUri)
            assertNotNull(parsedPairing)
            assertEquals(base64Pin, parsedPairing.tlsPin)

            val enriched = LavaRendezvous.enrichWebSocketUrl(
                url = "wss://127.0.0.1:443/ws",
                roomKey = "room-key-b64",
                sessionName = "lava:root:root-b64",
                tlsPin = base64Pin,
            )
            assertEquals(
                "wss://127.0.0.1:443/ws?room=room-key-b64&session=lava:root:root-b64&pin=sha256%2FAb%2BCd%2FEf%3D%3D%20with%20space",
                enriched,
            )
        }
    }
}
