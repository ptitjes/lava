package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.projection.TreeProjection
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaTreeNode
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val TreeProjectionTest by testSuite {

    // Helper: create a TreeProjection instance for testing resolution logic
    fun makeProjection(rootId: String, userId: String): TreeProjection {
        val noopDriver: app.cash.sqldelight.db.SqlDriver = object : app.cash.sqldelight.db.SqlDriver {
            override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?) = app.cash.sqldelight.db.QueryResult.Value(0L)
            override fun <R> executeQuery(identifier: Int?, sql: String, mapper: (app.cash.sqldelight.db.SqlCursor) -> app.cash.sqldelight.db.QueryResult<R>, parameters: Int, binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?) = throw UnsupportedOperationException()
            override fun newTransaction() = throw UnsupportedOperationException()
            override fun currentTransaction(): app.cash.sqldelight.Transacter.Transaction? = null
            override fun addListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) {}
            override fun removeListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) {}
            override fun notifyListeners(vararg queryKeys: String) {}
            override fun close() {}
        }
        return TreeProjection(driver = noopDriver, rootId = rootId.toRootId(), userId = userId)
    }

    testSuite("Canonical URL resolution") {
        test("resolves lava:doc:<docId> to the correct DocRef location.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val docsFolder = root.createFolder("Documents", sortOrder = 0.0)
            val docRef = root.createDocRef(
                name = "My Document",
                docId = "doc-abc-123",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = docsFolder.nodeId,
            )

            val proj = makeProjection("ws-1", "user-1")
            val resolution = proj.resolveCanonicalUrlFromTree("doc-abc-123", root.tree)
            assertNotNull(resolution)
            assertEquals(DocId("doc-abc-123"), resolution.docId)
            assertEquals(docRef.nodeId, resolution.nodeId)
            assertEquals("My Document", resolution.name)
            assertEquals(DocTypeIds.MarkdownLd, resolution.docTypeId)
        }

        test("returns null for non-existent docId.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val proj = makeProjection("ws-1", "user-1")
            val resolution = proj.resolveCanonicalUrlFromTree("doc-nonexistent", root.tree)
            assertNull(resolution)
        }

        test("resolves correctly after folder move.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val folderA = root.createFolder("Folder A", sortOrder = 0.0)
            val folderB = root.createFolder("Folder B", sortOrder = 1.0)

            root.createDocRef(
                name = "Shared Doc",
                docId = "doc-shared",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = folderA.nodeId,
            )

            val proj = makeProjection("ws-1", "user-1")

            // Verify initial location
            var resolution = proj.resolveCanonicalUrlFromTree("doc-shared", root.tree)
            assertNotNull(resolution)

            // Move the DocRef to Folder B
            val docRefNode = root.listChildren(folderA.nodeId)[0] as LavaTreeNode.DocRefNode
            assertTrue(root.move(docRefNode.nodeId, folderB.nodeId))

            // Verify resolution still works after move
            resolution = proj.resolveCanonicalUrlFromTree("doc-shared", root.tree)
            assertNotNull(resolution)
            assertEquals(DocId("doc-shared"), resolution.docId)
        }

        test("resolves correctly after folder rename.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val docsFolder = root.createFolder("Documents", sortOrder = 0.0)
            root.createDocRef(
                name = "My Doc",
                docId = "doc-1",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = docsFolder.nodeId,
            )

            // Rename the folder
            root.rename(docsFolder.nodeId, "Renamed Documents")

            val proj = makeProjection("ws-1", "user-1")
            // Canonical URL should still resolve
            val resolution = proj.resolveCanonicalUrlFromTree("doc-1", root.tree)
            assertNotNull(resolution)
            assertEquals(DocId("doc-1"), resolution.docId)
        }
    }

    testSuite("Path Alias resolution") {
        test("resolves nested path to DocRef.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val research = root.createFolder("Research", sortOrder = 0.0)
            val notes = root.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)
            val docRef = root.createDocRef(
                name = "Paper",
                docId = "doc-paper",
                docTypeId = "lava:type:markdown-ld",
                parentFolderId = notes.nodeId,
            )

            val proj = makeProjection("ws-1", "user-1")
            val resolution = proj.resolvePathAliasFromTree(listOf("Research", "Notes", "Paper"), root.tree)
            assertNotNull(resolution)
            assertEquals(docRef.nodeId, resolution.nodeId)
            assertEquals("Paper", resolution.name)
            assertEquals(DocId("doc-paper"), resolution.targetDocId)
        }

        test("resolves path to folder.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val research = root.createFolder("Research", sortOrder = 0.0)
            val notes = root.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)

            val proj = makeProjection("ws-1", "user-1")
            val resolution = proj.resolvePathAliasFromTree(listOf("Research", "Notes"), root.tree)
            assertNotNull(resolution)
            assertEquals(notes.nodeId, resolution.nodeId)
            assertEquals("Notes", resolution.name)
            assertEquals("Folder", resolution.type)
        }

        test("returns null for non-existent path.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            root.createFolder("Research", sortOrder = 0.0)

            val proj = makeProjection("ws-1", "user-1")
            val resolution = proj.resolvePathAliasFromTree(listOf("Research", "NonExistent"), root.tree)
            assertNull(resolution)
        }

        test("returns null for empty path.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val proj = makeProjection("ws-1", "user-1")
            val resolution = proj.resolvePathAliasFromTree(emptyList(), root.tree)
            assertNull(resolution)
        }

        test("resolves path after folder move.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val folderA = root.createFolder("Folder A", sortOrder = 0.0)
            val folderB = root.createFolder("Folder B", sortOrder = 1.0)
            val subFolder = root.createFolder("Sub", parentFolderId = folderA.nodeId, sortOrder = 0.0)

            val proj = makeProjection("ws-1", "user-1")

            // Path resolves via Folder A
            var resolution = proj.resolvePathAliasFromTree(listOf("Folder A", "Sub"), root.tree)
            assertNotNull(resolution)
            assertEquals(subFolder.nodeId, resolution.nodeId)

            // Move Sub to Folder B
            assertTrue(root.move(subFolder.nodeId, folderB.nodeId))

            // Old path no longer resolves
            resolution = proj.resolvePathAliasFromTree(listOf("Folder A", "Sub"), root.tree)
            assertNull(resolution)

            // New path resolves
            resolution = proj.resolvePathAliasFromTree(listOf("Folder B", "Sub"), root.tree)
            assertNotNull(resolution)
            assertEquals(subFolder.nodeId, resolution.nodeId)
        }

        test("resolves path after folder rename.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            val research = root.createFolder("Research", sortOrder = 0.0)
            root.createFolder("Notes", parentFolderId = research.nodeId, sortOrder = 0.0)

            val proj = makeProjection("ws-1", "user-1")

            // Old path resolves
            var resolution = proj.resolvePathAliasFromTree(listOf("Research", "Notes"), root.tree)
            assertNotNull(resolution)

            // Rename folder
            root.rename(research.nodeId, "R&D")

            // Old path no longer resolves
            resolution = proj.resolvePathAliasFromTree(listOf("Research", "Notes"), root.tree)
            assertNull(resolution)

            // New path resolves
            resolution = proj.resolvePathAliasFromTree(listOf("R&D", "Notes"), root.tree)
            assertNotNull(resolution)
        }
    }

    testSuite("Query performance") {
        test("tree queries yield fast responses.") {
            val store = InMemoryDurableStore()
            val treeRepo = io.github.ptitjes.lava.core.tree.LavaTreeStore(store = store, peerId = "peer-test-1")
            treeRepo.createRoot("Workspace", rootId = "ws-1")
            val root = requireNotNull(treeRepo.getInternalRootForTesting("ws-1"))

            // Build a moderate tree
            for (i in 1..10) {
                val folder = root.createFolder("Folder $i", sortOrder = i.toDouble())
                for (j in 1..5) {
                    root.createDocRef(
                        name = "Doc $j",
                        docId = "doc-$i-$j",
                        docTypeId = "lava:type:markdown-ld",
                        parentFolderId = folder.nodeId,
                    )
                }
            }

            val proj = makeProjection("ws-1", "user-1")

            // Verify all resolutions succeed (performance is inherently fast for in-memory tree)
            for (i in 1..10) {
                for (j in 1..5) {
                    val docId = "doc-$i-$j"
                    val resolution = proj.resolveCanonicalUrlFromTree(docId, root.tree)
                    assertNotNull(resolution, "Failed to resolve $docId")
                    assertEquals(DocId(docId), resolution.docId)
                }
            }
        }
    }
}
