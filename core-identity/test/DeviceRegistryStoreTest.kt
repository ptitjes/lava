package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val DeviceRegistryStoreTest by testSuite {

    testSuite("Device enrollment and local device initialization") {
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

            assertTrue(store.list().contains("identity/devices.json"))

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
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun ByteArray.toHexString(): String =
    joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
