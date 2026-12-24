package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DevicePairingSession
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.DeviceRevocationResult
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.PairingPayloadState
import io.github.ptitjes.lava.core.identity.PersonaAnomalyKind
import io.github.ptitjes.lava.core.identity.PersonaAnomalyRecord
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.PersonaAnomalyBannerItem
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.identity.createTestCoreGraph
import io.github.ptitjes.lava.ui.kit.qr.LocalCameraQrScanningSupported
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.defaultDeviceName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

val DevicePairingCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Circuit presenter reactive state flow") {
        fun samplePayload(suffix: String = "1") = PairingPayloadState(
            rendezvousToken = "rendezvous-$suffix",
            expiresAt = 180000L,
            pairingUri = "lava:pair?k=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef&r=rendezvous-$suffix&t=180000",
            ephemeralPublicKeyHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            deviceFingerprint = "9A2F-4B8C-1234-5678",
        )

        fun mockIdentityStore(peerId: String = "peer-test"): IdentityStore {
            val identity = UserIdentityState(
                userId = "user-$peerId",
                deviceSigningPublicKeyHex = "aabbccdd",
                deviceEncryptionPublicKeyHex = "11223344",
            )
            val identityFlow = MutableStateFlow<UserIdentityState?>(identity)
            return mock {
                every { identityState } returns identityFlow
                every { personaGraph } returns MutableStateFlow(null)
                every { personaAnomalies } returns MutableStateFlow(emptyList())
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
                val hostSession = mock<io.github.ptitjes.lava.core.identity.DevicePairingSession> {
                    every { state } returns hostSessionState
                    every { updateLocalDeviceName(any()) } returns Unit
                    every { close() } returns Unit
                }
                everySuspend { startPairingHostSession(any()) } returns hostSession
                everySuspend { startPairingHostSession(any(), any()) } returns hostSession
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
                    everySuspend { confirmDelegation(any(), any()) } calls { (deviceName: String?, _: String?) ->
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
                    everySuspend { rejectSasMismatch() } calls {
                        joinerSessionState.value = DevicePairingState.Failed("SAS verification rejected")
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
                assertFalse(state.isAwaitingConfirmation)
                assertEquals("", state.sasCode)

                // Switch mode to Scanner Authorization
                state.eventSink(DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE))
                var scannerState = awaitItem()
                while (scannerState.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                    scannerState = awaitItem()
                }
                assertEquals(DevicePairingScreen.Mode.SCANNER_AUTHORIZE, scannerState.mode)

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
                while (scannedState.scannedPayload == null) {
                    scannedState = awaitItem()
                }
                assertNotNull(scannedState.scannedPayload)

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

        test("manages device revocation through registry updates.") {
            val secondary = EnrolledDeviceState(
                deviceId = "device-secondary-1",
                deviceDidKey = "did:key:zSecondary1",
                deviceName = "Test iPad",
                deviceSigningPublicKeyHex = "aabbcc11",
                deviceEncryptionPublicKeyHex = "ddeeff22",
                enrolledAt = 1000L,
            )
            val devicesFlow = MutableStateFlow(listOf(secondary))
            val identityStore = mockIdentityStore("peer-test-3")
            everySuspend { identityStore.revokeDeviceWithOutcome(secondary.deviceId) } calls {
                devicesFlow.value = devicesFlow.value.map {
                    if (it.deviceId == secondary.deviceId) it.copy(isRevoked = true) else it
                }
                DeviceRevocationResult.Revoked(secondary.deviceDidKey, emptyList())
            }
            val deviceRegistryStore = mockDeviceRegistryStore(devicesFlow)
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

        test("surfaces hostsToTell revocation feedback from PersonaStore.revoke in DeviceManagement state.") {
            val compromised = EnrolledDeviceState(
                deviceId = "did:key:zCompromised",
                deviceDidKey = "did:key:zCompromised",
                deviceName = "Compromised Tablet",
                deviceSigningPublicKeyHex = "aabbcc11",
                deviceEncryptionPublicKeyHex = "ddeeff22",
                enrolledAt = 1000L,
            )
            val devicesFlow = MutableStateFlow(listOf(compromised))
            val identityStore = mockIdentityStore("peer-revoke-hosts")
            everySuspend { identityStore.revokeDeviceWithOutcome("did:key:zCompromised") } calls {
                devicesFlow.value = emptyList()
                DeviceRevocationResult.Revoked(
                    deviceDidKey = "did:key:zCompromised",
                    hostsToTell = listOf("did:key:zHostAlpha", "did:key:zHostBeta"),
                )
            }
            val registryStore = mockDeviceRegistryStore(devicesFlow)
            val coordinator = mockCoordinator()

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = registryStore,
                devicePairingCoordinator = coordinator,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
            )

            presenter.test(timeout = 15.seconds) {
                var state = awaitItem()
                while (state.enrolledDevices.none { it.deviceId == "did:key:zCompromised" }) {
                    state = awaitItem()
                }

                state.eventSink(DevicePairingScreen.Event.RevokeDevice("did:key:zCompromised"))
                var revokedState = awaitItem()
                while (revokedState.revocationFeedback == null) {
                    revokedState = awaitItem()
                }

                val feedback = requireNotNull(revokedState.revocationFeedback)
                assertEquals("did:key:zCompromised", feedback.revokedDeviceDidKey)
                assertEquals("Compromised Tablet", feedback.revokedDeviceName)
                assertEquals(listOf("did:key:zHostAlpha", "did:key:zHostBeta"), feedback.hostsToTell)
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("surfaces persona anomalies in DeviceManagement and clears them on AcknowledgeAnomaly.") {
            val anomaliesFlow =
                MutableStateFlow(
                    listOf(
                        PersonaAnomalyRecord(
                            id = "endorse-1",
                            personaId = "persona:alice",
                            kind = PersonaAnomalyKind.UNEXPECTED_ENDORSEMENT,
                            deviceDidKey = "did:key:zNewDevice",
                            proposerDidKey = "did:key:zOtherDevice",
                            statementHashHex = "1234abcd",
                            detectedAtMillis = 2000L,
                        ),
                    ),
                )
            val identityStore = mockIdentityStore("peer-anomalies")
            every { identityStore.personaAnomalies } returns anomaliesFlow
            everySuspend { identityStore.acknowledgePersonaAnomaly(any()) } calls { (id: String) ->
                anomaliesFlow.value = anomaliesFlow.value.filterNot { it.id == id }
            }
            val registryStore = mockDeviceRegistryStore()
            val coordinator = mockCoordinator()

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = registryStore,
                devicePairingCoordinator = coordinator,
                screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
            )

            presenter.test(timeout = 15.seconds) {
                var state = awaitItem()
                while (state.personaAnomalies.isEmpty()) {
                    state = awaitItem()
                }
                assertEquals(1, state.personaAnomalies.size)
                assertEquals("endorse-1", state.personaAnomalies.first().id)

                state.eventSink(DevicePairingScreen.Event.AcknowledgeAnomaly("endorse-1"))
                var ackedState = awaitItem()
                while (ackedState.personaAnomalies.isNotEmpty()) {
                    ackedState = awaitItem()
                }
                assertTrue(ackedState.personaAnomalies.isEmpty())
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
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("transitions scanner to Step 2 confirmation when ECDH handshake delivers SAS code.") {
            val hostPayload = samplePayload("sas-step2")
            val identityStore = mockIdentityStore("peer-sas-step2-test")
            val devicesFlow = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
            val deviceRegistryStore = mockDeviceRegistryStore(devicesFlow)
            val sessionStateFlow = MutableStateFlow<DevicePairingState>(DevicePairingState.Connecting(hostPayload.rendezvousToken))
            val session = object : DevicePairingSession {
                override val state: StateFlow<DevicePairingState> = sessionStateFlow
                override suspend fun awaitCompletion(timeout: Duration): Result<Unit> = Result.success(Unit)
                override fun close() {}
            }
            val coordinator = mock<DevicePairingCoordinator>()
            everySuspend { coordinator.createPairingJoinerSession(any<PairingPayloadState>()) } returns session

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

                state.eventSink(DevicePairingScreen.Event.ScanQrPayload(hostPayload.pairingUri))
                var connectingState = awaitItem()
                while (connectingState.scannedPayload == null) {
                    connectingState = awaitItem()
                }
                assertFalse(connectingState.isAwaitingConfirmation)
                assertEquals("", connectingState.sasCode)

                sessionStateFlow.value = DevicePairingState.WaitingForConfirmation(
                    rendezvousToken = hostPayload.rendezvousToken,
                    sasCode = "4B8C-9A2F",
                    deviceFingerprint = "ABCD-1234",
                    deviceName = "Alice Laptop",
                    deviceSigningPubKeyHex = "sig",
                    deviceEncryptionPubKeyHex = "enc",
                )
                var confirmState = awaitItem()
                while (!confirmState.isAwaitingConfirmation) {
                    confirmState = awaitItem()
                }
                assertTrue(confirmState.isAwaitingConfirmation)
                assertEquals("4B8C-9A2F", confirmState.sasCode)
                assertEquals("Alice Laptop", confirmState.targetDeviceName)
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("sets isAuthorizing immediately and clears placeholder name before handshake.") {
            val hostPayload = samplePayload("early-confirm")
            val identityStore = mockIdentityStore("peer-early-confirm")
            val devicesFlow = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
            val deviceRegistryStore = mockDeviceRegistryStore(devicesFlow)
            val confirmedNames = mutableListOf<String?>()
            val sessionStateFlow =
                MutableStateFlow<DevicePairingState>(
                    DevicePairingState.WaitingForEnrollingDevice(hostPayload.rendezvousToken),
                )
            val pendingSession =
                object : DevicePairingSession {
                    override val state: StateFlow<DevicePairingState> = sessionStateFlow

                    override suspend fun awaitCompletion(timeout: Duration): Result<Unit> =
                        Result.success(Unit)

                    override suspend fun confirmDelegation(
                        customDeviceName: String?,
                        verifiedSasCode: String?,
                    ) {
                        confirmedNames.add(customDeviceName)
                    }

                    override fun close() {}
                }
            val coordinator = mock<DevicePairingCoordinator>()
            everySuspend { coordinator.createPairingJoinerSession(any<PairingPayloadState>()) } returns
                pendingSession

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

                state.eventSink(DevicePairingScreen.Event.ScanQrPayload(hostPayload.pairingUri))
                var scannedState = awaitItem()
                while (scannedState.scannedPayload == null) {
                    scannedState = awaitItem()
                }

                scannedState.eventSink(
                    DevicePairingScreen.Event.ConfirmAuthorization("New Secondary Device"),
                )
                var authorizingState = awaitItem()
                while (!authorizingState.isAuthorizing) {
                    authorizingState = awaitItem()
                }
                assertTrue(authorizingState.isAuthorizing)
                assertTrue(confirmedNames.isNotEmpty())
                assertEquals(null, confirmedNames.first())

                sessionStateFlow.value = DevicePairingState.Cancelled
                var cancelledState = awaitItem()
                while (cancelledState.isAuthorizing) {
                    cancelledState = awaitItem()
                }
                assertFalse(cancelledState.isAuthorizing)
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("pops navigator on Back when enrollOnly is true.") {
            val identityStore = mockIdentityStore("peer-back-enroll")
            val deviceRegistryStore = mockDeviceRegistryStore()
            val coordinator = mockCoordinator()
            val navigator = FakeNavigator(
                DevicePairingScreen(
                    initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                    enrollOnly = true,
                ),
            )
            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                devicePairingCoordinator = coordinator,
                screen = DevicePairingScreen(
                    initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                    enrollOnly = true,
                ),
                navigator = navigator,
            )

            presenter.test {
                val state = awaitItem()
                state.eventSink(DevicePairingScreen.Event.Back)
                navigator.awaitPop()
                cancelAndIgnoreRemainingEvents()
            }
        }

        test("completes enroll-only scanner authorization by starting core and opening Workbench.") {
            val hostPayload = samplePayload("scanner-enroll-complete")
            val identityStore = mockIdentityStore("peer-scanner-enroll")
            val deviceRegistryStore = mockDeviceRegistryStore()
            var updatedDeviceName: String? = null
            everySuspend { deviceRegistryStore.updateCurrentDeviceName(any()) } calls { (name: String) ->
                updatedDeviceName = name
            }
            val sessionStateFlow =
                MutableStateFlow<DevicePairingState>(
                    DevicePairingState.WaitingForEnrollingDevice(hostPayload.rendezvousToken),
                )
            val pendingSession =
                object : DevicePairingSession {
                    override val state: StateFlow<DevicePairingState> = sessionStateFlow

                    override suspend fun awaitCompletion(timeout: Duration): Result<Unit> =
                        Result.success(Unit)

                    override suspend fun confirmDelegation(
                        customDeviceName: String?,
                        verifiedSasCode: String?,
                    ) {
                        sessionStateFlow.value = DevicePairingState.Completed
                    }

                    override fun close() {}
                }
            val coordinator = mock<DevicePairingCoordinator>()
            everySuspend { coordinator.createPairingJoinerSession(any<PairingPayloadState>()) } returns
                pendingSession

            val screen = DevicePairingScreen(
                initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                enrollOnly = true,
            )
            val navigator = FakeNavigator(screen)
            var coreStarted = false

            val presenter = DevicePairingPresenter(
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                devicePairingCoordinator = coordinator,
                screen = screen,
                onStartCore = { coreStarted = true },
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                assertEquals(DevicePairingScreen.Mode.SCANNER_AUTHORIZE, state.mode)
                assertTrue(state.enrollOnly)

                state.eventSink(DevicePairingScreen.Event.UpdateCurrentDeviceName("My Phone"))
                while (state.currentDeviceName != "My Phone") {
                    state = awaitItem()
                }

                state.eventSink(DevicePairingScreen.Event.ScanQrPayload(hostPayload.pairingUri))
                while (state.scannedPayload == null) {
                    state = awaitItem()
                }

                state.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Existing Laptop"))

                val resetEvent = navigator.awaitResetRoot()
                assertEquals(WorkbenchScreen(showUsageTourPrompt = true), resetEvent.newRoot)
                assertTrue(coreStarted)
                assertEquals("My Phone", updatedDeviceName)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Live multi-instance device pairing handshake over Loom") {
        test("two presenter instances complete live pairing handshake and Persona endorsement.") {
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
                        while (authScannedState.scannedPayload == null) {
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
                    assertTrue(enrollingEnrolled.any { it.deviceName == "Lava Device" && !it.isCurrentDevice })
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
                    assertFalse(identityEnrolling.hasPersistedIdentity())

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
                    io.kotest.assertions.nondeterministic.until(5.seconds) {
                        settingsEnrolling.slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice).state.value.deviceName == "My New Laptop" &&
                            registryEnrolling.enrolledDevices.value.any { it.isCurrentDevice && it.deviceName == "My New Laptop" }
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                wsEnrolling.close()
                wsAuthorizing.close()
            }
        }

        test("any trusted device can authorize a third device and list active PersonaGraph validKeys with DeviceSealAnnouncement friendly names.") {
            val ws1 = createTestCoreGraph(peerId = "any-trusted-1")
            val ws2 = createTestCoreGraph(peerId = "any-trusted-2")
            val ws3 = createTestCoreGraph(peerId = "any-trusted-3")

            try {
                ws1.identityStore.getOrCreateIdentity()
                ws1.deviceRegistryStore.updateCurrentDeviceName("First Desktop")

                // Pair Device 2 from Device 1
                val payload12 = ws2.devicePairingCoordinator.generatePairingPayload(180)
                val host12 = ws2.devicePairingCoordinator.startPairingHostSession(payload12, "Second Tablet")
                assertTrue(ws1.devicePairingCoordinator.executeJoin(payload12.pairingUri, "Second Tablet"))
                assertTrue(host12.awaitCompletion(10.seconds).isSuccess)
                host12.close()

                // Use Device 2's presenter to authorize Device 3 and inspect Device Management
                val presenter3 = DevicePairingPresenter(
                    identityStore = ws3.identityStore,
                    deviceRegistryStore = ws3.deviceRegistryStore,
                    devicePairingCoordinator = ws3.devicePairingCoordinator,
                    screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.HOST_ENROLL, enrollOnly = true),
                )
                val presenter2 = DevicePairingPresenter(
                    identityStore = ws2.identityStore,
                    deviceRegistryStore = ws2.deviceRegistryStore,
                    devicePairingCoordinator = ws2.devicePairingCoordinator,
                    screen = DevicePairingScreen(initialMode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
                )

                presenter3.test(timeout = 30.seconds) {
                    var s3 = awaitItem()
                    while (s3.pairingPayload == null) {
                        s3 = awaitItem()
                    }
                    val payload23 = requireNotNull(s3.pairingPayload)

                    presenter2.test(timeout = 30.seconds) {
                        var s2 = awaitItem()
                        while (s2.mode != DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                            s2 = awaitItem()
                        }

                        s2.eventSink(DevicePairingScreen.Event.ScanQrPayload(payload23.pairingUri))
                        var s2Scanned = awaitItem()
                        while (s2Scanned.scannedPayload == null) {
                            s2Scanned = awaitItem()
                        }
                        s2Scanned.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Third Phone"))

                        var s2Done = awaitItem()
                        while (!s2Done.isPairingSuccessful) {
                            s2Done = awaitItem()
                        }

                        // Switch to Device Management on Device 2 and verify PersonaGraph.validKeys + friendly names
                        s2Done.eventSink(DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT))
                        var mgmt = awaitItem()
                        while (
                            mgmt.mode != DevicePairingScreen.Mode.DEVICE_MANAGEMENT ||
                                mgmt.enrolledDevices.size < 3
                        ) {
                            mgmt = awaitItem()
                        }

                        assertEquals(3, mgmt.enrolledDevices.size)
                        assertTrue(mgmt.enrolledDevices.any { it.deviceName == "First Desktop" })
                        assertTrue(mgmt.enrolledDevices.any { it.deviceName == "Second Tablet" && it.isCurrentDevice })
                        assertTrue(mgmt.enrolledDevices.any { it.deviceName == "Third Phone" })
                        cancelAndIgnoreRemainingEvents()
                    }
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                ws3.close()
                ws2.close()
                ws1.close()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches UI events for mode switching, sub-tabs, torch, and device revocation.") {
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
                enrolledDevices = enrolledList,
                isExpired = true,
                eventSink = events::invoke,
            )

            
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

                // Click refresh QR button
                onNodeWithText("Generate New Code").performClick()
                events.assertEvents(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
                    DevicePairingScreen.Event.RefreshPairingPayload,
                )
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders Paste QR URI button on scanner Step 1 without manual SAS tabs.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                eventSink = events::invoke,
            )

            
                setContent {
                    CompositionLocalProvider(LocalCameraQrScanningSupported provides false) {
                        LavaTheme {
                            DevicePairingUi(state = state)
                        }
                    }
                }

                onNodeWithText("Paste QR URI").assertExists()
                onNodeWithText("Manual SAS Code").assertDoesNotExist()
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("dispatches UI events for device revocation in device management panel.") {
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

            
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                // Click revoke button for secondary device
                onNodeWithText("Revoke").performClick()
                events.assertEvent(DevicePairingScreen.Event.RevokeDevice("device-2"))
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders copy pairing URI button and text on host enrollment screen.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val sampleUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000"
            val payload = PairingPayloadState(
                rendezvousToken = "rendezvous-123456",
                expiresAt = 180000L,
                pairingUri = sampleUri,
                ephemeralPublicKeyHex = "ephemeralKey",
                deviceFingerprint = "9A2F-4B8C-1234-5678",
            )
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.HOST_ENROLL,
                pairingPayload = payload,
                remainingSeconds = 175,
                eventSink = events::invoke,
            )

            
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithContentDescription("Device pairing QR code").assertExists()
                onNodeWithText(sampleUri).assertDoesNotExist()
                onNodeWithText("Copy Pairing URI").performClick()
                onNodeWithText("Copied Pairing URI!").assertExists()
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders host Step 2 verification code and Cancel button without Copy SAS.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.HOST_ENROLL,
                sasCode = "9A2F-4B8C",
                isAwaitingConfirmation = true,
                remainingSeconds = 175,
                eventSink = events::invoke,
            )

            
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithText("Verify Pairing Code").assertExists()
                onNodeWithText("9A2F-4B8C").assertExists()
                onNodeWithText("Copy SAS Code").assertDoesNotExist()
                onNodeWithText("Cancel / Start Over").performClick()
                events.assertEvent(DevicePairingScreen.Event.CancelPairing)
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders and edits local device name in top header card.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State(
                currentDeviceName = "My Primary Machine",
                eventSink = events::invoke,
            )

            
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

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders read-only advertised name badge and confirms authorization in scanner panel.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val samplePayload = PairingPayloadState(
                rendezvousToken = "token-123",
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
                sasCode = "1234-5678",
                isAwaitingConfirmation = true,
                eventSink = events::invoke,
            )

            
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithText("Enrolling Device").assertExists()
                onNodeWithText("Bob Pixel Tablet").assertExists()
                onNodeWithText("Target Fingerprint: fingerprint-xyz").assertExists()

                onNodeWithText("Authorize & Endorse Device").performClick()
                events.assertEvent(DevicePairingScreen.Event.ConfirmAuthorization("Bob Pixel Tablet"))
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders ECDH SAS code and fires RejectSasMismatch on Codes Do Not Match.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val samplePayload = PairingPayloadState(
                rendezvousToken = "token-sas",
                expiresAt = 1000L,
                pairingUri = "lava:pair?k=1&r=2&t=3",
                ephemeralPublicKeyHex = "key",
                deviceFingerprint = "fp-sas",
            )
            val state = DevicePairingScreen.State(
                mode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                scannedPayload = samplePayload,
                targetDeviceName = "Bob Phone",
                targetDeviceFingerprint = "fp-sas",
                sasCode = "9876-5432",
                isAwaitingConfirmation = true,
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    DevicePairingUi(state = state)
                }
            }

            onNodeWithText("Verify Pairing Code").assertExists()
            onNodeWithText("9876-5432").assertExists()
            onNodeWithText("Codes Don't Match").performClick()
            events.assertEvent(DevicePairingScreen.Event.RejectSasMismatch)
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("shows waiting handshake status when SAS code is not yet received.") {
            val samplePayload = PairingPayloadState(
                rendezvousToken = "token-wait",
                expiresAt = 1000L,
                pairingUri = "lava:pair?k=1&r=2&t=3",
                ephemeralPublicKeyHex = "key",
                deviceFingerprint = "fp-wait",
            )
            val state = DevicePairingScreen.State.ScannerAuthorize(
                scannedPayload = samplePayload,
                targetDeviceFingerprint = "fp-wait",
                sasCode = "",
                isAwaitingConfirmation = false,
                isAuthorizing = true,
                eventSink = {},
            )

            setContent {
                LavaTheme {
                    DevicePairingUi(state = state)
                }
            }

            onNodeWithText("Waiting for enrolling device to complete authorization...").assertExists()
            onNodeWithText("Authorizing & Endorsing...").assertExists()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders revocation feedback with hostsToTell in DeviceManagement panel.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State.DeviceManagement(
                currentDeviceName = "Primary Laptop",
                enrolledDevices = listOf(
                    EnrolledDeviceState(
                        deviceId = "did:key:zPrimary",
                        deviceName = "Primary Laptop",
                        deviceEncryptionPublicKeyHex = "1122",
                        isCurrentDevice = true,
                    ),
                ),
                revocationFeedback = DevicePairingScreen.RevocationFeedback(
                    revokedDeviceDidKey = "did:key:zCompromised",
                    revokedDeviceName = "Compromised Tablet",
                    hostsToTell = listOf("did:key:zSharedHost1"),
                ),
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    DevicePairingUi(state = state)
                }
            }

            onNodeWithText("Active Persona Devices (1)").assertExists()
            onNodeWithText("Revoked Compromised Tablet").assertExists()
            onNodeWithText("Hosts to notify (1):").assertExists()
            onNodeWithText("did:key:zSharedHost1").assertExists()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders persona anomalies with Revoke Key and Acknowledge actions in DeviceManagement.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State.DeviceManagement(
                currentDeviceName = "Primary Laptop",
                enrolledDevices = listOf(
                    EnrolledDeviceState(
                        deviceId = "did:key:zPrimary",
                        deviceDidKey = "did:key:zPrimary",
                        deviceName = "Primary Laptop",
                        deviceEncryptionPublicKeyHex = "1122",
                        isCurrentDevice = true,
                    ),
                    EnrolledDeviceState(
                        deviceId = "did:key:zForked",
                        deviceDidKey = "did:key:zForked",
                        deviceName = "Suspect Tablet",
                        deviceEncryptionPublicKeyHex = "3344",
                        isCurrentDevice = false,
                    ),
                ),
                personaAnomalies = listOf(
                    PersonaAnomalyBannerItem(
                        id = "fork-dm-1",
                        kind = PersonaAnomalyKind.FORK,
                        deviceDidKey = "did:key:zForked",
                        proposerDidKey = "did:key:zForked",
                        statementHashHex = "aaaa1111bbbb2222",
                        secondStatementHashHex = "cccc3333dddd4444",
                        detectedAtMillis = 9000L,
                    ),
                ),
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    DevicePairingUi(state = state)
                }
            }

            onNodeWithText("Conflicting Chain Fork").assertExists()
            onNodeWithText("Forked").assertExists()
            onNodeWithText("Revoke Key").performClick()
            onNodeWithText("Acknowledge").performClick()
            events.assertEvents(
                DevicePairingScreen.Event.RevokeDevice("did:key:zForked"),
                DevicePairingScreen.Event.AcknowledgeAnomaly("fork-dm-1"),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("omits mode header tabs including Authorize another device when enrollOnly is true.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State.HostEnroll(
                currentDeviceName = "My Laptop",
                enrollOnly = true,
                eventSink = events::invoke,
            )

            
                setContent {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }

                onNodeWithText("This Device Name").assertExists()
                onNodeWithText("My Laptop").assertExists()
                onNodeWithText("Authorize another device").assertDoesNotExist()
                onNodeWithText("Pair existing device").assertExists()
                onNodeWithText("Back").performClick()
                events.assertEvent(DevicePairingScreen.Event.Back)
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders enroll-only scanner pairing in wizard shell with Back and Continue buttons.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val state = DevicePairingScreen.State.ScannerAuthorize(
                currentDeviceName = "My Phone",
                enrollOnly = true,
                eventSink = events::invoke,
            )

            setContent {
                CompositionLocalProvider(LocalCameraQrScanningSupported provides false) {
                    LavaTheme {
                        DevicePairingUi(state = state)
                    }
                }
            }

            onNodeWithText("Pair existing device").assertExists()
            onNodeWithText("Scan pairing QR code").assertExists()
            onNodeWithText("This Device Name").assertExists()
            onNodeWithText("My Phone").assertExists()
            onNodeWithText("Continue").performClick()
            onNodeWithText("Back").performClick()
            events.assertEvent(DevicePairingScreen.Event.Back)
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("DeviceManagement shows device name editor and enrolled devices and opens workflow dialogs for Pair New Device and Authorize Device.") {
            val events = TestEventSink<DevicePairingScreen.Event>()
            val openedModes = mutableListOf<DevicePairingScreen.Mode>()
            var dismissAction: (() -> Unit)? = null
            val state = DevicePairingScreen.State.DeviceManagement(
                currentDeviceName = "Primary Laptop",
                enrolledDevices = listOf(
                    EnrolledDeviceState(
                        deviceId = "did:key:zPrimary",
                        deviceDidKey = "did:key:zPrimary",
                        deviceName = "Primary Laptop",
                        deviceEncryptionPublicKeyHex = "1122",
                        isCurrentDevice = true,
                    ),
                ),
                eventSink = events::invoke,
            )

            setContent {
                LavaTheme {
                    DevicePairingUi(
                        state = state,
                        workflowDialogContent = { mode, onDismiss ->
                            openedModes.add(mode)
                            dismissAction = onDismiss
                        },
                    )
                }
            }

            onNodeWithText("This Device Name").assertExists()
            onNodeWithText("Enrolled Devices").assertDoesNotExist()
            onNodeWithText("Active Persona Devices (1)").assertExists()
            onAllNodesWithText("Primary Laptop").assertCountEquals(2)

            onNodeWithText("Edit Name").performClick()
            onNode(hasSetTextAction()).performTextReplacement("Renamed Laptop")
            onNodeWithText("Save").performClick()

            onNodeWithText("Pair New Device").performClick()
            waitForIdle()
            assertEquals(DevicePairingScreen.Mode.HOST_ENROLL, openedModes.last())
            dismissAction?.invoke()
            waitForIdle()

            onNodeWithText("Authorize Device").performClick()
            waitForIdle()
            assertEquals(DevicePairingScreen.Mode.SCANNER_AUTHORIZE, openedModes.last())
            dismissAction?.invoke()
            waitForIdle()

            events.assertEvents(
                DevicePairingScreen.Event.UpdateCurrentDeviceName("Renamed Laptop"),
                DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
                DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
            )
        }
    }
}
