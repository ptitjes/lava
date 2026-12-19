package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey

val DeviceRegistryStoreTest by testSuite {

    testSuite("Device enrollment and local device initialization") {
        test("does not bootstrap or persist an identity on initialization when none exists.") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)

            withContext(Dispatchers.Default) { delay(100) }

            assertFalse(identityStore.hasPersistedIdentity())
            assertFalse(IdentityStore.hasPersistedIdentity(store))
            assertNull(store.read(StoreKey("identity/devices.json")))
            assertTrue(registryStore.enrolledDevices.value.isEmpty())

            // Once an identity is persisted (e.g., via onboarding), the local device loads cleanly.
            val created = identityStore.getOrCreateIdentity()
            val loadedDevices = registryStore.enrolledDevices.first { it.isNotEmpty() }
            assertEquals(1, loadedDevices.size)
            assertEquals(created.deviceDidKey, loadedDevices[0].deviceDidKey)
            assertTrue(loadedDevices[0].isCurrentDevice)

            registryStore.close()
            identityStore.close()
        }

        test("initializes primary workstation device from IdentityStore") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)

            registryStore.loadDevices()
            val devices = registryStore.enrolledDevices.value
            assertEquals(1, devices.size)
            assertTrue(devices[0].isCurrentDevice)
            assertEquals("Lava Device", devices[0].deviceName)
            assertFalse(devices[0].isRevoked)

            registryStore.close()
            identityStore.close()
        }

        test("enrolls secondary device and persists to store") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)

            val secondaryKeys = DeviceKeyPair.generate()
            val secondary = registryStore.enrollDevice(
                deviceName = "Secondary Laptop",
                signingPubKeyHex = secondaryKeys.signingPublicKeyBytes.toHexString(),
                encryptionPubKeyHex = secondaryKeys.encryptionPublicKeyBytes.toHexString(),
                signatureHex = "deadbeef",
            )

            assertEquals("Secondary Laptop", secondary.deviceName)
            assertEquals(2, registryStore.enrolledDevices.value.size)

            assertNotNull(store.read(StoreKey("identity/devices.json")))

            registryStore.close()
            identityStore.close()
        }
    }

    testSuite("Device revocation and name updates") {
        test("revokes secondary device but prevents revoking current device") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            val initialDevices = registryStore.enrolledDevices.value
            val currentDeviceId = initialDevices.first { it.isCurrentDevice }.deviceId

            // Revoking current device must fail
            val selfRevokeResult = registryStore.revokeDevice(currentDeviceId)
            assertFalse(selfRevokeResult)

            // Endorse and enroll secondary device in PersonaGraph
            val persona = checkNotNull(identityStore.getActivePersona())
            val secondaryKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val secPersonaKey = secondaryKeyStore.newPersonaKey()
            val secSealingBytes = secondaryKeyStore.deviceKey().id.compressedPoint()
            val secSealingKey = us.tractat.kuilt.identity.PersonaSealingKey(secSealingBytes)
            identityStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secPersonaKey.id,
                sealingKey = secSealingKey,
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            val sec = registryStore.enrollDevice(
                deviceName = "Tablet",
                signingPubKeyHex = secPersonaKey.id.value,
                encryptionPubKeyHex = secSealingBytes.toHexString(),
            )

            val revokeResult = registryStore.revokeDevice(sec.deviceId)
            assertTrue(revokeResult)

            val updatedDevices = registryStore.enrolledDevices.value
            val secState = updatedDevices.find { it.deviceId == sec.deviceId }
            assertNotNull(secState)
            assertTrue(secState.isRevoked)

            registryStore.close()
            identityStore.close()
        }

        test("updates device display name") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            registryStore.updateCurrentDeviceName("Studio MacBook Pro")
            assertEquals("Studio MacBook Pro", registryStore.getCurrentDeviceName())

            registryStore.close()
            identityStore.close()
        }
    }

    testSuite("CRDT causal merging and persistence recovery") {
        test("merges remote device registry state deterministically") {
            val store1 = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store1)
            val reg1 = LavaDeviceRegistryStore(store1, idStore1)
            reg1.loadDevices()

            val store2 = InMemoryDurableStore()
            val idStore2 = LavaIdentityStore(store2)
            val reg2 = LavaDeviceRegistryStore(store2, idStore2)
            reg2.loadDevices()

            // reg1 enrolls device A
            val keyA = DeviceKeyPair.generate()
            reg1.enrollDevice("Device A", keyA.signingPublicKeyBytes.toHexString(), keyA.encryptionPublicKeyBytes.toHexString())

            // reg2 enrolls device B
            val keyB = DeviceKeyPair.generate()
            reg2.enrollDevice("Device B", keyB.signingPublicKeyBytes.toHexString(), keyB.encryptionPublicKeyBytes.toHexString())

            // Merge reg2 into reg1 and reg1 into reg2
            reg1.merge(reg2.devices.value)
            reg2.merge(reg1.devices.value)

            assertEquals(reg1.devices.value.entries.keys, reg2.devices.value.entries.keys)
            assertEquals(4, reg1.devices.value.entries.size) // self1 + self2 + device A + device B (4 distinct devices)

            reg1.close()
            reg2.close()
            idStore1.close()
            idStore2.close()
        }

        test("restores device registry state across store restart") {
            val store = InMemoryDurableStore()
            val deviceKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val idStore1 = LavaIdentityStore(store, deviceKeyStore)
            val reg1 = LavaDeviceRegistryStore(store, idStore1)
            reg1.loadDevices()

            val keyA = DeviceKeyPair.generate()
            reg1.enrollDevice("Device A", keyA.signingPublicKeyBytes.toHexString(), keyA.encryptionPublicKeyBytes.toHexString())
            reg1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store, deviceKeyStore)
            val reg2 = LavaDeviceRegistryStore(store, idStore2)
            reg2.loadDevices()

            val devices = reg2.enrolledDevices.value
            assertEquals(2, devices.size)
            assertTrue(devices.any { it.deviceName == "Device A" })

            reg2.close()
            idStore2.close()
        }

        test("projects revocation strictly from PersonaGraph validKeys without local isRevoked fallback") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val reg = LavaDeviceRegistryStore(store, idStore)
            reg.loadDevices()

            val persona = checkNotNull(idStore.getActivePersona())
            val secKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val secKey = secKeyStore.newPersonaKey()
            val secSealingBytes = secKeyStore.deviceKey().id.compressedPoint()
            val secSealingKey = us.tractat.kuilt.identity.PersonaSealingKey(secSealingBytes)
            idStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secKey.id,
                sealingKey = secSealingKey,
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )

            // Even if EnrolledDevice.isRevoked is true locally, PersonaGraph.validKeys is authoritative
            val sec = reg.enrollDevice(
                EnrolledDevice(
                    deviceId = secKey.id.value,
                    deviceName = "Tablet",
                    deviceDidKey = secKey.id.value,
                    deviceSigningPublicKeyHex = secKey.id.value,
                    deviceEncryptionPublicKeyHex = secSealingBytes.toHexString(),
                    isRevoked = true,
                )
            )
            assertFalse(reg.enrolledDevices.value.first { it.deviceId == sec.deviceId }.isRevoked)

            // Revoking via IdentityStore (PersonaStore) updates PersonaGraph.validKeys
            assertTrue(idStore.revokeDevice(secKey.id.value))
            reg.loadDevices()
            assertTrue(reg.enrolledDevices.value.first { it.deviceId == sec.deviceId }.isRevoked)

            reg.close()
            idStore.close()
        }

        test("refreshes enrolledDevices automatically when personaGraph updates") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val reg = LavaDeviceRegistryStore(store, idStore)
            reg.loadDevices()

            val persona = checkNotNull(idStore.getActivePersona())
            val secKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val secKey = secKeyStore.newPersonaKey()
            val secSealingBytes = secKeyStore.deviceKey().id.compressedPoint()
            val secSealingKey = us.tractat.kuilt.identity.PersonaSealingKey(secSealingBytes)
            idStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secKey.id,
                sealingKey = secSealingKey,
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            idStore.refreshPersonaGraph()
            val sec = reg.enrollDevice(
                EnrolledDevice(
                    deviceId = secKey.id.value,
                    deviceName = "Tablet",
                    deviceDidKey = secKey.id.value,
                    deviceSigningPublicKeyHex = secKey.id.value,
                    deviceEncryptionPublicKeyHex = secSealingBytes.toHexString(),
                    isRevoked = false,
                )
            )
            assertFalse(reg.enrolledDevices.value.first { it.deviceId == sec.deviceId }.isRevoked)

            // Revoking via IdentityStore updates personaGraph, triggering automatic enrolledDevices refresh
            assertTrue(idStore.revokeDevice(secKey.id.value))
            reg.enrolledDevices.first { list -> list.first { it.deviceId == sec.deviceId }.isRevoked }

            reg.close()
            idStore.close()
        }
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun ByteArray.toHexString(): String =
    joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
