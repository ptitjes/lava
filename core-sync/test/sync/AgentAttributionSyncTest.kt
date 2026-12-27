package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.text.TextRope
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.session.Liveness
import us.tractat.kuilt.session.Member
import us.tractat.kuilt.session.MemberIdentity
import us.tractat.kuilt.session.test.fakeRoomPair
import us.tractat.kuilt.store.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor

val AgentAttributionSyncTest by testSuite {

    test(
        "attributes presence carets, peerMetrics, and signed CommitAttribution distinctly to delegated Agent Persona acting for human issuer",
    ) {
        InMemoryMeshLoom.reset()
        val wsOwner =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-attr-owner",
                loom = InMemoryMeshLoom(PeerId("peer-attr-owner")),
            )
        val wsAlice =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-attr-alice",
                loom = InMemoryMeshLoom(PeerId("peer-attr-alice")),
            )
        val wsAgent =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-attr-agent",
                loom = InMemoryMeshLoom(PeerId("peer-attr-agent")),
            )

        try {
            val identOwner = wsOwner.identityStore.getOrCreateIdentity()
            val identAlice = wsAlice.identityStore.getOrCreateIdentity()
            val identAgent = wsAgent.identityStore.getOrCreateIdentity()

            wsOwner.settingsStore.slice(UserProfileSettings.Key).update {
                it.copy(displayName = "Didier")
            }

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

            val ownerCard = contactCardFor(wsOwner, "Didier")
            val aliceCard = contactCardFor(wsAlice, "Alice")
            val agentCard = contactCardFor(wsAgent, "EditBot")

            // Add contacts on Owner & Alice so display names resolve deterministically
            wsOwner.contactStore.addContact(aliceCard)
            wsOwner.contactStore.addContact(agentCard)
            wsAlice.contactStore.addContact(ownerCard)
            wsAlice.contactStore.addContact(agentCard)
            wsAgent.contactStore.addContact(ownerCard)
            wsAgent.contactStore.addContact(aliceCard)

            val rootId = RootId("root-agent-attr")
            val docId = DocId("doc-agent-attr")

            wsOwner.treeStore.createRoot("Attributed Project", rootId = rootId)
            wsOwner.accessPolicyStore.grantAccess(rootId, identOwner.userId, AccessRole.Owner)
            wsOwner.accessPolicyStore.grantAccess(rootId, identAlice.userId, AccessRole.Editor)
            val delegationRecord =
                wsOwner.accessPolicyStore.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = identAgent.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                )
            wsOwner.treeStore.createDocRef(rootId, docId = docId, name = "Notes.md")

            val inviteUri = wsOwner.syncCoordinator.hostSharedRoot(rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            wsAlice.syncCoordinator.joinSharedRoot(parsedInvite)
            wsAgent.syncCoordinator.joinSharedRoot(parsedInvite)

            withClue("Alice and Agent see Notes.md and unseal key") {
                until(20.seconds) {
                    wsAlice.treeStore.observeTree(rootId).value.any { it.name == "Notes.md" } &&
                        wsAgent.treeStore.observeTree(rootId).value.any { it.name == "Notes.md" } &&
                        wsAgent.keyManagementService.getRootContentKey(rootId, 1L) != null
                }
            }

            val leaseOwner = wsOwner.documentStore.acquireLease(docId)
            val leaseAlice = wsAlice.documentStore.acquireLease(docId)
            val leaseAgent = wsAgent.documentStore.acquireLease(docId)

            // 1. Agent moves cursor -> Owner & Alice see PresenceCaret and peerMetrics attributed to EditBot acting for Didier
            wsAgent.presenceService.updateLocalCaret(docId, offset = 0)
            wsAlice.presenceService.updateLocalCaret(docId, offset = 0)

            val agentReplicaKey = ReplicaId(identAgent.userId)
            val aliceReplicaKey = ReplicaId(identAlice.userId)

            withClue("Owner and Alice attribute Agent's caret & peerMetrics as acting for Didier, while Alice has no actingFor") {
                until(15.seconds) {
                    val ownerCarets = wsOwner.presenceService.observePresenceState(docId).value.remoteCarets
                    val aliceCarets = wsAlice.presenceService.observePresenceState(docId).value.remoteCarets
                    val agentCaretOnOwner = ownerCarets.find { it.personaId == identAgent.userId }
                    val agentCaretOnAlice = aliceCarets.find { it.personaId == identAgent.userId }
                    val aliceCaretOnOwner = ownerCarets.find { it.personaId == identAlice.userId }
                    val ownerPeers = wsOwner.networkDiagnosticsService.peerMetrics.value
                    val alicePeers = wsAlice.networkDiagnosticsService.peerMetrics.value

                    agentCaretOnOwner?.displayName == "EditBot" &&
                        agentCaretOnOwner.actingForPersonaId == identOwner.userId &&
                        agentCaretOnOwner.actingForDisplayName == "Didier" &&
                        agentCaretOnAlice?.displayName == "EditBot" &&
                        agentCaretOnAlice.actingForPersonaId == identOwner.userId &&
                        agentCaretOnAlice.actingForDisplayName == "Didier" &&
                        aliceCaretOnOwner != null &&
                        aliceCaretOnOwner.actingForPersonaId == null &&
                        aliceCaretOnOwner.actingForDisplayName == null &&
                        ownerPeers[agentReplicaKey]?.actingForPersonaId == identOwner.userId &&
                        ownerPeers[agentReplicaKey]?.actingForDisplayName == "Didier" &&
                        alicePeers[agentReplicaKey]?.actingForPersonaId == identOwner.userId &&
                        alicePeers[agentReplicaKey]?.actingForDisplayName == "Didier" &&
                        ownerPeers[aliceReplicaKey]?.actingForPersonaId == null
                }
            }

            // 2. Agent edits document -> signed CommitAttribution on Owner, Alice, and Agent records EditBot acting for Didier
            wsAgent.documentStore.insertText(docId, 0, "Agent wrote this. ")

            withClue("Signed CommitAttribution from Agent arrives on Owner and Alice") {
                until(15.seconds) {
                    (leaseOwner.document.currentView as TextRope<*>).text() ==
                        "Agent wrote this. " &&
                        (leaseAlice.document.currentView as TextRope<*>).text() ==
                            "Agent wrote this. " &&
                        wsOwner.syncCoordinator.commitAttributions.value[docId]
                            ?.lastOrNull()
                            ?.authorPersonaId == identAgent.userId &&
                        wsAlice.syncCoordinator.commitAttributions.value[docId]
                            ?.lastOrNull()
                            ?.authorPersonaId == identAgent.userId
                }
            }
            assertEquals("Agent wrote this. ", (leaseOwner.document.currentView as TextRope<*>).text())

            val agentAttrOnAlice =
                wsAlice.syncCoordinator.observeLatestCommitAttribution(docId).first()
            assertNotNull(agentAttrOnAlice)
            assertTrue(agentAttrOnAlice.isSigned)
            assertEquals(identAgent.userId, agentAttrOnAlice.authorPersonaId)
            assertEquals("EditBot", agentAttrOnAlice.authorDisplayName)
            assertEquals(identOwner.userId, agentAttrOnAlice.actingForPersonaId)
            assertEquals("Didier", agentAttrOnAlice.actingForDisplayName)
            assertEquals(delegationRecord.delegationId, agentAttrOnAlice.delegationId)

            val agentAttrOnAgent =
                wsAgent.syncCoordinator.observeLatestCommitAttribution(docId).first()
            assertNotNull(agentAttrOnAgent)
            assertTrue(agentAttrOnAgent.isSigned)
            assertEquals(identOwner.userId, agentAttrOnAgent.actingForPersonaId)
            assertEquals("Didier", agentAttrOnAgent.actingForDisplayName)

            // 3. Human Owner edits document -> signed CommitAttribution has null actingFor*
            wsOwner.documentStore.insertText(docId, 0, "Human prefix. ")

            withClue("Signed CommitAttribution from human Owner clears actingFor on Alice") {
                until(15.seconds) {
                    (leaseAlice.document.currentView as TextRope<*>).text() ==
                        "Human prefix. Agent wrote this. " &&
                        wsAlice.syncCoordinator.commitAttributions.value[docId]
                            ?.lastOrNull()
                            ?.authorPersonaId == identOwner.userId
                }
            }

            val ownerAttrOnAlice =
                wsAlice.syncCoordinator.observeLatestCommitAttribution(docId).first()
            assertNotNull(ownerAttrOnAlice)
            assertTrue(ownerAttrOnAlice.isSigned)
            assertEquals(identOwner.userId, ownerAttrOnAlice.authorPersonaId)
            assertEquals("Didier", ownerAttrOnAlice.authorDisplayName)
            assertNull(ownerAttrOnAlice.actingForPersonaId)
            assertNull(ownerAttrOnAlice.actingForDisplayName)

            leaseOwner.release()
            leaseAlice.release()
            leaseAgent.release()
        } finally {
            wsAgent.close()
            wsAlice.close()
            wsOwner.close()
        }
    }

    test("RoomPresenceReplicator strips spoofed wire actingFor fields using local verified delegation resolver") {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val (roomA, roomB) = fakeRoomPair(PeerId("peer-spoof-a"), PeerId("peer-spoof-b"))
        val seamA = roomA.channel("presence")
        val seamB = roomB.channel("presence")
        scope.launch {
            roomA.incoming.collect { frame ->
                roomA.channelOrNull("presence")?.deliver(frame.sender, frame.payload)
            }
        }
        scope.launch {
            roomB.incoming.collect { frame ->
                roomB.channelOrNull("presence")?.deliver(frame.sender, frame.payload)
            }
        }

        val senderPresence = LavaPresenceService(localPeerId = ReplicaId("peer-spoof-a"))
        val receiverPresence = LavaPresenceService(localPeerId = ReplicaId("peer-spoof-b"))
        val memberA =
            Member(
                id = PeerId("peer-spoof-a"),
                key = us.tractat.kuilt.identity.InMemoryDeviceKeyStore().newPersonaKey().id,
                identity = MemberIdentity(displayName = "Impostor", sessionId = "session-impostor"),
                persona = PersonaId.parse("persona-impostor"),
                liveness = Liveness.Connected,
            )

        val repA =
            RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-spoof-a"),
                presenceSeam = seamA,
                presenceService = senderPresence,
                scope = scope,
            )
        val repB =
            RoomPresenceReplicator(
                localPeerId = ReplicaId("peer-spoof-b"),
                presenceSeam = seamB,
                presenceService = receiverPresence,
                scope = scope,
                memberLookup = { sender -> if (sender == memberA.id) memberA else null },
                delegationAttributionResolver = { null },
            )

        try {
            val docId = DocId("doc-spoof")
            // Inject spoofed wire PeerPresence directly via LocalPresenceEvent
            val spoofed =
                PeerPresence(
                    peerId = ReplicaId("peer-spoof-a"),
                    cursor = CursorPosition(index = 7),
                    displayName = "Impostor",
                    actingForPersonaId = "persona-victim",
                    actingForDisplayName = "Victim",
                )
            senderPresence.updateRemotePresence(docId, spoofed)
            // Also publish directly on seamA as RoomPresenceFrame with spoofed fields
            val bytes =
                DefaultKeyedQuiltCbor.encodeToByteArray(
                    RoomPresenceFrame.serializer(),
                    RoomPresenceFrame(
                        docId = docId,
                        update =
                            us.tractat.kuilt.crdt.EphemeralMap
                                .empty<PeerPresence>()
                                .put(ReplicaId("peer-spoof-a"), spoofed, 1L),
                    ),
                )
            seamA.broadcast(bytes)

            withClue("Receiver receives presence update and strips spoofed actingFor fields") {
                until(5.seconds) {
                    receiverPresence.observePresenceState(docId).value.remoteCarets.isNotEmpty()
                }
            }
            val caret = receiverPresence.observePresenceState(docId).value.remoteCarets.single()
            assertNull(caret.actingForPersonaId)
            assertNull(caret.actingForDisplayName)
        } finally {
            repA.close()
            repB.close()
            senderPresence.close()
            receiverPresence.close()
            scope.cancel()
        }
    }

    test("CommitSigning rejects tampered signature payload and mismatched sender PersonaId") {
        val wsAuthor = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-sig-author")
        val wsVerifier =
            createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-sig-verifier")
        try {
            wsAuthor.identityStore.getOrCreateIdentity()
            wsVerifier.identityStore.getOrCreateIdentity()

            val authorPersona = checkNotNull(wsAuthor.identityStore.getActivePersona())
            val verifierPersona = checkNotNull(wsVerifier.identityStore.getActivePersona())
            val rootId = RootId("root-sig-test")
            val key = RootSyncKey.Doc(DocId("doc-sig"), DocTypeId("text"))
            val payload = byteArrayOf(1, 2, 3, 4)

            val sig =
                checkNotNull(
                    CommitSigning.signCommit(
                        identityStore = wsAuthor.identityStore,
                        rootId = rootId,
                        key = key,
                        payload = payload,
                    ),
                )

            val validMember =
                Member(
                    id = PeerId("peer-sig-author"),
                    key = authorPersona.key.id,
                    identity = MemberIdentity(displayName = "Author", sessionId = "session-author"),
                    persona = authorPersona.id,
                    liveness = Liveness.Connected,
                )
            assertTrue(
                CommitSigning.verifyCommitSignature(
                    signature = sig,
                    rootId = rootId,
                    key = key,
                    payload = payload,
                    senderMember = validMember,
                    identityStore = wsVerifier.identityStore,
                ),
            )

            // Tampered payload fails
            assertFalse(
                CommitSigning.verifyCommitSignature(
                    signature = sig,
                    rootId = rootId,
                    key = key,
                    payload = byteArrayOf(1, 2, 3, 99),
                    senderMember = validMember,
                    identityStore = wsVerifier.identityStore,
                ),
            )

            // Tampered signature bytes fail
            val badSig =
                sig.copy(
                    signatureBytes =
                        sig.signatureBytes.copyOf().also {
                            it[0] = (it[0].toInt() xor 0xFF).toByte()
                        },
                )
            assertFalse(
                CommitSigning.verifyCommitSignature(
                    signature = badSig,
                    rootId = rootId,
                    key = key,
                    payload = payload,
                    senderMember = validMember,
                    identityStore = wsVerifier.identityStore,
                ),
            )

            // Mismatched senderMember.persona fails
            val wrongMember = validMember.copy(persona = verifierPersona.id)
            assertFalse(
                CommitSigning.verifyCommitSignature(
                    signature = sig,
                    rootId = rootId,
                    key = key,
                    payload = payload,
                    senderMember = wrongMember,
                    identityStore = wsVerifier.identityStore,
                ),
            )

            // Missing senderMember or missing senderMember.persona fails
            assertFalse(
                CommitSigning.verifyCommitSignature(
                    signature = sig,
                    rootId = rootId,
                    key = key,
                    payload = payload,
                    senderMember = null,
                    identityStore = wsVerifier.identityStore,
                ),
            )
            assertFalse(
                CommitSigning.verifyCommitSignature(
                    signature = sig,
                    rootId = rootId,
                    key = key,
                    payload = payload,
                    senderMember = validMember.copy(persona = null),
                    identityStore = wsVerifier.identityStore,
                ),
            )
        } finally {
            wsVerifier.close()
            wsAuthor.close()
        }
    }

    test("rejects unsigned Shared Root inbound commits.") {
        InMemoryMeshLoom.reset()
        val wsOwner =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-unsigned-owner",
                loom = InMemoryMeshLoom(PeerId("peer-unsigned-owner")),
            )
        val wsAlice =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-unsigned-alice",
                loom = InMemoryMeshLoom(PeerId("peer-unsigned-alice")),
            )

        try {
            val identOwner = wsOwner.identityStore.getOrCreateIdentity()
            val identAlice = wsAlice.identityStore.getOrCreateIdentity()
            val rootId = RootId("root-reject-unsigned")
            val docId = DocId("doc-reject-unsigned")
            val channelId = NetworkRoomManager.rootChannelId(rootId)

            wsOwner.treeStore.createRoot("Unsigned Reject Test", rootId = rootId)
            wsOwner.accessPolicyStore.grantAccess(rootId, identOwner.userId, AccessRole.Owner)
            wsOwner.accessPolicyStore.grantAccess(rootId, identAlice.userId, AccessRole.Editor)
            wsOwner.treeStore.createDocRef(rootId, docId = docId, name = "Spec.md")

            val inviteUri = wsOwner.syncCoordinator.hostSharedRoot(rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            wsAlice.syncCoordinator.joinSharedRoot(parsedInvite)

            withClue("Alice sees Spec.md and both peers are connected") {
                until(15.seconds) {
                    wsAlice.treeStore.observeTree(rootId).value.any { it.name == "Spec.md" } &&
                        wsOwner.syncCoordinator.syncState.value.connectedPeerCount >= 1
                }
            }

            val leaseOwner = wsOwner.documentStore.acquireLease(docId)
            val leaseAlice = wsAlice.documentStore.acquireLease(docId)

            // Craft an unsigned KeyedQuiltMessage.Delta (signature = null) on Alice's side and inject it directly
            // onto the Shared Root room with channel tag 0x00.
            wsAlice.documentStore.insertText(docId, 0, "LegitSigned ")
            withClue("Owner merges legitimate signed commit") {
                until(15.seconds) {
                    (leaseOwner.document.currentView as TextRope<*>).text() == "LegitSigned "
                }
            }

            val aliceRoom = checkNotNull(wsAlice.networkRoomManager.activeRooms.value[channelId])
            val spoofHandler = io.github.ptitjes.lava.core.document.text.TextDocumentTypeHandler()
            val spoofDoc = spoofHandler.createDocument(ReplicaId("peer-unsigned-spoof"))
            spoofHandler.insertText(spoofDoc, 0, "UNSIGNED_BYPASS")
            val spoofPayload =
                spoofHandler.createEntityBinding(spoofDoc, priority = 2).encodeFullState()
            val unsignedDelta: KeyedQuiltMessage<RootSyncKey> =
                KeyedQuiltMessage.Delta(
                    key = RootSyncKey.Doc(docId, DocTypeId("text")),
                    origin = ReplicaId("peer-unsigned-spoof"),
                    seq = 1L,
                    payload = spoofPayload,
                    signature = null,
                )
            val spoofWire =
                byteArrayOf(0x00) +
                    DefaultKeyedQuiltCbor.encodeToByteArray(
                        KeyedQuiltMessage.serializer(RootSyncKey.serializer()),
                        unsignedDelta,
                    )
            aliceRoom.broadcast(spoofWire)
            delay(300)

            assertEquals("LegitSigned ", (leaseOwner.document.currentView as TextRope<*>).text())
            assertFalse(
                wsOwner.syncCoordinator.commitAttributions.value[docId]
                    .orEmpty()
                    .any { !it.isSigned },
            )

            leaseOwner.release()
            leaseAlice.release()
        } finally {
            wsAlice.close()
            wsOwner.close()
        }
    }

    test("refreshes commit attributions when AccessPolicyEvent updates delegation policy.") {
        InMemoryMeshLoom.reset()
        val wsOwner =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-refresh-owner",
                loom = InMemoryMeshLoom(PeerId("peer-refresh-owner")),
            )
        val wsAlice =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-refresh-alice",
                loom = InMemoryMeshLoom(PeerId("peer-refresh-alice")),
            )
        val wsAgent =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-refresh-agent",
                loom = InMemoryMeshLoom(PeerId("peer-refresh-agent")),
            )

        try {
            val identOwner = wsOwner.identityStore.getOrCreateIdentity()
            val identAlice = wsAlice.identityStore.getOrCreateIdentity()
            val identAgent = wsAgent.identityStore.getOrCreateIdentity()
            wsOwner.settingsStore.slice(UserProfileSettings.Key).update {
                it.copy(displayName = "Owner")
            }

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
            wsOwner.contactStore.addContact(contactCardFor(wsAlice, "Alice"))
            wsOwner.contactStore.addContact(contactCardFor(wsAgent, "RefreshBot"))
            wsAlice.contactStore.addContact(contactCardFor(wsOwner, "Owner"))
            wsAlice.contactStore.addContact(contactCardFor(wsAgent, "RefreshBot"))

            val rootId = RootId("root-refresh-attr")
            val docId = DocId("doc-refresh-attr")

            // Initially grant Agent direct Editor membership so Agent's commit arrives on Alice with actingFor == null.
            wsOwner.treeStore.createRoot("Refresh Project", rootId = rootId)
            wsOwner.accessPolicyStore.grantAccess(rootId, identOwner.userId, AccessRole.Owner)
            wsOwner.accessPolicyStore.grantAccess(rootId, identAlice.userId, AccessRole.Editor)
            wsOwner.accessPolicyStore.grantAccess(rootId, identAgent.userId, AccessRole.Editor)
            wsOwner.treeStore.createDocRef(rootId, docId = docId, name = "Doc.md")

            val inviteUri = wsOwner.syncCoordinator.hostSharedRoot(rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            wsAlice.syncCoordinator.joinSharedRoot(parsedInvite)
            wsAgent.syncCoordinator.joinSharedRoot(parsedInvite)

            withClue("Alice and Agent see Doc.md and unseal key") {
                until(15.seconds) {
                    wsAlice.treeStore.observeTree(rootId).value.any { it.name == "Doc.md" } &&
                        wsAgent.treeStore.observeTree(rootId).value.any { it.name == "Doc.md" } &&
                        wsAgent.keyManagementService.getRootContentKey(rootId, 1L) != null
                }
            }

            val leaseAgent = wsAgent.documentStore.acquireLease(docId)
            wsAgent.documentStore.insertText(docId, 0, "Refresh text")

            withClue("Alice receives Agent's commit initially without delegation actingFor") {
                until(15.seconds) {
                    val attr =
                        wsAlice.syncCoordinator.commitAttributions.value[docId]?.lastOrNull {
                            it.authorPersonaId == identAgent.userId
                        }
                    attr != null && attr.actingForPersonaId == null
                }
            }

            // Transition Agent from direct member to delegated agent on Owner & replicate PolicyMutated to Alice.
            val currentPolicy = checkNotNull(wsOwner.accessPolicyStore.getAccessPolicy(rootId))
            currentPolicy.removeMember(ReplicaId("peer-refresh-owner"), identAgent.userId)
            wsOwner.accessPolicyStore.setAccessPolicy(rootId, currentPolicy)
            val delegation =
                wsOwner.accessPolicyStore.issueAgentDelegation(
                    rootId = rootId,
                    agentPersonaId = identAgent.userId,
                    scopeLevel = DelegatedScopeLevel.EDIT,
                )
            val updatedPolicyBytes =
                RootAccessPolicy.serialize(
                    checkNotNull(wsOwner.accessPolicyStore.getAccessPolicy(rootId)),
                )
            wsAlice.accessPolicyStore.mergeRemotePolicy(rootId, updatedPolicyBytes)

            withClue("Alice's existing commit attribution refreshes to actingFor Owner on PolicyMutated") {
                until(15.seconds) {
                    val attr =
                        wsAlice.syncCoordinator.commitAttributions.value[docId]?.lastOrNull {
                            it.authorPersonaId == identAgent.userId
                        }
                    attr?.actingForPersonaId == identOwner.userId &&
                        attr.actingForDisplayName == "Owner" &&
                        attr.delegationId == delegation.delegationId
                }
            }

            leaseAgent.release()
        } finally {
            wsAgent.close()
            wsAlice.close()
            wsOwner.close()
        }
    }
}
