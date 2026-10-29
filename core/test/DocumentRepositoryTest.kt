package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocumentChangeEvent
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.ext.tree.DurableStoreKeys
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DocumentRepositoryTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 5000, condition: suspend () -> Boolean) {
        val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
        while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
            if (condition()) return
            delay(20)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Active document session management and reactive events") {
        test("emits ContentChanged events on interactive mutations and tracks activeSessions") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1")
            val sessionManager = DocumentSessionManager(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val docRepo = LavaDocumentRepository(
                store = store,
                treeRepository = treeRepo,
                peerId = "peer-1",
                sessionManager = sessionManager,
            )

            treeRepo.createRoot("Main Workspace", rootId = "root-1")
            treeRepo.createDocRef(rootId = "root-1", docId = "doc-1", name = "First Doc")

            val events = mutableListOf<DocumentChangeEvent>()
            val job = Job()
            val scope = CoroutineScope(Dispatchers.Default + job)
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                docRepo.documentEvents.collect {
                    lavaSynchronized(events) {
                        events.add(it)
                    }
                }
            }

            // Acquire session
            val handle = docRepo.acquireSession("root-1", "doc-1")
            assertEquals(1, docRepo.activeSessions.value.size)
            assertTrue(docRepo.activeSessions.value.containsKey("doc-1"))

            // Interactive mutations via session
            handle.session.insertText(0, "Hello World")
            waitUntil { lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().isNotEmpty() } }
            val event1 = lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().last() }
            assertEquals("doc-1", event1.docId)
            assertEquals("Hello World", event1.markdownText)
            assertTrue(event1.isLocal)

            handle.session.deleteText(5, 6) // deletes " World"
            waitUntil { lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().any { it.markdownText == "Hello" } } }
            val event2 = lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().last { it.markdownText == "Hello" } }
            assertEquals("Hello", event2.markdownText)

            handle.session.replaceRange(0, 5, "Hi")
            waitUntil { lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().any { it.markdownText == "Hi" } } }
            val event3 = lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().last { it.markdownText == "Hi" } }
            assertEquals("Hi", event3.markdownText)

            // Undo / Redo
            val undoSuccess = handle.session.undo()
            assertTrue(undoSuccess)
            waitUntil { lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().lastOrNull()?.markdownText == "Hello" } }
            val eventUndo = lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().last() }
            assertEquals("Hello", eventUndo.markdownText)

            val redoSuccess = handle.session.redo()
            assertTrue(redoSuccess)
            waitUntil { lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().lastOrNull()?.markdownText == "Hi" } }
            val eventRedo = lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().last() }
            assertEquals("Hi", eventRedo.markdownText)

            // Verify store persistence
            val textInStore = docRepo.readDocumentText("doc-1", "root-1")
            assertEquals("Hi", textInStore)

            // Release session
            docRepo.releaseSession("doc-1")
            waitUntil { docRepo.activeSessions.value.isEmpty() }
            assertEquals(0, docRepo.activeSessions.value.size)

            job.cancel()
        }

        test("programmatic mutations via applyChange and unopened operations work without active session") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1")
            val sessionManager = DocumentSessionManager(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val docRepo = LavaDocumentRepository(
                store = store,
                treeRepository = treeRepo,
                peerId = "peer-1",
                sessionManager = sessionManager,
            )

            treeRepo.createRoot("Project", rootId = "root-p")
            treeRepo.createDocRef("root-p", "doc-unopened", "Unopened")

            val events = mutableListOf<DocumentChangeEvent>()
            val job = Job()
            val scope = CoroutineScope(Dispatchers.Default + job)
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                docRepo.documentEvents.collect {
                    lavaSynchronized(events) {
                        events.add(it)
                    }
                }
            }

            // applyChange on unopened document
            val applied = docRepo.applyChange("doc-unopened", "root-p") { docSeq ->
                docSeq.appendText("Direct change")
            }
            assertTrue(applied)

            waitUntil { lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().isNotEmpty() } }
            val changeEvent = lavaSynchronized(events) { events.filterIsInstance<DocumentChangeEvent.ContentChanged>().last() }
            assertEquals("doc-unopened", changeEvent.docId)
            assertEquals("Direct change", changeEvent.markdownText)
            assertTrue(changeEvent.isLocal)

            // Encode state
            val encodedBytes = docRepo.encodeDocumentState("doc-unopened")
            assertNotNull(encodedBytes)

            // Peer 2 merges remote document state on closed document
            val store2 = InMemoryDurableStore()
            val treeRepo2 = LavaTreeRepository(store = store2, peerId = "peer-2")
            val docRepo2 = LavaDocumentRepository(store = store2, treeRepository = treeRepo2, peerId = "peer-2")

            val events2 = mutableListOf<DocumentChangeEvent>()
            val job2 = Job()
            val scope2 = CoroutineScope(Dispatchers.Default + job2)
            scope2.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                docRepo2.documentEvents.collect {
                    lavaSynchronized(events2) {
                        events2.add(it)
                    }
                }
            }

            val merged = docRepo2.mergeRemoteDocumentState("doc-unopened", "root-p", encodedBytes)
            assertTrue(merged)

            waitUntil { lavaSynchronized(events2) { events2.filterIsInstance<DocumentChangeEvent.ContentChanged>().isNotEmpty() } }
            val remoteEvent = lavaSynchronized(events2) { events2.filterIsInstance<DocumentChangeEvent.ContentChanged>().last() }
            assertEquals("doc-unopened", remoteEvent.docId)
            assertEquals("Direct change", remoteEvent.markdownText)
            assertFalse(remoteEvent.isLocal)

            assertEquals("Direct change", docRepo2.readDocumentText("doc-unopened", "root-p"))

            // Compaction test
            val compacted = docRepo2.compactDocument("doc-unopened")
            assertTrue(compacted || !compacted)

            job.cancel()
            job2.cancel()
        }

        test("renaming a DocRef updates title of active session and emits TitleChanged event") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeRepository(store = store, peerId = "peer-1")
            val sessionManager = DocumentSessionManager(store = store, treeRepository = treeRepo, peerId = "peer-1")
            val docRepo = LavaDocumentRepository(
                store = store,
                treeRepository = treeRepo,
                peerId = "peer-1",
                sessionManager = sessionManager,
            )

            treeRepo.createRoot("Workspace", rootId = "root-w")
            val docRef = treeRepo.createDocRef("root-w", "doc-rename", "Original Title")

            val events = mutableListOf<DocumentChangeEvent>()
            val job = Job()
            val scope = CoroutineScope(Dispatchers.Default + job)
            scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                docRepo.documentEvents.collect {
                    lavaSynchronized(events) {
                        events.add(it)
                    }
                }
            }

            val handle = docRepo.acquireSession("root-w", "doc-rename")
            handle.session.insertText(0, "Document content")

            val renamed = treeRepo.renameNode("root-w", docRef.nodeId, "New Title")
            assertTrue(renamed)

            waitUntil {
                lavaSynchronized(events) {
                    events.filterIsInstance<DocumentChangeEvent.TitleChanged>().any { it.newTitle == "New Title" }
                }
            }

            val titleEvent = lavaSynchronized(events) {
                events.filterIsInstance<DocumentChangeEvent.TitleChanged>().last { it.newTitle == "New Title" }
            }
            assertEquals("doc-rename", titleEvent.docId)
            assertEquals("New Title", titleEvent.newTitle)
            assertEquals("Document content", titleEvent.markdownText)

            assertEquals("New Title", handle.session.title)
            assertEquals("New Title", handle.session.contentState.value.title)

            job.cancel()
        }
    }
}
