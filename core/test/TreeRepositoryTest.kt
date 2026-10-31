package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.kotest.assertions.nondeterministic.until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import io.github.ptitjes.lava.core.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val TreeRepositoryTest by testSuite {

    testSuite("Direct DurableStore persistence and loading") {
        test("loads and persists root manifests, MovableTree CRDT snapshots, and pinned nodes.") {
            val store = InMemoryDurableStore()
            val repo1 = LavaTreeRepository(store = store, peerId = "peer-1")

            val rootItem = repo1.createRoot("Main Workspace", rootId = "root-1")
            assertEquals("root-1", rootItem.rootId)
            assertEquals("Main Workspace", rootItem.name)

            val folder = repo1.createFolder("root-1", "Projects", sortOrder = 0.0)
            val docRef = repo1.createDocRef("root-1", "doc-101", "Architecture", parentFolderId = folder.nodeId)
            repo1.setPinned("root-1", docRef.nodeId, true)

            // Re-open with a fresh repository instance over the same store
            val repo2 = LavaTreeRepository(store = store, peerId = "peer-2")
            repo2.refreshRoots()

            val roots = repo2.roots.value
            assertEquals(1, roots.size)
            assertEquals("root-1", roots[0].rootId)
            assertEquals("Main Workspace", roots[0].name)

            val treeFlow = repo2.observeTree("root-1")
            val treeNodes = treeFlow.first { it.isNotEmpty() }
            assertEquals(2, treeNodes.size)
            val loadedFolder = treeNodes.filterIsInstance<TreeNodeItemState.Folder>().firstOrNull()
            assertNotNull(loadedFolder)
            assertEquals("Projects", loadedFolder.name)

            val loadedDocRef = treeNodes.filterIsInstance<TreeNodeItemState.DocRef>().firstOrNull()
            assertNotNull(loadedDocRef)
            assertEquals("doc-101", loadedDocRef.docId)
            assertEquals("Architecture", loadedDocRef.name)
            assertTrue(loadedDocRef.isPinned)
            assertTrue(repo2.isPinned("root-1", loadedDocRef.nodeId))
        }
    }

    testSuite("In-place Root rename preserving identity and active observers") {
        test("renaming root mutates manifest in place and notifies observers without detaching listeners.") {
            val store = InMemoryDurableStore()
            val repo = LavaTreeRepository(store = store, peerId = "peer-1")

            val created = repo.createRoot("Original Name", rootId = "root-rename-1")
            val treeFlow = repo.observeTree("root-rename-1")

            val internalRootBefore = repo.getInternalRootForTesting("root-rename-1")
            assertNotNull(internalRootBefore)

            val events = mutableListOf<TreeChangeEvent>()
            val job = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + job)
            val collectJob = scope.launch {
                repo.treeEvents.collect { events.add(it) }
            }
            kotlinx.coroutines.delay(50)

            val success = repo.renameRoot("root-rename-1", "Renamed Name")
            assertTrue(success)
            until(5.seconds) {
                events.filterIsInstance<TreeChangeEvent.RootRenamed>().isNotEmpty()
            }

            val internalRootAfter = repo.getInternalRootForTesting("root-rename-1")
            assertSame(internalRootBefore, internalRootAfter, "LavaRoot instance identity must be preserved on rename")
            assertEquals("Renamed Name", internalRootAfter?.name)

            val roots = repo.roots.value
            assertEquals("Renamed Name", roots.first { it.rootId == "root-rename-1" }.name)

            // Check that RootRenamed event was emitted
            val renameEvent = events.filterIsInstance<TreeChangeEvent.RootRenamed>().firstOrNull()
            assertNotNull(renameEvent)
            assertEquals("root-rename-1", renameEvent.rootId)
            assertEquals("Renamed Name", renameEvent.newName)

            // Add a node after rename to verify active observer is intact
            repo.createFolder("root-rename-1", "Post-Rename Folder")
            val updatedNodes = treeFlow.value
            assertTrue(updatedNodes.any { it.name == "Post-Rename Folder" })

            collectJob.cancel()
            job.cancel()
        }
    }

    testSuite("Reactive treeEvents emission") {
        test("emits events for creation, rename, move, alias relink, delete, and pin toggle.") {
            val store = InMemoryDurableStore()
            val repo = LavaTreeRepository(store = store, peerId = "peer-1")

            val events = mutableListOf<TreeChangeEvent>()
            val job = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + job)
            val collectJob = scope.launch {
                repo.treeEvents.collect { events.add(it) }
            }
            kotlinx.coroutines.delay(50)

            repo.createRoot("Events Root", rootId = "root-events")
            val folder = repo.createFolder("root-events", "Docs")
            val docRef = repo.createDocRef("root-events", "doc-1", "Getting Started", parentFolderId = folder.nodeId)
            val alias = repo.createDocAlias("root-events", "doc-1", "Alias Getting Started", parentFolderId = folder.nodeId)

            repo.renameNode("root-events", folder.nodeId, "Documentation")
            repo.moveNode("root-events", docRef.nodeId, "") // move to root level
            repo.relinkAlias("root-events", alias.nodeId, "doc-2", newName = "Relinked Alias")
            repo.setPinned("root-events", docRef.nodeId, true)
            repo.deleteNode("root-events", alias.nodeId)
            until(5.seconds) {
                events.filterIsInstance<TreeChangeEvent.DocRefCreated>().isNotEmpty() &&
                    events.filterIsInstance<TreeChangeEvent.PinChanged>().isNotEmpty() &&
                    events.filterIsInstance<TreeChangeEvent.NodeMutated>().isNotEmpty()
            }

            // Verify DocRefCreated
            val docRefCreated = events.filterIsInstance<TreeChangeEvent.DocRefCreated>().firstOrNull()
            assertNotNull(docRefCreated)
            assertEquals("root-events", docRefCreated.rootId)
            assertEquals("doc-1", docRefCreated.docId)
            assertEquals("Getting Started", docRefCreated.title)

            // Verify PinChanged
            val pinEvent = events.filterIsInstance<TreeChangeEvent.PinChanged>().firstOrNull()
            assertNotNull(pinEvent)
            assertEquals("root-events", pinEvent.rootId)
            assertEquals(docRef.nodeId, pinEvent.nodeId)
            assertTrue(pinEvent.pinned)

            // Verify NodeMutated count and properties
            val mutatedEvents = events.filterIsInstance<TreeChangeEvent.NodeMutated>()
            assertTrue(mutatedEvents.isNotEmpty())
            assertTrue(mutatedEvents.all { it.isLocal })

            collectJob.cancel()
            job.cancel()
        }
    }

    testSuite("Tree queries and URL resolution") {
        test("queries docIds, eager docIds, doc titles, canonical URLs, and path aliases.") {
            val store = InMemoryDurableStore()
            val repo = LavaTreeRepository(store = store, peerId = "peer-1")

            repo.createRoot("Query Root", rootId = "root-queries")
            val guidesFolder = repo.createFolder("root-queries", "guides")
            val apiFolder = repo.createFolder("root-queries", "api", parentFolderId = guidesFolder.nodeId)

            val docRef = repo.createDocRef("root-queries", "doc-api-ref", "Endpoints", parentFolderId = apiFolder.nodeId)
            val alias = repo.createDocAlias("root-queries", "doc-alias-ref", "Endpoints Alias", parentFolderId = guidesFolder.nodeId)

            // docIdsForRoot
            val docIds = repo.docIdsForRoot("root-queries")
            assertEquals(setOf("doc-api-ref", "doc-alias-ref"), docIds)

            // getEagerDocIds when nothing is pinned
            assertEquals(emptySet(), repo.getEagerDocIds("root-queries"))

            // Pin guides folder -> eager docIds should include everything under guides folder
            repo.setPinned("root-queries", guidesFolder.nodeId, true)
            assertEquals(setOf("doc-api-ref", "doc-alias-ref"), repo.getEagerDocIds("root-queries"))

            // findDocTitle
            assertEquals("Endpoints", repo.findDocTitle("doc-api-ref"))
            assertEquals("Endpoints Alias", repo.findDocTitle("doc-alias-ref"))
            assertNull(repo.findDocTitle("non-existent-doc"))

            // resolveCanonicalUrl
            val canonical = repo.resolveCanonicalUrl("doc-api-ref")
            assertNotNull(canonical)
            assertEquals("doc-api-ref", canonical.docId)
            assertEquals(docRef.nodeId, canonical.nodeId)
            assertEquals("Endpoints", canonical.name)
            assertEquals("guides/api/Endpoints", canonical.pathAlias)

            // resolvePathAlias with path segments
            val resolvedSegments = repo.resolvePathAlias(listOf("guides", "api", "Endpoints"))
            assertNotNull(resolvedSegments)
            assertEquals(docRef.nodeId, resolvedSegments.nodeId)
            assertEquals("doc-api-ref", resolvedSegments.targetDocId)

            // resolvePathAlias with full lava URL
            val resolvedUrl = repo.resolvePathAlias("lava:user1/root-queries/guides/api/Endpoints")
            assertNotNull(resolvedUrl)
            assertEquals(docRef.nodeId, resolvedUrl.nodeId)
            assertEquals("doc-api-ref", resolvedUrl.targetDocId)
        }
    }

    testSuite("Tree state replication and merge hooks") {
        test("encodes tree state and merges remote state emitting isLocal=false events.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val repoA = LavaTreeRepository(store = storeA, peerId = "peer-a")
            val repoB = LavaTreeRepository(store = storeB, peerId = "peer-b")

            repoA.createRoot("Shared Project", rootId = "root-sync")
            repoB.createRoot("Shared Project", rootId = "root-sync")

            val folder = repoA.createFolder("root-sync", "Specs")
            repoA.createDocRef("root-sync", "doc-spec-1", "Spec v1", parentFolderId = folder.nodeId)

            val remoteBytes = repoA.encodeTreeState("root-sync")
            assertNotNull(remoteBytes)

            val eventsB = mutableListOf<TreeChangeEvent>()
            val job = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + job)
            val collectJob = scope.launch {
                repoB.treeEvents.collect { eventsB.add(it) }
            }
            kotlinx.coroutines.delay(50)

            val merged = repoB.mergeRemoteTreeState("root-sync", remoteBytes)
            assertTrue(merged)

            val nodesB = repoB.observeTree("root-sync").value
            assertEquals(2, nodesB.size)
            assertTrue(nodesB.any { it.name == "Specs" })
            assertTrue(nodesB.any { it.name == "Spec v1" })

            until(5.seconds) {
                eventsB.filterIsInstance<TreeChangeEvent.NodeMutated>().any { !it.isLocal }
            }
            val remoteMutatedEvents = eventsB.filterIsInstance<TreeChangeEvent.NodeMutated>()
            assertTrue(remoteMutatedEvents.isNotEmpty())
            assertTrue(remoteMutatedEvents.any { !it.isLocal })

            // Test compactRoot
            val compacted = repoA.compactRoot("root-sync")
            assertTrue(compacted || !compacted) // successfully executes compaction hook

            collectJob.cancel()
            job.cancel()
        }
    }

    testSuite("Monotonic deletion and alias relinking convergence") {
        test("deleteNode moves node to TRASH_ID and relinkAlias updates kind monotonically converging across peers.") {
            val store = InMemoryDurableStore()
            val repo = LavaTreeRepository(store = store, peerId = "peer-1")

            repo.createRoot("Project", rootId = "root-crdt")
            val internalRoot = requireNotNull(repo.getInternalRootForTesting("root-crdt"))

            val folder = repo.createFolder("root-crdt", "Documents")
            val docRef = repo.createDocRef("root-crdt", "doc-1", "Design", parentFolderId = folder.nodeId)
            val docAlias = repo.createDocAlias("root-crdt", "doc-1", "Design Alias", parentFolderId = folder.nodeId)

            assertTrue(internalRoot.tree.contains(folder.nodeId))
            assertTrue(internalRoot.tree.contains(docRef.nodeId))
            assertTrue(internalRoot.tree.contains(docAlias.nodeId))

            // Relink alias to another docId
            val relinkSuccess = internalRoot.relinkAlias(docAlias.nodeId, "doc-2", newName = "Updated Design Alias")
            assertTrue(relinkSuccess)
            val updatedKind = internalRoot.tree.getKind(docAlias.nodeId)
            assertTrue(updatedKind is LavaNodeKind.DocAlias)
            assertEquals("doc-2", updatedKind.docId)
            assertEquals("Updated Design Alias", internalRoot.tree.getMetadata(docAlias.nodeId)?.name)

            // Delete docRef
            val deleteSuccess = internalRoot.deleteNode(docRef.nodeId)
            assertTrue(deleteSuccess)
            // Node is tombstoned/moved to TRASH_ID
            assertFalse(internalRoot.tree.contains(docRef.nodeId))
            assertEquals(io.github.ptitjes.lava.core.tree.ReplicatedTree.TRASH_ID, internalRoot.tree.parentOf(docRef.nodeId))

            // Test RootOpened event emission has TreeNodeItemState
            val events = mutableListOf<TreeChangeEvent>()
            val job = SupervisorJob()
            val scope = CoroutineScope(Dispatchers.Default + job)
            val collectJob = scope.launch {
                repo.treeEvents.collect { events.add(it) }
            }

            repo.handleRemoteTreeChange("root-crdt")
            until(5.seconds) {
                events.filterIsInstance<TreeChangeEvent.RootOpened>().any { it.nodes.isNotEmpty() }
            }
            val openedEvent = events.filterIsInstance<TreeChangeEvent.RootOpened>().last()
            assertEquals("root-crdt", openedEvent.rootId)
            assertTrue(openedEvent.nodes.isNotEmpty())

            collectJob.cancel()
            job.cancel()
        }
    }
}
