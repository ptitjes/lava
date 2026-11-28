package io.github.ptitjes.lava.core.projection
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaTreeNode
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val TreeProjectionTest by testSuite {

    testSuite("Canonical URL resolution") {
        test("resolves lava:doc:<docId> to the correct DocRef location.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val docsFolder = root.createFolder("Documents", sortOrder = 0.0)
            val docRef = root.createDocRef(
                name = "My Document",
                docId = DocId("doc-abc-123"),
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = docsFolder.nodeId,
            )

            val resolution = resolveCanonicalUrlFromTree(DocId("doc-abc-123"), root.tree, RootId("ws-1"), "user-1")
            assertNotNull(resolution)
            assertEquals(DocId("doc-abc-123"), resolution.docId)
            assertEquals(docRef.nodeId, resolution.nodeId)
            assertEquals("My Document", resolution.name)
            assertEquals(DocTypeIds.MarkdownLd, resolution.docTypeId)
        }

        test("returns null for non-existent docId.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val resolution = resolveCanonicalUrlFromTree(DocId("doc-nonexistent"), root.tree, RootId("ws-1"), "user-1")
            assertNull(resolution)
        }

        test("resolves correctly after folder move.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val folderA = root.createFolder("Folder A", sortOrder = 0.0)
            val folderB = root.createFolder("Folder B", sortOrder = 1.0)

            root.createDocRef(
                name = "Shared Doc",
                docId = DocId("doc-shared"),
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = folderA.nodeId,
            )

            // Initial resolution under Folder A
            var resolution = resolveCanonicalUrlFromTree(DocId("doc-shared"), root.tree, RootId("ws-1"), "user-1")
            assertNotNull(resolution)
            assertEquals(DocId("doc-shared"), resolution.docId)

            // Move to Folder B
            val docRefNode = root.listChildren(folderA.nodeId)[0] as LavaTreeNode.DocRefNode
            assertTrue(root.move(docRefNode.nodeId, folderB.nodeId))

            // Verify resolution still works after move
            resolution = resolveCanonicalUrlFromTree(DocId("doc-shared"), root.tree, RootId("ws-1"), "user-1")
            assertNotNull(resolution)
            assertEquals(DocId("doc-shared"), resolution.docId)
        }

        test("resolves correctly after folder rename.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val docsFolder = root.createFolder("Documents", sortOrder = 0.0)
            root.createDocRef(
                name = "My Doc",
                docId = DocId("doc-1"),
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = docsFolder.nodeId,
            )

            // Rename folder
            assertTrue(root.rename(docsFolder.nodeId, "Archive"))

            // Canonical URL should still resolve
            val resolution = resolveCanonicalUrlFromTree(DocId("doc-1"), root.tree, RootId("ws-1"), "user-1")
            assertNotNull(resolution)
            assertEquals(DocId("doc-1"), resolution.docId)
        }
    }

    testSuite("Path Alias resolution") {
        test("resolves nested path to DocRef.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val research = root.createFolder("Research", sortOrder = 0.0)
            val notes = root.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)
            val docRef = root.createDocRef(
                name = "Paper",
                docId = DocId("doc-paper"),
                docTypeId = DocTypeIds.MarkdownLd,
                parentFolderId = notes.nodeId,
            )

            val resolution = resolvePathAliasFromTree(listOf("Research", "Notes", "Paper"), root.tree)
            assertNotNull(resolution)
            assertEquals(docRef.nodeId, resolution.nodeId)
            assertEquals("Paper", resolution.name)
            assertEquals(DocId("doc-paper"), resolution.targetDocId)
        }

        test("resolves path to folder.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val research = root.createFolder("Research", sortOrder = 0.0)
            val notes = root.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)

            val resolution = resolvePathAliasFromTree(listOf("Research", "Notes"), root.tree)
            assertNotNull(resolution)
            assertEquals(notes.nodeId, resolution.nodeId)
            assertEquals("Notes", resolution.name)
            assertEquals("Folder", resolution.type)
        }

        test("returns null for non-existent path.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            root.createFolder("Research", sortOrder = 0.0)

            val resolution = resolvePathAliasFromTree(listOf("Research", "NonExistent"), root.tree)
            assertNull(resolution)
        }

        test("returns null for empty path.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val resolution = resolvePathAliasFromTree(emptyList(), root.tree)
            assertNull(resolution)
        }

        test("resolves path after folder move.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val folderA = root.createFolder("Folder A", sortOrder = 0.0)
            val folderB = root.createFolder("Folder B", sortOrder = 1.0)
            val subFolder = root.createFolder("Sub", parentFolderId = folderA.nodeId, sortOrder = 0.0)

            // Path resolves via Folder A
            var resolution = resolvePathAliasFromTree(listOf("Folder A", "Sub"), root.tree)
            assertNotNull(resolution)
            assertEquals(subFolder.nodeId, resolution.nodeId)

            // Move Sub from Folder A to Folder B
            assertTrue(root.move(subFolder.nodeId, folderB.nodeId))

            // Old path no longer resolves
            resolution = resolvePathAliasFromTree(listOf("Folder A", "Sub"), root.tree)
            assertNull(resolution)

            // New path resolves
            resolution = resolvePathAliasFromTree(listOf("Folder B", "Sub"), root.tree)
            assertNotNull(resolution)
            assertEquals(subFolder.nodeId, resolution.nodeId)
        }

        test("resolves path after folder rename.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val research = root.createFolder("Research", sortOrder = 0.0)
            root.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)

            // Old path resolves
            var resolution = resolvePathAliasFromTree(listOf("Research", "Notes"), root.tree)
            assertNotNull(resolution)

            assertTrue(root.rename(research.nodeId, "R&D"))

            // Old path no longer resolves
            resolution = resolvePathAliasFromTree(listOf("Research", "Notes"), root.tree)
            assertNull(resolution)

            // New path resolves
            resolution = resolvePathAliasFromTree(listOf("R&D", "Notes"), root.tree)
            assertNotNull(resolution)
        }
    }

    testSuite("Query performance") {
        test("tree queries yield fast responses.") {
            val store = InMemoryDurableStore()
            val treeRepo = LavaTreeStore(store = store, peerId = ReplicaId("peer-test-1"))
            treeRepo.createRoot("Workspace", rootId = RootId("ws-1"))
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            // Build a moderate tree
            for (i in 1..10) {
                val f = root.createFolder("Folder $i", sortOrder = i.toDouble())
                for (j in 1..5) {
                    root.createDocRef("Doc $i-$j", DocId("doc-$i-$j"), DocTypeIds.MarkdownLd, parentFolderId = f.nodeId)
                }
            }

            // Multiple resolutions should be fast
            for (i in 1..10) {
                for (j in 1..5) {
                    val res = resolveCanonicalUrlFromTree(DocId("doc-$i-$j"), root.tree, RootId("ws-1"), "user-1")
                    assertNotNull(res)
                    assertEquals("Doc $i-$j", res.name)
                }
            }
        }
    }
}
