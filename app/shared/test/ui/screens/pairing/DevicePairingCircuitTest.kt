package io.github.ptitjes.lava.ui.screens.pairing

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val DevicePairingCircuitTest by testSuite {

    testSuite("Screen contract & state structure") {
        test("constructs host enrollment state with 180s countdown progress and QR payload.") {
            val events = mutableListOf<DevicePairingScreen.Event>()

            val payload = PairingPayloadState(
                rendezvousToken = "rendezvous-123456",
                masterPublicKeyHex = "0102030405060708",
                sasCode = "9A2F-4B8C",
                expiresAt = 180000L,
                pairingUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000",
                ephemeralPublicKeyHex = "ephemeralKey",
                deviceFingerprint = "9A2F-4B8C-1234-5678",
            )

            val state = DevicePairingScreen.State(
                localUser = UserIdentityState("user-1", "01020304"),
                mode = DevicePairingScreen.Mode.HOST_ENROLL,
                selectedTab = DevicePairingScreen.Tab.QR_CODE,
                pairingPayload = payload,
                targetDeviceFingerprint = payload.deviceFingerprint,
                remainingSeconds = 180,
                totalTtlSeconds = 180,
                countdownProgress = 1.0f,
                sasCode = payload.sasCode,
                eventSink = { events.add(it) },
            )

            assertEquals(DevicePairingScreen.Mode.HOST_ENROLL, state.mode)
            assertEquals(DevicePairingScreen.Tab.QR_CODE, state.selectedTab)
            assertEquals(180, state.remainingSeconds)
            assertEquals(1.0f, state.countdownProgress)
            assertFalse(state.isExpired)
            assertEquals("9A2F-4B8C", state.sasCode)
            assertEquals("9A2F-4B8C-1234-5678", state.targetDeviceFingerprint)

            // Test selecting SAS fallback tab
            state.eventSink(DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.SAS_CODE))
            assertEquals(1, events.size)
            assertEquals(DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.SAS_CODE), events[0])

            // Test refreshing QR code
            state.eventSink(DevicePairingScreen.Event.RefreshPairingPayload)
            assertEquals(2, events.size)
            assertEquals(DevicePairingScreen.Event.RefreshPairingPayload, events[1])
        }

        test("constructs scanner authorization state with camera viewfinder and manual SAS entry.") {
            val events = mutableListOf<DevicePairingScreen.Event>()

            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                selectedTab = DevicePairingScreen.Tab.CAMERA_SCANNER,
                isTorchEnabled = false,
                deviceNameInput = "Work Laptop",
                eventSink = { events.add(it) },
            )

            assertEquals(DevicePairingScreen.Mode.SCANNER_AUTHORIZE, state.mode)
            assertEquals(DevicePairingScreen.Tab.CAMERA_SCANNER, state.selectedTab)
            assertFalse(state.isTorchEnabled)

            // Test toggling torch
            state.eventSink(DevicePairingScreen.Event.ToggleTorch)
            assertEquals(1, events.size)
            assertEquals(DevicePairingScreen.Event.ToggleTorch, events[0])

            // Test scanning QR URI
            val sampleUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000"
            state.eventSink(DevicePairingScreen.Event.ScanQrPayload(sampleUri))
            assertEquals(2, events.size)
            assertEquals(DevicePairingScreen.Event.ScanQrPayload(sampleUri), events[1])

            // Test updating SAS input
            state.eventSink(DevicePairingScreen.Event.UpdateSasInput("9A2F-4B8C"))
            assertEquals(3, events.size)
            assertEquals(DevicePairingScreen.Event.UpdateSasInput("9A2F-4B8C"), events[2])

            // Test confirming authorization
            state.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Work Laptop"))
            assertEquals(4, events.size)
            assertEquals(DevicePairingScreen.Event.ConfirmAuthorization("Work Laptop"), events[3])
        }

        test("constructs device management state with enrolled devices and one-click revocation.") {
            val events = mutableListOf<DevicePairingScreen.Event>()

            val enrolledList = listOf(
                EnrolledDeviceState(
                    deviceId = "device-primary-1",
                    deviceName = "Primary Desktop",
                    deviceSigningPublicKeyHex = "11223344",
                    deviceEncryptionPublicKeyHex = "55667788",
                    enrolledAt = 1000L,
                    isCurrentDevice = true,
                    isRevoked = false,
                ),
                EnrolledDeviceState(
                    deviceId = "device-secondary-2",
                    deviceName = "Alice iPad",
                    deviceSigningPublicKeyHex = "99aabbcc",
                    deviceEncryptionPublicKeyHex = "ddeeff00",
                    enrolledAt = 2000L,
                    isCurrentDevice = false,
                    isRevoked = false,
                ),
            )

            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
                enrolledDevices = enrolledList,
                eventSink = { events.add(it) },
            )

            assertEquals(DevicePairingScreen.Mode.DEVICE_MANAGEMENT, state.mode)
            assertEquals(2, state.enrolledDevices.size)

            // Test revoking secondary device
            state.eventSink(DevicePairingScreen.Event.RevokeDevice("device-secondary-2"))
            assertEquals(1, events.size)
            assertEquals(DevicePairingScreen.Event.RevokeDevice("device-secondary-2"), events[0])
        }
    }

    testSuite("Circuit presenter reactive state flow") {
        test("generates host payload with ephemeral key, 180s countdown, and QR metadata.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-1")
            val repo = LavaIdentityRepository(engine)
            val loom = InMemoryMeshLoom(PeerId("peer-test-1"))
            val syncRepo = LavaSyncRepository(engine = engine, loom = loom, identityRepository = repo)
            repo.getOrCreateIdentity()

            val presenter = DevicePairingPresenter(
                identityRepository = repo,
                syncRepository = syncRepo,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL),
            )

            presenter.test {
                var state = awaitItem()
                while (state.pairingPayload == null) {
                    state = awaitItem()
                }

                val payload = state.pairingPayload
                assertNotNull(payload)
                assertTrue(payload.pairingUri.startsWith("lava:pair?"))
                assertTrue(payload.rendezvousToken.isNotBlank())
                assertTrue(state.remainingSeconds in 170..180)
                assertFalse(state.isExpired)

                // Select SAS tab
                state.eventSink(DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.SAS_CODE))
                var sasTabState = awaitItem()
                while (sasTabState.selectedTab != DevicePairingScreen.Tab.SAS_CODE) {
                    sasTabState = awaitItem()
                }
                assertEquals(DevicePairingScreen.Tab.SAS_CODE, sasTabState.selectedTab)

                // Switch mode to Scanner Authorization
                sasTabState.eventSink(DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE))
                var scannerState = awaitItem()
                while (scannerState.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE || scannerState.selectedTab != DevicePairingScreen.Tab.CAMERA_SCANNER) {
                    scannerState = awaitItem()
                }
                assertEquals(DevicePairingScreen.Mode.SCANNER_AUTHORIZE, scannerState.mode)
                assertEquals(DevicePairingScreen.Tab.CAMERA_SCANNER, scannerState.selectedTab)

                // Toggle torch
                scannerState.eventSink(DevicePairingScreen.Event.ToggleTorch)
                var torchState = awaitItem()
                while (!torchState.isTorchEnabled) {
                    torchState = awaitItem()
                }
                assertTrue(torchState.isTorchEnabled)

                // Switch mode to Device Management
                torchState.eventSink(DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT))
                var mgmtState = awaitItem()
                while (mgmtState.mode != DevicePairingScreen.Mode.DEVICE_MANAGEMENT) {
                    mgmtState = awaitItem()
                }
                assertEquals(DevicePairingScreen.Mode.DEVICE_MANAGEMENT, mgmtState.mode)
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("completes scanner authorization via scanned QR payload.") {
            val loomHost = InMemoryMeshLoom(PeerId("peer-host-test2"))
            val loomJoiner = InMemoryMeshLoom(PeerId("peer-joiner-test2"))

            val storeHost = InMemoryDurableStore()
            val engineHost = LavaEngine(store = storeHost, peerId = "peer-host-test2")
            val repoHost = LavaIdentityRepository(engineHost)
            val syncRepoHost = LavaSyncRepository(engine = engineHost, loom = loomHost, identityRepository = repoHost)
            repoHost.getOrCreateIdentity()
            val hostPayload = repoHost.generatePairingPayload(ttlSeconds = 180)
            val hostHandle = syncRepoHost.startPairingHost(hostPayload, onEnrollingDeviceDiscovered = { _, _, _ -> }, onPairingCompleted = {})

            val storeJoiner = InMemoryDurableStore()
            val engineJoiner = LavaEngine(store = storeJoiner, peerId = "peer-joiner-test2")
            val repoJoiner = LavaIdentityRepository(engineJoiner)
            val syncRepoJoiner = LavaSyncRepository(engine = engineJoiner, loom = loomJoiner, identityRepository = repoJoiner)
            repoJoiner.getOrCreateIdentity()

            val presenter = DevicePairingPresenter(
                identityRepository = repoJoiner,
                syncRepository = syncRepoJoiner,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            try {
                presenter.test(timeout = 15.seconds) {
                    var state = awaitItem()
                    while (state.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                        state = awaitItem()
                    }

                    state.eventSink(DevicePairingScreen.Event.ScanQrPayload(hostPayload.pairingUri))

                    var scannedState = awaitItem()
                    while (scannedState.scannedPayload == null || !scannedState.isSasValid) {
                        scannedState = awaitItem()
                    }
                    assertNotNull(scannedState.scannedPayload)
                    assertTrue(scannedState.isSasValid)

                    scannedState.eventSink(DevicePairingScreen.Event.SetDeviceNameInput("iPhone 16 Pro"))
                    var nameUpdated = awaitItem()
                    while (nameUpdated.deviceNameInput != "iPhone 16 Pro") {
                        nameUpdated = awaitItem()
                    }

                    nameUpdated.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("iPhone 16 Pro"))
                    var authState = awaitItem()
                    while (!authState.isPairingSuccessful) {
                        authState = awaitItem()
                    }
                    assertTrue(authState.isPairingSuccessful)

                    val devices = repoJoiner.enrolledDevices.value
                    assertTrue(devices.any { it.deviceName == "iPhone 16 Pro" })
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                hostHandle.close()
                engineJoiner.close()
                engineHost.close()
            }
        }

        test("manages device revocation through repository updates.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-3")
            val repo = LavaIdentityRepository(engine)
            val loom = InMemoryMeshLoom(PeerId("peer-test-3"))
            val syncRepo = LavaSyncRepository(engine = engine, loom = loom, identityRepository = repo)
            repo.getOrCreateIdentity()
            val secondary = repo.enrollDevice("Test iPad", "aabbcc11", "ddeeff22")

            val presenter = DevicePairingPresenter(
                identityRepository = repo,
                syncRepository = syncRepo,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
            )

            presenter.test {
                var state = awaitItem()
                while (state.enrolledDevices.none { it.deviceId == secondary.deviceId }) {
                    state = awaitItem()
                }

                val enrolled = state.enrolledDevices.find { it.deviceId == secondary.deviceId }
                assertNotNull(enrolled)
                assertFalse(enrolled.isRevoked)

                state.eventSink(DevicePairingScreen.Event.RevokeDevice(secondary.deviceId))
                var revokedState = awaitItem()
                while (revokedState.enrolledDevices.find { it.deviceId == secondary.deviceId }?.isRevoked != true) {
                    revokedState = awaitItem()
                }
                val revoked = revokedState.enrolledDevices.find { it.deviceId == secondary.deviceId }
                assertNotNull(revoked)
                assertTrue(revoked.isRevoked)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Live multi-instance device pairing handshake over Loom") {
        test("two presenter instances complete live pairing handshake and certificate delegation.") {
            val loomEnrolling = InMemoryMeshLoom(PeerId("enrolling-peer"))
            val loomAuthorizing = InMemoryMeshLoom(PeerId("authorizing-peer"))

            val storeAuthorizing = InMemoryDurableStore()
            val engineAuthorizing = LavaEngine(store = storeAuthorizing, peerId = "authorizing-peer")
            val repoAuthorizing = LavaIdentityRepository(engineAuthorizing)
            val syncAuthorizing = LavaSyncRepository(engine = engineAuthorizing, loom = loomAuthorizing, identityRepository = repoAuthorizing)
            repoAuthorizing.getOrCreateIdentity()

            val storeEnrolling = InMemoryDurableStore()
            val engineEnrolling = LavaEngine(store = storeEnrolling, peerId = "enrolling-peer")
            val repoEnrolling = LavaIdentityRepository(engineEnrolling)
            val syncEnrolling = LavaSyncRepository(engine = engineEnrolling, loom = loomEnrolling, identityRepository = repoEnrolling)
            repoEnrolling.getOrCreateIdentity()

            val presenterEnrolling = DevicePairingPresenter(
                identityRepository = repoEnrolling,
                syncRepository = syncEnrolling,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL),
            )

            val presenterAuthorizing = DevicePairingPresenter(
                identityRepository = repoAuthorizing,
                syncRepository = syncAuthorizing,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            try {
                presenterEnrolling.test(timeout = 15.seconds) {
                    var enrollingState = awaitItem()
                    while (enrollingState.pairingPayload == null) {
                        enrollingState = awaitItem()
                    }

                    val payload = enrollingState.pairingPayload
                    assertNotNull(payload)
                    assertTrue(payload.pairingUri.isNotBlank())

                    presenterAuthorizing.test(timeout = 15.seconds) {
                        var authState = awaitItem()
                        while (authState.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                            authState = awaitItem()
                        }

                        // Authorizing device scans QR code
                        authState.eventSink(DevicePairingScreen.Event.ScanQrPayload(payload.pairingUri))

                        var authScannedState = awaitItem()
                        while (authScannedState.scannedPayload == null || !authScannedState.isSasValid) {
                            authScannedState = awaitItem()
                        }

                        // Authorizing device gives friendly name and confirms authorization
                        authScannedState.eventSink(DevicePairingScreen.Event.SetDeviceNameInput("Alice MacBook"))
                        var nameState = awaitItem()
                        while (nameState.deviceNameInput != "Alice MacBook") {
                            nameState = awaitItem()
                        }

                        nameState.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Alice MacBook"))

                        var authCompleteState = awaitItem()
                        while (!authCompleteState.isPairingSuccessful) {
                            authCompleteState = awaitItem()
                        }
                        assertTrue(authCompleteState.isPairingSuccessful)

                        // Verify authorizing device now lists enrolled device
                        val authEnrolled = repoAuthorizing.enrolledDevices.value
                        assertTrue(authEnrolled.any { it.deviceName == "Alice MacBook" })
                        cancelAndIgnoreRemainingEvents()
                    }

                    // Verify enrolling device received authorization and updated identity
                    var enrollingSuccessState = awaitItem()
                    while (!enrollingSuccessState.isPairingSuccessful) {
                        enrollingSuccessState = awaitItem()
                    }
                    assertTrue(enrollingSuccessState.isPairingSuccessful)

                    // Verify enrolled devices list is symmetric on enrolling device
                    val enrollingEnrolled = repoEnrolling.enrolledDevices.value
                    assertTrue(enrollingEnrolled.any { it.deviceName == "Alice MacBook" && it.isCurrentDevice })
                    assertTrue(enrollingEnrolled.any { it.deviceName == "Primary Workstation" && !it.isCurrentDevice })
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                engineEnrolling.close()
                engineAuthorizing.close()
            }
        }

        test("two presenter instances complete zero-prompt pairing using autonomously advertised device name.") {
            val loomEnrolling = InMemoryMeshLoom(PeerId("enrolling-peer-zp"))
            val loomAuthorizing = InMemoryMeshLoom(PeerId("authorizing-peer-zp"))

            val storeAuthorizing = InMemoryDurableStore()
            val engineAuthorizing = LavaEngine(store = storeAuthorizing, peerId = "authorizing-peer-zp")
            val repoAuthorizing = LavaIdentityRepository(engineAuthorizing)
            val syncAuthorizing = LavaSyncRepository(engine = engineAuthorizing, loom = loomAuthorizing, identityRepository = repoAuthorizing)
            repoAuthorizing.getOrCreateIdentity()

            val storeEnrolling = InMemoryDurableStore()
            val engineEnrolling = LavaEngine(store = storeEnrolling, peerId = "enrolling-peer-zp")
            val repoEnrolling = LavaIdentityRepository(engineEnrolling)
            val syncEnrolling = LavaSyncRepository(engine = engineEnrolling, loom = loomEnrolling, identityRepository = repoEnrolling)
            repoEnrolling.getOrCreateIdentity()
            repoEnrolling.updateCurrentDeviceName("Alice iPad Mini")

            val presenterEnrolling = DevicePairingPresenter(
                identityRepository = repoEnrolling,
                syncRepository = syncEnrolling,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL),
            )

            val presenterAuthorizing = DevicePairingPresenter(
                identityRepository = repoAuthorizing,
                syncRepository = syncAuthorizing,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            try {
                presenterEnrolling.test(timeout = 15.seconds) {
                    var enrollingState = awaitItem()
                    while (enrollingState.pairingPayload == null) {
                        enrollingState = awaitItem()
                    }
                    val payload = enrollingState.pairingPayload
                    assertNotNull(payload)

                    presenterAuthorizing.test(timeout = 15.seconds) {
                        var authState = awaitItem()
                        while (authState.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                            authState = awaitItem()
                        }

                        // Scan QR code
                        authState.eventSink(DevicePairingScreen.Event.ScanQrPayload(payload.pairingUri))

                        // Wait for advertised device name to be captured
                        var authScannedState = awaitItem()
                        while (authScannedState.targetDeviceName != "Alice iPad Mini") {
                            authScannedState = awaitItem()
                        }
                        assertEquals("Alice iPad Mini", authScannedState.targetDeviceName)

                        // Zero-prompt authorization: confirm directly without typing device name
                        authScannedState.eventSink(DevicePairingScreen.Event.ConfirmAuthorization())

                        var authCompleteState = awaitItem()
                        while (!authCompleteState.isPairingSuccessful) {
                            authCompleteState = awaitItem()
                        }
                        assertTrue(authCompleteState.isPairingSuccessful)

                        // Verify device enrolled under advertised name on primary
                        val authEnrolled = repoAuthorizing.enrolledDevices.value
                        assertTrue(authEnrolled.any { it.deviceName == "Alice iPad Mini" })
                        cancelAndIgnoreRemainingEvents()
                    }

                    var enrollingSuccessState = awaitItem()
                    while (!enrollingSuccessState.isPairingSuccessful) {
                        enrollingSuccessState = awaitItem()
                    }
                    assertTrue(enrollingSuccessState.isPairingSuccessful)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                engineEnrolling.close()
                engineAuthorizing.close()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches UI events for mode switching, sub-tabs, torch, and device revocation.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val enrolledList = listOf(
                EnrolledDeviceState(
                    deviceId = "device-1",
                    deviceName = "Primary Laptop",
                    deviceSigningPublicKeyHex = "11223344",
                    deviceEncryptionPublicKeyHex = "55667788",
                    enrolledAt = 1000L,
                    isCurrentDevice = true,
                    isRevoked = false,
                ),
                EnrolledDeviceState(
                    deviceId = "device-2",
                    deviceName = "Secondary Tablet",
                    deviceSigningPublicKeyHex = "99aabbcc",
                    deviceEncryptionPublicKeyHex = "ddeeff00",
                    enrolledAt = 2000L,
                    isCurrentDevice = false,
                    isRevoked = false,
                ),
            )

            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.HOST_ENROLL,
                selectedTab = DevicePairingScreen.Tab.QR_CODE,
                enrolledDevices = enrolledList,
                isExpired = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                // Click mode tabs
                onNodeWithText("Authorize Device").performClick()
                events.assertEvent(DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE))

                onNodeWithText("Enrolled Devices").performClick()
                events.assertEvents(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
                )

                // Click sub tabs
                onNodeWithText("Short Auth Code (SAS)").performClick()
                events.assertEvents(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
                    DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.SAS_CODE),
                )

                // Click refresh QR button
                onNodeWithText("Generate New Code").performClick()
                events.assertEvents(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
                    DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.SAS_CODE),
                    DevicePairingScreen.Event.RefreshPairingPayload,
                )
            }
        }

        test("dispatches UI events for scanner authorization and simulated QR input.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                selectedTab = DevicePairingScreen.Tab.CAMERA_SCANNER,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                // Click torch toggle
                onNodeWithContentDescription("Toggle Torch").performClick()
                events.assertEvent(DevicePairingScreen.Event.ToggleTorch)

                // Enter simulated QR URI and submit
                onNodeWithText("Paste 'lava:pair?...' QR URI to simulate camera scan").performTextInput("lava:pair?k=test&r=123&t=180")
                onNodeWithText("Process QR Code").performClick()
                events.assertEvents(
                    DevicePairingScreen.Event.ToggleTorch,
                    DevicePairingScreen.Event.ScanQrPayload("lava:pair?k=test&r=123&t=180"),
                )
            }
        }

        test("dispatches UI events for device revocation in device management panel.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val enrolledList = listOf(
                EnrolledDeviceState(
                    deviceId = "device-1",
                    deviceName = "Primary Laptop",
                    deviceSigningPublicKeyHex = "11223344",
                    deviceEncryptionPublicKeyHex = "55667788",
                    enrolledAt = 1000L,
                    isCurrentDevice = true,
                    isRevoked = false,
                ),
                EnrolledDeviceState(
                    deviceId = "device-2",
                    deviceName = "Secondary Tablet",
                    deviceSigningPublicKeyHex = "99aabbcc",
                    deviceEncryptionPublicKeyHex = "ddeeff00",
                    enrolledAt = 2000L,
                    isCurrentDevice = false,
                    isRevoked = false,
                ),
            )

            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
                enrolledDevices = enrolledList,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                // Click revoke button for secondary device
                onNodeWithText("Revoke").performClick()
                events.assertEvent(DevicePairingScreen.Event.RevokeDevice("device-2"))
            }
        }

        test("renders copy pairing URI button and text on host enrollment screen.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val sampleUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000"
            val payload = PairingPayloadState(
                rendezvousToken = "rendezvous-123456",
                masterPublicKeyHex = "0102030405060708",
                sasCode = "9A2F-4B8C",
                expiresAt = 180000L,
                pairingUri = sampleUri,
                ephemeralPublicKeyHex = "ephemeralKey",
                deviceFingerprint = "9A2F-4B8C-1234-5678",
            )
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.HOST_ENROLL,
                selectedTab = DevicePairingScreen.Tab.QR_CODE,
                pairingPayload = payload,
                remainingSeconds = 175,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithText(sampleUri).assertExists()
                onNodeWithText("Copy Pairing URI").performClick()
                onNodeWithText("Copied Pairing URI!").assertExists()
            }
        }

        test("renders copy SAS code button and text on SAS tab.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.HOST_ENROLL,
                selectedTab = DevicePairingScreen.Tab.SAS_CODE,
                sasCode = "9A2F-4B8C",
                remainingSeconds = 175,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onAllNodesWithText("9A2F-4B8C").assertCountEquals(2)
                onNodeWithText("Copy SAS Code").performClick()
                onNodeWithText("Copied SAS Code!").assertExists()
            }
        }

        test("renders and edits local device name in top header card.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State(
                currentDeviceName = "My Primary Machine",
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithText("This Device Name").assertExists()
                onNodeWithText("My Primary Machine").assertExists()

                // Click Edit Name
                onNodeWithText("Edit Name").performClick()

                // Change text input and save
                onNodeWithText("My Primary Machine").performTextReplacement("My Primary Machine Updated")
                onNodeWithText("Save").performClick()

                events.assertEvent(DevicePairingScreen.Event.UpdateCurrentDeviceName("My Primary Machine Updated"))
            }
        }

        test("renders read-only advertised name badge and confirms authorization in scanner panel.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val samplePayload = PairingPayloadState(
                rendezvousToken = "token-123",
                masterPublicKeyHex = "aabbcc",
                sasCode = "1234-5678",
                expiresAt = 1000L,
                pairingUri = "lava:pair?k=1&r=2&t=3",
                ephemeralPublicKeyHex = "key",
                deviceFingerprint = "fingerprint-xyz",
            )
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                scannedPayload = samplePayload,
                targetDeviceName = "Bob Pixel Tablet",
                targetDeviceFingerprint = "fingerprint-xyz",
                isSasValid = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithText("Enrolling Device").assertExists()
                onNodeWithText("Bob Pixel Tablet").assertExists()
                onNodeWithText("Target Fingerprint: fingerprint-xyz").assertExists()

                onNodeWithText("Authorize & Issue Certificate").performClick()
                events.assertEvent(DevicePairingScreen.Event.ConfirmAuthorization("Bob Pixel Tablet"))
            }
        }
    }
}
