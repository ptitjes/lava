package io.github.ptitjes.lava.ui.identity.pairing

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import io.github.ptitjes.lava.core.identity.PairingPayloadState
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val DevicePairingScreenContractTest by testSuite {
    testSuite("Screen contract & state structure") {
        test("constructs host enrollment state with 180s countdown progress and QR payload.") {
            val events = mutableListOf<DevicePairingScreen.Event>()

            val payload =
                PairingPayloadState(
                    rendezvousToken = "rendezvous-123456",
                    expiresAt = 180000L,
                    pairingUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000",
                    ephemeralPublicKeyHex = "ephemeralKey",
                    deviceFingerprint = "9A2F-4B8C-1234-5678",
                )

            val state =
                DevicePairingScreen.State(
                    localUser = UserIdentityState(userId = "user-1"),
                    mode = DevicePairingScreen.Mode.HOST_ENROLL,
                    pairingPayload = payload,
                    targetDeviceFingerprint = payload.deviceFingerprint,
                    remainingSeconds = 180,
                    totalTtlSeconds = 180,
                    countdownProgress = 1.0f,
                    sasCode = "9A2F-4B8C",
                    isAwaitingConfirmation = true,
                    eventSink = { events.add(it) },
                )

            assertTrue(state is DevicePairingScreen.State.HostEnroll)
            assertEquals(DevicePairingScreen.Mode.HOST_ENROLL, state.mode)
            assertEquals(180, state.remainingSeconds)
            assertEquals(1.0f, state.countdownProgress)
            assertFalse(state.isExpired)
            assertTrue(state.isAwaitingConfirmation)
            assertEquals("9A2F-4B8C", state.sasCode)
            assertEquals("9A2F-4B8C-1234-5678", state.targetDeviceFingerprint)

            // Test canceling / starting over from verification step
            state.eventSink(DevicePairingScreen.Event.CancelPairing)
            assertEquals(1, events.size)
            assertEquals(DevicePairingScreen.Event.CancelPairing, events[0])

            // Test refreshing QR code
            state.eventSink(DevicePairingScreen.Event.RefreshPairingPayload)
            assertEquals(2, events.size)
            assertEquals(DevicePairingScreen.Event.RefreshPairingPayload, events[1])
        }

        test("constructs scanner authorization state with QR scan and confirmation events.") {
            val events = mutableListOf<DevicePairingScreen.Event>()

            val state =
                DevicePairingScreen.State(
                    mode = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                    isTorchEnabled = false,
                    deviceNameInput = "Work Laptop",
                    isAwaitingConfirmation = false,
                    eventSink = { events.add(it) },
                )

            assertTrue(state is DevicePairingScreen.State.ScannerAuthorize)
            assertEquals(DevicePairingScreen.Mode.SCANNER_AUTHORIZE, state.mode)
            assertFalse(state.isTorchEnabled)
            assertFalse(state.isAwaitingConfirmation)

            // Test toggling torch
            state.eventSink(DevicePairingScreen.Event.ToggleTorch)
            assertEquals(1, events.size)
            assertEquals(DevicePairingScreen.Event.ToggleTorch, events[0])

            // Test scanning QR URI
            val sampleUri = "lava:pair?k=ephemeralKey&r=rendezvous-123456&t=180000"
            state.eventSink(DevicePairingScreen.Event.ScanQrPayload(sampleUri))
            assertEquals(2, events.size)
            assertEquals(DevicePairingScreen.Event.ScanQrPayload(sampleUri), events[1])

            // Test confirming authorization
            state.eventSink(DevicePairingScreen.Event.ConfirmAuthorization("Work Laptop"))
            assertEquals(3, events.size)
            assertEquals(DevicePairingScreen.Event.ConfirmAuthorization("Work Laptop"), events[2])
        }

        test("constructs device management state with enrolled devices and one-click revocation.") {
            val events = mutableListOf<DevicePairingScreen.Event>()

            val enrolledList =
                listOf(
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

            val state =
                DevicePairingScreen.State(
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
}
