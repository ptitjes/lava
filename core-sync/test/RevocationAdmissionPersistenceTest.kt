package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore

val RevocationAdmissionPersistenceTest by testSuite {
    test("CoreGraph persists RevocationList state across SQLite reopen") {
        InMemoryMeshLoom.reset()

        val tempDb = TestDatabaseFactory.openTempFileDatabase("lava_e2e_revocation_")
        val hostKeyStore = InMemoryDeviceKeyStore()
        val joinerKeyStore = InMemoryDeviceKeyStore()
        val joinerDidKey = joinerKeyStore.deviceKey().id

        val secret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val roomKey = LavaRendezvous.derivePersonalRoomKey("alice", secret)

        val hostPeerId = "peer-a-host"
        val joinerPeerId = "peer-b-joiner"

        // 1. Initial session: Host and Joiner connect
        val hostLoom1 = InMemoryMeshLoom(PeerId(hostPeerId))
        val joinerLoom = InMemoryMeshLoom(PeerId(joinerPeerId))

        val hostDatabase1 = tempDb.database
        val hostStore1 = SqliteDurableStore(hostDatabase1)
        val hostGraph1 =
            createTestCoreGraph(
                store = hostStore1,
                database = hostDatabase1,
                peerId = hostPeerId,
                loom = hostLoom1,
                deviceKeyStore = hostKeyStore,
            )

        val joinerGraph =
            createTestCoreGraph(
                peerId = joinerPeerId,
                loom = joinerLoom,
                deviceKeyStore = joinerKeyStore,
            )

        val cutoff = kotlin.time.Clock.System.now().toEpochMilliseconds()

        try {
            hostGraph1.deviceRegistryStore.enrollDevice(
                deviceName = "Joiner",
                signingPubKeyHex = joinerDidKey.value,
                encryptionPubKeyHex = "",
            )
            val hostHandle1 = hostGraph1.networkRoomManager.openUserRoom("alice", roomKey)
            val joinerHandle = joinerGraph.networkRoomManager.openUserRoom("alice", roomKey)

            val hostCh1 = hostHandle1.muxSeam.channel(0x00)
            val joinerCh = joinerHandle.muxSeam.channel(0x00)

            var receivedByJoiner: String? = null
            val collectJob1 = launch {
                joinerCh.incoming.collect {
                    receivedByJoiner = it.toByteArray().decodeToString()
                }
            }

            until(5.seconds) {
                hostCh1.broadcast("welcome-joiner".encodeToByteArray())
                receivedByJoiner == "welcome-joiner"
            }
            collectJob1.cancel()

            // Prior to revocation, joiner has no revocation cutoff
            assertNull(hostGraph1.revocationList.notBefore(joinerDidKey))

            // 2. Revoke Joiner's DidKey in Host's RevocationList
            hostGraph1.revocationList.revoke(joinerDidKey, cutoff)
            assertEquals(cutoff, hostGraph1.revocationList.notBefore(joinerDidKey))

            // 3. Restart Host against the same database (close graph and reopen connection)
            hostGraph1.close()
        } finally {
            // Keep joiner alive for reconnect test
        }

        // Reopen Host CoreGraph with same persistent database file and key store
        val hostDatabase2 = tempDb.reopenDatabase()
        val hostLoom2 = InMemoryMeshLoom(PeerId(hostPeerId))
        val hostStore2 = SqliteDurableStore(hostDatabase2)
        val hostGraph2 =
            createTestCoreGraph(
                store = hostStore2,
                database = hostDatabase2,
                peerId = hostPeerId,
                loom = hostLoom2,
                deviceKeyStore = hostKeyStore,
            )

        try {
            // Verify RevocationList loaded from DB still contains revoked DidKey
            val persistedCutoff = hostGraph2.revocationList.notBefore(joinerDidKey)
            assertNotNull(persistedCutoff)
            assertEquals(cutoff, persistedCutoff)
        } finally {
            hostGraph2.close()
            joinerGraph.close()
            tempDb.cleanup()
        }
    }
}
