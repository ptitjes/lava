package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import us.tractat.kuilt.crdt.ReplicaId
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun Text.insertTextAt(index: Int, text: String) {
    edit {
        insert(index, text)
    }
}

val TieredReplicationWithPinnedNodesTest by testSuite {

    testSuite("Pinned Nodes API") {
        test("pinning and unpinning a folder tracks pinned state correctly.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Travel", sortOrder = 0.0)

            // Initially not pinned
            assertFalse(treeStore.isPinned(root.rootId, folder.nodeId))

            // Pin the folder
            treeStore.setPinned(root.rootId, folder.nodeId, true)
            assertTrue(treeStore.isPinned(root.rootId, folder.nodeId))

            // Unpin the folder
            treeStore.setPinned(root.rootId, folder.nodeId, false)
            assertFalse(treeStore.isPinned(root.rootId, folder.nodeId))

            treeStore.close()
        }

        test("pinning the entire Root marks it as pinned.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            treeStore.setPinned(root.rootId, ReplicatedTree.ROOT_ID, true)
            assertTrue(treeStore.isPinned(root.rootId, ReplicatedTree.ROOT_ID))

            treeStore.setPinned(root.rootId, ReplicatedTree.ROOT_ID, false)
            assertFalse(treeStore.isPinned(root.rootId, ReplicatedTree.ROOT_ID))

            treeStore.close()
        }
    }

    testSuite("Collect pinned document IDs") {
        test("collects all DocRefs under a pinned folder.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Travel", sortOrder = 0.0)
            treeStore.createDocRef(root.rootId, DocId("doc-flight"), "Flight Itinerary", DocTypeIds.MarkdownLd, folder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-hotel"), "Hotel Booking", DocTypeIds.MarkdownLd, folder.nodeId)

            treeStore.setPinned(root.rootId, folder.nodeId, true)

            val pinnedDocIds = treeStore.getEagerDocIds(root.rootId)
            assertEquals(2, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains(DocId("doc-flight")))
            assertTrue(pinnedDocIds.contains(DocId("doc-hotel")))

            treeStore.close()
        }

        test("collects all DocRefs recursively under nested pinned folders.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val travelFolder = treeStore.createFolder(root.rootId, "Travel", sortOrder = 0.0)
            val europeFolder = treeStore.createFolder(root.rootId, "Europe", parentFolderId = travelFolder.nodeId, sortOrder = 0.0)
            val asiaFolder = treeStore.createFolder(root.rootId, "Asia", parentFolderId = travelFolder.nodeId, sortOrder = 1.0)

            treeStore.createDocRef(root.rootId, DocId("doc-paris"), "Paris Notes", DocTypeIds.MarkdownLd, europeFolder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-tokyo"), "Tokyo Notes", DocTypeIds.MarkdownLd, asiaFolder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-budget"), "Travel Budget", DocTypeIds.MarkdownLd, travelFolder.nodeId)

            treeStore.setPinned(root.rootId, travelFolder.nodeId, true)

            val pinnedDocIds = treeStore.getEagerDocIds(root.rootId)
            assertEquals(3, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains(DocId("doc-paris")))
            assertTrue(pinnedDocIds.contains(DocId("doc-tokyo")))
            assertTrue(pinnedDocIds.contains(DocId("doc-budget")))

            treeStore.close()
        }

        test("collects all DocRefs when the entire Root is pinned.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "General", sortOrder = 0.0)
            treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc 1", DocTypeIds.MarkdownLd, folder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-2"), "Doc 2", DocTypeIds.MarkdownLd, null)

            treeStore.setPinned(root.rootId, ReplicatedTree.ROOT_ID, true)

            val pinnedDocIds = treeStore.getEagerDocIds(root.rootId)
            assertEquals(2, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains(DocId("doc-1")))
            assertTrue(pinnedDocIds.contains(DocId("doc-2")))

            treeStore.close()
        }

        test("returns empty set when nothing is pinned.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Unpinned", sortOrder = 0.0)
            treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc 1", DocTypeIds.MarkdownLd, folder.nodeId)

            val pinnedDocIds = treeStore.getEagerDocIds(root.rootId)
            assertEquals(0, pinnedDocIds.size)

            treeStore.close()
        }

        test("pinning a leaf DocRef directly marks only that document.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Folder", sortOrder = 0.0)
            val doc1 = treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc 1", DocTypeIds.MarkdownLd, folder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-2"), "Doc 2", DocTypeIds.MarkdownLd, folder.nodeId)

            treeStore.setPinned(root.rootId, doc1.nodeId, true)

            val pinnedDocIds = treeStore.getEagerDocIds(root.rootId)
            assertEquals(1, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains(DocId("doc-1")))
            assertFalse(pinnedDocIds.contains(DocId("doc-2")))

            treeStore.close()
        }
    }

    testSuite("Eager vs lazy channel union") {
        test("eager channels are the union of pinned documents and active leases.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val docStore = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = store, peerId = ReplicaId("peer-test"), evictionTimeoutMs = 0L)
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val pinnedFolder = treeStore.createFolder(root.rootId, "Pinned", sortOrder = 0.0)
            val unpinnedFolder = treeStore.createFolder(root.rootId, "Unpinned", sortOrder = 1.0)

            treeStore.createDocRef(root.rootId, DocId("doc-pinned"), "Pinned Doc", DocTypeIds.MarkdownLd, pinnedFolder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-unpinned"), "Unpinned Doc", DocTypeIds.MarkdownLd, unpinnedFolder.nodeId)

            // Pin the folder
            treeStore.setPinned(root.rootId, pinnedFolder.nodeId, true)

            // Before opening the unpinned document, only the pinned one should be eager
            var eagerDocIds = treeStore.getEagerDocIds(root.rootId) + (if (docStore.peekDocument(DocId("doc-unpinned")) != null) setOf(DocId("doc-unpinned")) else emptySet())
            assertEquals(1, eagerDocIds.size)
            assertTrue(eagerDocIds.contains(DocId("doc-pinned")))

            // Open the unpinned document
            val lease = docStore.acquireLease(DocId("doc-unpinned"))

            // Now both should be eager
            eagerDocIds = treeStore.getEagerDocIds(root.rootId) + (if (docStore.peekDocument(DocId("doc-unpinned")) != null) setOf(DocId("doc-unpinned")) else emptySet())
            assertEquals(2, eagerDocIds.size)
            assertTrue(eagerDocIds.contains(DocId("doc-pinned")))
            assertTrue(eagerDocIds.contains(DocId("doc-unpinned")))

            lease.release()
            docStore.close()
            treeStore.close()
        }

        test("opened documents remain active in leases after unpinning their folder.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val docStore = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = store, peerId = ReplicaId("peer-test"), evictionTimeoutMs = 0L)
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Temp", sortOrder = 0.0)
            treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc", DocTypeIds.MarkdownLd, folder.nodeId)

            treeStore.setPinned(root.rootId, folder.nodeId, true)
            val lease = docStore.acquireLease(DocId("doc-1"))

            // Unpin the folder
            treeStore.setPinned(root.rootId, folder.nodeId, false)

            // The document should still be active because its lease is open
            val eagerDocIds = treeStore.getEagerDocIds(root.rootId) + (if (docStore.peekDocument(DocId("doc-1")) != null) setOf(DocId("doc-1")) else emptySet())
            assertTrue(eagerDocIds.contains(DocId("doc-1")))

            lease.release()
            docStore.close()
            treeStore.close()
        }
    }

    testSuite("Multi-device simulation") {
        test("unopened unpinned documents consume zero content bandwidth.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeStoreA = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = storeA, peerId = ReplicaId("peer-a"))
            val treeStoreB = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = storeB, peerId = ReplicaId("peer-b"))
            val docStoreA = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = storeA, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)
            val docStoreB = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = storeB, peerId = ReplicaId("peer-b"), evictionTimeoutMs = 0L)

            treeStoreA.createRoot("Shared Root", rootId = RootId("shared-root"))
            treeStoreB.createRoot("Shared Root", rootId = RootId("shared-root"))
            val rootA = requireNotNull(treeStoreA.getInternalRootForTesting("shared-root"))
            val rootB = requireNotNull(treeStoreB.getInternalRootForTesting("shared-root"))

            // Peer A creates a folder with documents
            val folder = rootA.createFolder("Research", sortOrder = 0.0)
            rootA.createDocRef("Doc 1", DocId("doc-1"), DocTypeIds.MarkdownLd, parentFolderId = folder.nodeId)
            rootA.createDocRef("Doc 2", DocId("doc-2"), DocTypeIds.MarkdownLd, parentFolderId = folder.nodeId)

            // Peer A opens and edits doc-1 and doc-2
            docStoreA.insertText(DocId("doc-1"), 0, "Content of doc 1", rootA.rootId)
            docStoreA.insertText(DocId("doc-2"), 0, "Content of doc 2", rootA.rootId)

            // Simulate tree sync: B merges A's tree (metadata only)
            rootB.tree.piece(rootA.tree)

            // Verify B sees the tree structure (metadata synced eagerly)
            val childrenB = rootB.listChildren()
            assertEquals(1, childrenB.size)
            assertEquals("Research", childrenB[0].name)

            val folderChildrenB = rootB.listChildren(childrenB[0].nodeId)
            assertEquals(2, folderChildrenB.size)

            // Verify B has NOT opened the documents (zero content bandwidth)
            val eagerDocIdsB = treeStoreB.getEagerDocIds(rootB.rootId)
            assertEquals(0, eagerDocIdsB.size, "Unopened unpinned documents should not be eager")
            assertFalse(docStoreB.peekDocument(DocId("doc-1")) != null, "Peer B should not have active documents without opening them")

            docStoreA.close()
            docStoreB.close()
            treeStoreA.close()
            treeStoreB.close()
        }

        test("pinned documents are fully replicated offline.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeStoreA = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = storeA, peerId = ReplicaId("peer-a"))
            val treeStoreB = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = storeB, peerId = ReplicaId("peer-b"))
            val docStoreA = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = storeA, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)
            val docStoreB = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = storeB, peerId = ReplicaId("peer-b"), evictionTimeoutMs = 0L)

            treeStoreA.createRoot("Shared Root", rootId = RootId("shared-root"))
            treeStoreB.createRoot("Shared Root", rootId = RootId("shared-root"))
            val rootA = requireNotNull(treeStoreA.getInternalRootForTesting("shared-root"))
            val rootB = requireNotNull(treeStoreB.getInternalRootForTesting("shared-root"))

            // Peer A creates a folder with documents
            val folder = rootA.createFolder("Travel", sortOrder = 0.0)
            rootA.createDocRef("Itinerary", DocId("doc-itinerary"), DocTypeIds.MarkdownLd, parentFolderId = folder.nodeId)
            rootA.createDocRef("Packing List", DocId("doc-packing"), DocTypeIds.MarkdownLd, parentFolderId = folder.nodeId)

            // Peer A creates content for the documents
            docStoreA.insertText(DocId("doc-itinerary"), 0, "Flight at 6am", rootA.rootId)
            docStoreA.insertText(DocId("doc-packing"), 0, "Toothbrush, passport", rootA.rootId)

            // Simulate tree sync: B merges A's tree
            rootB.tree.piece(rootA.tree)

            // Peer B pins the Travel folder for offline availability
            val travelFolderB = rootB.listChildren().find { it.name == "Travel" }
            assertNotNull(travelFolderB)
            treeStoreB.setPinned(rootB.rootId, travelFolderB.nodeId, true)

            // Verify pinned doc IDs are collected
            val pinnedDocIds = treeStoreB.getEagerDocIds(rootB.rootId)
            assertEquals(2, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains(DocId("doc-itinerary")))
            assertTrue(pinnedDocIds.contains(DocId("doc-packing")))

            val h1 = docStoreB.acquireLease(DocId("doc-itinerary"))
            val h2 = docStoreB.acquireLease(DocId("doc-packing"))

            assertNotNull(docStoreB.peekDocument(DocId("doc-itinerary")))
            assertNotNull(docStoreB.peekDocument(DocId("doc-packing")))

            h1.release()
            h2.release()
            docStoreA.close()
            docStoreB.close()
            treeStoreA.close()
            treeStoreB.close()
        }

        test("unpinning a folder returns its documents to lazy replication.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            val docStore = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = store, peerId = ReplicaId("peer-test"), evictionTimeoutMs = 0L)
            val root = treeStore.createRoot("Workspace", rootId = RootId("ws-1"))

            val folder = treeStore.createFolder(root.rootId, "Temp", sortOrder = 0.0)
            treeStore.createDocRef(root.rootId, DocId("doc-1"), "Doc 1", DocTypeIds.MarkdownLd, folder.nodeId)
            treeStore.createDocRef(root.rootId, DocId("doc-2"), "Doc 2", DocTypeIds.MarkdownLd, folder.nodeId)

            // Pin the folder
            treeStore.setPinned(root.rootId, folder.nodeId, true)
            assertEquals(2, treeStore.getEagerDocIds(root.rootId).size)

            // Unpin the folder
            treeStore.setPinned(root.rootId, folder.nodeId, false)

            // Documents should no longer be in the pinned set
            assertEquals(0, treeStore.getEagerDocIds(root.rootId).size)

            // But if a document was explicitly opened, its lease is active
            val lease = docStore.acquireLease(DocId("doc-1"))
            val eagerDocIds = treeStore.getEagerDocIds(root.rootId) + (if (docStore.peekDocument(DocId("doc-1")) != null) setOf(DocId("doc-1")) else emptySet())
            assertEquals(1, eagerDocIds.size)
            assertTrue(eagerDocIds.contains(DocId("doc-1")))

            lease.release()
            docStore.close()
            treeStore.close()
        }

        test("tree metadata syncs eagerly while content channels open on-demand.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeStoreA = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = storeA, peerId = ReplicaId("peer-a"))
            val treeStoreB = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = storeB, peerId = ReplicaId("peer-b"))
            val docStoreA = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = storeA, peerId = ReplicaId("peer-a"), evictionTimeoutMs = 0L)
            val docStoreB = io.github.ptitjes.lava.core.document.LavaDocumentStore(store = storeB, peerId = ReplicaId("peer-b"), evictionTimeoutMs = 0L)

            treeStoreA.createRoot("Shared Root", rootId = RootId("shared-root"))
            treeStoreB.createRoot("Shared Root", rootId = RootId("shared-root"))
            val rootA = requireNotNull(treeStoreA.getInternalRootForTesting("shared-root"))
            val rootB = requireNotNull(treeStoreB.getInternalRootForTesting("shared-root"))

            // Peer A creates structure with documents
            val folderA = rootA.createFolder("Folder A", sortOrder = 0.0)
            val folderB = rootA.createFolder("Folder B", sortOrder = 1.0)
            rootA.createDocRef("Doc in A", DocId("doc-a"), DocTypeIds.MarkdownLd, parentFolderId = folderA.nodeId)
            rootA.createDocRef("Doc in B", DocId("doc-b"), DocTypeIds.MarkdownLd, parentFolderId = folderB.nodeId)

            // Peer A creates content
            docStoreA.insertText(DocId("doc-a"), 0, "Content A", rootA.rootId)
            docStoreA.insertText(DocId("doc-b"), 0, "Content B", rootA.rootId)

            // Simulate tree sync (metadata only — this is the eager channel)
            rootB.tree.piece(rootA.tree)

            // Peer B sees the full tree structure (metadata synced eagerly)
            val childrenB = rootB.listChildren()
            assertEquals(2, childrenB.size)
            assertTrue(childrenB.any { it.name == "Folder A" })
            assertTrue(childrenB.any { it.name == "Folder B" })

            // Peer B has NOT opened any content channels (lazy by default)
            assertEquals(0, treeStoreB.getEagerDocIds(rootB.rootId).size)

            // Peer B opens one document on-demand
            val lease = docStoreB.acquireLease(DocId("doc-a"))

            // Only the opened document is now eager
            val eagerDocIds = treeStoreB.getEagerDocIds(rootB.rootId) + (if (docStoreB.peekDocument(DocId("doc-a")) != null) setOf(DocId("doc-a")) else emptySet())
            assertEquals(1, eagerDocIds.size)
            assertTrue(eagerDocIds.contains(DocId("doc-a")))
            assertFalse(eagerDocIds.contains(DocId("doc-b")))

            lease.release()
            docStoreA.close()
            docStoreB.close()
            treeStoreA.close()
            treeStoreB.close()
        }
    }

    testSuite("DocAlias handling in pinned nodes") {
        test("collects DocAlias docIds alongside DocRefs under pinned folders.") {
            val store = InMemoryDurableStore()
            val treeStore = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = ReplicaId("peer-test"))
            treeStore.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeStore.getInternalRootForTesting("ws-1"))

            val folder = root.createFolder("Favorites", sortOrder = 0.0)
            root.createDocRef("Original Doc", DocId("doc-original"), DocTypeIds.MarkdownLd, parentFolderId = folder.nodeId)

            // DocAlias is created via the tree directly
            val aliasMeta = LavaNodeMetadata(name = "Alias to Original", sortOrder = 1.0)
            val aliasKind = LavaNodeKind.DocAlias(docId = DocId("doc-original"), docTypeId = DocTypeIds.MarkdownLd)
            root.tree.addNode(parent = folder.nodeId, kind = aliasKind, metadata = aliasMeta)
            root.persist()

            treeStore.setPinned(root.rootId, folder.nodeId, true)

            val pinnedDocIds = treeStore.getEagerDocIds(root.rootId)
            // Both the DocRef and DocAlias point to the same docId, so set deduplicates
            assertEquals(1, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains(DocId("doc-original")))

            treeStore.close()
        }
    }
}
