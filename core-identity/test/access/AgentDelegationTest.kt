package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DelegatedScope
import us.tractat.kuilt.identity.DelegationAnswer
import us.tractat.kuilt.identity.DelegationApprover
import us.tractat.kuilt.identity.DelegationOutcome
import us.tractat.kuilt.identity.DelegationRequest
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RequestOrigin
import us.tractat.kuilt.identity.StoredPersona
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.AccessRole

private data class DelegationTestActor(
    val personaStore: PersonaStore,
    val persona: StoredPersona,
    val graph: PersonaGraph,
    val inception: Inception,
    val sealPrivateKey: SealPrivateKey,
    val announcement: DeviceSealAnnouncement,
    val contactCard: ContactCard,
) {
    val personaId: PersonaId
        get() = persona.id

    val personaIdString: String
        get() = persona.id.value

    val deviceDidKey: String
        get() = announcement.payload.deviceDidKey
}

private suspend fun createDelegationActor(seed: Int, name: String): DelegationTestActor {
    val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
    val persona = personaStore.mint(random = Random(seed))
    val graph = checkNotNull(personaStore.graph(persona.id))
    val inception = graph.statements.filterIsInstance<Inception>().first()
    val sealPrivateKey = SealPrivateKey.generate()
    val announcement =
        DeviceSealAnnouncement.create(
            deviceKey = persona.key,
            personaId = persona.id,
            sealPublicKey = sealPrivateKey.publicKey,
            friendlyName = "$name's Device",
        )
    val card =
        ContactCard.of(
            personaId = persona.id,
            inception = inception,
            displayName = name,
            activeDeviceSealAnnouncements = listOf(announcement),
        )
    return DelegationTestActor(
        personaStore = personaStore,
        persona = persona,
        graph = graph,
        inception = inception,
        sealPrivateKey = sealPrivateKey,
        announcement = announcement,
        contactCard = card,
    )
}

private suspend fun signDelegationRecord(
    issuer: DelegationTestActor,
    agent: DelegationTestActor,
    rootId: RootId,
    level: DelegatedScopeLevel,
    notAfterMillis: Long,
): AgentDelegationRecord {
    val scopes = LavaDelegatedScopes.scopesFor(rootId, level)
    val request =
        DelegationRequest(
            person = issuer.personaId,
            agent = agent.personaId,
            scopes = scopes,
            notAfter = notAfterMillis,
            origin =
                object : RequestOrigin {
                    override val description: String = "Test"
                },
        )
    val outcome =
        issuer.personaStore.delegate(
            by = issuer.persona.key,
            request = request,
            approver = DelegationApprover { req -> DelegationAnswer(req.scopes, req.notAfter) },
        )
    val delegation = (outcome as DelegationOutcome.Delegated).delegation
    return AgentDelegationRecord(
        delegationId = delegation.id.toHexString(),
        issuerPersonaId = issuer.personaIdString,
        agentPersonaId = agent.personaIdString,
        delegationWireHex = delegation.wire.toHexString(),
        issuerStatementsWireHex = issuer.graph.statements.map { it.wire.toHexString() },
        agentStatementsWireHex = agent.graph.statements.map { it.wire.toHexString() },
        issuedAtMillis = delegation.issuedAt,
        notAfterMillis = delegation.notAfter,
        scopeLevel = level,
    )
}

val AgentDelegationTest by testSuite {

    testSuite("LavaDelegatedScopes and AccessRole ceiling") {
        test("formats read and edit scopes scoped to RootId and enforces EDIT includes READ.") {
            val rootA = RootId("root-a")
            val rootB = RootId("root-b")

            val readA = LavaDelegatedScopes.readScope(rootA)
            val editA = LavaDelegatedScopes.editScope(rootA)
            assertEquals("lava:root:root-a:read", readA.value)
            assertEquals("lava:root:root-a:edit", editA.value)

            assertEquals(
                DelegatedScopeLevel.READ,
                LavaDelegatedScopes.parseLevel(rootA, setOf(readA)),
            )
            assertEquals(
                DelegatedScopeLevel.EDIT,
                LavaDelegatedScopes.parseLevel(rootA, setOf(readA, editA)),
            )
            // EDIT without READ is rejected
            assertNull(LavaDelegatedScopes.parseLevel(rootA, setOf(editA)))
            // Wrong root scopes return null
            assertNull(
                LavaDelegatedScopes.parseLevel(rootB, setOf(readA, editA)),
            )
            assertNull(
                LavaDelegatedScopes.parseLevel(rootA, setOf(DelegatedScope("other:scope"))),
            )
        }

        test("enforces AccessRole ceiling: Viewer can only delegate READ while Editor and Owner can delegate EDIT.") {
            assertEquals(
                DelegatedScopeLevel.EDIT,
                LavaDelegatedScopes.maxLevelForRole(AccessRole.Owner),
            )
            assertEquals(
                DelegatedScopeLevel.EDIT,
                LavaDelegatedScopes.maxLevelForRole(AccessRole.Editor),
            )
            assertEquals(
                DelegatedScopeLevel.READ,
                LavaDelegatedScopes.maxLevelForRole(AccessRole.Viewer),
            )

            assertTrue(LavaDelegatedScopes.roleAllows(AccessRole.Owner, DelegatedScopeLevel.EDIT))
            assertTrue(LavaDelegatedScopes.roleAllows(AccessRole.Editor, DelegatedScopeLevel.EDIT))
            assertTrue(LavaDelegatedScopes.roleAllows(AccessRole.Viewer, DelegatedScopeLevel.READ))
            assertFalse(LavaDelegatedScopes.roleAllows(AccessRole.Viewer, DelegatedScopeLevel.EDIT))
        }
    }

    testSuite("RootAccessPolicy agent delegations and key sealing") {
        test("seals EncryptedKeyBox for active delegated agent and allows unsealing.") {
            val owner = createDelegationActor(101, "Owner")
            val agent = createDelegationActor(102, "Agent")
            val rootId = RootId("root-del-1")
            val policy =
                RootAccessPolicy.create(
                    replicaId = ReplicaId("peer-owner"),
                    rootId = rootId,
                    ownerId = owner.personaId,
                )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val record =
                signDelegationRecord(
                    issuer = owner,
                    agent = agent,
                    rootId = rootId,
                    level = DelegatedScopeLevel.READ,
                    notAfterMillis = now + 86_400_000L,
                )

            val boxes =
                policy.addAgentDelegation(
                    record = record,
                    rootContentKey = contentKey,
                    announcements = listOf(agent.announcement),
                    agentGraph = agent.graph,
                )

            assertEquals(1, boxes.size)
            assertTrue(policy.isActiveDelegatedAgent(agent.personaIdString))
            val agentBox = policy.getKeyBox(agent.deviceDidKey)
            assertNotNull(agentBox)
            val decrypted = policy.decryptKeyBox(agentBox, agent.sealPrivateKey)
            assertNotNull(decrypted)
            assertTrue(decrypted.contentEquals(contentKey))
        }

        test("verifyCommitAuthorized distinguishes :read vs :edit, expiry, viewer issuer, and revocations.") {
            val owner = createDelegationActor(103, "Owner")
            val viewer = createDelegationActor(104, "Viewer")
            val readAgent = createDelegationActor(105, "ReadAgent")
            val editAgent = createDelegationActor(106, "EditAgent")
            val viewerEditAgent = createDelegationActor(107, "ViewerEditAgent")
            val rootId = RootId("root-del-auth")
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val policy =
                RootAccessPolicy.create(
                    replicaId = ReplicaId("peer-owner"),
                    rootId = rootId,
                    ownerId = owner.personaId,
                )
            policy.addMember(
                replicaId = ReplicaId("peer-owner"),
                contactCard = viewer.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val readRecord =
                signDelegationRecord(
                    issuer = owner,
                    agent = readAgent,
                    rootId = rootId,
                    level = DelegatedScopeLevel.READ,
                    notAfterMillis = now + 86_400_000L,
                )
            val editRecord =
                signDelegationRecord(
                    issuer = owner,
                    agent = editAgent,
                    rootId = rootId,
                    level = DelegatedScopeLevel.EDIT,
                    notAfterMillis = now + 86_400_000L,
                )
            val viewerEditRecord =
                signDelegationRecord(
                    issuer = viewer,
                    agent = viewerEditAgent,
                    rootId = rootId,
                    level = DelegatedScopeLevel.EDIT,
                    notAfterMillis = now + 86_400_000L,
                )

            policy.addAgentDelegation(readRecord, contentKey)
            policy.addAgentDelegation(editRecord, contentKey)
            policy.addAgentDelegation(viewerEditRecord, contentKey)

            // :read agent cannot write
            val readRes = policy.verifyCommitAuthorized(readAgent.personaIdString, now)
            assertTrue(readRes is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.ViewerCannotWrite, readRes.reason)
            assertFalse(policy.canWrite(readAgent.personaIdString, now))

            // :edit agent from Owner can write
            assertTrue(
                policy.verifyCommitAuthorized(editAgent.personaIdString, now) is
                    CommitAuthorizationResult.Authorized,
            )
            assertTrue(policy.canWrite(editAgent.personaIdString, now))

            // Expired :edit agent cannot write
            val expiredRes =
                policy.verifyCommitAuthorized(
                    editAgent.personaIdString,
                    editRecord.notAfterMillis + 1L,
                )
            assertTrue(expiredRes is CommitAuthorizationResult.Rejected)
            assertFalse(policy.canWrite(editAgent.personaIdString, editRecord.notAfterMillis + 1L))

            // Agent delegated by Viewer cannot write even if record claims EDIT
            val viewerAgentRes =
                policy.verifyCommitAuthorized(viewerEditAgent.personaIdString, now)
            assertTrue(viewerAgentRes is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.ViewerCannotWrite, viewerAgentRes.reason)
        }

        test("revoking delegating human member cascades immediately to their delegated agent.") {
            val owner = createDelegationActor(108, "Owner")
            val editor = createDelegationActor(109, "Editor")
            val editorAgent = createDelegationActor(110, "EditorAgent")
            val rootId = RootId("root-del-cascade")
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val policy =
                RootAccessPolicy.create(
                    replicaId = ReplicaId("peer-owner"),
                    rootId = rootId,
                    ownerId = owner.personaId,
                )
            policy.publishDeviceSealAnnouncement(owner.announcement, owner.graph)
            policy.sealMissingKeyBoxesForActiveDevices(
                rootContentKey = contentKey,
                personaGraphs = mapOf(owner.personaIdString to owner.graph),
            )
            policy.addMember(
                replicaId = ReplicaId("peer-owner"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val agentRecord =
                signDelegationRecord(
                    issuer = editor,
                    agent = editorAgent,
                    rootId = rootId,
                    level = DelegatedScopeLevel.EDIT,
                    notAfterMillis = now + 86_400_000L,
                )
            policy.addAgentDelegation(
                record = agentRecord,
                rootContentKey = contentKey,
                announcements = listOf(editorAgent.announcement),
                agentGraph = editorAgent.graph,
            )
            assertTrue(policy.canWrite(editorAgent.personaIdString, now))
            assertNotNull(policy.getKeyBox(editorAgent.deviceDidKey))

            // Revoke the delegating human editor with epoch ratchet
            val newKey = RootAccessPolicy.generateRootContentKey()
            val ratchet =
                policy.revokeMemberWithRatchet(
                    replicaId = ReplicaId("peer-owner"),
                    memberPersonaId = editor.personaIdString,
                    newRootContentKey = newKey,
                    personaGraphs = mapOf(owner.personaIdString to owner.graph),
                )

            assertEquals(2L, ratchet.newEpoch)
            assertFalse(policy.isActiveDelegatedAgent(editorAgent.personaIdString))
            assertNull(policy.getKeyBox(editorAgent.deviceDidKey))
            assertFalse(policy.deviceSealAnnouncements.containsKey(editorAgent.deviceDidKey))
            assertNotNull(policy.getKeyBox(owner.deviceDidKey))

            val authAfter = policy.verifyCommitAuthorized(editorAgent.personaIdString, now)
            assertTrue(authAfter is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.Revoked, authAfter.reason)
        }

        test("revokeAgentWithRatchet advances epoch and excludes revoked agent key box while preserving other members and agents.") {
            val owner = createDelegationActor(111, "Owner")
            val agentA = createDelegationActor(112, "AgentA")
            val agentB = createDelegationActor(113, "AgentB")
            val rootId = RootId("root-del-ratchet")
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val policy =
                RootAccessPolicy.create(
                    replicaId = ReplicaId("peer-owner"),
                    rootId = rootId,
                    ownerId = owner.personaId,
                )
            policy.publishDeviceSealAnnouncement(owner.announcement, owner.graph)
            policy.sealMissingKeyBoxesForActiveDevices(
                rootContentKey = contentKey,
                personaGraphs = mapOf(owner.personaIdString to owner.graph),
            )

            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val recA =
                signDelegationRecord(owner, agentA, rootId, DelegatedScopeLevel.EDIT, now + 86_400_000L)
            val recB =
                signDelegationRecord(owner, agentB, rootId, DelegatedScopeLevel.READ, now + 86_400_000L)
            policy.addAgentDelegation(recA, contentKey, listOf(agentA.announcement), agentA.graph)
            policy.addAgentDelegation(recB, contentKey, listOf(agentB.announcement), agentB.graph)

            val newKey = RootAccessPolicy.generateRootContentKey()
            val ratchet =
                policy.revokeAgentWithRatchet(
                    agentPersonaId = agentA.personaIdString,
                    newRootContentKey = newKey,
                    personaGraphs =
                        mapOf(
                            owner.personaIdString to owner.graph,
                            agentB.personaIdString to agentB.graph,
                        ),
                )

            assertEquals(2L, ratchet.newEpoch)
            assertFalse(policy.isActiveDelegatedAgent(agentA.personaIdString))
            assertTrue(policy.isActiveDelegatedAgent(agentB.personaIdString))
            assertNull(policy.getKeyBox(agentA.deviceDidKey))
            assertFalse(policy.deviceSealAnnouncements.containsKey(agentA.deviceDidKey))

            val agentBBox = policy.getKeyBox(agentB.deviceDidKey)
            assertNotNull(agentBBox)
            assertEquals(2L, agentBBox.epoch)
            val unsealedByB = policy.decryptKeyBox(agentBBox, agentB.sealPrivateKey)
            assertNotNull(unsealedByB)
            assertTrue(unsealedByB.contentEquals(newKey))
        }

        test("serializes, deserializes, and merges delegations with revocation winning deterministically.") {
            val owner = createDelegationActor(114, "Owner")
            val agent = createDelegationActor(115, "Agent")
            val rootId = RootId("root-del-merge")
            val contentKey = RootAccessPolicy.generateRootContentKey()
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()

            val policyA =
                RootAccessPolicy.create(
                    replicaId = ReplicaId("peer-a"),
                    rootId = rootId,
                    ownerId = owner.personaId,
                )
            val rec =
                signDelegationRecord(owner, agent, rootId, DelegatedScopeLevel.EDIT, now + 86_400_000L)
            policyA.addAgentDelegation(rec, contentKey, listOf(agent.announcement), agent.graph)

            val restored = RootAccessPolicy.deserialize(RootAccessPolicy.serialize(policyA))
            assertEquals(policyA.delegations, restored.delegations)
            assertEquals(policyA.publishedRevocations, restored.publishedRevocations)

            // Peer A revokes agent, Peer B still has non-revoked copy
            policyA.revokeAgentWithRatchet(
                agentPersonaId = agent.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            restored.merge(
                remoteMembers = policyA.members,
                remoteEpoch = policyA.activeEpoch,
                remoteKeyDistribution = policyA.getKeyDistribution(),
                remoteDeviceSealAnnouncements = policyA.deviceSealAnnouncements,
                remoteDelegations = policyA.delegations,
                remotePublishedRevocations = policyA.publishedRevocations,
            )

            assertFalse(restored.isActiveDelegatedAgent(agent.personaIdString))
            assertNull(restored.getKeyBox(agent.deviceDidKey))
            assertEquals(2L, restored.activeEpoch)
        }

        test("resolveVerifiedDelegation distinguishes active delegated agents from direct members, forged wires, and revoked/expired delegations.") {
            val owner = createDelegationActor(116, "Owner")
            val viewer = createDelegationActor(117, "Viewer")
            val agent = createDelegationActor(118, "Agent")
            val forgedAgent = createDelegationActor(119, "ForgedAgent")
            val rootId = RootId("root-del-attrib")
            val contentKey = RootAccessPolicy.generateRootContentKey()
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()

            val policy =
                RootAccessPolicy.create(
                    replicaId = ReplicaId("peer-owner"),
                    rootId = rootId,
                    ownerId = owner.personaId,
                )
            policy.addMember(ReplicaId("peer-owner"), viewer.contactCard, AccessRole.Viewer, contentKey)

            val validRec =
                signDelegationRecord(owner, agent, rootId, DelegatedScopeLevel.EDIT, now + 86_400_000L)
            val forgedBase =
                signDelegationRecord(owner, forgedAgent, rootId, DelegatedScopeLevel.EDIT, now + 86_400_000L)
            val forgedWire = forgedBase.delegationWireHex.hexToByteArray().apply {
                this[size - 1] = (this[size - 1].toInt() xor 0xFF).toByte()
            }
            val forgedRec = forgedBase.copy(delegationWireHex = forgedWire.toHexString())

            policy.addAgentDelegation(validRec, contentKey)
            policy.addAgentDelegation(forgedRec, contentKey)

            // Direct human member returns null
            assertNull(policy.resolveVerifiedDelegation(owner.personaIdString, nowMillis = now))
            assertNull(policy.resolveVerifiedDelegation(viewer.personaIdString, nowMillis = now))

            // Valid delegated agent resolves issuer
            val attr = policy.resolveVerifiedDelegation(agent.personaIdString, DelegatedScopeLevel.EDIT, now)
            assertNotNull(attr)
            assertEquals(owner.personaIdString, attr.issuerPersonaId)
            assertEquals(agent.personaIdString, attr.agentPersonaId)
            assertEquals(DelegatedScopeLevel.EDIT, attr.scopeLevel)

            // Expired delegation returns null
            assertNull(
                policy.resolveVerifiedDelegation(
                    agent.personaIdString,
                    DelegatedScopeLevel.READ,
                    validRec.notAfterMillis + 1L,
                ),
            )

            // Tampered signature still passes structural decode until cryptographic verify; AccessPolicyStore rejects forged wire
            val store = InMemoryDurableStore()
            val ownerIdentityStore =
                io.github.ptitjes.lava.core.identity.LavaIdentityStore(store, kotlinx.coroutines.Dispatchers.Default)
            ownerIdentityStore.getOrCreateIdentity()
            val accessStore =
                LavaAccessPolicyStore(
                    store = store,
                    keyManagementService = LavaKeyManagementService(store, ownerIdentityStore),
                    inviteService = LavaInviteService(),
                    identityStore = ownerIdentityStore,
                )
            accessStore.setAccessPolicy(rootId, policy)
            assertNotNull(accessStore.resolveVerifiedDelegation(rootId, agent.personaIdString, DelegatedScopeLevel.EDIT))
            assertNull(accessStore.resolveVerifiedDelegation(rootId, forgedAgent.personaIdString, DelegatedScopeLevel.READ))
            accessStore.close()
            ownerIdentityStore.close()
        }
    }
}
