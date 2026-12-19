package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.identity.DeviceRevocationResult
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.identity.PersonaAnomalyKind
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaDeviceKey
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaWrite
import us.tractat.kuilt.identity.SignatureKind
import us.tractat.kuilt.identity.SignedNext
import us.tractat.kuilt.identity.StatementHash
import us.tractat.kuilt.identity.StatementSignature
import us.tractat.kuilt.identity.endorse
import us.tractat.kuilt.identity.revoke
import us.tractat.kuilt.store.InMemoryDurableStore

val PersonaGraphReplicatorTest by testSuite {

    testSuite("User Channel PersonaGraph replication") {
        test(
            "converges endorsements and revocations across personal devices and surfaces unexpected endorsements.",
        ) {
            val ws1 = createTestCoreGraph(peerId = "peer-pg-1")
            val ws2 = createTestCoreGraph(peerId = "peer-pg-2")
            val ws3 = createTestCoreGraph(peerId = "peer-pg-3")

            try {
                // 1. Setup Device 1 persona & personal sync secret
                ws1.identityStore.getOrCreateIdentity()
                val secret = ByteArray(32) { (it + 3).toByte() }
                ws1.identityStore.setPersonalSyncSecret(secret)

                // 2. Pair Device 2 from Device 1
                val payload12 = ws2.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
                val host12 =
                    ws2.devicePairingCoordinator.startPairingHostSession(payload12, "Device Two")
                assertTrue(
                    ws1.devicePairingCoordinator.executeJoin(payload12.pairingUri, "Device Two"),
                )
                assertTrue(host12.awaitCompletion(10.seconds).isSuccess)
                host12.close()

                val p1 = checkNotNull(ws1.identityStore.getActivePersonaOrNull())
                val p2 = checkNotNull(ws2.identityStore.getActivePersonaOrNull())
                assertEquals(p1.id, p2.id)

                // Wait for Device 1 and Device 2 to connect on Personal Sync Room
                withClue("Device 1 and Device 2 connect on Personal Sync Room") {
                    until(10.seconds) {
                        ws1.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                            ws2.syncCoordinator.syncState.value.connectedPeerCount >= 1
                    }
                }

                // 3. Pair Device 3 from Device 2 (Device 1 was NOT involved in pairing Device 3)
                val payload23 = ws3.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
                val host23 =
                    ws3.devicePairingCoordinator.startPairingHostSession(payload23, "Device Three")
                assertTrue(
                    ws2.devicePairingCoordinator.executeJoin(payload23.pairingUri, "Device Three"),
                )
                assertTrue(host23.awaitCompletion(10.seconds).isSuccess)
                host23.close()

                val p3 = checkNotNull(ws3.identityStore.getActivePersonaOrNull())

                // Device 1 must automatically receive Device 3's endorsement via User Channel Tag 0x02
                withClue("Device 1 converges on Device 3 endorsement") {
                    until(10.seconds) {
                        ws1.identityStore.personaGraph.value?.isValid(p3.key.id) == true
                    }
                }

                // Device 1 flags the endorsement authored by Device 2 as UNEXPECTED_ENDORSEMENT
                withClue("Device 1 surfaces unexpected endorsement anomaly") {
                    until(10.seconds) {
                        ws1.identityStore.personaAnomalies.value.any {
                            it.kind == PersonaAnomalyKind.UNEXPECTED_ENDORSEMENT &&
                                it.deviceDidKey == p3.key.id.value &&
                                it.proposerDidKey == p2.key.id.value
                        }
                    }
                }

                // 4. Device 2 revokes Device 3 -> Device 1 converges on revocation and resolves anomaly
                val revokeResult = ws2.identityStore.revokeDeviceWithOutcome(p3.key.id.value)
                assertIs<DeviceRevocationResult.Revoked>(revokeResult)

                withClue("Device 1 converges on Device 3 revocation") {
                    until(10.seconds) {
                        val g1 = ws1.identityStore.personaGraph.value
                        g1 != null && !g1.isValid(p3.key.id) && g1.isValid(p2.key.id)
                    }
                }
            } finally {
                ws3.close()
                ws2.close()
                ws1.close()
            }
        }

        @OptIn(IdentityInternalApi::class)
        test("replicates conflicting chain fork across User Channel and persists across restart.") {
            val store1 = InMemoryDurableStore()
            val keyStore1 = InMemoryDeviceKeyStore()
            val store2 = InMemoryDurableStore()
            val keyStore2 = InMemoryDeviceKeyStore()

            val ws1 =
                createTestCoreGraph(
                    store = store1,
                    peerId = "peer-fork-1",
                    loom = InMemoryMeshLoom(PeerId("peer-fork-1")),
                    deviceKeyStore = keyStore1,
                )
            val ws2 =
                createTestCoreGraph(
                    store = store2,
                    peerId = "peer-fork-2",
                    loom = InMemoryMeshLoom(PeerId("peer-fork-2")),
                    deviceKeyStore = keyStore2,
                )

            val p2Id: us.tractat.kuilt.identity.DidKey
            try {
                ws1.identityStore.getOrCreateIdentity()
                ws1.identityStore.setPersonalSyncSecret(ByteArray(32) { (it + 5).toByte() })

                val payload12 = ws2.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
                val host12 =
                    ws2.devicePairingCoordinator.startPairingHostSession(payload12, "Device Two")
                assertTrue(
                    ws1.devicePairingCoordinator.executeJoin(payload12.pairingUri, "Device Two"),
                )
                assertTrue(host12.awaitCompletion(10.seconds).isSuccess)
                host12.close()

                val p1 = checkNotNull(ws1.identityStore.getActivePersonaOrNull())
                val p2 = checkNotNull(ws2.identityStore.getActivePersonaOrNull())
                p2Id = p2.key.id

                withClue("Device 1 and Device 2 connect on Personal Sync Room") {
                    until(10.seconds) {
                        ws1.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                            ws2.syncCoordinator.syncState.value.connectedPeerCount >= 1
                    }
                }

                // Device 2 creates a fork at seq=1 using its PersonaDeviceKey:
                // branch A endorses a new device, branch B attempts to revoke primary.
                val baseGraph = checkNotNull(ws2.identityStore.getPersonaStore().graph(p2.id))
                val rogueKey = InMemoryDeviceKeyStore().newPersonaKey()
                val forkKeyA = SyncForkingPersonaKey(p2.key)
                val forkKeyB = SyncForkingPersonaKey(p2.key)

                val branchA =
                    baseGraph.endorse(
                        by = forkKeyA,
                        key = rogueKey.id,
                        sealingKey = PersonaSealingKey(rogueKey.sealingKey.compressedPoint()),
                        rank = DeviceRank.Trusted,
                        recoveryIndex = emptyList(),
                    )
                val branchB =
                    baseGraph.revoke(
                        by = forkKeyB,
                        key = p1.key.id,
                    )
                assertIs<PersonaWrite.Written<*>>(branchA)
                assertIs<PersonaWrite.Written<*>>(branchB)

                // Merge branch A then branch B on Device 2; PersonaGraphReplicator replicates to Device 1
                ws2.identityStore.mergePersonaStatements(listOf(branchA.statement.wire))
                ws2.identityStore.mergePersonaStatements(listOf(branchB.statement.wire))

                withClue("Device 1 detects and records FORK anomaly via User Channel sync") {
                    until(10.seconds) {
                        ws1.identityStore.personaAnomalies.value.any {
                            it.kind == PersonaAnomalyKind.FORK && it.deviceDidKey == p2Id.value
                        }
                    }
                }
            } finally {
                ws2.close()
                ws1.close()
            }

            // Reopen Device 1's IdentityStore and confirm the fork anomaly persisted across restart
            val reopenedIdStore1 = LavaIdentityStore(store1, keyStore1)
            try {
                val persistedAnomalies = reopenedIdStore1.personaAnomalies.first { it.isNotEmpty() }
                assertTrue(
                    persistedAnomalies.any {
                        it.kind == PersonaAnomalyKind.FORK && it.deviceDidKey == p2Id.value
                    },
                )
            } finally {
                reopenedIdStore1.close()
            }
        }
    }
}

@OptIn(IdentityInternalApi::class)
private class SyncForkingPersonaKey(
    private val delegate: PersonaDeviceKey,
) : PersonaDeviceKey by delegate {
    private var lastSignedWire: ByteArray? = null

    override suspend fun lastSigned(): ByteArray? = lastSignedWire

    override suspend fun signNext(
        compose: suspend (seq: Long, prev: StatementHash?) -> ByteArray,
        wire: (layout: ByteArray, signature: StatementSignature) -> ByteArray,
    ): SignedNext {
        val layout = compose(1L, null)
        val signature = StatementSignature(delegate.id, SignatureKind.P256, delegate.sign(layout))
        lastSignedWire = wire(layout, signature)
        return SignedNext(layout, signature)
    }
}
