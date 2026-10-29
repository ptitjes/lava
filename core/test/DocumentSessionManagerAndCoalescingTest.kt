package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.coalescing.debounceQuery
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.session.DocumentSessionStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val DocumentSessionManagerAndCoalescingTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 5000, condition: suspend () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Reference-Counted Multi-Window Document Session Scoping") {
        test("multiple tabs or detached windows viewing the same document share a single underlying Document Session without duplicate CRDT instances.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-session-1")
            engine.createRoot("Workspace", rootId = "root-1")
            val sessionManager = engine.sessionManager

            // Tab 1 opens doc-1
            val handleTab1 = sessionManager.acquireSession("root-1", "doc-1")
            val session1 = handleTab1.session
            assertEquals(1, session1.refCount.value)
            assertEquals(DocumentSessionStatus.ACTIVE, session1.status.value)

            // Tab 2 opens same doc-1 in a split pane or second window
            val handleTab2 = sessionManager.acquireSession("root-1", "doc-1")
            val session2 = handleTab2.session

            // Verify both handles share the exact same underlying DocumentSession and CRDT DocumentSequence
            assertSame(session1, session2, "Both tabs must share the identical DocumentSession instance")
            assertSame(session1.documentSequence, session2.documentSequence, "Both tabs must share the identical CRDT DocumentSequence")
            assertEquals(2, session1.refCount.value)
            assertEquals(1, sessionManager.activeSessionCount())

            // Mutate via Tab 1
            handleTab1.session.insertText(0, "Collaborative Text")
            waitUntil { session1.contentState.value.text == "Collaborative Text" }

            // Verify Tab 2 immediately sees the exact same state without disk reload
            assertEquals("Collaborative Text", handleTab2.session.contentState.value.text)

            // Tab 1 closes
            handleTab1.close()
            assertTrue(handleTab1.isReleased)
            assertFalse(handleTab2.isReleased)
            assertEquals(1, session1.refCount.value)
            assertEquals(DocumentSessionStatus.ACTIVE, session1.status.value)

            // Tab 2 closes
            handleTab2.close()
            assertTrue(handleTab2.isReleased)
            assertEquals(0, session1.refCount.value)
            assertEquals(DocumentSessionStatus.EVICTING, session1.status.value)

            engine.close()
        }

        test("closing the last tab initiates a graceful eviction timer and cancels eviction if reopened before timeout.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-session-2")
            engine.createRoot("Workspace", rootId = "root-2")

            // Use a short eviction timeout of 100ms for deterministic test verification
            val sessionManager = DocumentSessionManager(
                engine = engine,
                evictionTimeoutMs = 100L,
            )

            // Open tab
            val handle1 = sessionManager.acquireSession("root-2", "doc-evict-1")
            val session = handle1.session
            assertEquals(1, session.refCount.value)
            assertEquals(DocumentSessionStatus.ACTIVE, session.status.value)

            // Close tab -> eviction timer starts
            handle1.close()
            assertEquals(0, session.refCount.value)
            assertEquals(DocumentSessionStatus.EVICTING, session.status.value)
            assertTrue(sessionManager.isEvictionPending("doc-evict-1"))

            // Rapidly reopen tab before 100ms eviction expires
            delay(30)
            assertTrue(sessionManager.isEvictionPending("doc-evict-1"))

            val handle2 = sessionManager.acquireSession("root-2", "doc-evict-1")
            // Verify existing session is reclaimed and eviction timer is cancelled
            assertSame(session, handle2.session)
            assertEquals(1, session.refCount.value)
            assertEquals(DocumentSessionStatus.ACTIVE, session.status.value)
            assertFalse(sessionManager.isEvictionPending("doc-evict-1"))

            // Close tab again and allow full eviction timer to expire
            handle2.close()
            assertEquals(0, session.refCount.value)
            assertEquals(DocumentSessionStatus.EVICTING, session.status.value)

            waitUntil(timeoutMs = 1000) {
                !sessionManager.isSessionActive("doc-evict-1") && session.isDisposed
            }

            assertEquals(0, sessionManager.activeSessionCount())
            assertTrue(session.isDisposed)

            sessionManager.close()
            engine.close()
        }

        test("DocumentRepository integrates seamlessly with reference-counted session manager.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-session-3")
            engine.createRoot("Workspace", rootId = "root-3")
            val docRepo = LavaDocumentRepository(engine)

            val handle = docRepo.acquireSession("root-3", "doc-repo-1")
            val session = handle.session
            assertEquals(1, session.refCount.value)

            docRepo.insertText("root-3", "doc-repo-1", 0, "Hello via repo")
            waitUntil { session.contentState.value.text == "Hello via repo" }

            val docState = docRepo.observeDocument("root-3", "doc-repo-1").value
            assertEquals("Hello via repo", docState.text)

            handle.close()
            assertEquals(0, session.refCount.value)

            engine.close()
        }
    }

    testSuite("Tiered State Coalescing & Rate Pacing") {
        test("volatile collaborator presence updates are conflated into a 16ms frame-paced flow.") {
            val upstreamFlow = MutableSharedFlow<Int>(replay = 1, extraBufferCapacity = 64)
            val pacedFlow = upstreamFlow.framePaced(frameDurationMs = 16L)

            val receivedValues = mutableListOf<Int>()
            val job = launch {
                pacedFlow.collect { value ->
                    receivedValues.add(value)
                }
            }

            // Wait until collector is subscribed to upstreamFlow
            waitUntil { upstreamFlow.subscriptionCount.value > 0 }

            // Rapid burst of 20 updates fired immediately in tight loop
            for (i in 1..20) {
                upstreamFlow.emit(i)
            }

            // Allow frame-paced timer to process emissions
            waitUntil(timeoutMs = 1000) {
                receivedValues.isNotEmpty() && receivedValues.last() == 20
            }

            // Assert that downstream was conflated (did not receive all 20 discrete frames)
            assertTrue(
                receivedValues.size < 20,
                "High-frequency emissions must be conflated, received ${receivedValues.size} frames instead of < 20",
            )
            // Assert that the latest value (20) was delivered
            assertEquals(20, receivedValues.last(), "Last delivered value must be the latest conflated item")

            job.cancel()
        }

        test("secondary SQLite projection queries are debounced to eliminate disk contention during rapid input.") {
            val executedQueries = mutableListOf<String>()
            val queryFlow = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 64)

            // Simulate secondary SQLite query observation with 60ms debounce window
            val debouncedQueryFlow = queryFlow.debounceQuery(debounceMs = 60L) { query ->
                executedQueries.add(query)
                query
            }

            val collectedResults = mutableListOf<String>()
            val job = launch {
                debouncedQueryFlow.collect { res ->
                    collectedResults.add(res)
                }
            }

            // Wait until collector is subscribed
            waitUntil { queryFlow.subscriptionCount.value > 0 }

            // Rapid typing burst: "L", "La", "Lav", "Lava" within 30ms (less than 60ms debounce window)
            queryFlow.emit("L")
            delay(10)
            queryFlow.emit("La")
            delay(10)
            queryFlow.emit("Lav")
            delay(10)
            queryFlow.emit("Lava")

            // Wait for debounce window to fire
            waitUntil(timeoutMs = 1000) {
                collectedResults.isNotEmpty()
            }

            // Verify only the final debounced query produced a query execution
            assertEquals(1, executedQueries.size, "Intermediate typing queries must be debounced into a single execution")
            assertEquals("Lava", executedQueries[0])
            assertEquals(listOf("Lava"), collectedResults)

            job.cancel()
        }

        test("SearchRepository exposes debounced reactive query flows.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-search-debounced")
            val searchRepo = LavaSearchRepository(engine)

            val queryFlow = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 64)
            val debouncedSearchFlow = searchRepo.observeSearch(queryFlow, debounceMs = 50L)

            val collectedResults = mutableListOf<List<*>>()
            val job = launch {
                debouncedSearchFlow.collect { results ->
                    collectedResults.add(results)
                }
            }

            waitUntil { queryFlow.subscriptionCount.value > 0 }

            queryFlow.emit("search-1")
            delay(10)
            queryFlow.emit("search-2")
            delay(10)
            queryFlow.emit("search-final")

            waitUntil(timeoutMs = 1000) {
                collectedResults.isNotEmpty()
            }

            assertEquals(1, collectedResults.size)

            job.cancel()
            engine.close()
        }
    }

    testSuite("Document and Root Renaming Synchronisation") {
        test("renaming a document via TreeRepository synchronizes tree, engine title, and active session contentState") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-rename-1")
            val treeRepo = LavaTreeRepository(engine)
            val docRepo = LavaDocumentRepository(engine)

            val root = treeRepo.createRoot("Original Workspace", rootId = "root-rename-1")
            val docRef = treeRepo.createDocRef(
                rootId = root.rootId,
                docId = "doc-alpha.md",
                name = "Alpha.md",
            )
            assertEquals("Alpha.md", docRef.name)

            // Open active session via DocumentRepository
            val docStateFlow = docRepo.observeDocument(root.rootId, "doc-alpha.md")
            waitUntil { docStateFlow.value.isLoaded }
            assertEquals("Alpha.md", docStateFlow.value.title)

            // Rename node in TreeRepository
            val renamed = treeRepo.renameNode(root.rootId, docRef.nodeId, "Beta.md")
            assertTrue(renamed)

            // Verify tree flow updated
            val treeFlow = treeRepo.observeTree(root.rootId)
            waitUntil { treeFlow.value.firstOrNull { it.nodeId == docRef.nodeId }?.name == "Beta.md" }

            // Verify document title in engine and docStateFlow updated
            assertEquals("Beta.md", engine.getDocumentTitle(root.rootId, "doc-alpha.md"))
            assertEquals("Beta.md", docStateFlow.value.title)

            engine.close()
        }

        test("renaming a document via DocumentRepository synchronizes root node metadata and active session") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-rename-2")
            val treeRepo = LavaTreeRepository(engine)
            val docRepo = LavaDocumentRepository(engine)

            val root = treeRepo.createRoot("Workspace", rootId = "root-rename-2")
            val docRef = treeRepo.createDocRef(
                rootId = root.rootId,
                docId = "doc-gamma.md",
                name = "Gamma.md",
            )

            val docStateFlow = docRepo.observeDocument(root.rootId, "doc-gamma.md")
            waitUntil { docStateFlow.value.isLoaded }
            assertEquals("Gamma.md", docStateFlow.value.title)

            // Rename document via DocumentRepository
            val renamed = docRepo.renameDocument(root.rootId, "doc-gamma.md", "Delta.md")
            assertTrue(renamed)

            // Verify DocumentState title updated
            assertEquals("Delta.md", docStateFlow.value.title)

            // Verify tree node in root is updated
            val rootObj = engine.openRoot(root.rootId)
            assertEquals("Delta.md", rootObj?.findDocNode("doc-gamma.md")?.name)

            engine.close()
        }

        test("renaming a workspace root via TreeRepository updates root manifest and root collection") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-rename-3")
            val treeRepo = LavaTreeRepository(engine)

            val root = treeRepo.createRoot("Old Root Name", rootId = "root-rename-3")
            treeRepo.refreshRoots()
            assertEquals("Old Root Name", treeRepo.roots.value.first { it.rootId == "root-rename-3" }.name)

            val renamed = treeRepo.renameNode("root-rename-3", "root-rename-3", "New Root Name")
            assertTrue(renamed)

            assertEquals("New Root Name", treeRepo.roots.value.first { it.rootId == "root-rename-3" }.name)

            engine.close()
        }

        test("unified observeDocument and observePresence propagate remote DocumentReplicator and PresenceChannel updates when room connects after subscription") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()
            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")
            val treeRepoA = LavaTreeRepository(engineA)
            val docRepoA = LavaDocumentRepository(engineA)
            val syncRepoA = io.github.ptitjes.lava.core.repository.LavaSyncRepository(engineA)
            val syncRepoB = io.github.ptitjes.lava.core.repository.LavaSyncRepository(engineB)

            val rootA = treeRepoA.createRoot("Collab Workspace", rootId = "root-collab")
            treeRepoA.createDocRef(
                rootId = rootA.rootId,
                docId = "doc-late-room",
                name = "LateRoomDoc.md",
            )
            engineB.createRoot("Collab Workspace", rootId = "root-collab")
            val docSeqB = engineB.openDocument("doc-late-room", "root-collab")

            // Subscribe to observeDocument and observePresence on Peer A BEFORE any Sync Room connects
            // and BEFORE any DocumentSession is acquired
            val docStateFlowA = docRepoA.observeDocument("root-collab", "doc-late-room")
            val presenceFlowA = docRepoA.observePresence("doc-late-room")
            waitUntil { docStateFlowA.value.isLoaded }
            assertEquals("LateRoomDoc.md", docStateFlowA.value.title)
            assertEquals("", docStateFlowA.value.text)
            assertTrue(presenceFlowA.value.remoteCarets.isEmpty())

            // Now connect a Sync Room (DocumentReplicator and PresenceChannel) AFTER subscription
            val (roomA, roomB) = us.tractat.kuilt.session.test.fakeRoomPair(
                us.tractat.kuilt.core.PeerId("peer-a"),
                us.tractat.kuilt.core.PeerId("peer-b"),
            )
            val repA = syncRepoA.connectDocumentChannel(roomA, "doc-late-room")!!
            val repB = syncRepoB.connectDocumentChannel(roomB, "doc-late-room")!!
            val presA = syncRepoA.connectPresenceChannel(roomA, "doc-late-room")!!
            val presB = syncRepoB.connectPresenceChannel(roomB, "doc-late-room")!!

            val wireJob = launch {
                launch {
                    roomA.incoming.collect { frame ->
                        roomA.channelOrNull(repA.channelId)?.deliver(frame.sender, frame.payload)
                        roomA.channelOrNull(presA.channelId)?.deliver(frame.sender, frame.payload)
                    }
                }
                launch {
                    roomB.incoming.collect { frame ->
                        roomB.channelOrNull(repB.channelId)?.deliver(frame.sender, frame.payload)
                        roomB.channelOrNull(presB.channelId)?.deliver(frame.sender, frame.payload)
                    }
                }
            }

            // Remote Peer B types text and moves cursor
            docSeqB.appendText("Hello from remote Peer B!")
            presB.setCursor(12)
            presB.setSelection(6, 17)

            // Verify docStateFlowA immediately receives the remote CRDT merge and persists to DurableStore
            waitUntil { docStateFlowA.value.text == "Hello from remote Peer B!" }
            assertEquals("Hello from remote Peer B!", docStateFlowA.value.text)
            waitUntil {
                val persisted = DocumentSequence.load(storeA, "doc-late-room", "peer-a")
                persisted?.text() == "Hello from remote Peer B!"
            }

            // Verify presenceFlowA reactively receives Peer B's cursor and selection
            waitUntil { presenceFlowA.value.remoteCarets.any { it.peerId == "peer-b" && it.offset == 12 } }
            val remoteCaret = presenceFlowA.value.remoteCarets.first { it.peerId == "peer-b" }
            assertEquals(12, remoteCaret.offset)
            assertEquals(6, remoteCaret.selectionStart)
            assertEquals(17, remoteCaret.selectionEnd)

            wireJob.cancel()
            engineA.close()
            engineB.close()
        }
    }
}
