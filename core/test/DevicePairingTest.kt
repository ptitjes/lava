package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.DevicePairingHoster
import io.github.ptitjes.lava.core.repository.DevicePairingJoiner
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import kotlinx.coroutines.delay
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val DevicePairingTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, message: String = "Condition was not met", condition: suspend () -> Boolean) {
        val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
        while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
            if (condition()) return
            delay(25)
        }
        assertTrue(condition(), "$message within ${timeoutMs}ms")
    }

    test("DevicePairingHoster and DevicePairingJoiner progress through their state machines and complete pairing") {
        val storeHost = InMemoryDurableStore()
        val engineHost = LavaEngine(store = storeHost, peerId = "peer-host")
        val identityRepoHost = LavaIdentityRepository(engineHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-host"))

        val storeJoiner = InMemoryDurableStore()
        val engineJoiner = LavaEngine(store = storeJoiner, peerId = "peer-joiner")
        val identityRepoJoiner = LavaIdentityRepository(engineJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-joiner"))

        // Create primary identity on Joiner (authorizing device)
        val primaryIdentity = identityRepoJoiner.getOrCreateIdentity()
        val joinerPersonalSecret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        identityRepoJoiner.setPersonalSyncSecret(joinerPersonalSecret)

        var hostPersonalSyncRoomTriggered = false
        var joinerPersonalSyncRoomTriggered = false
        var hostPairingCompletedCallback = false

        val hoster = DevicePairingHoster(
            loom = loomHost,
            identityRepository = identityRepoHost,
            onEnsurePersonalSyncRoomActive = { hostPersonalSyncRoomTriggered = true },
        )

        val joiner = DevicePairingJoiner(
            loom = loomJoiner,
            identityRepository = identityRepoJoiner,
            onEnsurePersonalSyncRoomActive = { joinerPersonalSyncRoomTriggered = true },
        )

        assertEquals(DevicePairingHoster.State.Idle, hoster.state.value)
        assertEquals(DevicePairingJoiner.State.Idle, joiner.state.value)

        try {
            // 1. Host generates pairing payload and starts hosting
            val hostPayload = identityRepoHost.generatePairingPayload(ttlSeconds = 180)
            val hostHandle = hoster.start(
                payload = hostPayload,
                onPairingCompleted = { hostPairingCompletedCallback = true },
            )

            assertIs<DevicePairingHoster.State.Advertising>(hoster.state.value)

            // 2. Joiner executes join with the pairing URI
            val joinResult = joiner.executeJoin(
                pairingUri = hostPayload.pairingUri,
                deviceName = "My Enrolled Device",
                timeout = 10.seconds,
            )

            assertTrue(joinResult, "Joiner should return true on successful pairing")

            // 3. Verify state machines reached Completed
            waitUntil(message = "Hoster state reaches Completed") {
                hoster.state.value is DevicePairingHoster.State.Completed && hostPairingCompletedCallback
            }
            assertEquals(DevicePairingHoster.State.Completed, hoster.state.value)
            assertEquals(DevicePairingJoiner.State.Completed, joiner.state.value)
            assertTrue(hostPairingCompletedCallback)
            assertTrue(hostPersonalSyncRoomTriggered)
            assertTrue(joinerPersonalSyncRoomTriggered)

            // 4. Verify identity and secret imported on Host
            val hostIdentity = identityRepoHost.identityState.value
            assertNotNull(hostIdentity)
            assertEquals(primaryIdentity.userId, hostIdentity.userId)
            assertEquals(primaryIdentity.masterPublicKeyHex, hostIdentity.masterPublicKeyHex)

            val hostSecret = identityRepoHost.getPersonalSyncSecret()
            assertTrue(joinerPersonalSecret.contentEquals(hostSecret))

            // 5. Verify device enrollment is symmetric across both Joiner and Host
            val joinerEnrolledDevices = identityRepoJoiner.enrolledDevices.value
            assertTrue(joinerEnrolledDevices.any { it.deviceName == "My Enrolled Device" && !it.isCurrentDevice })
            assertTrue(joinerEnrolledDevices.any { it.isCurrentDevice })

            val hostEnrolledDevices = identityRepoHost.enrolledDevices.value
            assertTrue(hostEnrolledDevices.any { it.deviceName == "My Enrolled Device" && it.isCurrentDevice })
            assertTrue(hostEnrolledDevices.any { !it.isCurrentDevice })

            hostHandle.close()
        } finally {
            hoster.close()
            joiner.close()
            engineHost.close()
            engineJoiner.close()
        }
    }

    test("DevicePairingJoiner fails with invalid pairing URI format") {
        val store = InMemoryDurableStore()
        val engine = LavaEngine(store = store, peerId = "peer-joiner-invalid")
        val identityRepo = LavaIdentityRepository(engine)
        val loom = InMemoryMeshLoom(PeerId("peer-joiner-invalid"))

        val joiner = DevicePairingJoiner(
            loom = loom,
            identityRepository = identityRepo,
        )

        try {
            val result = joiner.executeJoin("invalid:uri:format", "Test Device")
            assertFalse(result)
            val state = joiner.state.value
            assertIs<DevicePairingJoiner.State.Failed>(state)
            assertEquals("Invalid pairing URI format", state.message)
        } finally {
            joiner.close()
            engine.close()
        }
    }

    test("DevicePairingHoster can be cancelled and transitions to Cancelled") {
        val store = InMemoryDurableStore()
        val engine = LavaEngine(store = store, peerId = "peer-host-cancel")
        val identityRepo = LavaIdentityRepository(engine)
        val loom = InMemoryMeshLoom(PeerId("peer-host-cancel"))

        val hoster = DevicePairingHoster(
            loom = loom,
            identityRepository = identityRepo,
        )

        try {
            val payload = identityRepo.generatePairingPayload(ttlSeconds = 180)
            hoster.start(payload = payload)
            assertIs<DevicePairingHoster.State.Advertising>(hoster.state.value)

            hoster.close()
            assertEquals(DevicePairingHoster.State.Cancelled, hoster.state.value)
        } finally {
            hoster.close()
            engine.close()
        }
    }
}
