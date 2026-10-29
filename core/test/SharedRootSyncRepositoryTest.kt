package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val SharedRootSyncRepositoryTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, message: String = "Condition was not met", condition: suspend () -> Boolean) {
        val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
        while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
            if (condition()) return
            delay(50)
        }
        assertTrue(condition(), "$message within ${timeoutMs}ms")
    }

    test("hostSharedRoot and joinSharedRoot persist isShared, replicate MovableTree hierarchy, and auto-resume across restarts and triggerAntiEntropyResync") {
        val loomHost = InMemoryMeshLoom(PeerId("peer-host-1"))
        val loomJoiner = InMemoryMeshLoom(PeerId("peer-joiner-1"))
        val storeHost = InMemoryDurableStore()
        val storeJoiner = InMemoryDurableStore()

        val engineHost = LavaEngine(store = storeHost, peerId = "peer-host-1")
        val treeRepoHost = LavaTreeRepository(engineHost)
        val accessRepoHost = LavaAccessRepository(engineHost)
        val syncRepoHost = LavaSyncRepository(
            engine = engineHost,
            loom = loomHost,
            accessRepository = accessRepoHost,
            treeRepository = treeRepoHost,
        )

        val engineJoiner = LavaEngine(store = storeJoiner, peerId = "peer-joiner-1")
        val treeRepoJoiner = LavaTreeRepository(engineJoiner)
        val accessRepoJoiner = LavaAccessRepository(engineJoiner)
        val syncRepoJoiner = LavaSyncRepository(
            engine = engineJoiner,
            loom = loomJoiner,
            accessRepository = accessRepoJoiner,
            treeRepository = treeRepoJoiner,
        )

        try {
            // 1. Host creates a root with folders and documents and calls hostSharedRoot
            val rootHost = treeRepoHost.createRoot("Engineering Handbook", rootId = "root-eng")
            val docsFolder = treeRepoHost.createFolder(rootHost.rootId, "Architecture")
            val specDoc = treeRepoHost.createDocRef(
                rootId = rootHost.rootId,
                docId = "doc-spec-1",
                name = "SystemSpec.md",
                parentFolderId = docsFolder.nodeId,
            )

            val inviteUri = syncRepoHost.hostSharedRoot(
                rootId = rootHost.rootId,
            )
            assertTrue(inviteUri.startsWith("lava:root?"))
            assertTrue(engineHost.isRootShared(rootHost.rootId))
            waitUntil(message = "Host roots contains rootHost") { treeRepoHost.roots.value.any { it.rootId == rootHost.rootId && it.isShared } }

            // 2. Joiner parses invite URI and calls joinSharedRoot
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            assertEquals("root-eng", parsedInvite.rootId)
            assertEquals("Engineering Handbook", parsedInvite.name)
            assertTrue(parsedInvite.roomKey.isNotBlank())

            val joinedRootState = syncRepoJoiner.joinSharedRoot(parsedInvite)
            assertEquals("root-eng", joinedRootState.rootId)
            assertEquals("Engineering Handbook", joinedRootState.name)
            assertTrue(joinedRootState.isShared)
            assertTrue(engineJoiner.isRootShared("root-eng"))

            val joinerTreeFlow = treeRepoJoiner.observeTree("root-eng")
            val hostTreeFlow = treeRepoHost.observeTree("root-eng")

            // 3. Verify initial folder and DocRef replicate to Joiner
            waitUntil(message = "Step 3 Joiner tree contains Architecture and SystemSpec") {
                val items = joinerTreeFlow.value
                items.any { it.name == "Architecture" } && items.any { it.name == "SystemSpec.md" }
            }

            // 4. Joiner creates a new folder and moves SystemSpec.md into it; Host observes live convergence
            val newFolder = treeRepoJoiner.createFolder("root-eng", "RFCs")
            treeRepoJoiner.moveNode("root-eng", specDoc.nodeId, newFolder.nodeId)
            treeRepoJoiner.renameNode("root-eng", specDoc.nodeId, "ApprovedSystemSpec.md")

            waitUntil(message = "Step 4 Host observes RFCs and ApprovedSystemSpec") {
                val hostItems = hostTreeFlow.value
                val renamedDoc = hostItems.firstOrNull { it.nodeId == specDoc.nodeId }
                hostItems.any { it.name == "RFCs" } &&
                    renamedDoc != null &&
                    renamedDoc.name == "ApprovedSystemSpec.md" &&
                    renamedDoc.parentId == newFolder.nodeId
            }
        } finally {
            syncRepoJoiner.disconnectSharedRootRoom("root-eng")
            syncRepoHost.disconnectSharedRootRoom("root-eng")
            engineJoiner.close()
            engineHost.close()
        }

        // 5. Simulate restart of both peers on a fresh InMemoryMeshLoom using their persisted DurableStores
        val loomHost2 = InMemoryMeshLoom(PeerId("peer-host-1"))
        val loomJoiner2 = InMemoryMeshLoom(PeerId("peer-joiner-1"))
        val engineHost2 = LavaEngine(store = storeHost, peerId = "peer-host-1")
        val treeRepoHost2 = LavaTreeRepository(engineHost2)
        val accessRepoHost2 = LavaAccessRepository(engineHost2)
        val syncRepoHost2 = LavaSyncRepository(
            engine = engineHost2,
            loom = loomHost2,
            accessRepository = accessRepoHost2,
            treeRepository = treeRepoHost2,
        )

        try {
            // Host auto-resumes hosting on initialization
            waitUntil(message = "Host activeRooms contains root-eng") { syncRepoHost2.syncState.value.activeRooms.contains("root-eng") }
            waitUntil(message = "Host roots contains root-eng shared") { treeRepoHost2.roots.value.any { it.rootId == "root-eng" && it.isShared } }

            val engineJoiner2 = LavaEngine(store = storeJoiner, peerId = "peer-joiner-1")
            val treeRepoJoiner2 = LavaTreeRepository(engineJoiner2)
            val accessRepoJoiner2 = LavaAccessRepository(engineJoiner2)
            val syncRepoJoiner2 = LavaSyncRepository(
                engine = engineJoiner2,
                loom = loomJoiner2,
                accessRepository = accessRepoJoiner2,
                treeRepository = treeRepoJoiner2,
            )

            try {
                val joinerTree2 = treeRepoJoiner2.observeTree("root-eng")
                // Trigger anti-entropy resync to ensure joiner is connected and reconciled
                syncRepoJoiner2.triggerAntiEntropyResync("root-eng")
                waitUntil(message = "Joiner activeRooms contains root-eng") { syncRepoJoiner2.syncState.value.activeRooms.contains("root-eng") }
                waitUntil(message = "Joiner roots contains root-eng shared") { treeRepoJoiner2.roots.value.any { it.rootId == "root-eng" && it.isShared } }

                // Host creates another folder after restart; verify joiner receives it over the resumed room
                treeRepoHost2.createFolder("root-eng", "Post-Restart Folder")
                waitUntil(message = "Joiner tree contains Post-Restart Folder") { joinerTree2.value.any { it.name == "Post-Restart Folder" } }
            } finally {
                syncRepoJoiner2.disconnectSharedRootRoom("root-eng")
                engineJoiner2.close()
            }
        } finally {
            syncRepoHost2.disconnectSharedRootRoom("root-eng")
            engineHost2.close()
        }
    }

    test("late-created document replication, dynamic PresenceChannel binding/unbinding on DocumentSession acquire/release, and multi-room fan-out") {
        val loomAB = InMemoryLoom()
        val loomAC = InMemoryLoom()
        val storeA = InMemoryDurableStore()
        val storeB = InMemoryDurableStore()
        val storeC = InMemoryDurableStore()

        val engineA = LavaEngine(store = storeA, peerId = "peer-a")
        val engineB = LavaEngine(store = storeB, peerId = "peer-b")
        val engineC = LavaEngine(store = storeC, peerId = "peer-c")

        val treeRepoA = LavaTreeRepository(engineA)
        val treeRepoB = LavaTreeRepository(engineB)
        val treeRepoC = LavaTreeRepository(engineC)

        val docRepoA = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(engineA)
        val docRepoB = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(engineB)
        val docRepoC = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(engineC)

        val syncRepoA = LavaSyncRepository(engine = engineA, treeRepository = treeRepoA, documentRepository = docRepoA)
        val syncRepoB = LavaSyncRepository(engine = engineB, treeRepository = treeRepoB, documentRepository = docRepoB)
        val syncRepoC = LavaSyncRepository(engine = engineC, treeRepository = treeRepoC, documentRepository = docRepoC)

        engineA.sessionManager.evictionTimeoutMs = 0L
        engineB.sessionManager.evictionTimeoutMs = 0L
        engineC.sessionManager.evictionTimeoutMs = 0L

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob())

        try {
            val rootA = treeRepoA.createRoot("Multi-Peer Root", rootId = "root-multi")
            treeRepoB.createRoot("Multi-Peer Root", rootId = "root-multi")
            treeRepoC.createRoot("Multi-Peer Root", rootId = "root-multi")

            // Pin root-multi on Peer A so document content replication stays active after closing editor tab
            treeRepoA.setPinned("root-multi", "root-multi", true)

            val factoryAB_A = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAB, scope)
            val factoryAB_B = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAB, scope)
            val factoryAC_A = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAC, scope)
            val factoryAC_C = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAC, scope)

            val roomAB_A = factoryAB_A.host(us.tractat.kuilt.core.Pattern("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-a")
            val roomAB_B = factoryAB_B.join(us.tractat.kuilt.core.InMemoryTag("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-b")

            val roomAC_A = factoryAC_A.host(us.tractat.kuilt.core.Pattern("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-a")
            val roomAC_C = factoryAC_C.join(us.tractat.kuilt.core.InMemoryTag("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-c")

            syncRepoA.connectTreeChannel(roomAB_A, rootA.rootId)
            syncRepoA.connectTreeChannel(roomAC_A, rootA.rootId)
            syncRepoB.connectTreeChannel(roomAB_B, rootA.rootId)
            syncRepoC.connectTreeChannel(roomAC_C, rootA.rootId)

            val treeFlowB = treeRepoB.observeTree("root-multi")
            val treeFlowC = treeRepoC.observeTree("root-multi")

            // Peer A creates a new document AFTER both rooms are connected, types into it, and closes its session
            treeRepoA.createDocRef("root-multi", docId = "doc-late-1", name = "LateNote.md")
            val handleA = docRepoA.acquireSession("root-multi", "doc-late-1")
            // PresenceChannel is dynamically bound when DocumentSession is acquired
            assertTrue(syncRepoA.getPresenceChannels("doc-late-1").size == 2)
            docRepoA.insertText("root-multi", "doc-late-1", 0, "Written by A before B and C opened tab")
            // Author A closes tab -> PresenceChannel unbinds while DocumentReplicator stays active (since root is pinned)
            handleA.close()
            waitUntil { syncRepoA.getPresenceChannels("doc-late-1").isEmpty() }
            assertEquals(2, syncRepoA.getDocumentReplicators("doc-late-1").size)

            // Both B and C discover LateNote.md via MovableTree replication and receive its content!
            waitUntil(message = "Tree B contains LateNote.md") { treeFlowB.value.any { it.name == "LateNote.md" } }
            waitUntil(message = "Tree C contains LateNote.md") { treeFlowC.value.any { it.name == "LateNote.md" } }

            val docFlowB = docRepoB.observeDocument("root-multi", "doc-late-1")
            val docFlowC = docRepoC.observeDocument("root-multi", "doc-late-1")
            waitUntil(message = "DocFlow B text == Written by A") { docFlowB.value.text == "Written by A before B and C opened tab" }
            waitUntil(message = "DocFlow C text == Written by A") { docFlowC.value.text == "Written by A before B and C opened tab" }

            // Verify durable persistence on B and C
            waitUntil(message = "Store B has LateNote") {
                DocumentSequence.load(storeB, "doc-late-1", "peer-b")?.text() == "Written by A before B and C opened tab"
            }
            waitUntil(message = "Store C has LateNote") {
                DocumentSequence.load(storeC, "doc-late-1", "peer-c")?.text() == "Written by A before B and C opened tab"
            }

            roomAB_B.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            roomAB_A.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            roomAC_C.leave(us.tractat.kuilt.session.LeaveReason.Normal)
            roomAC_A.leave(us.tractat.kuilt.session.LeaveReason.Normal)
        } finally {
            engineA.close()
            engineB.close()
            engineC.close()
        }
    }

    test("reactive SyncRepository multiplexing across Personal and Shared Root Sync Rooms: Root creation, in-place Root rename, DocRef creation, Pinned Node toggling, session channel lifecycle, concurrent editing, and Frame-Paced Presence Flow without durable writes") {
        val storeA = InMemoryDurableStore()
        val storeB = InMemoryDurableStore()

        val loomA = InMemoryMeshLoom(PeerId("peer-reactive-a"))
        val loomB = InMemoryMeshLoom(PeerId("peer-reactive-b"))

        val identityRepoA = io.github.ptitjes.lava.core.repository.LavaIdentityRepository(storeA)
        val identityRepoB = io.github.ptitjes.lava.core.repository.LavaIdentityRepository(storeB)

        val treeRepoA = LavaTreeRepository(store = storeA, peerId = "peer-reactive-a")
        val treeRepoB = LavaTreeRepository(store = storeB, peerId = "peer-reactive-b")

        val accessRepoA = LavaAccessRepository(store = storeA, treeRepository = treeRepoA, identityRepository = identityRepoA, peerId = "peer-reactive-a")
        val accessRepoB = LavaAccessRepository(store = storeB, treeRepository = treeRepoB, identityRepository = identityRepoB, peerId = "peer-reactive-b")

        val docRepoA = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(store = storeA, treeRepository = treeRepoA, peerId = "peer-reactive-a")
        val docRepoB = io.github.ptitjes.lava.core.repository.LavaDocumentRepository(store = storeB, treeRepository = treeRepoB, peerId = "peer-reactive-b")
        docRepoA.sessionManager.evictionTimeoutMs = 0L
        docRepoB.sessionManager.evictionTimeoutMs = 0L

        val syncRepoA = LavaSyncRepository(
            store = storeA,
            treeRepository = treeRepoA,
            documentRepository = docRepoA,
            accessRepository = accessRepoA,
            identityRepository = identityRepoA,
            loom = loomA,
            peerId = "peer-reactive-a",
        )
        val syncRepoB = LavaSyncRepository(
            store = storeB,
            treeRepository = treeRepoB,
            documentRepository = docRepoB,
            accessRepository = accessRepoB,
            identityRepository = identityRepoB,
            loom = loomB,
            peerId = "peer-reactive-b",
        )

        try {
            // 1. Pair Peer A and Peer B into the same Personal Sync Room
            identityRepoA.getOrCreateIdentity()
            identityRepoB.getOrCreateIdentity()
            val payload = identityRepoB.generatePairingPayload(ttlSeconds = 180)
            val hoster = syncRepoB.createPairingHoster()
            val hosterHandle = hoster.start(payload = payload)
            val joined = syncRepoA.createPairingJoiner().executeJoin(
                pairingUri = payload.pairingUri,
                deviceName = "Peer A Device",
            )
            assertTrue(joined)
            waitUntil(message = "Both peers share userId and connect Personal Sync Room") {
                val userIdA = identityRepoA.identityState.value?.userId
                val userIdB = identityRepoB.identityState.value?.userId
                userIdA != null && userIdA == userIdB &&
                    syncRepoA.syncState.value.activeRooms.contains("user:$userIdA") &&
                    syncRepoB.syncState.value.activeRooms.contains("user:$userIdB")
            }
            hosterHandle.close()

            // 2. Root creation & in-place Root rename replicate across Personal Sync Room
            treeRepoA.createRoot("Personal Notes", rootId = "root-personal")
            waitUntil(message = "Peer B discovers newly created personal root") {
                treeRepoB.roots.value.any { it.rootId == "root-personal" && it.name == "Personal Notes" }
            }

            val renamed = treeRepoA.renameRoot("root-personal", "Renamed Personal Notes")
            assertTrue(renamed)
            waitUntil(message = "Peer B observes in-place Root rename") {
                treeRepoB.roots.value.any { it.rootId == "root-personal" && it.name == "Renamed Personal Notes" }
            }

            // 3. New DocRef creation & NodeMutated broadcast over TreeReplicator
            val archiveFolder = treeRepoA.createFolder("root-personal", "Archive")
            val pinnedDocRef = treeRepoA.createDocRef("root-personal", "doc-pinned-1", "PinnedDoc.md", parentFolderId = archiveFolder.nodeId)
            treeRepoA.createDocRef("root-personal", "doc-unpinned-1", "OnDemandDoc.md")
            treeRepoA.renameNode("root-personal", pinnedDocRef.nodeId, "RenamedPinnedDoc.md")

            val treeFlowB = treeRepoB.observeTree("root-personal")
            waitUntil(message = "Peer B observes folder, DocRefs, and renamed DocRef") {
                val nodes = treeFlowB.value
                nodes.any { it.name == "Archive" } &&
                    nodes.any { it.name == "RenamedPinnedDoc.md" } &&
                    nodes.any { it.name == "OnDemandDoc.md" }
            }

            // 4. Pinned Node toggling & DocumentSession acquire/release channel lifecycle
            // Unpin / ensure unpinned state first
            treeRepoA.setPinned("root-personal", archiveFolder.nodeId, false)
            waitUntil(message = "Unpinned doc has no active DocumentReplicator when no session is open") {
                syncRepoA.getDocumentReplicators("doc-pinned-1").isEmpty()
            }

            // Pinning Archive folder automatically attaches DocumentReplicator for enclosed doc-pinned-1
            treeRepoA.setPinned("root-personal", archiveFolder.nodeId, true)
            waitUntil(message = "Pinning folder attaches DocumentReplicator for enclosed doc-pinned-1") {
                syncRepoA.getDocumentReplicators("doc-pinned-1").isNotEmpty()
            }

            // Acquiring a DocumentSession for unpinned doc attaches both DocumentReplicator and PresenceChannel
            syncRepoA.disconnectDocumentChannel("doc-unpinned-1")
            val unpinnedHandle = docRepoA.acquireSession("root-personal", "doc-unpinned-1")
            assertTrue(syncRepoA.getDocumentReplicators("doc-unpinned-1").isNotEmpty())
            assertTrue(syncRepoA.getPresenceChannels("doc-unpinned-1").isNotEmpty())

            // Releasing the session for unpinned doc detaches both PresenceChannel and DocumentReplicator
            unpinnedHandle.close()
            waitUntil(message = "Releasing unpinned session detaches PresenceChannel and DocumentReplicator") {
                syncRepoA.getPresenceChannels("doc-unpinned-1").isEmpty() &&
                    syncRepoA.getDocumentReplicators("doc-unpinned-1").isEmpty()
            }

            // Acquiring and releasing a DocumentSession for pinned doc detaches PresenceChannel but keeps DocumentReplicator
            val pinnedHandle = docRepoA.acquireSession("root-personal", "doc-pinned-1")
            assertTrue(syncRepoA.getPresenceChannels("doc-pinned-1").isNotEmpty())
            assertTrue(syncRepoA.getDocumentReplicators("doc-pinned-1").isNotEmpty())
            pinnedHandle.close()
            waitUntil(message = "Releasing pinned session detaches PresenceChannel while keeping DocumentReplicator") {
                syncRepoA.getPresenceChannels("doc-pinned-1").isEmpty() &&
                    syncRepoA.getDocumentReplicators("doc-pinned-1").isNotEmpty()
            }

            // 5. Concurrent document editing and Frame-Paced Presence Flow routing to DocumentRepository and DocumentSession
            val handleA = docRepoA.acquireSession("root-personal", "doc-pinned-1")
            val handleB = docRepoB.acquireSession("root-personal", "doc-pinned-1")
            val sessionA = handleA.session
            val sessionB = handleB.session

            val repoPresenceFlowA = docRepoA.observePresence("doc-pinned-1")
            val repoPresenceFlowB = docRepoB.observePresence("doc-pinned-1")

            val framePacedCollectedB = mutableListOf<io.github.ptitjes.lava.core.repository.PresenceState>()
            val framePacedJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                sessionB.framePacedPresence.collect { state ->
                    framePacedCollectedB.add(state)
                }
            }

            // Concurrent edits on both sessions
            sessionA.insertText(0, "Alpha ")
            waitUntil(message = "Peer B receives Alpha") { sessionB.contentState.value.text == "Alpha " }
            sessionB.insertText(6, "Beta")
            waitUntil(message = "Both sessions converge to Alpha Beta") {
                sessionA.contentState.value.text == "Alpha Beta" &&
                    sessionB.contentState.value.text == "Alpha Beta"
            }

            // Live presence broadcast & routing to DocumentRepository.observePresence and DocumentSession.presence
            sessionA.updateLocalCaret(offset = 5, selectionStart = 0, selectionEnd = 5)
            sessionB.updateLocalCaret(offset = 10)

            waitUntil(message = "Peer B observes Peer A cursor and selection on both DocumentRepository and DocumentSession.presence") {
                repoPresenceFlowB.value.remoteCarets.any { it.peerId == "peer-reactive-a" && it.offset == 5 && it.selectionStart == 0 && it.selectionEnd == 5 } &&
                    sessionB.presence.value.remoteCarets.any { it.peerId == "peer-reactive-a" && it.offset == 5 && it.selectionStart == 0 && it.selectionEnd == 5 } &&
                    framePacedCollectedB.any { s -> s.remoteCarets.any { it.peerId == "peer-reactive-a" && it.offset == 5 } }
            }
            waitUntil(message = "Peer A observes Peer B cursor on DocumentRepository and DocumentSession.presence") {
                repoPresenceFlowA.value.remoteCarets.any { it.peerId == "peer-reactive-b" && it.offset == 10 } &&
                    sessionA.presence.value.remoteCarets.any { it.peerId == "peer-reactive-b" && it.offset == 10 }
            }

            // Verify zero ephemeral cursor/presence keys persisted to DurableStore
            val storeKeysA = storeA.list("")
            val storeKeysB = storeB.list("")
            assertTrue(storeKeysA.none { it.path.contains("presence") || it.path.contains("cursor") })
            assertTrue(storeKeysB.none { it.path.contains("presence") || it.path.contains("cursor") })

            framePacedJob.cancel()
            handleA.close()
            handleB.close()
        } finally {
            syncRepoA.close()
            syncRepoB.close()
            treeRepoA.close()
            treeRepoB.close()
            identityRepoA.close()
            identityRepoB.close()
        }
    }
}
