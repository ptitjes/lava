package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.identity.DeviceRevocationResult
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaDevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaNetworkRoomManager
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.Endorsement
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

val DevicePairingTest by testSuite {

    fun testRoomManager(
        loom: InMemoryMeshLoom,
        identityStore: LavaIdentityStore,
    ): LavaNetworkRoomManager =
        LavaNetworkRoomManager(
            loom = loom,
            config = CoreConfig(joinAttemptTimeoutMs = 80L),
        )

    test("DevicePairingCoordinator progresses through host/joiner sessions over Ephemeral Room and completes pairing") {
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-coord-host"))
        val roomMgrHost = testRoomManager(loomHost, identityStoreHost)

        val storeJoiner = InMemoryDurableStore()
        val identityStoreJoiner = LavaIdentityStore(storeJoiner)
        val registryStoreJoiner = LavaDeviceRegistryStore(storeJoiner, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-coord-joiner"))
        val roomMgrJoiner = testRoomManager(loomJoiner, identityStoreJoiner)

        // Create primary identity on Joiner (authorizing device)
        val primaryIdentity = identityStoreJoiner.getOrCreateIdentity()
        val joinerPersonalSecret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)
        identityStoreJoiner.setPersonalSyncSecret(joinerPersonalSecret)

        val coordinatorHost = LavaDevicePairingCoordinator(roomMgrHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(roomMgrJoiner, identityStoreJoiner, registryStoreJoiner)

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
            roomMgrHost.closeSuspending()
            roomMgrJoiner.closeSuspending()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("DevicePairingCoordinator createPairingJoinerSession fails with invalid pairing URI format") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-joiner-invalid"))
        val roomMgr = testRoomManager(loom, identityStore)
        val coordinator = LavaDevicePairingCoordinator(roomMgr, identityStore, registryStore)

        try {
            val session = coordinator.createPairingJoinerSession("invalid:uri:format")
            val state = session.state.value
            assertIs<DevicePairingState.Failed>(state)
            assertEquals("Invalid pairing URI format", state.message)
            session.close()
        } finally {
            coordinator.close()
            roomMgr.close()
            identityStore.close()
        }
    }

    test("DevicePairingCoordinator host session can be cancelled and transitions to Cancelled") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-host-cancel"))
        val roomMgr = testRoomManager(loom, identityStore)
        val coordinator = LavaDevicePairingCoordinator(roomMgr, identityStore, registryStore)

        try {
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
            val session = coordinator.startPairingHostSession(payload)
            assertIs<DevicePairingState.Advertising>(session.state.value)

            session.close()
            assertEquals(DevicePairingState.Cancelled, session.state.value)
        } finally {
            coordinator.close()
            roomMgr.close()
            identityStore.close()
        }
    }

    test("Aborted pairing leaves zero durable persona records on enrolling device") {
        val storeHost = InMemoryDurableStore()
        val keyStoreHost = InMemoryDeviceKeyStore()
        val identityStoreHost = LavaIdentityStore(storeHost, keyStoreHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-abort-host"))
        val roomMgrHost = testRoomManager(loomHost, identityStoreHost)

        val storeJoiner = InMemoryDurableStore()
        val identityStoreJoiner = LavaIdentityStore(storeJoiner)
        val registryStoreJoiner = LavaDeviceRegistryStore(storeJoiner, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-abort-joiner"))
        val roomMgrJoiner = testRoomManager(loomJoiner, identityStoreJoiner)

        identityStoreJoiner.getOrCreateIdentity()

        val coordinatorHost = LavaDevicePairingCoordinator(roomMgrHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(roomMgrJoiner, identityStoreJoiner, registryStoreJoiner)

        try {
            val payload = coordinatorHost.generatePairingPayload(ttlSeconds = 180)
            val hostSession = coordinatorHost.startPairingHostSession(payload, "Uncommitted Device")
            val joinSession = coordinatorJoiner.createPairingJoinerSession(payload)

            withClue("Both sides reach WaitingForConfirmation after Ephemeral Room ECDH") {
                until(10.seconds) {
                    hostSession.state.value is DevicePairingState.WaitingForConfirmation &&
                        joinSession.state.value is DevicePairingState.WaitingForConfirmation
                }
            }

            // Abort before endorsement/adoption
            hostSession.close()
            joinSession.close()

            withClue("Pending persona key is reclaimed on abort") {
                until(5.seconds) {
                    identityStoreHost.getPersonaStore().pending().isEmpty()
                }
            }

            assertFalse(identityStoreHost.hasPersistedIdentity())
            assertNull(storeHost.read(StoreKey("identity/self.json")))
            assertNull(storeHost.read(StoreKey("identity/personal_sync_secret")))
            assertNull(storeHost.read(StoreKey("identity/device_seal_announcements.json")))
            assertTrue(identityStoreHost.getPersonaStore().personas().isEmpty())
            assertTrue(identityStoreHost.getPersonaStore().pending().isEmpty())
        } finally {
            coordinatorHost.close()
            coordinatorJoiner.close()
            roomMgrHost.closeSuspending()
            roomMgrJoiner.closeSuspending()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("SAS mismatch rejects pairing without endorsement and leaves zero durable persona records") {
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-sas-reject-host"))
        val roomMgrHost = testRoomManager(loomHost, identityStoreHost)

        val storeJoiner = InMemoryDurableStore()
        val identityStoreJoiner = LavaIdentityStore(storeJoiner)
        val registryStoreJoiner = LavaDeviceRegistryStore(storeJoiner, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-sas-reject-joiner"))
        val roomMgrJoiner = testRoomManager(loomJoiner, identityStoreJoiner)

        val joinerPersona = checkNotNull(identityStoreJoiner.getActivePersona())
        val initialValidKeys =
            checkNotNull(identityStoreJoiner.getPersonaStore().graph(joinerPersona.id)).validKeys

        val coordinatorHost = LavaDevicePairingCoordinator(roomMgrHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(roomMgrJoiner, identityStoreJoiner, registryStoreJoiner)

        try {
            val payload = coordinatorHost.generatePairingPayload(ttlSeconds = 180)
            val hostSession = coordinatorHost.startPairingHostSession(payload, "Suspicious Device")
            val joinSession = coordinatorJoiner.createPairingJoinerSession(payload)

            withClue("Both sides reach WaitingForConfirmation") {
                until(10.seconds) {
                    hostSession.state.value is DevicePairingState.WaitingForConfirmation &&
                        joinSession.state.value is DevicePairingState.WaitingForConfirmation
                }
            }

            // Confirm with mismatched SAS code
            joinSession.confirmDelegation("Suspicious Device", verifiedSasCode = "0000-0000")

            withClue("Both sessions fail with SAS mismatch") {
                until(10.seconds) {
                    joinSession.state.value is DevicePairingState.Failed &&
                        hostSession.state.value is DevicePairingState.Failed
                }
            }
            val joinFailed = assertIs<DevicePairingState.Failed>(joinSession.state.value)
            assertTrue(joinFailed.message.contains("SAS", ignoreCase = true))

            // Verify joiner did not endorse any new key
            val afterValidKeys =
                checkNotNull(identityStoreJoiner.getPersonaStore().graph(joinerPersona.id)).validKeys
            assertEquals(initialValidKeys, afterValidKeys)

            // Verify host left zero durable persona records
            assertFalse(identityStoreHost.hasPersistedIdentity())
            assertTrue(identityStoreHost.getPersonaStore().personas().isEmpty())
            assertTrue(identityStoreHost.getPersonaStore().pending().isEmpty())

            hostSession.close()
            joinSession.close()
        } finally {
            coordinatorHost.close()
            coordinatorJoiner.close()
            roomMgrHost.closeSuspending()
            roomMgrJoiner.closeSuspending()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("Deep DevicePairingSession advertises local name and completes with matching ECDH SAS confirmation") {
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-deep-host"))
        val roomMgrHost = testRoomManager(loomHost, identityStoreHost)

        val storeJoiner = InMemoryDurableStore()
        val identityStoreJoiner = LavaIdentityStore(storeJoiner)
        val registryStoreJoiner = LavaDeviceRegistryStore(storeJoiner, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-deep-joiner"))
        val roomMgrJoiner = testRoomManager(loomJoiner, identityStoreJoiner)

        // Set custom name on enrolling host
        identityStoreHost.getOrCreateIdentity()
        registryStoreHost.updateCurrentDeviceName("Alice iPad Pro")

        // Set primary identity on joiner
        identityStoreJoiner.getOrCreateIdentity()
        identityStoreJoiner.setPersonalSyncSecret(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))

        val coordinatorHost = LavaDevicePairingCoordinator(roomMgrHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(roomMgrJoiner, identityStoreJoiner, registryStoreJoiner)

        try {
            val hostPayload = coordinatorHost.generatePairingPayload(ttlSeconds = 180)
            val hostSession = coordinatorHost.startPairingHostSession(hostPayload)
            val joinSession = coordinatorJoiner.createPairingJoinerSession(hostPayload)

            // Both sides should reach WaitingForConfirmation with identical ECDH-derived SAS
            withClue("Both sides reach WaitingForConfirmation") {
                until(10.seconds) {
                    hostSession.state.value is DevicePairingState.WaitingForConfirmation &&
                        joinSession.state.value is DevicePairingState.WaitingForConfirmation
                }
            }
            val hostConfirmState = hostSession.state.value as DevicePairingState.WaitingForConfirmation
            val confirmState = joinSession.state.value as DevicePairingState.WaitingForConfirmation
            assertEquals("Alice iPad Pro", confirmState.deviceName)
            assertEquals(hostConfirmState.sasCode, confirmState.sasCode)
            assertEquals(hostPayload.deviceFingerprint, confirmState.deviceFingerprint)

            // Authorizing user confirms delegation with the verified ECDH SAS code
            joinSession.confirmDelegation("Alice iPad Pro", verifiedSasCode = confirmState.sasCode)

            // Both sessions await completion
            val hostResult = hostSession.awaitCompletion(10.seconds)
            val joinResult = joinSession.awaitCompletion(10.seconds)

            assertTrue(hostResult.isSuccess, "hostResult failed with: ${hostResult.exceptionOrNull()?.message}")
            assertTrue(joinResult.isSuccess, "joinResult failed with: ${joinResult.exceptionOrNull()?.message}")
            assertEquals(DevicePairingState.Completed, hostSession.state.value)
            assertEquals(DevicePairingState.Completed, joinSession.state.value)

            // Device enrolled under advertised name on authorizing device
            val primaryDevices = registryStoreJoiner.enrolledDevices.value
            assertTrue(primaryDevices.any { it.deviceName == "Alice iPad Pro" })
            hostSession.close()
            joinSession.close()
        } finally {
            coordinatorHost.close()
            coordinatorJoiner.close()
            roomMgrHost.closeSuspending()
            roomMgrJoiner.closeSuspending()
            identityStoreHost.close()
            identityStoreJoiner.close()
        }
    }

    test("DevicePairingJoiner session cancellation transitions to Cancelled and releases room") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-joiner-cancel"))
        val roomMgr = testRoomManager(loom, identityStore)
        val coordinator = LavaDevicePairingCoordinator(roomMgr, identityStore, registryStore)

        try {
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
            val session = coordinator.createPairingJoinerSession(payload)
            assertTrue(session.state.value is DevicePairingState.Connecting || session.state.value is DevicePairingState.WaitingForEnrollingDevice)

            session.close()
            assertEquals(DevicePairingState.Cancelled, session.state.value)
        } finally {
            coordinator.close()
            roomMgr.close()
            identityStore.close()
        }
    }

    test("DevicePairingSession awaitCompletion times out when rendezvous is unacknowledged") {
        val store = InMemoryDurableStore()
        val identityStore = LavaIdentityStore(store)
        val registryStore = LavaDeviceRegistryStore(store, identityStore)
        val loom = InMemoryMeshLoom(PeerId("peer-timeout-test"))
        val roomMgr = testRoomManager(loom, identityStore)
        val coordinator = LavaDevicePairingCoordinator(roomMgr, identityStore, registryStore)

        try {
            val payload = coordinator.generatePairingPayload(ttlSeconds = 180)
            val session = coordinator.startPairingHostSession(payload)

            // Await completion with short timeout without any joiner connecting
            val result = session.awaitCompletion(200.milliseconds)
            assertTrue(result.isFailure, "Session awaitCompletion should timeout and fail")
            session.close()
        } finally {
            coordinator.close()
            roomMgr.close()
            identityStore.close()
        }
    }

    test("Pairing endorses as Trusted, transfers PersonaGraph, PersonalSyncSecret, active Root Content Keys, and supports secondary pairing and revocation") {
        val ws1 = createTestCoreGraph(peerId = "peer-trusted-1")
        val ws2 = createTestCoreGraph(peerId = "peer-trusted-2")
        val ws3 = createTestCoreGraph(peerId = "peer-trusted-3")

        try {
            // 1. Setup Device 1 with Persona, PersonalSyncSecret, and two active roots (personal + shared)
            ws1.identityStore.getOrCreateIdentity()
            val secret = byteArrayOf(7, 6, 5, 4, 3, 2, 1, 0, 8, 9, 10, 11, 12, 13, 14, 15)
            ws1.identityStore.setPersonalSyncSecret(secret)

            val personalRoot = ws1.treeStore.createRoot("Personal Root", RootId("personal-root"))
            val personalRootKey = ByteArray(32) { (it + 1).toByte() }
            ws1.keyManagementService.storeRootContentKey(personalRoot.rootId, 1L, personalRootKey)

            val sharedRoot = ws1.treeStore.createRoot("Team Notes", RootId("team-notes"))
            ws1.treeStore.setRootShared(sharedRoot.rootId, true)
            val sharedRootKey = ws1.keyManagementService.getOrCreateRootContentKey(sharedRoot.rootId, 1L)

            // 2. Pair Device 2 from Device 1
            val payload12 = ws2.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
            val host12 = ws2.devicePairingCoordinator.startPairingHostSession(payload12, "Device Two")
            val joined12 = ws1.devicePairingCoordinator.executeJoin(payload12.pairingUri, "Device Two")
            assertTrue(joined12)
            assertTrue(host12.awaitCompletion(10.seconds).isSuccess)
            host12.close()

            val p1 = checkNotNull(ws1.identityStore.getActivePersonaOrNull())
            val p2 = checkNotNull(ws2.identityStore.getActivePersonaOrNull())
            assertEquals(p1.id, p2.id)

            // Verify Trusted rank, PersonalSyncSecret, RootContentKeys, and DeviceSealAnnouncements on Device 2
            val graph2 = checkNotNull(ws2.identityStore.getPersonaStore().graph(p2.id))
            assertTrue(graph2.isValid(p2.key.id))
            val dev2Endorsement = graph2.statements.filterIsInstance<Endorsement>().first { it.key == p2.key.id }
            assertEquals(DeviceRank.Trusted, dev2Endorsement.rank)
            assertTrue(secret.contentEquals(ws2.identityStore.getPersonalSyncSecret()))
            assertTrue(personalRootKey.contentEquals(ws2.keyManagementService.getRootContentKey(personalRoot.rootId, 1L)))
            assertTrue(sharedRootKey.contentEquals(ws2.keyManagementService.getRootContentKey(sharedRoot.rootId, 1L)))
            assertEquals("Device Two", ws2.identityStore.getDeviceSealAnnouncements()[p2.key.id.value]?.friendlyName)

            // 3. Pair Device 3 from Device 2 (proving no primary vs. read-only split)
            val payload23 = ws3.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
            val host23 = ws3.devicePairingCoordinator.startPairingHostSession(payload23, "Device Three")
            val joined23 = ws2.devicePairingCoordinator.executeJoin(payload23.pairingUri, "Device Three")
            assertTrue(joined23)
            assertTrue(host23.awaitCompletion(10.seconds).isSuccess)
            host23.close()

            val p3 = checkNotNull(ws3.identityStore.getActivePersonaOrNull())
            assertEquals(p1.id, p3.id)
            assertTrue(secret.contentEquals(ws3.identityStore.getPersonalSyncSecret()))
            assertTrue(personalRootKey.contentEquals(ws3.keyManagementService.getRootContentKey(personalRoot.rootId, 1L)))
            assertTrue(sharedRootKey.contentEquals(ws3.keyManagementService.getRootContentKey(sharedRoot.rootId, 1L)))

            val graphAfter3 = checkNotNull(ws2.identityStore.getPersonaStore().graph(p2.id))
            assertTrue(graphAfter3.isValid(p1.key.id))
            assertTrue(graphAfter3.isValid(p2.key.id))
            assertTrue(graphAfter3.isValid(p3.key.id))

            // 4. Revoke Device 3 from Device 2 via PersonaStore.revoke
            val revokeResult = ws2.identityStore.revokeDeviceWithOutcome(p3.key.id.value)
            assertIs<DeviceRevocationResult.Revoked>(revokeResult)

            val graphAfterRevoke = checkNotNull(ws2.identityStore.getPersonaStore().graph(p2.id))
            assertFalse(graphAfterRevoke.isValid(p3.key.id))
            assertTrue(graphAfterRevoke.isValid(p1.key.id))
            assertTrue(graphAfterRevoke.isValid(p2.key.id))
        } finally {
            ws3.close()
            ws2.close()
            ws1.close()
        }
    }

    test("Enrolled devices auto-connect personal sync room across app restarts and replicate personal roots and documents immediately") {
        val store1 = InMemoryDurableStore()
        val store2 = InMemoryDurableStore()

        val devKeyStore1 = InMemoryDeviceKeyStore()
        val devKeyStore2 = InMemoryDeviceKeyStore()

        val loom1 = InMemoryMeshLoom(PeerId("peer-dev-1"))
        val loom2 = InMemoryMeshLoom(PeerId("peer-dev-2"))

        val ws1 = createTestCoreGraph(store = store1, peerId = "peer-dev-1", loom = loom1, deviceKeyStore = devKeyStore1)
        val identityStore1 = ws1.identityStore
        val treeStore1 = ws1.treeStore

        val ws2 = createTestCoreGraph(store = store2, peerId = "peer-dev-2", loom = loom2, deviceKeyStore = devKeyStore2)
        val identityStore2 = ws2.identityStore
        val treeStore2 = ws2.treeStore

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
        val docStoreRestart1 = wsRestart1.documentStore

        val wsRestart2 = createTestCoreGraph(store = store2, peerId = "peer-dev-2", loom = loomRestart2, deviceKeyStore = devKeyStore2)
        val identityStoreRestart2 = wsRestart2.identityStore
        val treeStoreRestart2 = wsRestart2.treeStore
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
                        wsRestart1.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                        wsRestart2.syncCoordinator.syncState.value.connectedPeerCount >= 1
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
                delay(40.milliseconds)
                backingJoinerStore.write(key, bytes)
            }
        }
        val storeHost = InMemoryDurableStore()
        val identityStoreHost = LavaIdentityStore(storeHost)
        val registryStoreHost = LavaDeviceRegistryStore(storeHost, identityStoreHost)
        val loomHost = InMemoryMeshLoom(PeerId("peer-slow-host"))
        val roomMgrHost = testRoomManager(loomHost, identityStoreHost)

        val identityStoreJoiner = LavaIdentityStore(slowJoinerStore)
        val registryStoreJoiner = LavaDeviceRegistryStore(slowJoinerStore, identityStoreJoiner)
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-slow-joiner"))
        val roomMgrJoiner = testRoomManager(loomJoiner, identityStoreJoiner)

        identityStoreJoiner.getOrCreateIdentity()
        identityStoreJoiner.setPersonalSyncSecret(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16))

        val coordinatorHost = LavaDevicePairingCoordinator(roomMgrHost, identityStoreHost, registryStoreHost)
        val coordinatorJoiner = LavaDevicePairingCoordinator(roomMgrJoiner, identityStoreJoiner, registryStoreJoiner)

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
            roomMgrHost.closeSuspending()
            roomMgrJoiner.closeSuspending()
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
            assertTrue(registryStore.devices.value.entries.values.any { it.deviceName == "Immediate Device" })
            assertTrue(registryStore.enrolledDevices.value.any { it.isCurrentDevice })
            assertFalse(registryStore.enrolledDevices.value.any { it.deviceName == "Immediate Device" })
        } finally {
            registryStore.close()
            identityStore.close()
        }
    }

    test("Pairing merges initial default personal roots into a single root on both devices.") {
        val loom1 = InMemoryMeshLoom(PeerId("peer-merge-1"))
        val loom2 = InMemoryMeshLoom(PeerId("peer-merge-2"))
        val ws1 = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-merge-1", loom = loom1)
        val ws2 = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-merge-2", loom = loom2)
        try {
            ws1.identityStore.getOrCreateIdentity()
            ws1.identityStore.setPersonalSyncSecret(ByteArray(16) { (it + 1).toByte() })

            val hostRoot = ws1.treeStore.createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
            ws1.treeStore.createDocRef(hostRoot.rootId, DocId("doc-vacances"), "Vacances.md")

            // Simulate the joining device bootstrapping an empty default personal root before catalog sync arrives
            ws2.treeStore.createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)

            val payload = ws2.devicePairingCoordinator.generatePairingPayload(ttlSeconds = 180)
            val hostSession = ws2.devicePairingCoordinator.startPairingHostSession(payload, "Desktop")
            val joined = ws1.devicePairingCoordinator.executeJoin(payload.pairingUri, "Desktop")
            assertTrue(joined)
            assertTrue(hostSession.awaitCompletion(10.seconds).isSuccess)
            hostSession.close()

            withClue("Both devices keep a single default personal root containing Vacances.md") {
                until(15.seconds) {
                    ws1.treeStore.roots.value.size == 1 &&
                        ws2.treeStore.roots.value.size == 1 &&
                        ws1.treeStore.roots.value.first().rootId == RootId.DEFAULT_PERSONAL &&
                        ws2.treeStore.roots.value.first().rootId == RootId.DEFAULT_PERSONAL &&
                        ws1.treeStore.observeTree(RootId.DEFAULT_PERSONAL).value.any {
                            it.name == "Vacances.md"
                        } &&
                        ws2.treeStore.observeTree(RootId.DEFAULT_PERSONAL).value.any {
                            it.name == "Vacances.md"
                        }
                }
            }
        } finally {
            ws2.close()
            ws1.close()
        }
    }
}
