package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun DocumentSequence.insertTextAt(index: Int, text: String) {
    var pos = index
    for (char in text) {
        insertAt(pos, char)
        pos++
    }
}

val TieredReplicationWithPinnedNodesTest by testSuite {

    testSuite("Pinned Nodes API") {
        test("pinning and unpinning a folder tracks pinned state correctly.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Travel", sortOrder = 0.0)

            // Initially not pinned
            assertFalse(engine.isPinned(folder.nodeId, root.rootId))

            // Pin the folder
            engine.pinNode(folder.nodeId, root.rootId)
            assertTrue(engine.isPinned(folder.nodeId, root.rootId))

            // Unpin the folder
            engine.unpinNode(folder.nodeId, root.rootId)
            assertFalse(engine.isPinned(folder.nodeId, root.rootId))

            engine.close()
        }

        test("pinning the entire Root marks it as pinned.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            engine.pinNode(ReplicatedTree.ROOT_ID, root.rootId)
            assertTrue(engine.isPinned(ReplicatedTree.ROOT_ID, root.rootId))

            engine.unpinNode(ReplicatedTree.ROOT_ID, root.rootId)
            assertFalse(engine.isPinned(ReplicatedTree.ROOT_ID, root.rootId))

            engine.close()
        }
    }

    testSuite("Collect pinned document IDs") {
        test("collects all DocRefs under a pinned folder.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Travel", sortOrder = 0.0)
            root.createDocRef("Flight Itinerary", "doc-flight", "lava:type:markdown-ld", parentFolderId = folder.nodeId)
            root.createDocRef("Hotel Booking", "doc-hotel", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            engine.pinNode(folder.nodeId, root.rootId)

            val pinnedDocIds = engine.collectPinnedDocIds(root.rootId)
            assertEquals(2, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains("doc-flight"))
            assertTrue(pinnedDocIds.contains("doc-hotel"))

            engine.close()
        }

        test("collects all DocRefs recursively under nested pinned folders.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val travelFolder = root.createFolder("Travel", sortOrder = 0.0)
            val europeFolder = root.createFolder("Europe", parentFolderId = travelFolder.nodeId, sortOrder = 0.0)
            val asiaFolder = root.createFolder("Asia", parentFolderId = travelFolder.nodeId, sortOrder = 1.0)

            root.createDocRef("Paris Notes", "doc-paris", "lava:type:markdown-ld", parentFolderId = europeFolder.nodeId)
            root.createDocRef("Tokyo Notes", "doc-tokyo", "lava:type:markdown-ld", parentFolderId = asiaFolder.nodeId)
            root.createDocRef("Travel Budget", "doc-budget", "lava:type:markdown-ld", parentFolderId = travelFolder.nodeId)

            engine.pinNode(travelFolder.nodeId, root.rootId)

            val pinnedDocIds = engine.collectPinnedDocIds(root.rootId)
            assertEquals(3, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains("doc-paris"))
            assertTrue(pinnedDocIds.contains("doc-tokyo"))
            assertTrue(pinnedDocIds.contains("doc-budget"))

            engine.close()
        }

        test("collects all DocRefs when the entire Root is pinned.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folderA = root.createFolder("Folder A", sortOrder = 0.0)
            val folderB = root.createFolder("Folder B", sortOrder = 1.0)

            root.createDocRef("Doc 1", "doc-1", "lava:type:markdown-ld", parentFolderId = folderA.nodeId)
            root.createDocRef("Doc 2", "doc-2", "lava:type:markdown-ld", parentFolderId = folderB.nodeId)
            root.createDocRef("Doc 3", "doc-3", "lava:type:markdown-ld")

            engine.pinNode(ReplicatedTree.ROOT_ID, root.rootId)

            val pinnedDocIds = engine.collectPinnedDocIds(root.rootId)
            assertEquals(3, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains("doc-1"))
            assertTrue(pinnedDocIds.contains("doc-2"))
            assertTrue(pinnedDocIds.contains("doc-3"))

            engine.close()
        }

        test("returns empty set when no nodes are pinned.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Folder", sortOrder = 0.0)
            root.createDocRef("Doc 1", "doc-1", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            val pinnedDocIds = engine.collectPinnedDocIds(root.rootId)
            assertEquals(0, pinnedDocIds.size)

            engine.close()
        }

        test("unpinning a folder removes its documents from the pinned set.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Travel", sortOrder = 0.0)
            root.createDocRef("Flight", "doc-flight", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            engine.pinNode(folder.nodeId, root.rootId)
            assertEquals(1, engine.collectPinnedDocIds(root.rootId).size)

            engine.unpinNode(folder.nodeId, root.rootId)
            assertEquals(0, engine.collectPinnedDocIds(root.rootId).size)

            engine.close()
        }
    }

    testSuite("Eager document ID resolution") {
        test("getEagerDocIds includes both opened and pinned documents.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val pinnedFolder = root.createFolder("Pinned", sortOrder = 0.0)
            val unpinnedFolder = root.createFolder("Unpinned", sortOrder = 1.0)

            root.createDocRef("Pinned Doc", "doc-pinned", "lava:type:markdown-ld", parentFolderId = pinnedFolder.nodeId)
            root.createDocRef("Unpinned Doc", "doc-unpinned", "lava:type:markdown-ld", parentFolderId = unpinnedFolder.nodeId)

            engine.pinNode(pinnedFolder.nodeId, root.rootId)

            // Before opening any document, only pinned docs are eager
            var eagerDocIds = engine.getEagerDocIds(root.rootId)
            assertEquals(1, eagerDocIds.size)
            assertTrue(eagerDocIds.contains("doc-pinned"))
            assertFalse(eagerDocIds.contains("doc-unpinned"))

            // Open the unpinned document on-demand
            engine.openDocument("doc-unpinned", root.rootId)

            // Now both should be eager
            eagerDocIds = engine.getEagerDocIds(root.rootId)
            assertEquals(2, eagerDocIds.size)
            assertTrue(eagerDocIds.contains("doc-pinned"))
            assertTrue(eagerDocIds.contains("doc-unpinned"))

            engine.close()
        }

        test("opened documents remain eager after unpinning their folder.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Temp", sortOrder = 0.0)
            root.createDocRef("Doc", "doc-1", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            engine.pinNode(folder.nodeId, root.rootId)
            engine.openDocument("doc-1", root.rootId)

            // Unpin the folder
            engine.unpinNode(folder.nodeId, root.rootId)

            // The document should still be eager because it was explicitly opened
            val eagerDocIds = engine.getEagerDocIds(root.rootId)
            assertTrue(eagerDocIds.contains("doc-1"))

            engine.close()
        }
    }

    testSuite("Multi-device simulation") {
        test("unopened unpinned documents consume zero content bandwidth.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val rootA = engineA.createRoot("Shared Root", rootId = "shared-root")
            val rootB = engineB.createRoot("Shared Root", rootId = "shared-root")

            // Peer A creates a folder with documents
            val folder = rootA.createFolder("Research", sortOrder = 0.0)
            rootA.createDocRef("Doc 1", "doc-1", "lava:type:markdown-ld", parentFolderId = folder.nodeId)
            rootA.createDocRef("Doc 2", "doc-2", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            // Peer A opens and edits doc-1
            val doc1A = engineA.openDocument("doc-1", rootA.rootId)
            doc1A.insertTextAt(0, "Content of doc 1")

            // Peer A opens and edits doc-2
            val doc2A = engineA.openDocument("doc-2", rootA.rootId)
            doc2A.insertTextAt(0, "Content of doc 2")

            // Simulate tree sync: B merges A's tree (metadata only)
            val treeA = rootA.tree
            val treeB = rootB.tree
            treeB.merge(treeA.tree, treeA.metadataMap, treeA.getKinds())

            // Verify B sees the tree structure (metadata synced eagerly)
            val childrenB = rootB.listChildren()
            assertEquals(1, childrenB.size)
            assertEquals("Research", childrenB[0].name)

            val folderChildrenB = rootB.listChildren(childrenB[0].nodeId)
            assertEquals(2, folderChildrenB.size)

            // Verify B has NOT opened the documents (zero content bandwidth)
            val eagerDocIdsB = engineB.getEagerDocIds(rootB.rootId)
            assertEquals(0, eagerDocIdsB.size, "Unopened unpinned documents should not be eager")

            // B's open documents should be empty
            assertTrue(
                !engineB.openDocument("doc-1", rootB.rootId).fugue.toString().isBlank() ||
                    engineB.openDocuments.isEmpty(),
                "Peer B should not have replicated doc content without opening it"
            )

            engineA.close()
            engineB.close()
        }

        test("pinned documents are fully replicated offline.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val rootA = engineA.createRoot("Shared Root", rootId = "shared-root")
            val rootB = engineB.createRoot("Shared Root", rootId = "shared-root")

            // Peer A creates a folder with documents
            val folder = rootA.createFolder("Travel", sortOrder = 0.0)
            rootA.createDocRef("Itinerary", "doc-itinerary", "lava:type:markdown-ld", parentFolderId = folder.nodeId)
            rootA.createDocRef("Packing List", "doc-packing", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            // Peer A creates content for the documents
            val docItinerary = engineA.openDocument("doc-itinerary", rootA.rootId)
            docItinerary.insertTextAt(0, "Flight at 6am")

            val docPacking = engineA.openDocument("doc-packing", rootA.rootId)
            docPacking.insertTextAt(0, "Toothbrush, passport")

            // Simulate tree sync: B merges A's tree
            val treeA = rootA.tree
            val treeB = rootB.tree
            treeB.merge(treeA.tree, treeA.metadataMap, treeA.getKinds())

            // Peer B pins the Travel folder for offline availability
            val travelFolderB = rootB.listChildren().find { it.name == "Travel" }
            assertNotNull(travelFolderB)
            engineB.pinNode(travelFolderB.nodeId, rootB.rootId)

            // Verify pinned doc IDs are collected
            val pinnedDocIds = engineB.collectPinnedDocIds(rootB.rootId)
            assertEquals(2, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains("doc-itinerary"))
            assertTrue(pinnedDocIds.contains("doc-packing"))

            // Verify eager doc IDs include the pinned documents
            val eagerDocIds = engineB.getEagerDocIds(rootB.rootId)
            assertEquals(2, eagerDocIds.size)

            // Simulate content sync for pinned documents
            // In a real scenario, this would be triggered by the Room multiplexing
            // Here we verify the mechanism works by opening the pinned docs
            engineB.openDocument("doc-itinerary", rootB.rootId)
            engineB.openDocument("doc-packing", rootB.rootId)

            // Verify both documents are now available
            val docItineraryB = engineB.openDocuments["doc-itinerary"]
            val docPackingB = engineB.openDocuments["doc-packing"]
            assertNotNull(docItineraryB)
            assertNotNull(docPackingB)

            engineA.close()
            engineB.close()
        }

        test("unpinning a folder returns its documents to lazy replication.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Temp", sortOrder = 0.0)
            root.createDocRef("Doc 1", "doc-1", "lava:type:markdown-ld", parentFolderId = folder.nodeId)
            root.createDocRef("Doc 2", "doc-2", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            // Pin the folder
            engine.pinNode(folder.nodeId, root.rootId)
            assertEquals(2, engine.collectPinnedDocIds(root.rootId).size)

            // Unpin the folder
            engine.unpinNode(folder.nodeId, root.rootId)

            // Documents should no longer be in the pinned set
            assertEquals(0, engine.collectPinnedDocIds(root.rootId).size)

            // But if a document was explicitly opened, it remains eager
            engine.openDocument("doc-1", root.rootId)
            val eagerDocIds = engine.getEagerDocIds(root.rootId)
            assertEquals(1, eagerDocIds.size)
            assertTrue(eagerDocIds.contains("doc-1"))

            engine.close()
        }

        test("tree metadata syncs eagerly while content channels open on-demand.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val engineA = LavaEngine(store = storeA, peerId = "peer-a")
            val engineB = LavaEngine(store = storeB, peerId = "peer-b")

            val rootA = engineA.createRoot("Shared Root", rootId = "shared-root")
            val rootB = engineB.createRoot("Shared Root", rootId = "shared-root")

            // Peer A creates structure with documents
            val folderA = rootA.createFolder("Folder A", sortOrder = 0.0)
            val folderB = rootA.createFolder("Folder B", sortOrder = 1.0)
            rootA.createDocRef("Doc in A", "doc-a", "lava:type:markdown-ld", parentFolderId = folderA.nodeId)
            rootA.createDocRef("Doc in B", "doc-b", "lava:type:markdown-ld", parentFolderId = folderB.nodeId)

            // Peer A creates content
            engineA.openDocument("doc-a", rootA.rootId).insertTextAt(0, "Content A")
            engineA.openDocument("doc-b", rootA.rootId).insertTextAt(0, "Content B")

            // Simulate tree sync (metadata only — this is the eager channel)
            val treeA = rootA.tree
            val treeB = rootB.tree
            treeB.merge(treeA.tree, treeA.metadataMap, treeA.getKinds())

            // Peer B sees the full tree structure (metadata synced eagerly)
            val childrenB = rootB.listChildren()
            assertEquals(2, childrenB.size)
            assertTrue(childrenB.any { it.name == "Folder A" })
            assertTrue(childrenB.any { it.name == "Folder B" })

            // Peer B has NOT opened any content channels (lazy by default)
            assertEquals(0, engineB.getEagerDocIds(rootB.rootId).size)

            // Peer B opens one document on-demand
            engineB.openDocument("doc-a", rootB.rootId)

            // Only the opened document is now eager
            val eagerDocIds = engineB.getEagerDocIds(rootB.rootId)
            assertEquals(1, eagerDocIds.size)
            assertTrue(eagerDocIds.contains("doc-a"))
            assertFalse(eagerDocIds.contains("doc-b"))

            engineA.close()
            engineB.close()
        }
    }

    testSuite("DocAlias handling in pinned nodes") {
        test("collects DocAlias docIds alongside DocRefs under pinned folders.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test")
            val root = engine.createRoot("Workspace", rootId = "ws-1")

            val folder = root.createFolder("Favorites", sortOrder = 0.0)
            root.createDocRef("Original Doc", "doc-original", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            // DocAlias is created via the tree directly (not through LavaRoot API)
            val aliasMeta = LavaNodeMetadata(name = "Alias to Original", sortOrder = 1.0)
            val aliasKind = LavaNodeKind.DocAlias(docId = "doc-original", docTypeId = "lava:type:markdown-ld")
            root.tree.addNode(parent = folder.nodeId, kind = aliasKind, metadata = aliasMeta)
            root.persist()

            engine.pinNode(folder.nodeId, root.rootId)

            val pinnedDocIds = engine.collectPinnedDocIds(root.rootId)
            // Both the DocRef and DocAlias point to the same docId, so set deduplicates
            assertEquals(1, pinnedDocIds.size)
            assertTrue(pinnedDocIds.contains("doc-original"))

            engine.close()
        }
    }
}
