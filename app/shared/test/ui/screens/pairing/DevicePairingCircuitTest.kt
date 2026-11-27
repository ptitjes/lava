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
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.app.di.createTestCoreGraph
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.ui.screens.onboarding.defaultDeviceName
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

            assertTrue(state is DevicePairingScreen.State.HostEnroll)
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

            assertTrue(state is DevicePairingScreen.State.ScannerAuthorize)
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

            assertTrue(state is DevicePairingScreen.State.DeviceManagement)
            assertEquals(DevicePairingScreen.Mode.DEVICE_MANAGEMENT, state.mode)
            assertEquals(2, state.enrolledDevices.size)

            // Test revoking secondary device
            state.eventSink(DevicePairingScreen.Event.RevokeDevice("device-secondary-2"))
            assertEquals(1, events.size)
            assertEquals(DevicePairingScreen.Event.RevokeDevice("device-secondary-2"), events[0])
        }
    }

    testSuite("Circuit presenter reactive state flow") {
        fun samplePayload(suffix: String = "1") = PairingPayloadState(
            rendezvousToken = "rendezvous-$suffix",
            masterPublicKeyHex = "0102030405060708",
            sasCode = "9A2F-4B8C",
            expiresAt = 180000L,
            pairingUri = "lava:pair?k=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef&r=rendezvous-$suffix&t=180000",
            ephemeralPublicKeyHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            deviceFingerprint = "9A2F-4B8C-1234-5678",
        )

        fun mockIdentityStore(peerId: String = "peer-test"): IdentityStore {
            val identity = UserIdentityState(
                userId = "user-$peerId",
                masterPublicKeyHex = "0102030405060708",
                deviceSigningPublicKeyHex = "aabbccdd",
                deviceEncryptionPublicKeyHex = "11223344",
            )
            val identityFlow = MutableStateFlow<UserIdentityState?>(identity)
            return mock {
                every { identityState } returns identityFlow
                everySuspend { getOrCreateIdentity() } returns identity
            }
        }

        fun mockDeviceRegistryStore(
            devicesFlow: MutableStateFlow<List<EnrolledDeviceState>> = MutableStateFlow(emptyList()),
        ): DeviceRegistryStore {
            return mock {
                every { enrolledDevices } returns devicesFlow
                everySuspend { revokeDevice(any()) } calls { (deviceId: String) ->
                    devicesFlow.value = devicesFlow.value.map {
                        if (it.deviceId == deviceId) it.copy(isRevoked = true) else it
                    }
                    true
                }
            }
        }

        fun mockCoordinator(
            payload: PairingPayloadState = samplePayload(),
            devicesFlow: MutableStateFlow<List<EnrolledDeviceState>>? = null,
        ): DevicePairingCoordinator {
            var refreshCounter = 0
            val hostSessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
            val joinerSessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
            return mock {
                everySuspend { generatePairingPayload(any()) } calls { (_: Long) ->
                    refreshCounter++
                    if (refreshCounter == 1) payload else samplePayload("$refreshCounter")
                }
                everySuspend { startPairingHostSession(any()) } returns mock {
                    every { state } returns hostSessionState
                    every { close() } returns Unit
                }
                everySuspend { createPairingJoinerSession(any<PairingPayloadState>()) } returns mock {
                    every { state } returns joinerSessionState
                    everySuspend { confirmDelegation(any()) } calls { (deviceName: String?) ->
                        val enrolled = EnrolledDeviceState(
                            deviceId = "device-authorized",
                            deviceName = deviceName ?: "Lava Device",
                            deviceSigningPublicKeyHex = "aabbcc11",
                            deviceEncryptionPublicKeyHex = "ddeeff22",
                            enrolledAt = 2000L,
                        )
                        devicesFlow?.let { it.value = it.value + enrolled }
                        joinerSessionState.value = DevicePairingState.Completed
                    }
                    every { close() } returns Unit
                }
            }
        }

        test("generates host payload with ephemeral key, 180s countdown, and QR metadata.") {
            val identityStore = mockIdentityStore("peer-test-1")
            val deviceRegistryStore = mockDeviceRegistryStore()
            val coordinator = mockCoordinator()

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                devicePairingCoordinator = coordinator,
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
                assertTrue(state.remainingSeconds in 1..180)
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
            val hostPayload = samplePayload("host-2")
            val identityStoreJoiner = mockIdentityStore("peer-joiner-test2")
            val devicesFlowJoiner = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
            val deviceRegistryStoreJoiner = mockDeviceRegistryStore(devicesFlowJoiner)
            val coordinatorJoiner = mockCoordinator(hostPayload, devicesFlowJoiner)

            val presenter = DevicePairingPresenter(
                identityStore = identityStoreJoiner,
                deviceRegistryStore = deviceRegistryStoreJoiner,
                devicePairingCoordinator = coordinatorJoiner,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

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

                val devices = deviceRegistryStoreJoiner.enrolledDevices.value
                assertTrue(devices.any { it.deviceName == "iPhone 16 Pro" })
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("manages device revocation through repository updates.") {
            val secondary = EnrolledDeviceState(
                deviceId = "device-secondary-1",
                deviceName = "Test iPad",
                deviceSigningPublicKeyHex = "aabbcc11",
                deviceEncryptionPublicKeyHex = "ddeeff22",
                enrolledAt = 1000L,
            )
            val identityStore = mockIdentityStore("peer-test-3")
            val deviceRegistryStore = mockDeviceRegistryStore(MutableStateFlow(listOf(secondary)))
            val coordinator = mockCoordinator()

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                devicePairingCoordinator = coordinator,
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

        test("handles expiration countdown and payload refresh.") {
            val identityStore = mockIdentityStore("peer-countdown-test")
            val deviceRegistryStore = mockDeviceRegistryStore()
            val coordinator = mockCoordinator()

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                devicePairingCoordinator = coordinator,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL),
            )

            presenter.test(timeout = 15.seconds) {
                var state = awaitItem()
                while (state.pairingPayload == null) {
                    state = awaitItem()
                }
                assertTrue(state is DevicePairingScreen.State.HostEnroll)
                val initialUri = state.pairingPayload?.pairingUri

                // Simulate countdown expiration via TickTimer event
                state.eventSink(DevicePairingScreen.Event.TickTimer(remainingSeconds = 0))
                var expiredState = awaitItem()
                while (!expiredState.isExpired) {
                    expiredState = awaitItem()
                }
                assertTrue(expiredState.isExpired)
                assertEquals(0, expiredState.remainingSeconds)
                assertEquals(0f, expiredState.countdownProgress)

                // Refresh payload
                expiredState.eventSink(DevicePairingScreen.Event.RefreshPairingPayload)
                var refreshedState = awaitItem()
                while (refreshedState.isExpired || refreshedState.pairingPayload?.pairingUri == initialUri) {
                    refreshedState = awaitItem()
                }
                assertFalse(refreshedState.isExpired)
                assertEquals(180, refreshedState.remainingSeconds)
                assertEquals(1.0f, refreshedState.countdownProgress)
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("recovers from scanner authorization error on subsequent valid QR scan.") {
            val hostPayload = samplePayload("host-err")
            val identityStoreJoiner = mockIdentityStore("peer-joiner-err-test")
            val devicesFlowJoiner = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
            val deviceRegistryStoreJoiner = mockDeviceRegistryStore(devicesFlowJoiner)
            val coordinatorJoiner = mockCoordinator(hostPayload, devicesFlowJoiner)

            val presenter = DevicePairingPresenter(
                identityStore = identityStoreJoiner,
                deviceRegistryStore = deviceRegistryStoreJoiner,
                devicePairingCoordinator = coordinatorJoiner,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            presenter.test(timeout = 15.seconds) {
                var state = awaitItem()
                while (state.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                    state = awaitItem()
                }
                assertTrue(state is DevicePairingScreen.State.ScannerAuthorize)

                // Scan invalid QR URI
                state.eventSink(DevicePairingScreen.Event.ScanQrPayload("invalid:not-a-pairing-uri"))
                var errorState = awaitItem()
                while (errorState.errorMessage == null) {
                    errorState = awaitItem()
                }
                assertEquals("Invalid pairing QR code format", errorState.errorMessage)

                // Recover by scanning valid QR URI
                errorState.eventSink(DevicePairingScreen.Event.ScanQrPayload(hostPayload.pairingUri))
                var recoveredState = awaitItem()
                while (recoveredState.errorMessage != null || recoveredState.scannedPayload == null) {
                    recoveredState = awaitItem()
                }
                assertNull(recoveredState.errorMessage)
                assertNotNull(recoveredState.scannedPayload)
                assertTrue(recoveredState.isSasValid)
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("verifies Short Authentication Code input matching in scanner mode.") {
            val hostPayload = samplePayload("sas-match")
            val identityStore = mockIdentityStore("peer-sas-match-test")
            val devicesFlow = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
            val deviceRegistryStore = mockDeviceRegistryStore(devicesFlow)
            val coordinator = mockCoordinator(hostPayload, devicesFlow)

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                devicePairingCoordinator = coordinator,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            presenter.test {
                var state = awaitItem()
                while (state.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                    state = awaitItem()
                }

                // Switch to manual SAS entry tab
                state.eventSink(DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.MANUAL_ENTRY))
                var manualTabState = awaitItem()
                while (manualTabState.selectedTab != DevicePairingScreen.Tab.MANUAL_ENTRY) {
                    manualTabState = awaitItem()
                }

                // Scan QR payload to prime expected SAS
                manualTabState.eventSink(DevicePairingScreen.Event.ScanQrPayload(hostPayload.pairingUri))
                var primedState = awaitItem()
                while (primedState.scannedPayload == null) {
                    primedState = awaitItem()
                }

                // Enter non-matching SAS code
                primedState.eventSink(DevicePairingScreen.Event.UpdateSasInput("0000-0000"))
                var wrongSasState = awaitItem()
                while (wrongSasState.sasInput != "0000-0000" || wrongSasState.isSasValid) {
                    wrongSasState = awaitItem()
                }
                assertFalse(wrongSasState.isSasValid)

                // Enter matching SAS code
                val expectedSas = primedState.scannedPayload!!.sasCode
                wrongSasState.eventSink(DevicePairingScreen.Event.UpdateSasInput(expectedSas))
                var matchSasState = awaitItem()
                while (!matchSasState.isSasValid || matchSasState.sasInput != expectedSas) {
                    matchSasState = awaitItem()
                }
                assertTrue(matchSasState.isSasValid)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Live multi-instance device pairing handshake over Loom") {
        test("two presenter instances complete live pairing handshake and certificate delegation.") {
            val wsAuthorizing = createTestCoreGraph(peerId = "authorizing-peer")
            val identityAuthorizing = wsAuthorizing.identityStore
            val registryAuthorizing = wsAuthorizing.deviceRegistryStore
            val coordinatorAuthorizing = wsAuthorizing.devicePairingCoordinator
            identityAuthorizing.getOrCreateIdentity()

            val wsEnrolling = createTestCoreGraph(peerId = "enrolling-peer")
            val identityEnrolling = wsEnrolling.identityStore
            val registryEnrolling = wsEnrolling.deviceRegistryStore
            val coordinatorEnrolling = wsEnrolling.devicePairingCoordinator
            identityEnrolling.getOrCreateIdentity()

            val presenterEnrolling = DevicePairingPresenter(
                identityStore = identityEnrolling,
                deviceRegistryStore = registryEnrolling,
                devicePairingCoordinator = coordinatorEnrolling,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL),
            )

            val presenterAuthorizing = DevicePairingPresenter(
                identityStore = identityAuthorizing,
                deviceRegistryStore = registryAuthorizing,
                devicePairingCoordinator = coordinatorAuthorizing,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            try {
                presenterEnrolling.test(timeout = 30.seconds) {
                    var enrollingState = awaitItem()
                    while (enrollingState.pairingPayload == null) {
                        enrollingState = awaitItem()
                    }

                    val payload = enrollingState.pairingPayload
                    assertNotNull(payload)
                    assertTrue(payload.pairingUri.isNotBlank())

                    presenterAuthorizing.test(timeout = 30.seconds) {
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
                        val authEnrolled = registryAuthorizing.enrolledDevices.value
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
                    val enrollingEnrolled = registryEnrolling.enrolledDevices.value
                    assertTrue(enrollingEnrolled.any { it.deviceName == "Alice MacBook" && it.isCurrentDevice })
                    assertTrue(enrollingEnrolled.any { it.deviceName == "Primary Workstation" && !it.isCurrentDevice })
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                wsEnrolling.close()
                wsAuthorizing.close()
            }
        }

        test("two presenter instances complete zero-prompt pairing using autonomously advertised device name.") {
            val wsAuthorizing = createTestCoreGraph(peerId = "authorizing-peer-zp")
            val identityAuthorizing = wsAuthorizing.identityStore
            val registryAuthorizing = wsAuthorizing.deviceRegistryStore
            val coordinatorAuthorizing = wsAuthorizing.devicePairingCoordinator
            identityAuthorizing.getOrCreateIdentity()

            val wsEnrolling = createTestCoreGraph(peerId = "enrolling-peer-zp")
            val identityEnrolling = wsEnrolling.identityStore
            val registryEnrolling = wsEnrolling.deviceRegistryStore
            val coordinatorEnrolling = wsEnrolling.devicePairingCoordinator
            identityEnrolling.getOrCreateIdentity()
            registryEnrolling.updateCurrentDeviceName("Alice iPad Mini")

            val presenterEnrolling = DevicePairingPresenter(
                identityStore = identityEnrolling,
                deviceRegistryStore = registryEnrolling,
                devicePairingCoordinator = coordinatorEnrolling,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL),
            )

            val presenterAuthorizing = DevicePairingPresenter(
                identityStore = identityAuthorizing,
                deviceRegistryStore = registryAuthorizing,
                devicePairingCoordinator = coordinatorAuthorizing,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            try {
                presenterEnrolling.test(timeout = 30.seconds) {
                    var enrollingState = awaitItem()
                    while (enrollingState.pairingPayload == null) {
                        enrollingState = awaitItem()
                    }
                    val payload = enrollingState.pairingPayload
                    assertNotNull(payload)

                    presenterAuthorizing.test(timeout = 30.seconds) {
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
                        io.kotest.assertions.nondeterministic.until(5.seconds) {
                            registryAuthorizing.enrolledDevices.value.any { it.deviceName == "Alice iPad Mini" }
                        }
                        val authEnrolled = registryAuthorizing.enrolledDevices.value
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
                wsEnrolling.close()
                wsAuthorizing.close()
            }
        }

        test("enroll-only onboarding flow prefills OS hostname, mirrors Device Name, starts CoreGraph, and opens Workbench.") {
            val wsAuthorizing = createTestCoreGraph(peerId = "authorizing-peer-enroll-only")
            val identityAuthorizing = wsAuthorizing.identityStore
            val coordinatorAuthorizing = wsAuthorizing.devicePairingCoordinator
            identityAuthorizing.getOrCreateIdentity()

            val wsEnrolling = createTestCoreGraph(peerId = "enrolling-peer-enroll-only", autoStart = false)
            val identityEnrolling = wsEnrolling.identityStore
            val registryEnrolling = wsEnrolling.deviceRegistryStore
            val settingsEnrolling = wsEnrolling.settingsStore
            val coordinatorEnrolling = wsEnrolling.devicePairingCoordinator

            val navigator = FakeNavigator(
                DevicePairingScreen(
                    initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
                    enrollOnly = true,
                ),
            )
            var coreStarted = false

            val presenterEnrolling = DevicePairingPresenter(
                identityStore = identityEnrolling,
                deviceRegistryStore = registryEnrolling,
                devicePairingCoordinator = coordinatorEnrolling,
                screen = DevicePairingScreen(
                    initialMode = DevicePairingScreen.Mode.HOST_ENROLL,
                    enrollOnly = true,
                ),
                settingsStore = settingsEnrolling,
                onStartCore = { coreStarted = true },
                navigator = navigator,
            )

            val presenterAuthorizing = DevicePairingPresenter(
                identityStore = identityAuthorizing,
                deviceRegistryStore = wsAuthorizing.deviceRegistryStore,
                devicePairingCoordinator = coordinatorAuthorizing,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
            )

            try {
                presenterEnrolling.test(timeout = 30.seconds) {
                    var enrollingState = awaitItem()
                    assertEquals(defaultDeviceName(), enrollingState.currentDeviceName)
                    assertTrue(enrollingState.enrollOnly)

                    enrollingState.eventSink(DevicePairingScreen.Event.UpdateCurrentDeviceName("My New Laptop"))

                    while (enrollingState.pairingPayload == null || enrollingState.currentDeviceName != "My New Laptop") {
                        enrollingState = awaitItem()
                    }
                    io.kotest.assertions.nondeterministic.until(5.seconds) {
                        settingsEnrolling.slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice).state.value.deviceName == "My New Laptop" &&
                            registryEnrolling.enrolledDevices.value.any { it.isCurrentDevice && it.deviceName == "My New Laptop" }
                    }

                    val payload = enrollingState.pairingPayload
                    assertNotNull(payload)

                    presenterAuthorizing.test(timeout = 30.seconds) {
                        var authState = awaitItem()
                        while (authState.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                            authState = awaitItem()
                        }

                        authState.eventSink(DevicePairingScreen.Event.ScanQrPayload(payload.pairingUri))

                        var authScannedState = awaitItem()
                        while (authScannedState.scannedPayload == null) {
                            authScannedState = awaitItem()
                        }

                        authScannedState.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("My New Laptop"))

                        var authCompleteState = awaitItem()
                        while (!authCompleteState.isPairingSuccessful) {
                            authCompleteState = awaitItem()
                        }
                        cancelAndIgnoreRemainingEvents()
                    }

                    val resetEvent = navigator.awaitResetRoot()
                    assertEquals(WorkbenchScreen(showUsageTourPrompt = true), resetEvent.newRoot)
                    assertTrue(coreStarted)
                    assertNotNull(identityEnrolling.identityState.value)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                wsEnrolling.close()
                wsAuthorizing.close()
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

        test("omits mode header tabs including Authorize another device when enrollOnly is true.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State.HostEnroll(
                currentDeviceName = "My Laptop",
                enrollOnly = true,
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
                onNodeWithText("My Laptop").assertExists()
                onNodeWithText("Authorize another device").assertDoesNotExist()
            }
        }
    }
}
