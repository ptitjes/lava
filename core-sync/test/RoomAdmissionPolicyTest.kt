package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.session.SessionInternalApi
import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.admit.AdmissionRequest
import us.tractat.kuilt.session.admit.RejectCode

@OptIn(SessionInternalApi::class)
val RoomAdmissionPolicyTest by testSuite {
    testSuite("Personal sync room admission (lava:user:)") {
        test("admits enrolled active device") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val regStore = LavaDeviceRegistryStore(store, idStore)
            val revList = RevocationList.inMemory()
            val policy = RoomAdmissionPolicy.create(regStore, revList)

            val enrolledKey = DeviceKeyPair.generate()
            regStore.enrollDevice(
                deviceName = "Phone",
                signingPubKeyHex = enrolledKey.didKey.value,
                encryptionPubKeyHex = "00".repeat(32),
            )

            val hostAdmission = policy.createHostAdmission("lava:user:alice")
            val request = AdmissionRequest(key = enrolledKey.didKey, displayName = "Phone", deviceId = null)

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Admit>(decision)
            assertNotNull(decision.grant)

            regStore.close()
            idStore.close()
        }

        test("rejects unenrolled device") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val regStore = LavaDeviceRegistryStore(store, idStore)
            val revList = RevocationList.inMemory()
            val policy = RoomAdmissionPolicy.create(regStore, revList)

            val strangerKey = DeviceKeyPair.generate()

            val hostAdmission = policy.createHostAdmission("lava:user:alice")
            val request = AdmissionRequest(key = strangerKey.didKey, displayName = "Stranger", deviceId = null)

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("unauthorized", code.id)

            regStore.close()
            idStore.close()
        }

        test("rejects enrolled but revoked device") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val regStore = LavaDeviceRegistryStore(store, idStore)
            val revList = RevocationList.inMemory()
            val policy = RoomAdmissionPolicy.create(regStore, revList)

            val enrolledKey = DeviceKeyPair.generate()
            val dev =
                regStore.enrollDevice(
                    deviceName = "Old Phone",
                    signingPubKeyHex = enrolledKey.didKey.value,
                    encryptionPubKeyHex = "00".repeat(32),
                )
            regStore.revokeDevice(dev.deviceId)

            val hostAdmission = policy.createHostAdmission("lava:user:alice")
            val request = AdmissionRequest(key = enrolledKey.didKey, displayName = "Old Phone", deviceId = null)

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("unauthorized", code.id)

            regStore.close()
            idStore.close()
        }
    }

    testSuite("Shared root room admission (lava:root:)") {
        test("admits non-revoked peer") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val regStore = LavaDeviceRegistryStore(store, idStore)
            val revList = RevocationList.inMemory()
            val policy = RoomAdmissionPolicy.create(regStore, revList)

            val peerKey = DeviceKeyPair.generate()

            val hostAdmission = policy.createHostAdmission("lava:root:vault-123")
            val request = AdmissionRequest(key = peerKey.didKey, displayName = "Collaborator", deviceId = null)

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Admit>(decision)

            regStore.close()
            idStore.close()
        }

        test("rejects revoked peer") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val regStore = LavaDeviceRegistryStore(store, idStore)
            val revList = RevocationList.inMemory()
            val policy = RoomAdmissionPolicy.create(regStore, revList)

            val peerKey = DeviceKeyPair.generate()
            revList.revoke(peerKey.didKey, kotlin.time.Clock.System.now().toEpochMilliseconds())

            val hostAdmission = policy.createHostAdmission("lava:root:vault-123")
            val request = AdmissionRequest(key = peerKey.didKey, displayName = "Bad Actor", deviceId = null)

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("revoked", code.id)

            regStore.close()
            idStore.close()
        }
    }

    testSuite("Other room channels") {
        test("admits pairing and generic channels openly") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val regStore = LavaDeviceRegistryStore(store, idStore)
            val revList = RevocationList.inMemory()
            val policy = RoomAdmissionPolicy.create(regStore, revList)

            val peerKey = DeviceKeyPair.generate()

            val pairingAdmission = policy.createHostAdmission("lava:pairing:token-xyz")
            val request = AdmissionRequest(key = peerKey.didKey, displayName = "PairingJoiner", deviceId = null)

            val decision = pairingAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Admit>(decision)

            regStore.close()
            idStore.close()
        }

        test("RoomAdmissionPolicy.Open creates open admission") {
            val openPolicy = RoomAdmissionPolicy.Open
            val admission = openPolicy.createHostAdmission("lava:user:alice")
            val peerKey = DeviceKeyPair.generate()
            val request = AdmissionRequest(key = peerKey.didKey, displayName = "Anyone", deviceId = null)

            val decision = admission.policy.decide(request)
            assertIs<AdmissionDecision.Admit>(decision)
        }
    }
}
