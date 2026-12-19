package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.Text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.identity.LavaDevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DevicePairingTest by testSuite {

    test("DevicePairingCoordinator progresses through host/joiner sessions and completes pairing") {
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-coord-host"))
        val storeJoiner = InMemoryDurableStore()
        val identityStoreJoiner = LavaIdentityStore(storeJoiner)
        val registryStoreJoiner = LavaDeviceRegistryStore(storeJoiner, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-coord-joiner"))

        // Create primary identity on Joiner (authorizing device)
        val primaryIdentity = identityStoreJoiner.getOrCreateIdentity()
        val joinerPersonalSecret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        identityStoreJoiner.setPersonalSyncSecret(joinerPersonalSecret)

        val coordinatorHost = LavaDevicePairingCoordinator(loomHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(loomJoiner, identityStoreJoiner, registryStoreJoiner)

        try {
            // 1. Host generates pairing payload and starts hosting session
            val hostPayload = coordinatorHost.generatePairingPayload(ttlSeconds = 180)
            var hostCompleted = false
            val hostHandle = coordinatorHost.executeHost(
                payload = hostPayload,
                onPairingCompleted = { hostCompleted = true },
            )

            // 2. Joiner executes join with the pairing URI
            val joinResult = coordinatorJoiner.executeJoin(
                pairingUri = hostPayload.pairingUri,
                deviceName = "My Enrolled Device",
            )

            assertTrue(joinResult, "Joiner should return true on successful pairing")

            // 3. Verify state machines reached Completed
            withClue("Hoster state reaches Completed") {
                until(10.seconds) {
                    hostCompleted
                }
            }
            assertTrue(hostCompleted)

            // 4. Verify identity and secret imported on Host
            val hostIdentity = identityStoreHost.identityState.value
            assertNotNull(hostIdentity)
            assertEquals(primaryIdentity.userId, hostIdentity.userId)
            assertEquals(primaryIdentity.masterPublicKeyHex, hostIdentity.masterPublicKeyHex)

            val hostSecret = identityStoreHost.getPersonalSyncSecret()
            assertTrue(joinerPersonalSecret.contentEquals(hostSecret))

            // 5. Verify device enrollment is symmetric across both Joiner and Host
            val joinerEnrolledDevices = registryStoreJoiner.enrolledDevices.value
            assertTrue(joinerEnrolledDevices.any { it.deviceName == "My Enrolled Device" && !it.isCurrentDevice })
            assertTrue(joinerEnrolledDevices.any { it.isCurrentDevice })

            val hostEnrolledDevices = registryStoreHost.enrolledDevices.value
            assertTrue(hostEnrolledDevices.any { it.deviceName == "My Enrolled Device" && it.isCurrentDevice })
            assertTrue(hostEnrolledDevices.any { !it.isCurrentDevice })

            hostHandle.close()
        } finally {
            coordinatorHost.close()
            coordinatorJoiner.close()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("DevicePairingCoordinator createPairingJoinerSession fails with invalid pairing URI format") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-joiner-invalid"))
        val coordinator = LavaDevicePairingCoordinator(loom, identityStore, registryStore)

        try {
            val session = coordinator.createPairingJoinerSession("invalid:uri:format")
            val state = session.state.value
            assertIs<DevicePairingState.Failed>(state)
            assertEquals("Invalid pairing URI format", state.message)
            session.close()
        } finally {
            coordinator.close()
            identityStore.close()
        }
    }

    test("DevicePairingCoordinator host session can be cancelled and transitions to Cancelled") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-host-cancel"))
        val coordinator = LavaDevicePairingCoordinator(loom, identityStore, registryStore)

        try {
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
            val session = coordinator.startPairingHostSession(payload)
            assertIs<DevicePairingState.Advertising>(session.state.value)

            session.close()
            assertEquals(DevicePairingState.Cancelled, session.state.value)
        } finally {
            coordinator.close()
            identityStore.close()
        }
    }

    test("Deep DevicePairingSession advertises local name and completes with SAS confirmation") {
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-deep-host"))

        val storeJoiner = InMemoryDurableStore()
        val identityStoreJoiner = LavaIdentityStore(storeJoiner)
        val registryStoreJoiner = LavaDeviceRegistryStore(storeJoiner, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-deep-joiner"))

        // Set custom name on enrolling host
        identityStoreHost.getOrCreateIdentity()
        registryStoreHost.updateCurrentDeviceName("Alice iPad Pro")

        // Set primary identity on joiner
        identityStoreJoiner.getOrCreateIdentity()
        identityStoreJoiner.setPersonalSyncSecret(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))

        val coordinatorHost = LavaDevicePairingCoordinator(loomHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(loomJoiner, identityStoreJoiner, registryStoreJoiner)

        try {
            val hostPayload = coordinatorHost.generatePairingPayload(ttlSeconds = 180)
            val hostSession = coordinatorHost.startPairingHostSession(hostPayload)
            val joinSession = coordinatorJoiner.createPairingJoinerSession(hostPayload)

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
            joinSession.confirmDelegation("Alice iPad Pro")

            // Both sessions await completion
            val hostResult = hostSession.awaitCompletion(10.seconds)
            val joinResult = joinSession.awaitCompletion(10.seconds)

            assertTrue(hostResult.isSuccess, "hostResult failed with: ${hostResult.exceptionOrNull()?.message}")
            assertTrue(joinResult.isSuccess, "joinResult failed with: ${joinResult.exceptionOrNull()?.message}")
            assertEquals(DevicePairingState.Completed, hostSession.state.value)
            assertEquals(DevicePairingState.Completed, joinSession.state.value)

            // Device enrolled under advertised name on primary
            val primaryDevices = registryStoreJoiner.enrolledDevices.value
            assertTrue(primaryDevices.any { it.deviceName == "Alice iPad Pro" })
            hostSession.close()
            joinSession.close()
        } finally {
            coordinatorHost.close()
            coordinatorJoiner.close()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("DevicePairingJoiner session cancellation transitions to Cancelled and releases seam") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-joiner-cancel"))
        val coordinator = LavaDevicePairingCoordinator(loom, identityStore, registryStore)

        try {
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
            val session = coordinator.createPairingJoinerSession(payload)
            assertTrue(session.state.value is DevicePairingState.Connecting || session.state.value is DevicePairingState.WaitingForEnrollingDevice)

            session.close()
            assertEquals(DevicePairingState.Cancelled, session.state.value)
        } finally {
            coordinator.close()
            identityStore.close()
        }
    }

    test("Pairing payload verification succeeds with matching SAS code and fails with mismatched SAS code") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val coordinator = LavaDevicePairingCoordinator(InMemoryMeshLoom(PeerId("peer-sas-test")), identityStore, registryStore)

        try {
            identityStore.getOrCreateIdentity()
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)

            // Correct SAS verification
            val isValid = coordinator.verifySasCode(payload.sasCode, payload)
            assertTrue(isValid, "Correct SAS code should verify as true")

            // Incorrect SAS verification
            val isInvalid = coordinator.verifySasCode("0000-0000", payload)
            assertFalse(isInvalid, "Mismatched SAS code should verify as false")
        } finally {
            coordinator.close()
            identityStore.close()
        }
    }

    test("DevicePairingSession awaitCompletion times out when rendezvous is unacknowledged") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-timeout-test"))
        val coordinator = LavaDevicePairingCoordinator(loom, identityStore, registryStore)

        try {
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
            val session = coordinator.startPairingHostSession(payload)

            // Await completion with short timeout without any joiner connecting
            val result = session.awaitCompletion(200.milliseconds)
            assertTrue(result.isFailure, "Session awaitCompletion should timeout and fail")
            session.close()
        } finally {
            coordinator.close()
            identityStore.close()
        }
    }

    test("Enrolled devices auto-connect personal sync room across app restarts and replicate personal roots and documents immediately") {
        val store1 = InMemoryDurableStore()
        val store2 = InMemoryDurableStore()

        val devKeyStore1 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
        val devKeyStore2 = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()

        val loom1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loom2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val ws1 = createTestCoreGraph(store = store1, peerId = "peer-dev-1", loom = loom1, deviceKeyStore = devKeyStore1)
        val identityStore1 = ws1.identityStore
        val treeStore1 = ws1.treeStore
        val syncCoordinator1 = ws1.syncCoordinator

        val ws2 = createTestCoreGraph(store = store2, peerId = "peer-dev-2", loom = loom2, deviceKeyStore = devKeyStore2)
        val identityStore2 = ws2.identityStore
        val treeStore2 = ws2.treeStore
        val syncCoordinator2 = ws2.syncCoordinator

        try {
            // 1. Setup primary identity on Device 1
            identityStore1.getOrCreateIdentity()
            val secret = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 1, 2, 3, 4, 5, 6)
            identityStore1.setPersonalSyncSecret(secret)
            treeStore1.createRoot("Personal", RootId("default"))
            treeStore2.createRoot("Personal", RootId("default"))

            // 2. Perform pairing so Device 2 becomes enrolled with Device 1
            val payload = ws2.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
            var hosterCompleted = false
            val hostHandle = ws2.devicePairingCoordinator.executeHost(
                payload = payload,
                onPairingCompleted = { hosterCompleted = true },
            )
            val joined = ws1.devicePairingCoordinator.executeJoin(
                pairingUri = payload.pairingUri,
                deviceName = "Device 2",
            )
            assertTrue(joined)

            // Verify both devices have the same userId
            until(10.seconds) {
                hosterCompleted &&
                identityStore1.identityState.value != null &&
                identityStore2.identityState.value != null &&
                identityStore1.identityState.value?.userId == identityStore2.identityState.value?.userId
            }
            hostHandle.close()
        } finally {
            ws1.close()
            ws2.close()
        }

        // 3. Simulate quit and restart of both apps (using the persisted durable stores)
        val loomRestart1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loomRestart2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val wsRestart1 = createTestCoreGraph(store = store1, peerId = "peer-dev-1", loom = loomRestart1, deviceKeyStore = devKeyStore1)
        val identityStoreRestart1 = wsRestart1.identityStore
        val treeStoreRestart1 = wsRestart1.treeStore
        val syncCoordinatorRestart1 = wsRestart1.syncCoordinator
        val docStoreRestart1 = wsRestart1.documentStore

        val wsRestart2 = createTestCoreGraph(store = store2, peerId = "peer-dev-2", loom = loomRestart2, deviceKeyStore = devKeyStore2)
        val identityStoreRestart2 = wsRestart2.identityStore
        val treeStoreRestart2 = wsRestart2.treeStore
        val syncCoordinatorRestart2 = wsRestart2.syncCoordinator
        val docStoreRestart2 = wsRestart2.documentStore

        try {
            withClue("Identity loaded on Device 1") {
                until(10.seconds) {
                    identityStoreRestart1.identityState.value != null
                }
            }
            withClue("Identity loaded on Device 2") {
                until(10.seconds) {
                    identityStoreRestart2.identityState.value != null
                }
            }
            // Verify personal sync room is automatically active on both devices without clicking force resync
            val userId = requireNotNull(identityStoreRestart1.identityState.value?.userId)
            val roomId = io.github.ptitjes.lava.core.net.NetworkRoomManager.userChannelId(userId)

            withClue("Device 1 auto-connects personal sync room") {
                until(10.seconds) {
                    wsRestart1.syncCoordinator.syncState.value.activeRooms.contains(roomId)
                }
            }
            withClue("Device 2 auto-connects personal sync room") {
                until(10.seconds) {
                    wsRestart2.syncCoordinator.syncState.value.activeRooms.contains(roomId)
                }
            }

            withClue("Device 1 and Device 2 connected to each other") {
                until(15.seconds) {
                    wsRestart1.syncCoordinator.syncState.value.isConnected &&
                        wsRestart2.syncCoordinator.syncState.value.isConnected &&
                        (wsRestart1.syncCoordinator.syncState.value.connectedPeerCount >= 1 ||
                            wsRestart2.syncCoordinator.syncState.value.connectedPeerCount >= 1)
                }
            }

            // Create personal folder & document on Device 1 in default root
            val personalFolder = treeStoreRestart1.createFolder(RootId("default"), "Personal Notes")
            treeStoreRestart1.createDocRef(RootId("default"), DocId("doc-personal-1"), "Diary.md", parentFolderId = personalFolder.nodeId)
            val leaseDev1 = docStoreRestart1.acquireLease(DocId("doc-personal-1"))
            val leaseDev2 = docStoreRestart2.acquireLease(DocId("doc-personal-1"))
            try {
                docStoreRestart1.insertText(DocId("doc-personal-1"), 0, "Hello from restarted Device 1!", RootId("default"))

                // Device 2 should immediately replicate the personal tree hierarchy and document content
                val dev2TreeFlow = treeStoreRestart2.observeTree(RootId("default"))
                withClue("Device 2 receives personal folder and document without manual resync") {
                    until(15.seconds) {
                        dev2TreeFlow.value.any { it.name == "Personal Notes" } &&
                            dev2TreeFlow.value.any { it.name == "Diary.md" }
                    }
                }

                var dev2DocState = DocumentState(DocId("doc-personal-1"), RootId("default"), "doc-personal-1", "")
                val docJob = wsRestart2.projectionPipeline.scope.launch {
                    docStoreRestart2.observeDocument(DocId("doc-personal-1"), RootId("default")).collect { dev2DocState = it }
                }
                withClue("Device 2 receives document content") {
                    until(15.seconds) {
                        dev2DocState.text == "Hello from restarted Device 1!"
                    }
                }
                docJob.cancel()
            } finally {
                leaseDev1.release()
                leaseDev2.release()
            }
        } finally {
            wsRestart1.close()
            wsRestart2.close()
        }
    }

    test("DevicePairingJoiner ignores duplicate EnrollingHello frames while delegating over a slow store.") {
        val backingJoinerStore = InMemoryDurableStore()
        val slowJoinerStore = object : DurableStore by backingJoinerStore {
            override suspend fun write(key: StoreKey, bytes: ByteArray) {
                delay(200.milliseconds)
                backingJoinerStore.write(key, bytes)
            }
        }
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-slow-host"))

        val identityStoreJoiner = LavaIdentityStore(slowJoinerStore)
        val registryStoreJoiner = LavaDeviceRegistryStore(slowJoinerStore, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-slow-joiner"))

        identityStoreJoiner.getOrCreateIdentity()
        identityStoreJoiner.setPersonalSyncSecret(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))

        val coordinatorHost = LavaDevicePairingCoordinator(loomHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(loomJoiner, identityStoreJoiner, registryStoreJoiner)

        try {
            val payload = coordinatorHost.generatePairingPayload(ttlSeconds = 180)
            val hostSession = coordinatorHost.startPairingHostSession(payload)
            val joinSession = coordinatorJoiner.createPairingJoinerSession(payload)

            withClue("Joiner reaches WaitingForConfirmation") {
                until(5.seconds) {
                    joinSession.state.value is DevicePairingState.WaitingForConfirmation
                }
            }

            joinSession.confirmDelegation("Slow Write Device")

            val hostResult = hostSession.awaitCompletion(10.seconds)
            val joinResult = joinSession.awaitCompletion(10.seconds)
            assertTrue(hostResult.isSuccess, "hostResult failed with: ${hostResult.exceptionOrNull()?.message}")
            assertTrue(joinResult.isSuccess, "joinResult failed with: ${joinResult.exceptionOrNull()?.message}")
            assertEquals(DevicePairingState.Completed, hostSession.state.value)
            assertEquals(DevicePairingState.Completed, joinSession.state.value)
            assertTrue(registryStoreHost.enrolledDevices.value.any { it.deviceName == "Slow Write Device" && it.isCurrentDevice })
            assertTrue(registryStoreJoiner.enrolledDevices.value.any { it.deviceName == "Slow Write Device" && !it.isCurrentDevice })

            hostSession.close()
            joinSession.close()
        } finally {
            coordinatorHost.close()
            coordinatorJoiner.close()
            registryStoreHost.close()
            registryStoreJoiner.close()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("LavaDeviceRegistryStore enrollDevice does not deadlock when called before initial load completes.") {
        val backingStore = InMemoryDurableStore()
        val slowReadStore = object : DurableStore by backingStore {
            override suspend fun read(key: StoreKey): ByteArray? {
                delay(50.milliseconds)
                return backingStore.read(key)
            }
        }
        val identityStore = LavaIdentityStore(slowReadStore)
        val registryStore = LavaDeviceRegistryStore(slowReadStore, identityStore)
        try {
            val enrolled = withContext(Dispatchers.Default) {
                withTimeout(5.seconds) {
                    registryStore.enrollDevice(
                        deviceName = "Immediate Device",
                        signingPubKeyHex = "0123456789abcdef0123456789abcdef",
                        encryptionPubKeyHex = "fedcba9876543210fedcba9876543210",
                    )
                }
            }
            assertEquals("Immediate Device", enrolled.deviceName)
            assertTrue(registryStore.enrolledDevices.value.any { it.deviceName == "Immediate Device" })
        } finally {
            registryStore.close()
            identityStore.close()
        }
    }
}
