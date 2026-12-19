package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.StoredPersona
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakeKeyStore
import us.tractat.kuilt.identity.test.fakePersonaCache
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey

@OptIn(TestOnlyKeyScheme::class)
val DeviceRegistryStoreTest by testSuite {

    suspend fun createFakeIdentityStore(
        store: DurableStore,
        seed: Int = 1,
        keyStore: DeviceKeyStore? = null,
    ): Triple<LavaIdentityStore, FakeKeyScheme, DeviceKeyStore> {
        val scheme = FakeKeyScheme(Random(seed))
        val resolvedKeyStore = keyStore ?: fakePersonaKeyStore(scheme)
        val personaStore = PersonaStore.open(PrefixedDurableStore(store), resolvedKeyStore)
        val personaCache = fakePersonaCache(bound = 1024, scheme = scheme)
        val identityStore =
            LavaIdentityStore(
                store = store,
                deviceKeyStore = resolvedKeyStore,
                dispatcher = Dispatchers.Default,
                providedPersonaStore = personaStore,
                providedPersonaCache = personaCache,
            )
        return Triple(identityStore, scheme, resolvedKeyStore)
    }

    testSuite("Device enrollment and local device initialization") {
        test("does not bootstrap or persist an identity on initialization when none exists.") {
            val store = InMemoryDurableStore()
            val (identityStore, _, _) = createFakeIdentityStore(store, seed = 10)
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
            assertEquals(created.deviceDidKey, loadedDevices[0].deviceId)
            assertEquals(identityStore.getActivePersona()!!.key.id.value, loadedDevices[0].deviceDidKey)
            assertTrue(loadedDevices[0].isCurrentDevice)

            registryStore.close()
            identityStore.close()
        }

        test("initializes primary workstation device from IdentityStore") {
            val store = InMemoryDurableStore()
            val (identityStore, _, _) = createFakeIdentityStore(store, seed = 11)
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

        test("enrolls endorsed secondary device and persists to store") {
            val store = InMemoryDurableStore()
            val (identityStore, scheme, _) = createFakeIdentityStore(store, seed = 12)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            val persona = checkNotNull(identityStore.getActivePersona())
            val secondaryKeyStore = fakeKeyStore(1, scheme)
            val secPersonaKey = secondaryKeyStore.newPersonaKey()
            val secSealingBytes = secondaryKeyStore.deviceKey().id.compressedPoint()
            identityStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secPersonaKey.id,
                sealingKey = PersonaSealingKey(secSealingBytes),
                rank = DeviceRank.Trusted,
            )
            identityStore.refreshPersonaGraph()

            val secondary =
                registryStore.enrollDevice(
                    deviceName = "Secondary Laptop",
                    signingPubKeyHex = secPersonaKey.id.value,
                    encryptionPubKeyHex = secSealingBytes.toHexString(),
                )

            assertEquals("Secondary Laptop", secondary.deviceName)
            assertEquals(2, registryStore.enrolledDevices.value.size)
            assertTrue(
                registryStore.enrolledDevices.value.any {
                    it.deviceDidKey == secPersonaKey.id.value &&
                        it.deviceName == "Secondary Laptop" &&
                        !it.isRevoked
                },
            )
            assertNotNull(store.read(StoreKey("identity/devices.json")))

            registryStore.close()
            identityStore.close()
        }

        test("projects active devices purely from PersonaGraph validKeys and DeviceSealAnnouncement without LWWMap entry") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            val persona = checkNotNull(identityStore.getActivePersona())
            val secKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val secKey = secKeyStore.newPersonaKey()
            val secSealPriv = SealPrivateKey.generate()
            val secSealingKey = PersonaSealingKey(secKey.sealingKey.compressedPoint())
            identityStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secKey.id,
                sealingKey = secSealingKey,
                rank = DeviceRank.Trusted,
            )
            identityStore.refreshPersonaGraph()

            val announcement =
                DeviceSealAnnouncement.create(
                    deviceKey = secKey,
                    personaId = persona.id,
                    sealPublicKey = secSealPriv.publicKey,
                    friendlyName = "Synced Tablet",
                )
            assertTrue(identityStore.recordDeviceSealAnnouncement(announcement))
            registryStore.loadDevices()

            val projected = registryStore.enrolledDevices.value
            assertEquals(2, projected.size)
            val tablet = projected.firstOrNull { it.deviceDidKey == secKey.id.value }
            assertNotNull(tablet)
            assertEquals("Synced Tablet", tablet.deviceName)
            assertFalse(tablet.isRevoked)
            assertFalse(tablet.isCurrentDevice)
            assertEquals(announcement, tablet.sealAnnouncement)

            // Revoking purely by PersonaGraph DidKey (without any LWWMap entry) works via PersonaStore
            assertTrue(registryStore.revokeDevice(secKey.id.value))
            val afterRevoke =
                registryStore.enrolledDevices.value.firstOrNull { it.deviceDidKey == secKey.id.value }
            assertNotNull(afterRevoke)
            assertTrue(afterRevoke.isRevoked)

            registryStore.close()
            identityStore.close()
        }
    }

    testSuite("Fail-closed PersonaGraph guards") {
        test("fails closed with empty enrolledDevices when PersonaGraph is missing") {
            val store = InMemoryDurableStore()
            val scheme = FakeKeyScheme(Random(20))
            val fakeKeys = fakeKeyStore(0, scheme)
            val emptyPersonaStore = PersonaStore.open(PrefixedDurableStore(store), fakeKeys)
            val emptyPersonaCache = fakePersonaCache(scheme = scheme)
            val stubIdentityStore =
                object : IdentityStore {
                    private val user =
                        UserIdentityState(
                            userId = "persona:missing-graph",
                            deviceDidKey = "did:key:zLocalMissing",
                            deviceSigningPublicKeyHex = "did:key:zLocalMissing",
                            deviceEncryptionPublicKeyHex = "02".repeat(33),
                        )
                    override val identityState: StateFlow<UserIdentityState?> = MutableStateFlow(user)
                    override val personaGraph: StateFlow<PersonaGraph?> = MutableStateFlow(null)

                    override suspend fun hasPersistedIdentity(): Boolean = true

                    override suspend fun getOrCreateIdentity(): UserIdentityState = user

                    override suspend fun getDeviceIdentity(): DeviceIdentity =
                        DeviceIdentity(fakeKeys.deviceKey())

                    override suspend fun getDeviceSealPrivateKey(): SealPrivateKey =
                        SealPrivateKey.generate()

                    override suspend fun getDeviceSealPublicKey() =
                        getDeviceSealPrivateKey().publicKey

                    override suspend fun getPeerId(): String = "peer-missing"

                    override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair =
                        DeviceKeyPair.generate(fakeKeys)

                    override suspend fun getPersonalSyncSecret(): ByteArray = ByteArray(32)

                    override suspend fun setPersonalSyncSecret(secret: ByteArray) {}

                    override suspend fun restoreFromRecoveryPhrase(phrase: String): UserIdentityState =
                        user

                    override suspend fun getPersonaStore(): PersonaStore = emptyPersonaStore

                    override suspend fun getPersonaCache(): PersonaCache = emptyPersonaCache

                    override suspend fun getActivePersona(): StoredPersona? = null

                    override suspend fun getActivePersonaOrNull(): StoredPersona? = null

                    override suspend fun getInceptionBundle(): InceptionBundle? = null

                    override suspend fun getDeviceSealAnnouncement(): DeviceSealAnnouncement? = null

                    override suspend fun mintPersona(
                        recoveryPhrase: RecoveryPhrase,
                        deviceName: String?,
                    ): Pair<StoredPersona, InceptionBundle> = error("unused")

                    override suspend fun revokeDevice(deviceDidKey: String): Boolean = false

                    override suspend fun restorePersona(
                        recoveryPhrase: RecoveryPhrase,
                        inceptionBundle: InceptionBundle,
                        deviceName: String?,
                    ): StoredPersona = error("unused")

                    override suspend fun getOrCreatePairingDeviceKey() = fakeKeys.newPersonaKey()

                    override suspend fun adoptPersonaStatements(statementsWireHex: List<String>): Boolean =
                        false
                }

            val registryStore = LavaDeviceRegistryStore(store, stubIdentityStore)
            registryStore.loadDevices()
            registryStore.enrollDevice(
                deviceName = "Untrusted Ghost",
                signingPubKeyHex = "did:key:zGhost",
                encryptionPubKeyHex = "02".repeat(33),
            )

            assertTrue(
                registryStore.enrolledDevices.value.isEmpty(),
                "Missing PersonaGraph must fail closed with zero enrolled devices",
            )
            assertFalse(registryStore.revokeDevice("did:key:zGhost"))

            registryStore.close()
        }

        test("excludes untracked keys from enrolledDevices and refuses independent local revocation") {
            val store = InMemoryDurableStore()
            val (identityStore, scheme, _) = createFakeIdentityStore(store, seed = 21)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            val rogueKey = fakeKeyStore(99, scheme).newPersonaKey()
            registryStore.enrollDevice(
                deviceName = "Rogue Unendorsed Device",
                signingPubKeyHex = rogueKey.id.value,
                encryptionPubKeyHex = rogueKey.sealingKey.compressedPoint().toHexString(),
            )

            assertEquals(1, registryStore.enrolledDevices.value.size)
            assertFalse(
                registryStore.enrolledDevices.value.any { it.deviceDidKey == rogueKey.id.value },
                "Untracked keys in LWWMap must never appear in enrolledDevices",
            )

            // Revoking an untracked non-Persona key must fail through PersonaStore and must NOT flip local isRevoked = true
            val invalidKeyEntry =
                registryStore.enrollDevice(
                    deviceName = "Legacy Untracked Device",
                    signingPubKeyHex = "untracked-not-a-did-key",
                    encryptionPubKeyHex = "02".repeat(33),
                )
            assertFalse(
                registryStore.enrolledDevices.value.any { it.deviceId == invalidKeyEntry.deviceId },
            )
            assertFalse(registryStore.revokeDevice(invalidKeyEntry.deviceId))
            assertFalse(
                registryStore.devices.value.get(invalidKeyEntry.deviceId)?.isRevoked ?: false,
                "DeviceRegistryStore.revokeDevice must not fall back to local isRevoked = true",
            )

            registryStore.close()
            identityStore.close()
        }
    }

    testSuite("Device revocation and name updates") {
        test("revokes secondary device via PersonaStore but prevents revoking current device") {
            val store = InMemoryDurableStore()
            val (identityStore, scheme, _) = createFakeIdentityStore(store, seed = 30)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            val initialDevices = registryStore.enrolledDevices.value
            val currentDeviceId = initialDevices.first { it.isCurrentDevice }.deviceId

            // Revoking current device must fail
            val selfRevokeResult = registryStore.revokeDevice(currentDeviceId)
            assertFalse(selfRevokeResult)

            // Endorse and enroll secondary device in PersonaGraph
            val persona = checkNotNull(identityStore.getActivePersona())
            val secondaryKeyStore = fakeKeyStore(2, scheme)
            val secPersonaKey = secondaryKeyStore.newPersonaKey()
            val secSealingBytes = secondaryKeyStore.deviceKey().id.compressedPoint()
            val secSealingKey = PersonaSealingKey(secSealingBytes)
            identityStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secPersonaKey.id,
                sealingKey = secSealingKey,
                rank = DeviceRank.Trusted,
            )
            identityStore.refreshPersonaGraph()
            val sec =
                registryStore.enrollDevice(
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
            val (identityStore, _, _) = createFakeIdentityStore(store, seed = 31)
            val registryStore = LavaDeviceRegistryStore(store, identityStore)
            registryStore.loadDevices()

            registryStore.updateCurrentDeviceName("Studio MacBook Pro")
            assertEquals("Studio MacBook Pro", registryStore.getCurrentDeviceName())
            assertEquals(
                "Studio MacBook Pro",
                registryStore.enrolledDevices.value.first { it.isCurrentDevice }.deviceName,
            )

            registryStore.close()
            identityStore.close()
        }
    }

    testSuite("CRDT causal merging and persistence recovery") {
        test("merges remote device registry state deterministically") {
            val store1 = InMemoryDurableStore()
            val (idStore1, scheme1, _) = createFakeIdentityStore(store1, seed = 40)
            val reg1 = LavaDeviceRegistryStore(store1, idStore1)
            reg1.loadDevices()

            val store2 = InMemoryDurableStore()
            val (idStore2, scheme2, _) = createFakeIdentityStore(store2, seed = 41)
            val reg2 = LavaDeviceRegistryStore(store2, idStore2)
            reg2.loadDevices()

            // reg1 enrolls device A
            val keyA = fakeKeyStore(3, scheme1).newPersonaKey()
            reg1.enrollDevice(
                "Device A",
                keyA.id.value,
                keyA.sealingKey.compressedPoint().toHexString(),
            )

            // reg2 enrolls device B
            val keyB = fakeKeyStore(4, scheme2).newPersonaKey()
            reg2.enrollDevice(
                "Device B",
                keyB.id.value,
                keyB.sealingKey.compressedPoint().toHexString(),
            )

            // Merge reg2 into reg1 and reg1 into reg2
            reg1.merge(reg2.devices.value)
            reg2.merge(reg1.devices.value)

            assertEquals(reg1.devices.value.entries.keys, reg2.devices.value.entries.keys)
            assertEquals(4, reg1.devices.value.entries.size) // self1 + self2 + device A + device B

            reg1.close()
            reg2.close()
            idStore1.close()
            idStore2.close()
        }

        test("restores device registry state across store restart") {
            val store = InMemoryDurableStore()
            val scheme = FakeKeyScheme(Random(42))
            val deviceKeyStore = fakePersonaKeyStore(scheme)
            val personaStore1 = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
            val idStore1 =
                LavaIdentityStore(
                    store = store,
                    deviceKeyStore = deviceKeyStore,
                    dispatcher = Dispatchers.Default,
                    providedPersonaStore = personaStore1,
                    providedPersonaCache = fakePersonaCache(scheme = scheme),
                )
            val reg1 = LavaDeviceRegistryStore(store, idStore1)
            reg1.loadDevices()

            val persona = checkNotNull(idStore1.getActivePersona())
            val keyA = fakeKeyStore(5, scheme).newPersonaKey()
            val sealingBytesA = keyA.sealingKey.compressedPoint()
            idStore1.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = keyA.id,
                sealingKey = PersonaSealingKey(sealingBytesA),
                rank = DeviceRank.Trusted,
            )
            idStore1.refreshPersonaGraph()
            reg1.enrollDevice("Device A", keyA.id.value, sealingBytesA.toHexString())
            reg1.close()
            idStore1.close()

            val personaStore2 = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
            val idStore2 =
                LavaIdentityStore(
                    store = store,
                    deviceKeyStore = deviceKeyStore,
                    dispatcher = Dispatchers.Default,
                    providedPersonaStore = personaStore2,
                    providedPersonaCache = fakePersonaCache(scheme = scheme),
                )
            val reg2 = LavaDeviceRegistryStore(store, idStore2)
            reg2.loadDevices()

            val devices = reg2.enrolledDevices.value
            assertEquals(2, devices.size)
            assertTrue(devices.any { it.deviceName == "Device A" && !it.isRevoked })

            reg2.close()
            idStore2.close()
        }

        test("projects revocation strictly from PersonaGraph validKeys without local isRevoked fallback") {
            val store = InMemoryDurableStore()
            val (idStore, scheme, _) = createFakeIdentityStore(store, seed = 43)
            val reg = LavaDeviceRegistryStore(store, idStore)
            reg.loadDevices()

            val persona = checkNotNull(idStore.getActivePersona())
            val secKeyStore = fakeKeyStore(6, scheme)
            val secKey = secKeyStore.newPersonaKey()
            val secSealingBytes = secKeyStore.deviceKey().id.compressedPoint()
            val secSealingKey = PersonaSealingKey(secSealingBytes)
            idStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secKey.id,
                sealingKey = secSealingKey,
                rank = DeviceRank.Trusted,
            )

            // Even if EnrolledDevice.isRevoked is true locally, PersonaGraph.validKeys is authoritative
            val sec =
                reg.enrollDevice(
                    EnrolledDevice(
                        deviceId = secKey.id.value,
                        deviceName = "Tablet",
                        deviceDidKey = secKey.id.value,
                        deviceSigningPublicKeyHex = secKey.id.value,
                        deviceEncryptionPublicKeyHex = secSealingBytes.toHexString(),
                        isRevoked = true,
                    ),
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
            val (idStore, scheme, _) = createFakeIdentityStore(store, seed = 44)
            val reg = LavaDeviceRegistryStore(store, idStore)
            reg.loadDevices()

            val persona = checkNotNull(idStore.getActivePersona())
            val secKeyStore = fakeKeyStore(7, scheme)
            val secKey = secKeyStore.newPersonaKey()
            val secSealingBytes = secKeyStore.deviceKey().id.compressedPoint()
            val secSealingKey = PersonaSealingKey(secSealingBytes)
            idStore.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secKey.id,
                sealingKey = secSealingKey,
                rank = DeviceRank.Trusted,
            )
            idStore.refreshPersonaGraph()
            val sec =
                reg.enrollDevice(
                    EnrolledDevice(
                        deviceId = secKey.id.value,
                        deviceName = "Tablet",
                        deviceDidKey = secKey.id.value,
                        deviceSigningPublicKeyHex = secKey.id.value,
                        deviceEncryptionPublicKeyHex = secSealingBytes.toHexString(),
                        isRevoked = false,
                    ),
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
