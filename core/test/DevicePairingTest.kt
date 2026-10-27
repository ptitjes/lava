package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.DevicePairingHoster
import io.github.ptitjes.lava.core.repository.DevicePairingJoiner
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import kotlinx.coroutines.delay
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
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

        assertEquals(DevicePairingState.Idle, hoster.state.value)
        assertEquals(DevicePairingState.Idle, joiner.state.value)

        try {
            // 1. Host generates pairing payload and starts hosting
            val hostPayload = identityRepoHost.generatePairingPayload(ttlSeconds = 180)
            val hostHandle = hoster.start(
                payload = hostPayload,
                onPairingCompleted = { hostPairingCompletedCallback = true },
            )

            assertIs<DevicePairingState.Advertising>(hoster.state.value)

            // 2. Joiner executes join with the pairing URI
            val joinResult = joiner.executeJoin(
                pairingUri = hostPayload.pairingUri,
                deviceName = "My Enrolled Device",
                timeout = 10.seconds,
            )

            assertTrue(joinResult, "Joiner should return true on successful pairing")

            // 3. Verify state machines reached Completed
            waitUntil(message = "Hoster state reaches Completed") {
                hoster.state.value is DevicePairingState.Completed && hostPairingCompletedCallback
            }
            assertEquals(DevicePairingState.Completed, hoster.state.value)
            assertEquals(DevicePairingState.Completed, joiner.state.value)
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
            assertIs<DevicePairingState.Failed>(state)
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
            assertIs<DevicePairingState.Advertising>(hoster.state.value)

            hoster.close()
            assertEquals(DevicePairingState.Cancelled, hoster.state.value)
        } finally {
            hoster.close()
            engine.close()
        }
    }

    test("Deep DevicePairingSession advertises local name and completes with SAS confirmation") {
        val storeHost = InMemoryDurableStore()
        val engineHost = LavaEngine(store = storeHost, peerId = "peer-deep-host")
        val identityRepoHost = LavaIdentityRepository(engineHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-deep-host"))

        val storeJoiner = InMemoryDurableStore()
        val engineJoiner = LavaEngine(store = storeJoiner, peerId = "peer-deep-joiner")
        val identityRepoJoiner = LavaIdentityRepository(engineJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-deep-joiner"))

        // Set custom name on enrolling host
        identityRepoHost.getOrCreateIdentity()
        identityRepoHost.updateCurrentDeviceName("Alice iPad Pro")

        // Set primary identity on joiner
        identityRepoJoiner.getOrCreateIdentity()
        identityRepoJoiner.setPersonalSyncSecret(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))

        val hoster = DevicePairingHoster(loom = loomHost, identityRepository = identityRepoHost)
        val joiner = DevicePairingJoiner(loom = loomJoiner, identityRepository = identityRepoJoiner)

        try {
            val hostPayload = identityRepoHost.generatePairingPayload(ttlSeconds = 180)
            val hostSession = hoster.startHosting(hostPayload)
            val joinSession = joiner.startJoining(hostPayload)

            // Joiner should reach WaitingForConfirmation with advertised name
            waitUntil(message = "Joiner reaches WaitingForConfirmation") {
                joinSession.state.value is DevicePairingState.WaitingForConfirmation
            }
            val confirmState = joinSession.state.value as DevicePairingState.WaitingForConfirmation
            assertEquals("Alice iPad Pro", confirmState.deviceName)
            assertEquals(hostPayload.sasCode, confirmState.sasCode)
            assertEquals(hostPayload.deviceFingerprint, confirmState.deviceFingerprint)

            // Primary user confirms delegation
            joinSession.confirmDelegation()

            // Both sessions await completion
            val hostResult = hostSession.awaitCompletion(10.seconds)
            val joinResult = joinSession.awaitCompletion(10.seconds)

            assertTrue(hostResult.isSuccess, "hostResult failed with: ${hostResult.exceptionOrNull()?.message}")
            assertTrue(joinResult.isSuccess, "joinResult failed with: ${joinResult.exceptionOrNull()?.message}")
            assertEquals(DevicePairingState.Completed, hostSession.state.value)
            assertEquals(DevicePairingState.Completed, joinSession.state.value)

            // Device enrolled under advertised name on primary
            val primaryDevices = identityRepoJoiner.enrolledDevices.value
            assertTrue(primaryDevices.any { it.deviceName == "Alice iPad Pro" })
        } finally {
            hoster.close()
            joiner.close()
            engineHost.close()
            engineJoiner.close()
        }
    }

    test("DevicePairingJoiner session cancellation transitions to Cancelled and releases seam") {
        val store = InMemoryDurableStore()
        val engine = LavaEngine(store = store, peerId = "peer-joiner-cancel")
        val identityRepo = LavaIdentityRepository(engine)
        val loom = InMemoryMeshLoom(PeerId("peer-joiner-cancel"))

        val joiner = DevicePairingJoiner(loom = loom, identityRepository = identityRepo)

        try {
            val payload = identityRepo.generatePairingPayload(ttlSeconds = 180)
            val session = joiner.startJoining(payload)
            assertTrue(session.state.value is DevicePairingState.Connecting || session.state.value is DevicePairingState.WaitingForEnrollingDevice)

            session.close()
            assertEquals(DevicePairingState.Cancelled, session.state.value)
        } finally {
            joiner.close()
            engine.close()
        }
    }

    test("Pairing payload verification succeeds with matching SAS code and fails with mismatched SAS code") {
        val store = InMemoryDurableStore()
        val engine = LavaEngine(store = store, peerId = "peer-sas-test")
        val identityRepo = LavaIdentityRepository(engine)

        try {
            identityRepo.getOrCreateIdentity()
            val payload = identityRepo.generatePairingPayload(ttlSeconds = 180)

            // Correct SAS verification
            val isValid = identityRepo.verifySasCode(payload.sasCode, payload)
            assertTrue(isValid, "Correct SAS code should verify as true")

            // Incorrect SAS verification
            val isInvalid = identityRepo.verifySasCode("0000-0000", payload)
            assertFalse(isInvalid, "Mismatched SAS code should verify as false")
        } finally {
            engine.close()
        }
    }

    test("DevicePairingSession awaitCompletion times out when rendezvous is unacknowledged") {
        val store = InMemoryDurableStore()
        val engine = LavaEngine(store = store, peerId = "peer-timeout-test")
        val identityRepo = LavaIdentityRepository(engine)
        val loom = InMemoryMeshLoom(PeerId("peer-timeout-test"))

        val hoster = DevicePairingHoster(loom = loom, identityRepository = identityRepo)

        try {
            val payload = identityRepo.generatePairingPayload(ttlSeconds = 180)
            val session = hoster.startHosting(payload)

            // Await completion with short timeout without any joiner connecting
            val result = session.awaitCompletion(200.milliseconds)
            assertTrue(result.isFailure, "Session awaitCompletion should timeout and fail")
        } finally {
            hoster.close()
            engine.close()
        }
    }

    test("Enrolled devices auto-connect personal sync room across app restarts and replicate personal roots and documents immediately") {
        val store1 = InMemoryDurableStore()
        val store2 = InMemoryDurableStore()

        val loom1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loom2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val engine1 = LavaEngine(store = store1, peerId = "peer-dev-1")
        val identityRepo1 = LavaIdentityRepository(engine1)
        val treeRepo1 = io.github.ptitjes.lava.core.repository.LavaTreeRepository(engine1)
        val accessRepo1 = io.github.ptitjes.lava.core.repository.LavaAccessRepository(engine1)
        val syncRepo1 = io.github.ptitjes.lava.core.repository.LavaSyncRepository(
            engine = engine1,
            loom = loom1,
            accessRepository = accessRepo1,
            treeRepository = treeRepo1,
            identityRepository = identityRepo1,
        )

        val engine2 = LavaEngine(store = store2, peerId = "peer-dev-2")
        val identityRepo2 = LavaIdentityRepository(engine2)
        val treeRepo2 = io.github.ptitjes.lava.core.repository.LavaTreeRepository(engine2)
        val accessRepo2 = io.github.ptitjes.lava.core.repository.LavaAccessRepository(engine2)
        val syncRepo2 = io.github.ptitjes.lava.core.repository.LavaSyncRepository(
            engine = engine2,
            loom = loom2,
            accessRepository = accessRepo2,
            treeRepository = treeRepo2,
            identityRepository = identityRepo2,
        )

        try {
            // 1. Setup primary identity on Device 1
            identityRepo1.getOrCreateIdentity()
            val secret = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 1, 2, 3, 4, 5, 6)
            identityRepo1.setPersonalSyncSecret(secret)
            treeRepo1.createRoot("Personal", "default")
            treeRepo2.createRoot("Personal", "default")

            // 2. Perform pairing so Device 2 becomes enrolled with Device 1
            val payload = identityRepo2.generatePairingPayload(ttlSeconds = 180)
            val hoster = syncRepo2.createPairingHoster()
            var hosterCompleted = false
            val hosterHandle = hoster.start(
                payload = payload,
                onPairingCompleted = { hosterCompleted = true },
            )
            val joined = syncRepo1.createPairingJoiner().executeJoin(
                pairingUri = payload.pairingUri,
                deviceName = "Device 2",
            )
            assertTrue(joined)

            // Verify both devices have the same userId
            waitUntil {
                hosterCompleted &&
                identityRepo1.identityState.value != null &&
                identityRepo2.identityState.value != null &&
                identityRepo1.identityState.value?.userId == identityRepo2.identityState.value?.userId
            }
            hosterHandle.close()
        } finally {
            engine1.close()
            engine2.close()
            InMemoryMeshLoom.reset()
        }

        // 3. Simulate quit and restart of both apps (using the persisted durable stores)
        val loomRestart1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loomRestart2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val engineRestart1 = LavaEngine(store = store1, peerId = "peer-dev-1")
        val identityRepoRestart1 = LavaIdentityRepository(engineRestart1)
        val treeRepoRestart1 = io.github.ptitjes.lava.core.repository.LavaTreeRepository(engineRestart1)
        val accessRepoRestart1 = io.github.ptitjes.lava.core.repository.LavaAccessRepository(engineRestart1)
        val syncRepoRestart1 = io.github.ptitjes.lava.core.repository.LavaSyncRepository(
            engine = engineRestart1,
            loom = loomRestart1,
            accessRepository = accessRepoRestart1,
            treeRepository = treeRepoRestart1,
            identityRepository = identityRepoRestart1,
        )

        val engineRestart2 = LavaEngine(store = store2, peerId = "peer-dev-2")
        val identityRepoRestart2 = LavaIdentityRepository(engineRestart2)
        val treeRepoRestart2 = io.github.ptitjes.lava.core.repository.LavaTreeRepository(engineRestart2)
        val accessRepoRestart2 = io.github.ptitjes.lava.core.repository.LavaAccessRepository(engineRestart2)
        val syncRepoRestart2 = io.github.ptitjes.lava.core.repository.LavaSyncRepository(
            engine = engineRestart2,
            loom = loomRestart2,
            accessRepository = accessRepoRestart2,
            treeRepository = treeRepoRestart2,
            identityRepository = identityRepoRestart2,
        )

        val docRepoRestart1 = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(engineRestart1)
        val docRepoRestart2 = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(engineRestart2)

        try {
            waitUntil(message = "Identity loaded on Device 1") {
                identityRepoRestart1.identityState.value != null
            }
            waitUntil(message = "Identity loaded on Device 2") {
                identityRepoRestart2.identityState.value != null
            }
            // Verify personal sync room is automatically active on both devices without clicking force resync
            val userId = requireNotNull(identityRepoRestart1.identityState.value?.userId)
            val roomId = "user:$userId"

            waitUntil(message = "Device 1 auto-connects personal sync room") {
                syncRepoRestart1.syncState.value.activeRooms.contains(roomId)
            }
            waitUntil(message = "Device 2 auto-connects personal sync room") {
                syncRepoRestart2.syncState.value.activeRooms.contains(roomId)
            }

            // Create personal folder & document on Device 1 in default root
            val personalFolder = treeRepoRestart1.createFolder("default", "Personal Notes")
            val personalDoc = treeRepoRestart1.createDocRef("default", "doc-personal-1", "Diary.md", personalFolder.nodeId)
            docRepoRestart1.insertText("default", "doc-personal-1", 0, "Hello from restarted Device 1!")

            // Device 2 should immediately replicate the personal tree hierarchy and document content
            val dev2TreeFlow = treeRepoRestart2.observeTree("default")
            waitUntil(message = "Device 2 receives personal folder and document without manual resync") {
                dev2TreeFlow.value.any { it.name == "Personal Notes" } &&
                dev2TreeFlow.value.any { it.name == "Diary.md" }
            }

            val dev2DocFlow = docRepoRestart2.observeDocument("default", "doc-personal-1")
            waitUntil(message = "Device 2 receives document content") {
                dev2DocFlow.value.text == "Hello from restarted Device 1!"
            }
        } finally {
            engineRestart1.close()
            engineRestart2.close()
        }
    }
}
