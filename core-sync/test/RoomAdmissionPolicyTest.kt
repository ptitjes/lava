package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakeKeyStore
import us.tractat.kuilt.identity.test.fakePersonaCache
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.session.SessionInternalApi
import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.admit.RejectCode
import us.tractat.kuilt.session.test.AdmissionTestApi
import us.tractat.kuilt.session.test.admissionRequest
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(SessionInternalApi::class, AdmissionTestApi::class, TestOnlyKeyScheme::class)
val RoomAdmissionPolicyTest by testSuite {
    fun createAccessStore(
        hostStore: InMemoryDurableStore,
        idStore: LavaIdentityStore,
        revList: RevocationList,
    ): LavaAccessPolicyStore =
        LavaAccessPolicyStore(
            store = hostStore,
            keyManagementService = LavaKeyManagementService(hostStore, idStore),
            inviteService = LavaInviteService(),
            identityStore = idStore,
            revocationList = revList,
        )

    testSuite("Personal sync room admission (lava:user:)") {
        test("admits any device proving the matching PersonaId, including newly endorsed devices") {
            val scheme = FakeKeyScheme(Random(1))
            val keyStoreA = fakePersonaKeyStore(scheme)
            val keyStoreB = fakePersonaKeyStore(scheme)
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()
            val personaStoreA = PersonaStore.open(storeA, keyStoreA)
            val personaStoreB = PersonaStore.open(storeB, keyStoreB)

            val aliceDevice1 = personaStoreA.mint(random = Random.Default)
            val device2Key = keyStoreB.newPersonaKey()
            val endorsement =
                personaStoreA.endorse(
                    aliceDevice1.id,
                    by = aliceDevice1.key,
                    key = device2Key.id,
                    sealingKey = device2Key.sealingKey,
                    rank = DeviceRank.Trusted,
                )
            val aliceDevice2 =
                checkNotNull(
                    personaStoreB.adopt(device2Key, checkNotNull(personaStoreA.graph(aliceDevice1.id))),
                )
            assertNotNull(endorsement)

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, keyStoreA)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val cache = fakePersonaCache(scheme = scheme)
            val policy = RoomAdmissionPolicy.create(accessStore, revList, keyStoreA, cache)

            val hostAdmission = policy.createHostAdmission("lava:user:${aliceDevice1.id.value}")
            val reqDevice1 =
                admissionRequest(
                    key = aliceDevice1.key.id,
                    displayName = "Phone",
                    persona = aliceDevice1.id,
                )
            val reqDevice2 =
                admissionRequest(
                    key = aliceDevice2.key.id,
                    displayName = "Laptop",
                    persona = aliceDevice2.id,
                )

            val decision1 = hostAdmission.policy.decide(reqDevice1)
            val decision2 = hostAdmission.policy.decide(reqDevice2)
            assertIs<AdmissionDecision.Admit>(decision1)
            assertNotNull(decision1.grant)
            assertIs<AdmissionDecision.Admit>(decision2)
            assertNotNull(decision2.grant)

            accessStore.close()
            idStore.close()
        }

        test("rejects peer presenting a different PersonaId") {
            val scheme = FakeKeyScheme(Random(2))
            val keyStoreAlice = fakePersonaKeyStore(scheme)
            val keyStoreEve = fakePersonaKeyStore(scheme)
            val alice = PersonaStore.open(InMemoryDurableStore(), keyStoreAlice).mint(random = Random.Default)
            val eve = PersonaStore.open(InMemoryDurableStore(), keyStoreEve).mint(random = Random.Default)

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, keyStoreAlice)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val cache = fakePersonaCache(scheme = scheme)
            val policy = RoomAdmissionPolicy.create(accessStore, revList, keyStoreAlice, cache)

            val hostAdmission = policy.createHostAdmission("lava:user:${alice.id.value}")
            val request =
                admissionRequest(
                    key = eve.key.id,
                    displayName = "Eve",
                    persona = eve.id,
                )

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("unauthorized", code.id)

            accessStore.close()
            idStore.close()
        }

        test("rejects ActAs.Device joiner with null PersonaId") {
            val scheme = FakeKeyScheme(Random(3))
            val keyStore = fakePersonaKeyStore(scheme)
            val alice = PersonaStore.open(InMemoryDurableStore(), keyStore).mint(random = Random.Default)
            val rawDeviceKey = fakeKeyStore(1, scheme).deviceKey().id

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, keyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    keyStore,
                    fakePersonaCache(scheme = scheme),
                )

            val hostAdmission = policy.createHostAdmission("lava:user:${alice.id.value}")
            val request =
                admissionRequest(
                    key = rawDeviceKey,
                    displayName = "RawDevice",
                    persona = null,
                )

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("unauthorized", code.id)

            accessStore.close()
            idStore.close()
        }

        test("rejects revoked Persona on personal room") {
            val scheme = FakeKeyScheme(Random(4))
            val keyStore = fakePersonaKeyStore(scheme)
            val alice = PersonaStore.open(InMemoryDurableStore(), keyStore).mint(random = Random.Default)

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, keyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            revList.revoke(GrantSubject.Persona(alice.id), 1_000L)
            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    keyStore,
                    fakePersonaCache(scheme = scheme),
                )

            val hostAdmission = policy.createHostAdmission("lava:user:${alice.id.value}")
            val request =
                admissionRequest(
                    key = alice.key.id,
                    displayName = "Alice",
                    persona = alice.id,
                )

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("revoked", code.id)

            accessStore.close()
            idStore.close()
        }
    }

    testSuite("Shared root room admission (lava:root:)") {
        test("admits authorized collaborator Persona including newly paired device") {
            val scheme = FakeKeyScheme(Random(5))
            val hostKeyStore = fakePersonaKeyStore(scheme)
            val bobKeyStore1 = fakePersonaKeyStore(scheme)
            val bobKeyStore2 = fakePersonaKeyStore(scheme)
            val bobStore1 = PersonaStore.open(InMemoryDurableStore(), bobKeyStore1)
            val bobStore2 = PersonaStore.open(InMemoryDurableStore(), bobKeyStore2)

            val bobDevice1 = bobStore1.mint(random = Random.Default)
            val bobDevice2Key = bobKeyStore2.newPersonaKey()
            bobStore1.endorse(
                bobDevice1.id,
                by = bobDevice1.key,
                key = bobDevice2Key.id,
                sealingKey = bobDevice2Key.sealingKey,
                rank = DeviceRank.Trusted,
            )
            val bobDevice2 =
                checkNotNull(
                    bobStore2.adopt(bobDevice2Key, checkNotNull(bobStore1.graph(bobDevice1.id))),
                )

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, hostKeyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val rootId = RootId("root-123")
            accessStore.grantAccess(rootId, bobDevice1.id.value, AccessRole.Editor)

            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    hostKeyStore,
                    fakePersonaCache(scheme = scheme),
                )
            val hostAdmission = policy.createHostAdmission("lava:root:root-123")

            val decision1 =
                hostAdmission.policy.decide(
                    admissionRequest(
                        key = bobDevice1.key.id,
                        displayName = "Bob Phone",
                        persona = bobDevice1.id,
                    ),
                )
            val decision2 =
                hostAdmission.policy.decide(
                    admissionRequest(
                        key = bobDevice2.key.id,
                        displayName = "Bob Tablet",
                        persona = bobDevice2.id,
                    ),
                )

            assertIs<AdmissionDecision.Admit>(decision1)
            assertIs<AdmissionDecision.Admit>(decision2)

            accessStore.close()
            idStore.close()
        }

        test("rejects uninvited peer presenting a PersonaId not in RootAccessPolicy") {
            val scheme = FakeKeyScheme(Random(6))
            val hostKeyStore = fakePersonaKeyStore(scheme)
            val bobKeyStore = fakePersonaKeyStore(scheme)
            val eveKeyStore = fakePersonaKeyStore(scheme)
            val bob = PersonaStore.open(InMemoryDurableStore(), bobKeyStore).mint(random = Random.Default)
            val eve = PersonaStore.open(InMemoryDurableStore(), eveKeyStore).mint(random = Random.Default)

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, hostKeyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            accessStore.grantAccess(RootId("root-123"), bob.id.value, AccessRole.Editor)

            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    hostKeyStore,
                    fakePersonaCache(scheme = scheme),
                )
            val hostAdmission = policy.createHostAdmission("lava:root:root-123")
            val request =
                admissionRequest(
                    key = eve.key.id,
                    displayName = "Eve",
                    persona = eve.id,
                )

            val decision = hostAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Reject>(decision)
            val code = decision.code
            assertIs<RejectCode.Unknown>(code)
            assertEquals("unauthorized", code.id)

            accessStore.close()
            idStore.close()
        }

        test("rejects whole-persona revocation across all devices of collaborator") {
            val scheme = FakeKeyScheme(Random(7))
            val hostKeyStore = fakePersonaKeyStore(scheme)
            val bobKeyStore1 = fakePersonaKeyStore(scheme)
            val bobKeyStore2 = fakePersonaKeyStore(scheme)
            val bobStore1 = PersonaStore.open(InMemoryDurableStore(), bobKeyStore1)
            val bobStore2 = PersonaStore.open(InMemoryDurableStore(), bobKeyStore2)

            val bobDevice1 = bobStore1.mint(random = Random.Default)
            val bobDevice2Key = bobKeyStore2.newPersonaKey()
            bobStore1.endorse(
                bobDevice1.id,
                by = bobDevice1.key,
                key = bobDevice2Key.id,
                sealingKey = bobDevice2Key.sealingKey,
                rank = DeviceRank.Trusted,
            )
            val bobDevice2 =
                checkNotNull(
                    bobStore2.adopt(bobDevice2Key, checkNotNull(bobStore1.graph(bobDevice1.id))),
                )

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, hostKeyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val rootId = RootId("root-123")
            accessStore.grantAccess(rootId, bobDevice1.id.value, AccessRole.Editor)
            accessStore.revokeAccess(rootId, bobDevice1.id.value)

            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    hostKeyStore,
                    fakePersonaCache(scheme = scheme),
                )
            val hostAdmission = policy.createHostAdmission("lava:root:root-123")

            val decision1 =
                hostAdmission.policy.decide(
                    admissionRequest(
                        key = bobDevice1.key.id,
                        displayName = "Bob Phone",
                        persona = bobDevice1.id,
                    ),
                )
            val decision2 =
                hostAdmission.policy.decide(
                    admissionRequest(
                        key = bobDevice2.key.id,
                        displayName = "Bob Tablet",
                        persona = bobDevice2.id,
                    ),
                )

            assertIs<AdmissionDecision.Reject>(decision1)
            assertIs<RejectCode.Unknown>(decision1.code)
            assertEquals("revoked", (decision1.code as RejectCode.Unknown).id)

            assertIs<AdmissionDecision.Reject>(decision2)
            assertIs<RejectCode.Unknown>(decision2.code)
            assertEquals("revoked", (decision2.code as RejectCode.Unknown).id)

            accessStore.close()
            idStore.close()
        }

        test("revoking collaborator from one root preserves access to other roots and allows re-granting.") {
            val scheme = FakeKeyScheme(Random(10))
            val hostKeyStore = fakePersonaKeyStore(scheme)
            val bobKeyStore = fakePersonaKeyStore(scheme)
            val bob = PersonaStore.open(InMemoryDurableStore(), bobKeyStore).mint(random = Random.Default)

            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, hostKeyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val rootA = RootId("root-a")
            val rootB = RootId("root-b")
            accessStore.grantAccess(rootA, bob.id.value, AccessRole.Editor)
            accessStore.grantAccess(rootB, bob.id.value, AccessRole.Editor)
            accessStore.revokeAccess(rootA, bob.id.value)

            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    hostKeyStore,
                    fakePersonaCache(scheme = scheme),
                )
            val req = admissionRequest(key = bob.key.id, displayName = "Bob", persona = bob.id)

            assertIs<AdmissionDecision.Reject>(
                policy.createHostAdmission("lava:root:root-a").policy.decide(req),
            )
            assertIs<AdmissionDecision.Admit>(
                policy.createHostAdmission("lava:root:root-b").policy.decide(req),
            )

            accessStore.grantAccess(rootA, bob.id.value, AccessRole.Editor)
            assertIs<AdmissionDecision.Admit>(
                policy.createHostAdmission("lava:root:root-a").policy.decide(req),
            )

            accessStore.close()
            idStore.close()
        }
    }

    testSuite("Other room channels") {
        test("admits pairing and generic channels openly") {
            val scheme = FakeKeyScheme(Random(8))
            val hostKeyStore = fakePersonaKeyStore(scheme)
            val hostStore = InMemoryDurableStore()
            val idStore = LavaIdentityStore(hostStore, hostKeyStore)
            val revList = RevocationList.inMemory()
            val accessStore = createAccessStore(hostStore, idStore, revList)
            val policy =
                RoomAdmissionPolicy.create(
                    accessStore,
                    revList,
                    hostKeyStore,
                    fakePersonaCache(scheme = scheme),
                )

            val peerKey = fakeKeyStore(2, scheme).deviceKey().id
            val pairingAdmission = policy.createHostAdmission("lava:pairing:token-xyz")
            val request =
                admissionRequest(key = peerKey, displayName = "PairingJoiner", persona = null)

            val decision = pairingAdmission.policy.decide(request)
            assertIs<AdmissionDecision.Admit>(decision)

            accessStore.close()
            idStore.close()
        }

        test("RoomAdmissionPolicy.Open creates open admission") {
            val scheme = FakeKeyScheme(Random(9))
            val openPolicy = RoomAdmissionPolicy.open(deviceKeyStore = fakePersonaKeyStore(scheme))
            val admission = openPolicy.createHostAdmission("lava:user:alice")
            val peerKey = fakeKeyStore(3, scheme).deviceKey().id
            val request = admissionRequest(key = peerKey, displayName = "Anyone", persona = null)

            val decision = admission.policy.decide(request)
            assertIs<AdmissionDecision.Admit>(decision)
        }
    }
}
