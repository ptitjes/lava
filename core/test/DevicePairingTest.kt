package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.DevicePairingHoster
import io.github.ptitjes.lava.core.repository.DevicePairingJoiner
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import us.tractat.kuilt.core.PeerId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DevicePairingTest by testSuite {

    test("DevicePairingHoster and DevicePairingJoiner progress through their state machines and complete pairing") {
        val storeHost = InMemoryDurableStore()
        val identityRepoHost = LavaIdentityRepository(storeHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-host"))

        val storeJoiner = InMemoryDurableStore()
        val identityRepoJoiner = LavaIdentityRepository(storeJoiner)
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
            withClue("Hoster state reaches Completed") {
                until(10.seconds) {
                    hoster.state.value is DevicePairingState.Completed && hostPairingCompletedCallback
                }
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
            identityRepoHost.close()
            identityRepoJoiner.close()
        }
    }

    test("DevicePairingJoiner fails with invalid pairing URI format") {
        val store = InMemoryDurableStore()
        val identityRepo = LavaIdentityRepository(store)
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
            identityRepo.close()
        }
    }

    test("DevicePairingHoster can be cancelled and transitions to Cancelled") {
        val store = InMemoryDurableStore()
        val identityRepo = LavaIdentityRepository(store)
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
            identityRepo.close()
        }
    }

    test("Deep DevicePairingSession advertises local name and completes with SAS confirmation") {
        val storeHost = InMemoryDurableStore()
        val identityRepoHost = LavaIdentityRepository(storeHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-deep-host"))

        val storeJoiner = InMemoryDurableStore()
        val identityRepoJoiner = LavaIdentityRepository(storeJoiner)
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
            withClue("Joiner reaches WaitingForConfirmation") {
                until(10.seconds) {
                    joinSession.state.value is DevicePairingState.WaitingForConfirmation
                }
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
            identityRepoHost.close()
            identityRepoJoiner.close()
        }
    }

    test("DevicePairingJoiner session cancellation transitions to Cancelled and releases seam") {
        val store = InMemoryDurableStore()
        val identityRepo = LavaIdentityRepository(store)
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
            identityRepo.close()
        }
    }

    test("Pairing payload verification succeeds with matching SAS code and fails with mismatched SAS code") {
        val store = InMemoryDurableStore()
        val identityRepo = LavaIdentityRepository(store)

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
            identityRepo.close()
        }
    }

    test("DevicePairingSession awaitCompletion times out when rendezvous is unacknowledged") {
        val store = InMemoryDurableStore()
        val identityRepo = LavaIdentityRepository(store)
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
            identityRepo.close()
        }
    }

    test("Enrolled devices auto-connect personal sync room across app restarts and replicate personal roots and documents immediately") {
        val store1 = InMemoryDurableStore()
        val store2 = InMemoryDurableStore()

        val loom1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loom2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val ws1 = TestLavaWorkspace(store = store1, peerId = "peer-dev-1", loom = loom1)
        val identityRepo1 = ws1.identityRepository
        val treeRepo1 = ws1.treeRepository
        val syncRepo1 = ws1.syncRepository

        val ws2 = TestLavaWorkspace(store = store2, peerId = "peer-dev-2", loom = loom2)
        val identityRepo2 = ws2.identityRepository
        val treeRepo2 = ws2.treeRepository
        val syncRepo2 = ws2.syncRepository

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
            until(10.seconds) {
                hosterCompleted &&
                identityRepo1.identityState.value != null &&
                identityRepo2.identityState.value != null &&
                identityRepo1.identityState.value?.userId == identityRepo2.identityState.value?.userId
            }
            hosterHandle.close()
        } finally {
            ws1.close()
            ws2.close()
            InMemoryMeshLoom.reset()
        }

        // 3. Simulate quit and restart of both apps (using the persisted durable stores)
        val loomRestart1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loomRestart2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val wsRestart1 = TestLavaWorkspace(store = store1, peerId = "peer-dev-1", loom = loomRestart1)
        val identityRepoRestart1 = wsRestart1.identityRepository
        val treeRepoRestart1 = wsRestart1.treeRepository
        val syncRepoRestart1 = wsRestart1.syncRepository
        val docRepoRestart1 = wsRestart1.documentRepository

        val wsRestart2 = TestLavaWorkspace(store = store2, peerId = "peer-dev-2", loom = loomRestart2)
        val identityRepoRestart2 = wsRestart2.identityRepository
        val treeRepoRestart2 = wsRestart2.treeRepository
        val syncRepoRestart2 = wsRestart2.syncRepository
        val docRepoRestart2 = wsRestart2.documentRepository

        try {
            withClue("Identity loaded on Device 1") {
                until(10.seconds) {
                    identityRepoRestart1.identityState.value != null
                }
            }
            withClue("Identity loaded on Device 2") {
                until(10.seconds) {
                    identityRepoRestart2.identityState.value != null
                }
            }
            // Verify personal sync room is automatically active on both devices without clicking force resync
            val userId = requireNotNull(identityRepoRestart1.identityState.value?.userId)
            val roomId = "user:$userId"

            withClue("Device 1 auto-connects personal sync room") {
                until(10.seconds) {
                    syncRepoRestart1.syncState.value.activeRooms.contains(roomId)
                }
            }
            withClue("Device 2 auto-connects personal sync room") {
                until(10.seconds) {
                    syncRepoRestart2.syncState.value.activeRooms.contains(roomId)
                }
            }

            // Create personal folder & document on Device 1 in default root
            val personalFolder = treeRepoRestart1.createFolder("default", "Personal Notes")
            treeRepoRestart1.createDocRef("default", "doc-personal-1", "Diary.md", parentFolderId = personalFolder.nodeId)
            docRepoRestart1.insertText("default", "doc-personal-1", 0, "Hello from restarted Device 1!")

            // Device 2 should immediately replicate the personal tree hierarchy and document content
            val dev2TreeFlow = treeRepoRestart2.observeTree("default")
            withClue("Device 2 receives personal folder and document without manual resync") {
                until(10.seconds) {
                    dev2TreeFlow.value.any { it.name == "Personal Notes" } &&
                        dev2TreeFlow.value.any { it.name == "Diary.md" }
                }
            }

            val dev2DocFlow = docRepoRestart2.observeDocument("default", "doc-personal-1")
            withClue("Device 2 receives document content") {
                until(10.seconds) {
                    dev2DocFlow.value.text == "Hello from restarted Device 1!"
                }
            }
        } finally {
            wsRestart1.close()
            wsRestart2.close()
        }
    }
}
