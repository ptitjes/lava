package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.kotest.assertions.nondeterministic.until
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakePersonaCache
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.SessionInternalApi
import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.test.AdmissionTestApi
import us.tractat.kuilt.session.test.admissionRequest
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(SessionInternalApi::class, AdmissionTestApi::class, TestOnlyKeyScheme::class)
val RevocationAdmissionPersistenceTest by testSuite {
    test("persists whole-persona RevocationList v2 across SQLite reopen and rejects all collaborator devices") {
        InMemoryMeshLoom.reset()

        val tempDb = TestDatabaseFactory.openTempFileDatabase("lava_e2e_revocation_")
        val scheme = FakeKeyScheme(Random(42))
        val hostKeyStore = fakePersonaKeyStore(scheme)
        val bobKeyStore1 = fakePersonaKeyStore(scheme)
        val bobKeyStore2 = fakePersonaKeyStore(scheme)

        val hostPersonaStore = PersonaStore.open(InMemoryDurableStore(), hostKeyStore)
        val hostPersona = hostPersonaStore.mint(random = Random.Default)

        val bobPersonaStore1 = PersonaStore.open(InMemoryDurableStore(), bobKeyStore1)
        val bobDevice1 = bobPersonaStore1.mint(random = Random.Default)

        val bobPersonaStore2 = PersonaStore.open(InMemoryDurableStore(), bobKeyStore2)
        val bobDevice2Key = bobKeyStore2.newPersonaKey()
        bobPersonaStore1.endorse(
            bobDevice1.id,
            by = bobDevice1.key,
            key = bobDevice2Key.id,
            sealingKey = bobDevice2Key.sealingKey,
            rank = DeviceRank.Trusted,
        )
        val bobDevice2 =
            checkNotNull(
                bobPersonaStore2.adopt(bobDevice2Key, checkNotNull(bobPersonaStore1.graph(bobDevice1.id))),
            )

        val rootId = RootId("root-rev-persist")
        val roomKey = "shared-room-secret-key"

        val hostPeerId = "peer-a-host"
        val bobPeer1 = "peer-bob-1"
        val bobPeer2 = "peer-bob-2"

        val hostDatabase1 = tempDb.database
        val hostStore1 = SqliteDurableStore(hostDatabase1)
        val hostRev1 = RevocationList.open(PrefixedDurableStore(hostStore1))
        val hostCache1 = PersonaCache.open(PrefixedDurableStore(hostStore1), bound = 1024, keys = hostKeyStore)
        val hostIdStore1 = LavaIdentityStore(PrefixedDurableStore(hostStore1), hostKeyStore)
        val hostKms1 = LavaKeyManagementService(PrefixedDurableStore(hostStore1), hostIdStore1)
        val hostAccess1 =
            LavaAccessPolicyStore(
                store = PrefixedDurableStore(hostStore1),
                keyManagementService = hostKms1,
                inviteService = LavaInviteService(),
                identityStore = hostIdStore1,
                revocationList = hostRev1,
            )
        val hostPolicy1 = RoomAdmissionPolicy.create(hostAccess1, hostRev1, hostKeyStore, hostCache1)
        val hostMgr1 =
            LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId(hostPeerId)),
                peerId = hostPeerId,
                deviceKeyStore = hostKeyStore,
                roomAdmissionPolicy = hostPolicy1,
                config = CoreConfig(electionPriority = 100, joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { ActAs.Persona(hostPersona, hostPersonaStore) },
            )

        val bobMgr1 =
            LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId(bobPeer1)),
                peerId = bobPeer1,
                deviceKeyStore = bobKeyStore1,
                config = CoreConfig(electionPriority = 10, joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { ActAs.Persona(bobDevice1, bobPersonaStore1) },
            )
        val bobMgr2 =
            LavaNetworkRoomManager(
                loom = InMemoryMeshLoom(PeerId(bobPeer2)),
                peerId = bobPeer2,
                deviceKeyStore = bobKeyStore2,
                config = CoreConfig(electionPriority = 10, joinAttemptTimeoutMs = 100L),
                actAsProvider = ActAsProvider { ActAs.Persona(bobDevice2, bobPersonaStore2) },
            )

        try {
            hostAccess1.grantAccess(rootId, hostPersona.id.value, AccessRole.Owner)
            hostAccess1.grantAccess(rootId, bobDevice1.id.value, AccessRole.Editor)

            val hostHandle1 = hostMgr1.openSharedRootRoom(rootId, roomKey)
            val bobHandle1 = bobMgr1.openSharedRootRoom(rootId, roomKey)
            val bobHandle2 = bobMgr2.openSharedRootRoom(rootId, roomKey)

            until(10.seconds) {
                val roster = hostHandle1.room.roster.value
                roster.count { it.persona == bobDevice1.id } == 2
            }
            assertTrue(hostHandle1.room.selfId.value.startsWith("kp-"))
            assertTrue(bobHandle1.room.selfId.value.startsWith("kp-"))
            assertTrue(bobHandle2.room.selfId.value.startsWith("kp-"))

            val hostCh1 = hostHandle1.muxSeam.channel(0x00)
            val bobCh1 = bobHandle1.muxSeam.channel(0x00)
            var receivedByBob: String? = null
            val collectJob = launch {
                bobCh1.incoming.collect { receivedByBob = it.toByteArray().decodeToString() }
            }
            until(5.seconds) {
                hostCh1.broadcast("welcome-bob".encodeToByteArray())
                receivedByBob == "welcome-bob"
            }
            collectJob.cancel()

            assertNull(hostRev1.notBefore(GrantSubject.Persona(bobDevice1.id)))

            // Revoke Bob's whole Persona via AccessPolicyStore
            val ratchet = hostAccess1.revokeAccess(rootId, bobDevice1.id.value)
            assertNotNull(ratchet)
            val persistedCutoff = hostRev1.notBefore(GrantSubject.Persona(bobDevice1.id))
            assertNotNull(persistedCutoff)

            hostMgr1.closeSuspending()
            hostAccess1.close()
            hostIdStore1.close()

            // Reopen Host against the same SQLite DB
            val hostDatabase2 = tempDb.reopenDatabase()
            val hostStore2 = SqliteDurableStore(hostDatabase2)
            val hostRev2 = RevocationList.open(PrefixedDurableStore(hostStore2))
            val hostCache2 = fakePersonaCache(scheme = scheme)
            val hostIdStore2 = LavaIdentityStore(PrefixedDurableStore(hostStore2), hostKeyStore)
            val hostKms2 = LavaKeyManagementService(PrefixedDurableStore(hostStore2), hostIdStore2)
            val hostAccess2 =
                LavaAccessPolicyStore(
                    store = PrefixedDurableStore(hostStore2),
                    keyManagementService = hostKms2,
                    inviteService = LavaInviteService(),
                    identityStore = hostIdStore2,
                    revocationList = hostRev2,
                )
            val hostPolicy2 = RoomAdmissionPolicy.create(hostAccess2, hostRev2, hostKeyStore, hostCache2)
            val hostAdmission2 =
                hostPolicy2.createHostAdmission(NetworkRoomManager.rootChannelId(rootId))

            try {
                assertEquals(persistedCutoff, hostRev2.notBefore(GrantSubject.Persona(bobDevice1.id)))

                val d1 =
                    hostAdmission2.policy.decide(
                        admissionRequest(
                            key = bobDevice1.key.id,
                            displayName = "Bob 1",
                            persona = bobDevice1.id,
                        ),
                    )
                val d2 =
                    hostAdmission2.policy.decide(
                        admissionRequest(
                            key = bobDevice2.key.id,
                            displayName = "Bob 2",
                            persona = bobDevice2.id,
                        ),
                    )
                assertIs<AdmissionDecision.Reject>(d1)
                assertIs<AdmissionDecision.Reject>(d2)
            } finally {
                hostAccess2.close()
                hostIdStore2.close()
                hostDatabase2.close()
            }
        } finally {
            bobMgr1.closeSuspending()
            bobMgr2.closeSuspending()
            tempDb.cleanup()
        }
    }
}
