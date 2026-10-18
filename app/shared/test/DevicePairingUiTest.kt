package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DevicePairingUiEvent
import io.github.ptitjes.lava.core.circuit.DevicePairingUiState
import io.github.ptitjes.lava.core.circuit.PairingMode
import io.github.ptitjes.lava.core.circuit.PairingTab
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val DevicePairingUiTest by testSuite {

    testSuite("Device Pairing State Structure & Flow") {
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
}
