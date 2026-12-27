package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.LavaContactStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantPresenter
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.PublishedRevocations
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.store.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.AccessRole

val AccessPolicyStoreTest by testSuite {
    testSuite("Access policy persistence, mutations, and events") {
        test("persists policy, seals offline from ContactStore, revokes via RevocationList, and emits events") {
            val ownerStore = InMemoryDurableStore()
            val ownerIdentityStore = LavaIdentityStore(ownerStore, Dispatchers.Default)
            val ownerIdentity = ownerIdentityStore.getOrCreateIdentity()
            val ownerContactStore = LavaContactStore(ownerStore, ownerIdentityStore, Dispatchers.Default)

            // Collaborator Bob mints a Persona and shares his ContactCard
            val bobStore = InMemoryDurableStore()
            val bobIdentityStore = LavaIdentityStore(bobStore, Dispatchers.Default)
            val bobIdentity = bobIdentityStore.getOrCreateIdentity()
            val bobPersona = checkNotNull(bobIdentityStore.getActivePersona())
            val bobBundle = checkNotNull(bobIdentityStore.getInceptionBundle())
            val bobAnnouncement = checkNotNull(bobIdentityStore.getDeviceSealAnnouncement())
            val bobCard =
                ContactCard.of(
                    personaId = bobPersona.id,
                    inception = bobBundle.toInception(),
                    displayName = "Bob",
                    activeDeviceSealAnnouncements = listOf(bobAnnouncement),
                )

            // Owner imports Bob's ContactCard offline
            ownerContactStore.addContact(bobCard)

            val revocationList = RevocationList.inMemory()
            val kms = LavaKeyManagementService(ownerStore, ownerIdentityStore, Dispatchers.Default)
            val invite = LavaInviteService()
            val accessPolicyStore = LavaAccessPolicyStore(
                store = ownerStore,
                keyManagementService = kms,
                inviteService = invite,
                identityStore = ownerIdentityStore,
                contactStore = ownerContactStore,
                revocationList = revocationList,
                peerId = ReplicaId("peer-owner"),
                dispatcher = Dispatchers.Default,
            )

            val rootId = RootId("root-policy-store-test")
            val events = mutableListOf<AccessPolicyEvent>()
            val job = CoroutineScope(Dispatchers.Default).launch {
                accessPolicyStore.accessPolicyEvents.collect { events.add(it) }
            }

            // Grant owner access and editor access to Bob
            accessPolicyStore.grantAccess(rootId, ownerIdentity.userId, AccessRole.Owner)
            accessPolicyStore.grantAccess(rootId, bobIdentity.userId, AccessRole.Editor)

            val policy = accessPolicyStore.getAccessPolicy(rootId)
            assertNotNull(policy)
            assertEquals(1L, policy.activeEpoch)
            assertEquals(2, policy.members.entries.size)
            assertEquals(ownerIdentity.userId, policy.ownerId)
            val bobKeyBox = policy.getKeyBox(bobAnnouncement.payload.deviceDidKey)
            assertNotNull(bobKeyBox, "Adding Bob from ContactStore must immediately seal an EncryptedKeyBox offline")

            val unsealedByBob = kms.unsealKeyBox(
                rootId = rootId,
                keyBox = bobKeyBox,
                recipientPrivateKey = bobIdentityStore.getDeviceSealPrivateKey().encodePkcs8(),
            )
            assertNotNull(unsealedByBob)

            // Revoke editor access
            val ratchet = accessPolicyStore.revokeAccess(rootId, bobIdentity.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertNotNull(revocationList.notBefore(GrantSubject.Persona(bobPersona.id)))

            val postRevokePolicy = accessPolicyStore.getAccessPolicy(rootId)
            assertNotNull(postRevokePolicy)
            assertEquals(2L, postRevokePolicy.activeEpoch)

            // Verify raw byte storage without CBOR double-encoding
            val rawBytes = ownerStore.read(DurableStoreKeys.rootPolicy(rootId))
            assertNotNull(rawBytes)
            assertTrue(rawBytes.contentEquals(RootAccessPolicy.serialize(postRevokePolicy)))
            val deserialized = RootAccessPolicy.deserialize(rawBytes)
            assertEquals(2L, deserialized.activeEpoch)

            job.cancel()
            assertTrue(events.any { it is AccessPolicyEvent.PolicyMutated })
            assertTrue(events.any { it is AccessPolicyEvent.EpochRotated })

            ownerContactStore.close()
            ownerIdentityStore.close()
            bobIdentityStore.close()
            accessPolicyStore.close()
        }

        test("issues and revokes root-scoped agent delegations, enforces Viewer ceiling, publishes revocations, and merges remotely") {
            val ownerStore = InMemoryDurableStore()
            val ownerIdentityStore = LavaIdentityStore(ownerStore, Dispatchers.Default)
            val ownerIdentity = ownerIdentityStore.getOrCreateIdentity()
            val ownerContactStore = LavaContactStore(ownerStore, ownerIdentityStore, Dispatchers.Default)

            val viewerStore = InMemoryDurableStore()
            val viewerIdentityStore = LavaIdentityStore(viewerStore, Dispatchers.Default)
            val viewerIdentity = viewerIdentityStore.getOrCreateIdentity()
            val viewerPersona = checkNotNull(viewerIdentityStore.getActivePersona())
            val viewerBundle = checkNotNull(viewerIdentityStore.getInceptionBundle())
            val viewerAnnouncement = checkNotNull(viewerIdentityStore.getDeviceSealAnnouncement())
            val viewerCard =
                ContactCard.of(
                    personaId = viewerPersona.id,
                    inception = viewerBundle.toInception(),
                    displayName = "Viewer",
                    activeDeviceSealAnnouncements = listOf(viewerAnnouncement),
                )

            val agentStore = InMemoryDurableStore()
            val agentIdentityStore = LavaIdentityStore(agentStore, Dispatchers.Default)
            val agentIdentity = agentIdentityStore.getOrCreateIdentity()
            val agentPersona = checkNotNull(agentIdentityStore.getActivePersona())
            val agentBundle = checkNotNull(agentIdentityStore.getInceptionBundle())
            val agentAnnouncement = checkNotNull(agentIdentityStore.getDeviceSealAnnouncement())
            val agentCard =
                ContactCard.of(
                    personaId = agentPersona.id,
                    inception = agentBundle.toInception(),
                    displayName = "Assistant",
                    activeDeviceSealAnnouncements = listOf(agentAnnouncement),
                )

            ownerContactStore.addContact(viewerCard)
            ownerContactStore.addContact(agentCard)

            val ownerRevList = RevocationList.inMemory()
            val ownerKms = LavaKeyManagementService(ownerStore, ownerIdentityStore, Dispatchers.Default)
            val ownerAccess =
                LavaAccessPolicyStore(
                    store = ownerStore,
                    keyManagementService = ownerKms,
                    inviteService = LavaInviteService(),
                    identityStore = ownerIdentityStore,
                    contactStore = ownerContactStore,
                    revocationList = ownerRevList,
                    peerId = ReplicaId("peer-owner"),
                    dispatcher = Dispatchers.Default,
                )

            val viewerContactStore = LavaContactStore(viewerStore, viewerIdentityStore, Dispatchers.Default)
            viewerContactStore.addContact(agentCard)
            val viewerRevList = RevocationList.inMemory()
            val viewerKms = LavaKeyManagementService(viewerStore, viewerIdentityStore, Dispatchers.Default)
            val viewerAccess =
                LavaAccessPolicyStore(
                    store = viewerStore,
                    keyManagementService = viewerKms,
                    inviteService = LavaInviteService(),
                    identityStore = viewerIdentityStore,
                    contactStore = viewerContactStore,
                    revocationList = viewerRevList,
                    peerId = ReplicaId("peer-viewer"),
                    dispatcher = Dispatchers.Default,
                )

            val rootId = RootId("root-agent-store")
            ownerAccess.grantAccess(rootId, ownerIdentity.userId, AccessRole.Owner)
            ownerAccess.grantAccess(rootId, viewerIdentity.userId, AccessRole.Viewer)

            // Sync policy to viewer so viewer has Viewer role locally
            val initialBytes = RootAccessPolicy.serialize(checkNotNull(ownerAccess.getAccessPolicy(rootId)))
            assertTrue(viewerAccess.mergeRemotePolicy(rootId, initialBytes))

            // Viewer cannot issue EDIT delegation
            assertFailsWith<IllegalArgumentException> {
                viewerAccess.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = agentIdentity.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                )
            }

            // Owner issues EDIT delegation with 24h preset and seals EncryptedKeyBox offline
            val issued =
                ownerAccess.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = agentIdentity.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                    lifetimeMillis = 24L * 60 * 60 * 1000,
                )
            assertEquals(DelegatedScopeLevel.EDIT, issued.scopeLevel)
            assertFalse(issued.isRevoked)

            val policyAfterIssue = checkNotNull(ownerAccess.getAccessPolicy(rootId))
            val agentBox = policyAfterIssue.getKeyBox(agentAnnouncement.payload.deviceDidKey)
            assertNotNull(agentBox)
            val unsealed =
                ownerKms.unsealKeyBox(
                    rootId = rootId,
                    keyBox = agentBox,
                    recipientPrivateKey = agentIdentityStore.getDeviceSealPrivateKey().encodePkcs8(),
                )
            assertNotNull(unsealed)
            assertTrue(ownerAccess.canWrite(rootId, agentIdentity.userId))
            assertEquals(1, ownerAccess.observePolicy(rootId).value.delegations.size)

            // Owner revokes agent delegation -> PublishedRevocations + RevocationList + Epoch 2 ratchet
            val ratchet = ownerAccess.revokeAgentDelegation(rootId, agentIdentity.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertNotNull(ownerRevList.notBefore(GrantSubject.Persona(agentPersona.id)))

            val policyAfterRevoke = checkNotNull(ownerAccess.getAccessPolicy(rootId))
            assertNull(policyAfterRevoke.getKeyBox(agentAnnouncement.payload.deviceDidKey))
            assertFalse(ownerAccess.canWrite(rootId, agentIdentity.userId))

            val pubHex = policyAfterRevoke.publishedRevocations[ownerIdentity.userId]
            assertNotNull(pubHex)
            val pub = PublishedRevocations.decode(pubHex.hexToByteArray())
            assertNotNull(pub)
            assertTrue(pub.cutoffs.containsKey(agentPersona.id))

            // Remote merge onto viewer's store updates PersonaCache + RevocationList + epoch
            assertTrue(
                viewerAccess.mergeRemotePolicy(rootId, RootAccessPolicy.serialize(policyAfterRevoke)),
            )
            assertNotNull(viewerRevList.notBefore(GrantSubject.Persona(agentPersona.id)))
            assertFalse(viewerAccess.canWrite(rootId, agentIdentity.userId))
            assertEquals(2L, viewerAccess.getAccessPolicy(rootId)?.activeEpoch)

            // Long-lived delegations (>7d and Grant.NO_EXPIRY) are accepted, publish initial PublishedRevocations, and resolve attribution
            val longLived30d =
                ownerAccess.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = agentIdentity.userId,
                    scopeLevel = DelegatedScopeLevel.READ,
                    lifetimeMillis = 30L * 24L * 60L * 60L * 1000L,
                )
            assertTrue(longLived30d.isLongLived)
            assertFalse(longLived30d.isRevoked)

            val longLivedNoExpiry =
                ownerAccess.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = agentIdentity.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                    lifetimeMillis = Grant.NO_EXPIRY,
                )
            assertTrue(longLivedNoExpiry.isLongLived)
            assertEquals(Grant.NO_EXPIRY, longLivedNoExpiry.notAfterMillis)

            val policyWithLongLived = checkNotNull(ownerAccess.getAccessPolicy(rootId))
            assertNotNull(policyWithLongLived.publishedRevocations[ownerIdentity.userId])

            val verifiedAttribution =
                ownerAccess.resolveVerifiedDelegation(
                    rootId = rootId,
                    personaId = agentIdentity.userId,
                    requiredLevel = DelegatedScopeLevel.EDIT,
                )
            assertNotNull(verifiedAttribution)
            assertEquals(ownerIdentity.userId, verifiedAttribution.issuerPersonaId)
            assertEquals(agentIdentity.userId, verifiedAttribution.agentPersonaId)
            assertEquals(DelegatedScopeLevel.EDIT, verifiedAttribution.scopeLevel)

            // Direct human members do not resolve as delegated acting-for agents
            assertNull(ownerAccess.resolveVerifiedDelegation(rootId, ownerIdentity.userId))

            // Non-positive delegation lifetimes are rejected
            assertFailsWith<IllegalArgumentException> {
                ownerAccess.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = agentIdentity.userId,
                    scopeLevel = DelegatedScopeLevel.READ,
                    lifetimeMillis = 0L,
                )
            }

            ownerContactStore.close()
            ownerIdentityStore.close()
            ownerAccess.close()
            viewerContactStore.close()
            viewerIdentityStore.close()
            viewerAccess.close()
            agentIdentityStore.close()
        }

        @OptIn(IdentityInternalApi::class)
        test("rejects unheard long-lived delegation in resolveVerifiedDelegation and verifyCommitAuthorized until heard via proven carrier.") {
            val ownerStore = InMemoryDurableStore()
            val ownerIdentityStore = LavaIdentityStore(ownerStore, Dispatchers.Default)
            val ownerIdentity = ownerIdentityStore.getOrCreateIdentity()
            val ownerPersona = checkNotNull(ownerIdentityStore.getActivePersona())
            val ownerContactStore = LavaContactStore(ownerStore, ownerIdentityStore, Dispatchers.Default)

            val verifierStore = InMemoryDurableStore()
            val verifierIdentityStore = LavaIdentityStore(verifierStore, Dispatchers.Default)
            verifierIdentityStore.getOrCreateIdentity()
            val verifierContactStore =
                LavaContactStore(verifierStore, verifierIdentityStore, Dispatchers.Default)

            val agentStore = InMemoryDurableStore()
            val agentIdentityStore = LavaIdentityStore(agentStore, Dispatchers.Default)
            val agentIdentity = agentIdentityStore.getOrCreateIdentity()
            val agentPersona = checkNotNull(agentIdentityStore.getActivePersona())
            val agentBundle = checkNotNull(agentIdentityStore.getInceptionBundle())
            val agentAnnouncement = checkNotNull(agentIdentityStore.getDeviceSealAnnouncement())
            val agentCard =
                ContactCard.of(
                    personaId = agentPersona.id,
                    inception = agentBundle.toInception(),
                    displayName = "LongLivedBot",
                    activeDeviceSealAnnouncements = listOf(agentAnnouncement),
                )
            ownerContactStore.addContact(agentCard)

            val ownerAccess =
                LavaAccessPolicyStore(
                    store = ownerStore,
                    keyManagementService =
                        LavaKeyManagementService(ownerStore, ownerIdentityStore, Dispatchers.Default),
                    inviteService = LavaInviteService(),
                    identityStore = ownerIdentityStore,
                    contactStore = ownerContactStore,
                    revocationList = RevocationList.inMemory(),
                    peerId = ReplicaId("peer-owner-unrev"),
                    dispatcher = Dispatchers.Default,
                )
            val verifierAccess =
                LavaAccessPolicyStore(
                    store = verifierStore,
                    keyManagementService =
                        LavaKeyManagementService(
                            verifierStore,
                            verifierIdentityStore,
                            Dispatchers.Default,
                        ),
                    inviteService = LavaInviteService(),
                    identityStore = verifierIdentityStore,
                    contactStore = verifierContactStore,
                    revocationList = RevocationList.inMemory(),
                    peerId = ReplicaId("peer-verifier-unrev"),
                    dispatcher = Dispatchers.Default,
                )

            try {
                val rootId = RootId("root-unrevocable-reject")
                ownerAccess.grantAccess(rootId, ownerIdentity.userId, AccessRole.Owner)
                ownerAccess.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = agentIdentity.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                    lifetimeMillis = 30L * 24L * 60L * 60L * 1000L,
                )

                // Merging policy alone only calls personaCache.hear(..., carrier = null), so isHeard remains false.
                val policyBytes = RootAccessPolicy.serialize(checkNotNull(ownerAccess.getAccessPolicy(rootId)))
                assertTrue(verifierAccess.mergeRemotePolicy(rootId, policyBytes))

                assertNull(
                    verifierAccess.resolveVerifiedDelegation(
                        rootId = rootId,
                        personaId = agentIdentity.userId,
                        requiredLevel = DelegatedScopeLevel.READ,
                    ),
                )
                val preHearAuth = verifierAccess.verifyCommitAuthorized(rootId, agentIdentity.userId)
                assertTrue(preHearAuth is CommitAuthorizationResult.Rejected)

                // Hearing the issuer's PublishedRevocations via a proven PersonaKey carrier marks isHeard = true.
                val policy = checkNotNull(ownerAccess.getAccessPolicy(rootId))
                val pubWire = checkNotNull(policy.publishedRevocations[ownerIdentity.userId]).hexToByteArray()
                val issuerStatements =
                    checkNotNull(ownerIdentityStore.getPersonaStore().graph(ownerPersona.id)).statements
                verifierIdentityStore
                    .getPersonaCache()
                    .merge(
                        persona = ownerPersona.id,
                        statements = issuerStatements,
                        presenterAdmitted = true,
                        now = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                    )
                verifierIdentityStore
                    .getPersonaCache()
                    .hear(
                        revocations = pubWire,
                        carrier = GrantPresenter.PersonaKey(ownerPersona.key.id, ownerPersona.id),
                        personStatements = issuerStatements,
                    )

                val verified =
                    verifierAccess.resolveVerifiedDelegation(
                        rootId = rootId,
                        personaId = agentIdentity.userId,
                        requiredLevel = DelegatedScopeLevel.EDIT,
                    )
                assertNotNull(verified)
                assertEquals(ownerIdentity.userId, verified.issuerPersonaId)
                assertEquals(
                    CommitAuthorizationResult.Authorized,
                    verifierAccess.verifyCommitAuthorized(rootId, agentIdentity.userId),
                )
            } finally {
                agentIdentityStore.close()
                verifierAccess.close()
                verifierContactStore.close()
                verifierIdentityStore.close()
                ownerAccess.close()
                ownerContactStore.close()
                ownerIdentityStore.close()
            }
        }
    }
}
