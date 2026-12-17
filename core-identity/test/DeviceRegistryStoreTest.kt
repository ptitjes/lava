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
import us.tractat.kuilt.identity.RevocationList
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
            assertEquals("Primary Workstation", devices[0].deviceName)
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

            // Enroll and revoke secondary device
            val secondaryKeys = DeviceKeyPair.generate()
            val sec = registryStore.enrollDevice(
                deviceName = "Tablet",
                signingPubKeyHex = secondaryKeys.signingPublicKeyBytes.toHexString(),
                encryptionPubKeyHex = secondaryKeys.encryptionPublicKeyBytes.toHexString(),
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
            val idStore1 = LavaIdentityStore(store)
            val reg1 = LavaDeviceRegistryStore(store, idStore1)
            reg1.loadDevices()

            val keyA = DeviceKeyPair.generate()
            reg1.enrollDevice("Device A", keyA.signingPublicKeyBytes.toHexString(), keyA.encryptionPublicKeyBytes.toHexString())
            reg1.close()
            idStore1.close()

            val idStore2 = LavaIdentityStore(store)
            val reg2 = LavaDeviceRegistryStore(store, idStore2)
            reg2.loadDevices()

            val devices = reg2.enrolledDevices.value
            assertEquals(2, devices.size)
            assertTrue(devices.any { it.deviceName == "Device A" })

            reg2.close()
            idStore2.close()
        }

        test("revoking a device records revocation in RevocationList") {
            val store = InMemoryDurableStore()
            val idStore = LavaIdentityStore(store)
            val revList = RevocationList.inMemory()
            val reg = LavaDeviceRegistryStore(store, idStore, revList)
            reg.loadDevices()

            val secKeys = DeviceKeyPair.generate()
            val secDid = secKeys.didKey
            val sec =
                reg.enrollDevice(
                    deviceName = "Old Phone",
                    signingPubKeyHex = secDid.value,
                    encryptionPubKeyHex = secKeys.encryptionPublicKeyBytes.toHexString(),
                )

            assertNull(revList.notBefore(secDid))

            val revoked = reg.revokeDevice(sec.deviceId)
            assertTrue(revoked)

            val notBefore = revList.notBefore(secDid)
            assertNotNull(notBefore)
            assertTrue(notBefore > 0)

            reg.close()
            idStore.close()
        }

        test("merging revoked device records revocation in RevocationList") {
            val store1 = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store1)
            val revList1 = RevocationList.inMemory()
            val reg1 = LavaDeviceRegistryStore(store1, idStore1, revList1)
            reg1.loadDevices()

            val store2 = InMemoryDurableStore()
            val idStore2 = LavaIdentityStore(store2)
            val reg2 = LavaDeviceRegistryStore(store2, idStore2)
            reg2.loadDevices()

            val keyA = DeviceKeyPair.generate()
            val devA = reg2.enrollDevice("Device A", keyA.didKey.value, keyA.encryptionPublicKeyBytes.toHexString())
            reg2.revokeDevice(devA.deviceId)

            assertNull(revList1.notBefore(keyA.didKey))

            reg1.merge(reg2.devices.value)

            assertNotNull(revList1.notBefore(keyA.didKey))

            reg1.close()
            reg2.close()
            idStore1.close()
            idStore2.close()
        }

        test("reopening store with revoked devices syncs RevocationList") {
            val store = InMemoryDurableStore()
            val idStore1 = LavaIdentityStore(store)
            val reg1 = LavaDeviceRegistryStore(store, idStore1)
            reg1.loadDevices()

            val keyA = DeviceKeyPair.generate()
            val devA = reg1.enrollDevice("Device A", keyA.didKey.value, keyA.encryptionPublicKeyBytes.toHexString())
            reg1.revokeDevice(devA.deviceId)
            reg1.close()
            idStore1.close()

            val revList2 = RevocationList.open(PrefixedDurableStore(store))
            assertNotNull(revList2.notBefore(keyA.didKey))

            val idStore2 = LavaIdentityStore(store)
            val reg2 = LavaDeviceRegistryStore(store, idStore2, revList2)
            reg2.loadDevices()

            assertNotNull(revList2.notBefore(keyA.didKey))

            reg2.close()
            idStore2.close()
        }
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun ByteArray.toHexString(): String =
    joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
