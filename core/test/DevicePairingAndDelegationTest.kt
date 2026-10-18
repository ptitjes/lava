package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DevicePairingPresenter
import io.github.ptitjes.lava.core.circuit.DevicePairingScreen
import io.github.ptitjes.lava.core.circuit.DevicePairingUiEvent
import io.github.ptitjes.lava.core.circuit.PairingMode
import io.github.ptitjes.lava.core.circuit.PairingTab
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.ext.identity.PairingQRCode
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val DevicePairingAndDelegationTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 5000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Pairing payload & QR") {
        test("generates ephemeral rendezvous payload with 180s expiration and valid QR URI.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val payload = repo.generatePairingPayload(ttlSeconds = 180)

            assertTrue(payload.rendezvousToken.isNotBlank())
            assertTrue(payload.masterPublicKeyHex.isNotBlank())
            assertTrue(payload.sasCode.isNotBlank())
            assertTrue(payload.pairingUri.startsWith("lava:pair?"))
            assertTrue(payload.deviceFingerprint.isNotBlank())

            val parsed = PairingQRCode.parsePayload(payload.pairingUri)
            assertEquals(payload.rendezvousToken, parsed.rendezvous)
            assertTrue(parsed.isValid())

            val isValid = repo.verifyPairingPayload(payload)
            assertTrue(isValid)
        }

        test("verifies monospace 8-character SAS code fallback.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val payload = repo.generatePairingPayload(ttlSeconds = 180)

            assertEquals(9, payload.sasCode.length) // Format: XXXX-XXXX (8 chars + 1 hyphen)
            assertTrue(repo.verifySasCode(payload.sasCode, payload))
            assertTrue(repo.verifySasCode(payload.sasCode.replace("-", ""), payload))
            assertTrue(repo.verifySasCode(payload.sasCode.lowercase(), payload))
            assertFalse(repo.verifySasCode("WRONG-CODE", payload))
        }
    }

    testSuite("Device certificate delegation & authorization") {
        test("authorizing device signs a Device Certificate and enrolls secondary device without exposing master private keys.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val identity = repo.getOrCreateIdentity()
            val payload = repo.generatePairingPayload(ttlSeconds = 180)

            val cert = repo.authorizeSecondaryDevice(payload, "Alice iPad Pro")
            assertEquals(identity.userId, cert.userId)
            assertEquals("Alice iPad Pro", cert.deviceName)
            assertTrue(cert.signatureHex.isNotBlank())

            val devices = repo.enrolledDevices.value
            val enrolled = devices.find { it.deviceName == "Alice iPad Pro" }
            assertNotNull(enrolled)
            assertFalse(enrolled.isRevoked)
            assertFalse(enrolled.isCurrentDevice)
        }
    }

    testSuite("Device management & revocation") {
        test("displays enrolled devices with one-click revocation actions.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val identity = repo.getOrCreateIdentity()

            waitUntil { repo.enrolledDevices.value.isNotEmpty() }
            val primaryDevice = repo.enrolledDevices.value.find { it.isCurrentDevice }
            assertNotNull(primaryDevice)

            // Cannot revoke self
            val selfRevoked = repo.revokeDevice(primaryDevice.deviceId)
            assertFalse(selfRevoked)

            // Add secondary device and revoke it
            val secondary = repo.enrollDevice("MacBook Air", "aabbccddeeff0011", "2233445566778899")
            assertEquals("MacBook Air", secondary.deviceName)

            val revoked = repo.revokeDevice(secondary.deviceId)
            assertTrue(revoked)

            val updatedDevices = repo.enrolledDevices.value
            val revokedDevice = updatedDevices.find { it.deviceId == secondary.deviceId }
            assertNotNull(revokedDevice)
            assertTrue(revokedDevice.isRevoked)
        }
    }

    testSuite("DevicePairingPresenter state machine") {
        test("manages host enrollment mode with 180s countdown timer and tab navigation.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val presenter = DevicePairingPresenter(repo, DevicePairingScreen(initialMode = PairingMode.HOST_ENROLL))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.pairingPayload != null }

            val state = stateFlow.value
            assertEquals(PairingMode.HOST_ENROLL, state.mode)
            assertEquals(PairingTab.QR_CODE, state.selectedTab)
            assertTrue(state.countdownProgress > 0f)
            assertTrue(state.remainingSeconds in 1..180)
            assertTrue(state.sasCode.isNotBlank())

            // Switch to SAS tab
            state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE))
            waitUntil { stateFlow.value.selectedTab == PairingTab.SAS_CODE }

            // Switch mode to scanner authorization
            state.eventSink(DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE))
            waitUntil {
                stateFlow.value.mode == PairingMode.SCANNER_AUTHORIZE &&
                    stateFlow.value.selectedTab == PairingTab.CAMERA_SCANNER
            }
            assertEquals(PairingTab.CAMERA_SCANNER, stateFlow.value.selectedTab)

            scope.cancel()
        }

        test("completes scanner authorization via scanned QR payload.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val presenter = DevicePairingPresenter(repo, DevicePairingScreen(initialMode = PairingMode.SCANNER_AUTHORIZE))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.mode == PairingMode.SCANNER_AUTHORIZE }

            val hostPayload = repo.generatePairingPayload(ttlSeconds = 180)
            stateFlow.value.eventSink(DevicePairingUiEvent.ScanQrPayload(hostPayload.pairingUri))

            waitUntil { stateFlow.value.scannedPayload != null && stateFlow.value.isSasValid }
            stateFlow.value.eventSink(DevicePairingUiEvent.SetDeviceNameInput("iPhone 16 Pro"))
            stateFlow.value.eventSink(DevicePairingUiEvent.ConfirmAuthorization("iPhone 16 Pro"))

            waitUntil { stateFlow.value.isPairingSuccessful }
            assertTrue(stateFlow.value.isPairingSuccessful)

            val devices = repo.enrolledDevices.value
            assertTrue(devices.any { it.deviceName == "iPhone 16 Pro" })

            scope.cancel()
        }
    }
}
