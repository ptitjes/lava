package io.github.ptitjes.lava.ui.screens.pairing

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.theme.LavaTheme
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.ext.identity.PairingQRCode
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val DevicePairingCircuitTest by testSuite {

    testSuite("Screen contract & state structure") {
        test("constructs host enrollment state with 180s countdown progress and QR payload.") {
            val events = mutableListOf<DevicePairingUiEvent>()

            val payload = PairingPayloadState(
                rendezvousToken = "rendezvous-123456",
                masterPublicKeyHex = "0102030405060708",
                sasCode = "9A2F-4B8C",
                expiresAt = 180000L,
                pairingUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000",
                ephemeralPublicKeyHex = "ephemeralKey",
                deviceFingerprint = "9A2F-4B8C-1234-5678",
            )

            val state = DevicePairingUiState(
                localUser = UserIdentityState("user-1", "01020304"),
                mode = PairingMode.HOST_ENROLL,
                selectedTab = PairingTab.QR_CODE,
                pairingPayload = payload,
                targetDeviceFingerprint = payload.deviceFingerprint,
                remainingSeconds = 180,
                totalTtlSeconds = 180,
                countdownProgress = 1.0f,
                sasCode = payload.sasCode,
                eventSink = { events.add(it) },
            )

            assertEquals(PairingMode.HOST_ENROLL, state.mode)
            assertEquals(PairingTab.QR_CODE, state.selectedTab)
            assertEquals(180, state.remainingSeconds)
            assertEquals(1.0f, state.countdownProgress)
            assertFalse(state.isExpired)
            assertEquals("9A2F-4B8C", state.sasCode)
            assertEquals("9A2F-4B8C-1234-5678", state.targetDeviceFingerprint)

            // Test selecting SAS fallback tab
            state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE))
            assertEquals(1, events.size)
            assertEquals(DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE), events[0])

            // Test refreshing QR code
            state.eventSink(DevicePairingUiEvent.RefreshPairingPayload)
            assertEquals(2, events.size)
            assertEquals(DevicePairingUiEvent.RefreshPairingPayload, events[1])
        }

        test("constructs scanner authorization state with camera viewfinder and manual SAS entry.") {
            val events = mutableListOf<DevicePairingUiEvent>()

            val state = DevicePairingUiState(
                mode = PairingMode.SCANNER_AUTHORIZE,
                selectedTab = PairingTab.CAMERA_SCANNER,
                isTorchEnabled = false,
                deviceNameInput = "Work Laptop",
                eventSink = { events.add(it) },
            )

            assertEquals(PairingMode.SCANNER_AUTHORIZE, state.mode)
            assertEquals(PairingTab.CAMERA_SCANNER, state.selectedTab)
            assertFalse(state.isTorchEnabled)

            // Test toggling torch
            state.eventSink(DevicePairingUiEvent.ToggleTorch)
            assertEquals(1, events.size)
            assertEquals(DevicePairingUiEvent.ToggleTorch, events[0])

            // Test scanning QR URI
            val sampleUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000"
            state.eventSink(DevicePairingUiEvent.ScanQrPayload(sampleUri))
            assertEquals(2, events.size)
            assertEquals(DevicePairingUiEvent.ScanQrPayload(sampleUri), events[1])

            // Test updating SAS input
            state.eventSink(DevicePairingUiEvent.UpdateSasInput("9A2F-4B8C"))
            assertEquals(3, events.size)
            assertEquals(DevicePairingUiEvent.UpdateSasInput("9A2F-4B8C"), events[2])

            // Test confirming authorization
            state.eventSink(DevicePairingUiEvent.ConfirmAuthorization("Work Laptop"))
            assertEquals(4, events.size)
            assertEquals(DevicePairingUiEvent.ConfirmAuthorization("Work Laptop"), events[3])
        }

        test("constructs device management state with enrolled devices and one-click revocation.") {
            val events = mutableListOf<DevicePairingUiEvent>()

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

            val state = DevicePairingUiState(
                mode = PairingMode.DEVICE_MANAGEMENT,
                enrolledDevices = enrolledList,
                eventSink = { events.add(it) },
            )

            assertEquals(PairingMode.DEVICE_MANAGEMENT, state.mode)
            assertEquals(2, state.enrolledDevices.size)

            val primary = state.enrolledDevices.find { it.isCurrentDevice }
            assertNotNull(primary)
            assertEquals("Primary Desktop", primary.deviceName)

            val secondary = state.enrolledDevices.find { !it.isCurrentDevice }
            assertNotNull(secondary)
            assertEquals("Alice iPad", secondary.deviceName)
            assertFalse(secondary.isRevoked)

            // Test one-click revocation
            state.eventSink(DevicePairingUiEvent.RevokeDevice("device-secondary-2"))
            assertEquals(1, events.size)
            assertEquals(DevicePairingUiEvent.RevokeDevice("device-secondary-2"), events[0])
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("manages host enrollment mode with payload generation, countdown timer, and tab navigation.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val loom = InMemoryLoom()
            val presenter = DevicePairingPresenter(
                identityRepository = repo,
                loom = loom,
                screen = DevicePairingScreen(initialMode = PairingMode.HOST_ENROLL),
            )

            presenter.test {
                var state = awaitItem()
                while (state.pairingPayload == null) {
                    state = awaitItem()
                }

                assertEquals(PairingMode.HOST_ENROLL, state.mode)
                assertEquals(PairingTab.QR_CODE, state.selectedTab)
                assertNotNull(state.pairingPayload)
                assertTrue(state.pairingPayload.pairingUri.startsWith("lava:pair?"))
                assertTrue(state.sasCode.isNotBlank())
                assertTrue(state.remainingSeconds in 1..180)

                // Select SAS tab
                state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE))
                var sasTabState = awaitItem()
                while (sasTabState.selectedTab != PairingTab.SAS_CODE) {
                    sasTabState = awaitItem()
                }
                assertEquals(PairingTab.SAS_CODE, sasTabState.selectedTab)

                // Switch mode to Scanner Authorization
                sasTabState.eventSink(DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE))
                var scannerState = awaitItem()
                while (scannerState.mode != PairingMode.SCANNER_AUTHORIZE || scannerState.selectedTab != PairingTab.CAMERA_SCANNER) {
                    scannerState = awaitItem()
                }
                assertEquals(PairingMode.SCANNER_AUTHORIZE, scannerState.mode)
                assertEquals(PairingTab.CAMERA_SCANNER, scannerState.selectedTab)

                // Toggle torch
                scannerState.eventSink(DevicePairingUiEvent.ToggleTorch)
                var torchState = awaitItem()
                while (!torchState.isTorchEnabled) {
                    torchState = awaitItem()
                }
                assertTrue(torchState.isTorchEnabled)

                // Switch mode to Device Management
                torchState.eventSink(DevicePairingUiEvent.SetMode(PairingMode.DEVICE_MANAGEMENT))
                var mgmtState = awaitItem()
                while (mgmtState.mode != PairingMode.DEVICE_MANAGEMENT) {
                    mgmtState = awaitItem()
                }
                assertEquals(PairingMode.DEVICE_MANAGEMENT, mgmtState.mode)
            }
        }

        test("completes scanner authorization via scanned QR payload.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val loom = InMemoryLoom()
            val presenter = DevicePairingPresenter(
                identityRepository = repo,
                loom = loom,
                screen = DevicePairingScreen(initialMode = PairingMode.SCANNER_AUTHORIZE),
            )

            presenter.test {
                var state = awaitItem()
                while (state.mode != PairingMode.SCANNER_AUTHORIZE) {
                    state = awaitItem()
                }

                val hostPayload = repo.generatePairingPayload(ttlSeconds = 180)
                state.eventSink(DevicePairingUiEvent.ScanQrPayload(hostPayload.pairingUri))

                var scannedState = awaitItem()
                while (scannedState.scannedPayload == null || !scannedState.isSasValid) {
                    scannedState = awaitItem()
                }
                assertNotNull(scannedState.scannedPayload)
                assertTrue(scannedState.isSasValid)

                scannedState.eventSink(DevicePairingUiEvent.SetDeviceNameInput("iPhone 16 Pro"))
                var nameUpdated = awaitItem()
                while (nameUpdated.deviceNameInput != "iPhone 16 Pro") {
                    nameUpdated = awaitItem()
                }

                nameUpdated.eventSink(DevicePairingUiEvent.ConfirmAuthorization("iPhone 16 Pro"))
                var authState = awaitItem()
                while (!authState.isPairingSuccessful) {
                    authState = awaitItem()
                }
                assertTrue(authState.isPairingSuccessful)

                val devices = repo.enrolledDevices.value
                assertTrue(devices.any { it.deviceName == "iPhone 16 Pro" })
            }
        }

        test("manages device revocation through repository updates.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val loom = InMemoryLoom()
            repo.getOrCreateIdentity()
            val secondary = repo.enrollDevice("Test iPad", "aabbcc11", "ddeeff22")

            val presenter = DevicePairingPresenter(
                identityRepository = repo,
                loom = loom,
                screen = DevicePairingScreen(initialMode = PairingMode.DEVICE_MANAGEMENT),
            )

            presenter.test {
                var state = awaitItem()
                while (state.enrolledDevices.none { it.deviceId == secondary.deviceId }) {
                    state = awaitItem()
                }

                val enrolled = state.enrolledDevices.find { it.deviceId == secondary.deviceId }
                assertNotNull(enrolled)
                assertFalse(enrolled.isRevoked)

                state.eventSink(DevicePairingUiEvent.RevokeDevice(secondary.deviceId))
                var revokedState = awaitItem()
                while (revokedState.enrolledDevices.find { it.deviceId == secondary.deviceId }?.isRevoked != true) {
                    revokedState = awaitItem()
                }
                val revoked = revokedState.enrolledDevices.find { it.deviceId == secondary.deviceId }
                assertNotNull(revoked)
                assertTrue(revoked.isRevoked)
            }
        }
    }

    testSuite("Live multi-instance device pairing handshake over Loom") {
        test("two presenter instances complete live pairing handshake and certificate delegation.") {
            val sharedLoom = InMemoryLoom()

            val storeAuthorizing = InMemoryDurableStore()
            val repoAuthorizing = LavaIdentityRepository(storeAuthorizing)
            repoAuthorizing.getOrCreateIdentity()

            val storeEnrolling = InMemoryDurableStore()
            val repoEnrolling = LavaIdentityRepository(storeEnrolling)
            repoEnrolling.getOrCreateIdentity()

            val presenterEnrolling = DevicePairingPresenter(
                identityRepository = repoEnrolling,
                loom = sharedLoom,
                screen = DevicePairingScreen(initialMode = PairingMode.HOST_ENROLL),
            )
            val presenterAuthorizing = DevicePairingPresenter(
                identityRepository = repoAuthorizing,
                loom = sharedLoom,
                screen = DevicePairingScreen(initialMode = PairingMode.SCANNER_AUTHORIZE),
            )

            presenterEnrolling.test {
                val enrollingTurbine = this
                var stateEnrolling = enrollingTurbine.awaitItem()
                while (stateEnrolling.pairingPayload == null) {
                    stateEnrolling = enrollingTurbine.awaitItem()
                }
                val payload = stateEnrolling.pairingPayload
                assertNotNull(payload)
                assertTrue(payload.pairingUri.startsWith("lava:pair?"))
                assertTrue(payload.sasCode.isNotBlank())

                presenterAuthorizing.test {
                    val authorizingTurbine = this
                    var stateAuth = authorizingTurbine.awaitItem()
                    while (stateAuth.mode != PairingMode.SCANNER_AUTHORIZE) {
                        stateAuth = authorizingTurbine.awaitItem()
                    }

                    // Authorizing device submits scanned pairing URI
                    stateAuth.eventSink(DevicePairingUiEvent.ScanQrPayload(payload.pairingUri))

                    var authConnected = authorizingTurbine.awaitItem()
                    while (!authConnected.isSasValid || authConnected.sasCode != payload.sasCode || authConnected.targetDeviceFingerprint != payload.deviceFingerprint) {
                        authConnected = authorizingTurbine.awaitItem()
                    }
                    assertEquals(payload.sasCode, authConnected.sasCode)
                    assertEquals(payload.deviceFingerprint, authConnected.targetDeviceFingerprint)

                    // Authorizing device confirms authorization and transmits certificate
                    authConnected.eventSink(DevicePairingUiEvent.ConfirmAuthorization("Work Laptop"))

                    var authSuccess = authorizingTurbine.awaitItem()
                    while (!authSuccess.isPairingSuccessful) {
                        authSuccess = authorizingTurbine.awaitItem()
                    }
                    assertTrue(authSuccess.isPairingSuccessful)

                    // Enrolling device receives certificate, imports delegated identity, and acks
                    var enrollSuccess = stateEnrolling
                    while (!enrollSuccess.isPairingSuccessful) {
                        enrollSuccess = enrollingTurbine.awaitItem()
                    }
                    assertTrue(enrollSuccess.isPairingSuccessful)

                    // Verify enrolling device now has valid user identity and enrolled certificate
                    val enrolledUser = repoEnrolling.identityState.value
                    assertNotNull(enrolledUser)
                    assertEquals(repoAuthorizing.identityState.value?.userId, enrolledUser.userId)
                    assertEquals(repoAuthorizing.identityState.value?.masterPublicKeyHex, enrolledUser.masterPublicKeyHex)
                }
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches UI events for mode switching, sub-tabs, torch, and device revocation.") {
            val events = TestEventSink<DevicePairingUiEvent>()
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

            val state = DevicePairingUiState(
                mode = PairingMode.HOST_ENROLL,
                selectedTab = PairingTab.QR_CODE,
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
                onNodeWithTag("tab_mode_scanner").performClick()
                events.assertEvent(DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE))

                onNodeWithTag("tab_mode_management").performClick()
                events.assertEvents(
                    DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE),
                    DevicePairingUiEvent.SetMode(PairingMode.DEVICE_MANAGEMENT),
                )

                // Click sub tabs
                onNodeWithTag("tab_sub_sas").performClick()
                events.assertEvents(
                    DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE),
                    DevicePairingUiEvent.SetMode(PairingMode.DEVICE_MANAGEMENT),
                    DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE),
                )

                // Click refresh QR button
                onNodeWithTag("button_refresh_qr").performClick()
                events.assertEvents(
                    DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE),
                    DevicePairingUiEvent.SetMode(PairingMode.DEVICE_MANAGEMENT),
                    DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE),
                    DevicePairingUiEvent.RefreshPairingPayload,
                )
            }
        }

        test("dispatches UI events for scanner authorization and simulated QR input.") {
            val events = TestEventSink<DevicePairingUiEvent>()
            val state = DevicePairingUiState(
                mode = PairingMode.SCANNER_AUTHORIZE,
                selectedTab = PairingTab.CAMERA_SCANNER,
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
                onNodeWithTag("button_toggle_torch").performClick()
                events.assertEvent(DevicePairingUiEvent.ToggleTorch)

                // Enter simulated QR URI and submit
                onNodeWithTag("input_simulated_qr_uri").performTextInput("lava:pair?k=test&r=123&t=180")
                onNodeWithTag("button_submit_qr_scan").performClick()
                events.assertEvents(
                    DevicePairingUiEvent.ToggleTorch,
                    DevicePairingUiEvent.ScanQrPayload("lava:pair?k=test&r=123&t=180"),
                )
            }
        }

        test("dispatches UI events for device revocation in device management panel.") {
            val events = TestEventSink<DevicePairingUiEvent>()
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

            val state = DevicePairingUiState(
                mode = PairingMode.DEVICE_MANAGEMENT,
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
                onNodeWithTag("button_revoke_device-2").performClick()
                events.assertEvent(DevicePairingUiEvent.RevokeDevice("device-2"))
            }
        }
    }
}
