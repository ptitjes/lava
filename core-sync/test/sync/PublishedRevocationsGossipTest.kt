package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.access.CommitAuthorizationResult
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.access.LavaDelegatedScopes
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import io.github.ptitjes.lava.core.foundation.LavaCbor
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.Delegation
import us.tractat.kuilt.identity.DelegationTrust
import us.tractat.kuilt.identity.DelegationVerdict
import us.tractat.kuilt.identity.Grant
import us.tractat.kuilt.identity.GrantPresenter
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.session.admit.AdmissionDecision
import us.tractat.kuilt.session.admit.RejectCode
import us.tractat.kuilt.session.test.AdmissionTestApi
import us.tractat.kuilt.session.test.admissionRequest
import us.tractat.kuilt.session.test.fakeRoomPair
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(AdmissionTestApi::class, ExperimentalSerializationApi::class)
val PublishedRevocationsGossipTest by testSuite {

    val thirtyDaysMillis = 30L * 24L * 60L * 60L * 1000L

    fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    suspend fun verifyDelegationOnGraph(
        graph: io.github.ptitjes.lava.core.di.TestSyncGraph,
        record: io.github.ptitjes.lava.core.access.AgentDelegationRecord,
        agentGraph: io.github.ptitjes.lava.core.di.TestSyncGraph,
        rootId: RootId,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DelegationVerdict {
        val agentPersona = checkNotNull(agentGraph.identityStore.getActivePersona())
        val delegation = checkNotNull(Delegation.decode(record.delegationWireHex.hexToBytes()))
        val issuerStatements =
            record.issuerStatementsWireHex.mapNotNull {
                runCatching { PersonaStatement.decode(it.hexToBytes()) }.getOrNull()
            }
        val agentStatements =
            record.agentStatementsWireHex
                .mapNotNull { runCatching { PersonaStatement.decode(it.hexToBytes()) }.getOrNull() }
                .ifEmpty {
                    agentGraph.identityStore.exportLocalPersonaStatements().mapNotNull {
                        runCatching { PersonaStatement.decode(it) }.getOrNull()
                    }
                }
        val presenter =
            GrantPresenter.PersonaKey(
                key = agentPersona.key.id,
                persona = checkNotNull(PersonaId.parse(record.agentPersonaId)),
            )
        return DelegationTrust(graph.personaCache)
            .verify(
                delegation = delegation,
                presenter = presenter,
                personStatements = issuerStatements,
                agentStatements = agentStatements,
                scopes = setOf(LavaDelegatedScopes.readScope(rootId)),
                now = now,
            )
    }

    test(
        "long-lived (>7d and NO_EXPIRY) agent delegations transition from Unrevocable to Valid after Shared Root PublishedRevocations gossip and propagate revocations",
    ) {
        InMemoryMeshLoom.reset()
        val wsOwner =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-rev-owner",
                loom = InMemoryMeshLoom(PeerId("peer-rev-owner")),
            )
        val wsAlice =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-rev-alice",
                loom = InMemoryMeshLoom(PeerId("peer-rev-alice")),
            )
        val wsAgent30d =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-rev-agent-30d",
                loom = InMemoryMeshLoom(PeerId("peer-rev-agent-30d")),
            )
        val wsAgentUntilRevoked =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-rev-agent-forever",
                loom = InMemoryMeshLoom(PeerId("peer-rev-agent-forever")),
            )

        try {
            val identOwner = wsOwner.identityStore.getOrCreateIdentity()
            val identAlice = wsAlice.identityStore.getOrCreateIdentity()
            val identAgent30d = wsAgent30d.identityStore.getOrCreateIdentity()
            val identAgentForever = wsAgentUntilRevoked.identityStore.getOrCreateIdentity()

            val personaAgent30d = checkNotNull(wsAgent30d.identityStore.getActivePersona())
            val personaAgentForever =
                checkNotNull(wsAgentUntilRevoked.identityStore.getActivePersona())

            suspend fun contactCardFor(
                graph: io.github.ptitjes.lava.core.di.TestSyncGraph,
                name: String,
            ): ContactCard {
                val persona = checkNotNull(graph.identityStore.getActivePersona())
                val bundle = checkNotNull(graph.identityStore.getInceptionBundle())
                val announcement = checkNotNull(graph.identityStore.getDeviceSealAnnouncement())
                return ContactCard.of(
                    personaId = persona.id,
                    inception = bundle.toInception(),
                    displayName = name,
                    activeDeviceSealAnnouncements = listOf(announcement),
                )
            }
            wsOwner.contactStore.addContact(contactCardFor(wsAgent30d, "Agent30d"))
            wsOwner.contactStore.addContact(contactCardFor(wsAgentUntilRevoked, "AgentForever"))

            val rootId = RootId("root-long-lived-gossip")
            wsOwner.treeStore.createRoot("Long-Lived Gossip", rootId = rootId)
            wsOwner.accessPolicyStore.grantAccess(rootId, identOwner.userId, AccessRole.Owner)
            wsOwner.accessPolicyStore.grantAccess(rootId, identAlice.userId, AccessRole.Editor)

            val state30d =
                wsOwner.accessPolicyStore.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = identAgent30d.userId,
                    scopeLevel = DelegatedScopeLevel.READ,
                    lifetimeMillis = thirtyDaysMillis,
                )
            val stateForever =
                wsOwner.accessPolicyStore.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = identAgentForever.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                    lifetimeMillis = Grant.NO_EXPIRY,
                )

            // Before Alice hears Owner's PublishedRevocations via proven room carrier,
            // both >7d delegations MUST fail as Unrevocable on Alice's RoomAdmissionPolicy.
            val snapshotPolicy = checkNotNull(wsOwner.accessPolicyStore.getAccessPolicy(rootId))
            val record30d = snapshotPolicy.delegations.getValue(state30d.delegationId)
            val recordForever = snapshotPolicy.delegations.getValue(stateForever.delegationId)
            wsAlice.accessPolicyStore.setAccessPolicy(
                rootId,
                RootAccessPolicy.deserialize(RootAccessPolicy.serialize(snapshotPolicy)),
            )

            assertIs<DelegationVerdict.Unrevocable>(
                verifyDelegationOnGraph(wsAlice, record30d, wsAgent30d, rootId),
            )
            assertIs<DelegationVerdict.Unrevocable>(
                verifyDelegationOnGraph(wsAlice, recordForever, wsAgentUntilRevoked, rootId),
            )
            assertNull(
                wsAlice.accessPolicyStore.resolveVerifiedDelegation(rootId, identAgent30d.userId),
            )
            assertIs<CommitAuthorizationResult.Rejected>(
                wsAlice.accessPolicyStore.verifyCommitAuthorized(rootId, identAgentForever.userId),
            )

            val preGossipDecision30d =
                wsAlice.roomAdmissionPolicy
                    .createHostAdmission("lava:root:${rootId.value}")
                    .policy
                    .decide(
                        admissionRequest(
                            key = personaAgent30d.key.id,
                            displayName = "Agent30d",
                            persona = personaAgent30d.id,
                        ),
                    )
            assertIs<AdmissionDecision.Reject>(preGossipDecision30d)
            assertEquals("unauthorized", (preGossipDecision30d.code as RejectCode.Unknown).id)

            // Owner hosts Shared Root room and Alice joins -> Tag 0x03 gossips Owner's PublishedRevocations
            // with carrier = GrantPresenter.PersonaKey(ownerKey, ownerPersona).
            val inviteUri = wsOwner.syncCoordinator.hostSharedRoot(rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            wsAlice.syncCoordinator.joinSharedRoot(parsedInvite)

            withClue("Alice's PersonaCache hears Owner's PublishedRevocations over Shared Root room") {
                until(15.seconds) {
                    val v30d =
                        verifyDelegationOnGraph(wsAlice, record30d, wsAgent30d, rootId)
                    val vForever =
                        verifyDelegationOnGraph(
                            wsAlice,
                            recordForever,
                            wsAgentUntilRevoked,
                            rootId,
                        )
                    v30d is DelegationVerdict.Valid && vForever is DelegationVerdict.Valid
                }
            }

            // Even after Owner disconnects, Alice's RoomAdmissionPolicy admits both long-lived agents.
            wsOwner.syncCoordinator.disconnectSharedRootRoom(rootId)
            delay(150)

            val postGossip30d =
                wsAlice.roomAdmissionPolicy
                    .createHostAdmission("lava:root:${rootId.value}")
                    .policy
                    .decide(
                        admissionRequest(
                            key = personaAgent30d.key.id,
                            displayName = "Agent30d",
                            persona = personaAgent30d.id,
                        ),
                    )
            val postGossipForever =
                wsAlice.roomAdmissionPolicy
                    .createHostAdmission("lava:root:${rootId.value}")
                    .policy
                    .decide(
                        admissionRequest(
                            key = personaAgentForever.key.id,
                            displayName = "AgentForever",
                            persona = personaAgentForever.id,
                        ),
                    )
            assertIs<AdmissionDecision.Admit>(postGossip30d)
            assertIs<AdmissionDecision.Admit>(postGossipForever)
            assertNotNull(
                wsAlice.accessPolicyStore.resolveVerifiedDelegation(
                    rootId,
                    identAgentForever.userId,
                    DelegatedScopeLevel.EDIT,
                ),
            )
            assertEquals(
                CommitAuthorizationResult.Authorized,
                wsAlice.accessPolicyStore.verifyCommitAuthorized(rootId, identAgentForever.userId),
            )

            // Reconnect Owner, revoke AgentForever -> revocation gossips to Alice's PersonaCache
            // so even the pre-revocation delegation record verifies as Revoked on Alice.
            val reconnectInvite = wsOwner.syncCoordinator.hostSharedRoot(rootId)
            val parsedReconnect = requireNotNull(LavaRendezvous.parseRootInviteUri(reconnectInvite))
            wsAlice.syncCoordinator.joinSharedRoot(parsedReconnect)
            withClue("Owner and Alice reconnect on Shared Root room") {
                until(15.seconds) {
                    wsOwner.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                        wsAlice.syncCoordinator.syncState.value.connectedPeerCount >= 1
                }
            }

            val ratchet =
                wsOwner.accessPolicyStore.revokeAgentDelegation(rootId, identAgentForever.userId)
            assertNotNull(ratchet)

            withClue("Alice hears Owner's agent revocation over Tag 0x03") {
                until(15.seconds) {
                    verifyDelegationOnGraph(
                        wsAlice,
                        recordForever,
                        wsAgentUntilRevoked,
                        rootId,
                    ) is DelegationVerdict.Revoked
                }
            }

            val postRevokeDecision =
                wsAlice.roomAdmissionPolicy
                    .createHostAdmission("lava:root:${rootId.value}")
                    .policy
                    .decide(
                        admissionRequest(
                            key = personaAgentForever.key.id,
                            displayName = "AgentForever",
                            persona = personaAgentForever.id,
                        ),
                    )
            assertIs<AdmissionDecision.Reject>(postRevokeDecision)
            assertEquals("revoked", (postRevokeDecision.code as RejectCode.Unknown).id)
        } finally {
            wsAgentUntilRevoked.close()
            wsAgent30d.close()
            wsAlice.close()
            wsOwner.close()
        }
    }

    test(
        "PublishedRevocationsReplicator does not mark issuer heard when forwarded by a non-issuer peer",
    ) {
        val wsIssuer = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-nonissuer-i")
        val wsRelay = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-nonissuer-r")
        val wsVerifier =
            createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-nonissuer-v")
        val wsAgent = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-nonissuer-a")
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        try {
            val identIssuer = wsIssuer.identityStore.getOrCreateIdentity()
            val identRelay = wsRelay.identityStore.getOrCreateIdentity()
            val identAgent = wsAgent.identityStore.getOrCreateIdentity()

            val personaIssuer = checkNotNull(wsIssuer.identityStore.getActivePersona())
            val personaRelay = checkNotNull(wsRelay.identityStore.getActivePersona())
            val personaAgent = checkNotNull(wsAgent.identityStore.getActivePersona())
            val agentBundle = checkNotNull(wsAgent.identityStore.getInceptionBundle())
            val agentAnnouncement = checkNotNull(wsAgent.identityStore.getDeviceSealAnnouncement())
            wsIssuer.contactStore.addContact(
                ContactCard.of(
                    personaId = personaAgent.id,
                    inception = agentBundle.toInception(),
                    displayName = "Agent",
                    activeDeviceSealAnnouncements = listOf(agentAnnouncement),
                ),
            )

            val rootId = RootId("root-non-issuer-carrier")
            wsIssuer.accessPolicyStore.grantAccess(rootId, identIssuer.userId, AccessRole.Owner)
            val state30d =
                wsIssuer.accessPolicyStore.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = identAgent.userId,
                    scopeLevel = DelegatedScopeLevel.READ,
                    lifetimeMillis = thirtyDaysMillis,
                )
            val issuerPolicy = checkNotNull(wsIssuer.accessPolicyStore.getAccessPolicy(rootId))
            val record30d = issuerPolicy.delegations.getValue(state30d.delegationId)
            wsVerifier.accessPolicyStore.setAccessPolicy(
                rootId,
                RootAccessPolicy.deserialize(RootAccessPolicy.serialize(issuerPolicy)),
            )

            // Relay (a different persona) delivers Issuer's PublishedRevocations over Tag 0x03.
            val (roomRelay, roomVerifier) =
                fakeRoomPair(PeerId("peer-nonissuer-r"), PeerId("peer-nonissuer-v"))
            val seamRelay = roomRelay.channel("revocations")
            val seamVerifier = roomVerifier.channel("revocations")
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                roomRelay.incoming.collect { frame ->
                    roomRelay.channelOrNull("revocations")?.deliver(frame.sender, frame.payload)
                }
            }
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                roomVerifier.incoming.collect { frame ->
                    roomVerifier.channelOrNull("revocations")?.deliver(frame.sender, frame.payload)
                }
            }

            val relayMember =
                us.tractat.kuilt.session.Member(
                    id = PeerId("peer-nonissuer-r"),
                    key = personaRelay.key.id,
                    identity =
                        us.tractat.kuilt.session.MemberIdentity(
                            displayName = "Relay",
                            sessionId = "session-relay",
                        ),
                    persona = personaRelay.id,
                    liveness = us.tractat.kuilt.session.Liveness.Connected,
                )
            val verifierReplicator =
                PublishedRevocationsReplicator(
                    seam = seamVerifier,
                    rootId = rootId,
                    identityStore = wsVerifier.identityStore,
                    accessPolicyStore = wsVerifier.accessPolicyStore,
                    memberLookup = { sender -> if (sender == relayMember.id) relayMember else null },
                    scope = scope,
                )

            val published =
                wsIssuer.personaStore.publishRevocations(
                    person = personaIssuer.id,
                    by = personaIssuer.key,
                )
            val issuerStatements = wsIssuer.identityStore.exportLocalPersonaStatements()
            val msgBytes =
                LavaCbor.encodeToByteArray(
                    PublishedRevocationsMessage.serializer(),
                    PublishedRevocationsMessage(
                        revocationsWire = published.wire,
                        personStatements = issuerStatements,
                    ),
                )
            seamRelay.broadcast(msgBytes)
            withClue("Verifier pins and merges issuer graph via non-issuer relay") {
                until(5.seconds) {
                    wsVerifier.personaCache.graph(personaIssuer.id) != null
                }
            }

            // Carrier was Relay (not Issuer), so carrier == null was passed -> verdict remains Unrevocable!
            assertIs<DelegationVerdict.Unrevocable>(
                verifyDelegationOnGraph(wsVerifier, record30d, wsAgent, rootId),
            )
            verifierReplicator.close()
        } finally {
            scope.cancel()
            wsAgent.close()
            wsVerifier.close()
            wsRelay.close()
            wsIssuer.close()
        }
    }

    test("retries queued PublishedRevocations when room roster resolves an initially unknown sender.") {
        val wsIssuer = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-roster-i")
        val wsVerifier =
            createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-roster-v")
        val wsAgent = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-roster-a")
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        try {
            val identIssuer = wsIssuer.identityStore.getOrCreateIdentity()
            val identAgent = wsAgent.identityStore.getOrCreateIdentity()
            val personaIssuer = checkNotNull(wsIssuer.identityStore.getActivePersona())

            val rootId = RootId("root-roster-retry")
            wsIssuer.accessPolicyStore.grantAccess(rootId, identIssuer.userId, AccessRole.Owner)
            val state30d =
                wsIssuer.accessPolicyStore.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = identAgent.userId,
                    scopeLevel = DelegatedScopeLevel.READ,
                    lifetimeMillis = thirtyDaysMillis,
                )
            val issuerPolicy = checkNotNull(wsIssuer.accessPolicyStore.getAccessPolicy(rootId))
            val record30d = issuerPolicy.delegations.getValue(state30d.delegationId)
            wsVerifier.accessPolicyStore.setAccessPolicy(
                rootId,
                RootAccessPolicy.deserialize(RootAccessPolicy.serialize(issuerPolicy)),
            )

            val (roomIssuer, roomVerifier) =
                fakeRoomPair(PeerId("peer-roster-i"), PeerId("peer-roster-v"))
            val seamIssuer = roomIssuer.channel("revocations")
            val seamVerifier = roomVerifier.channel("revocations")
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                roomIssuer.incoming.collect { frame ->
                    roomIssuer.channelOrNull("revocations")?.deliver(frame.sender, frame.payload)
                }
            }
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                roomVerifier.incoming.collect { frame ->
                    roomVerifier.channelOrNull("revocations")?.deliver(frame.sender, frame.payload)
                }
            }

            // Roster initially empty -> memberLookup returns null when the message arrives.
            val rosterFlow = MutableStateFlow<Set<us.tractat.kuilt.session.Member>>(emptySet())
            val verifierReplicator =
                PublishedRevocationsReplicator(
                    seam = seamVerifier,
                    rootId = rootId,
                    identityStore = wsVerifier.identityStore,
                    accessPolicyStore = wsVerifier.accessPolicyStore,
                    memberLookup = { sender -> rosterFlow.value.firstOrNull { it.id == sender } },
                    scope = scope,
                    rosterFlow = rosterFlow,
                )

            val published =
                wsIssuer.personaStore.publishRevocations(
                    person = personaIssuer.id,
                    by = personaIssuer.key,
                )
            val issuerStatements = wsIssuer.identityStore.exportLocalPersonaStatements()
            val msgBytes =
                LavaCbor.encodeToByteArray(
                    PublishedRevocationsMessage.serializer(),
                    PublishedRevocationsMessage(
                        revocationsWire = published.wire,
                        personStatements = issuerStatements,
                    ),
                )
            seamIssuer.broadcast(msgBytes)
            withContext(Dispatchers.Default) { delay(100) }

            // Message queued, NOT processed before roster resolves sender.
            assertIs<DelegationVerdict.Unrevocable>(
                verifyDelegationOnGraph(wsVerifier, record30d, wsAgent, rootId),
            )
            assertNull(wsVerifier.personaCache.graph(personaIssuer.id))

            // Once roster resolves issuer, pending message drains with proven PersonaKey carrier.
            val issuerMember =
                us.tractat.kuilt.session.Member(
                    id = PeerId("peer-roster-i"),
                    key = personaIssuer.key.id,
                    identity =
                        us.tractat.kuilt.session.MemberIdentity(
                            displayName = "Issuer",
                            sessionId = "session-issuer",
                        ),
                    persona = personaIssuer.id,
                    liveness = us.tractat.kuilt.session.Liveness.Connected,
                )
            rosterFlow.value = setOf(issuerMember)

            withClue("Queued PublishedRevocations drains once rosterFlow emits sender Member") {
                until(5.seconds) {
                    verifyDelegationOnGraph(wsVerifier, record30d, wsAgent, rootId) is
                        DelegationVerdict.Valid
                }
            }

            verifierReplicator.close()
        } finally {
            scope.cancel()
            wsAgent.close()
            wsVerifier.close()
            wsIssuer.close()
        }
    }
}
