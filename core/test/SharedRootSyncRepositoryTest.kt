package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import kotlinx.coroutines.delay
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

val SharedRootSyncRepositoryTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, message: String = "Condition was not met", condition: suspend () -> Boolean) {
        val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
        while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
            if (condition()) return
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                delay(50)
            }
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

        engineA.sessionManager.evictionTimeoutMs = 0L
        engineB.sessionManager.evictionTimeoutMs = 0L
        engineC.sessionManager.evictionTimeoutMs = 0L

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob())

        try {
            val rootA = treeRepoA.createRoot("Multi-Peer Root", rootId = "root-multi")
            treeRepoB.createRoot("Multi-Peer Root", rootId = "root-multi")
            treeRepoC.createRoot("Multi-Peer Root", rootId = "root-multi")

            val factoryAB_A = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAB, scope)
            val factoryAB_B = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAB, scope)
            val factoryAC_A = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAC, scope)
            val factoryAC_C = us.tractat.kuilt.session.SeamRoomFactory.systemClock(loomAC, scope)

            val roomAB_A = factoryAB_A.host(us.tractat.kuilt.core.Pattern("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-a")
            val roomAB_B = factoryAB_B.join(us.tractat.kuilt.core.InMemoryTag("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-b")

            val roomAC_A = factoryAC_A.host(us.tractat.kuilt.core.Pattern("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-a")
            val roomAC_C = factoryAC_C.join(us.tractat.kuilt.core.InMemoryTag("lava:root:root-multi", roomKey = "key-multi"), memberName = "peer-c")

            engineA.connectTreeChannel(roomAB_A, rootA.rootId)
            engineA.connectTreeChannel(roomAC_A, rootA.rootId)
            engineB.connectTreeChannel(roomAB_B, rootA.rootId)
            engineC.connectTreeChannel(roomAC_C, rootA.rootId)

            val treeFlowB = treeRepoB.observeTree("root-multi")
            val treeFlowC = treeRepoC.observeTree("root-multi")

            // Peer A creates a new document AFTER both rooms are connected, types into it, and closes its session
            treeRepoA.createDocRef("root-multi", docId = "doc-late-1", name = "LateNote.md")
            val handleA = docRepoA.acquireSession("root-multi", "doc-late-1")
            // PresenceChannel is dynamically bound when DocumentSession is acquired
            assertTrue(engineA.getPresenceChannels("doc-late-1").size == 2)
            docRepoA.insertText("root-multi", "doc-late-1", 0, "Written by A before B and C opened tab")
            // Author A closes tab -> PresenceChannel unbinds while DocumentReplicator stays active
            handleA.close()
            waitUntil { engineA.getPresenceChannels("doc-late-1").isEmpty() }
            assertEquals(2, engineA.getDocumentReplicators("doc-late-1").size)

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
}
