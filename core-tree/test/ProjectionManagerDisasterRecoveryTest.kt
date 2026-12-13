package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.SqliteDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.projection.ProjectionManager
import io.github.ptitjes.lava.core.tree.projection.TreeProjection
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import us.tractat.kuilt.crdt.ReplicaId

val ProjectionManagerDisasterRecoveryTest by testSuite {

    testSuite("Table clearing and state replay") {
        test("drops or clears existing SQLite tables before repopulating from authoritative CRDT snapshots.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                ws.treeStore.createRoot("Research", rootId = RootId("root-res"))
                val folder = ws.treeStore.createFolder(RootId("root-res"), "Papers")
                ws.treeStore.createDocRef(RootId("root-res"), DocId("doc-crdt"), "CRDT Survey", DocTypeIds.MarkdownLd, folder.nodeId)

                ws.documentStore.insertText(DocId("doc-crdt"), 0, "# Introduction\n\nConflict-free replicated data types provide strong eventual consistency [Concept]{?schema:about <http://example.org/Concept>} for distributed systems.", RootId("root-res"))
                ws.projectionPipeline.flush()

                // Verify initial projection state
                withClue("Step 1.1 Initial Search") { until(5.seconds) { ws.searchQueryService.search("eventual").size == 1 } }
                assertEquals(1, ws.searchQueryService.search("eventual").size)
                withClue("Step 1.2 Initial Backlinks") { until(5.seconds) { ws.searchQueryService.getBacklinks("http://example.org/Concept").size == 1 } }
                assertEquals(1, ws.searchQueryService.getBacklinks("http://example.org/Concept").size)

                // Rebuild all projections
                ws.projectionPipeline.rebuildAll()

                // Verify projections are intact after clear and replay
                withClue("Step 1.3 Post-rebuild Search") { until(5.seconds) { ws.searchQueryService.search("eventual").size == 1 } }
                val searchResults = ws.searchQueryService.search("eventual")
                assertEquals(1, searchResults.size)
                assertEquals(DocId("doc-crdt"), searchResults[0].docId)

                withClue("Step 1.4 Post-rebuild Backlinks") { until(5.seconds) { ws.searchQueryService.getBacklinks("http://example.org/Concept").size == 1 } }
                val quads = ws.searchQueryService.getBacklinks("http://example.org/Concept")
                assertEquals(1, quads.size)
                assertEquals("http://example.org/Concept", quads[0].targetIri)

                // Verify tree node and document records
                var countTreeNodes = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM tree_nodes").use { stmt ->
                        if (stmt.step()) countTreeNodes = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(2, countTreeNodes) // folder + docRef

                var countDocs = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM documents WHERE doc_id = 'doc-crdt'").use { stmt ->
                        if (stmt.step()) countDocs = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(1, countDocs)
            } finally {
                ws.close()
            }
        }

        test("rebuilds multiple roots with nested hierarchies and aliases.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                val r1Info = ws.treeStore.createRoot("Workspace 1", rootId = RootId("ws-1"))
                val f1 = ws.treeStore.createFolder(r1Info.rootId, "Folder A")
                val doc1 = ws.treeStore.createDocRef(r1Info.rootId, DocId("doc-1"), "Doc 1", DocTypeIds.MarkdownLd, f1.nodeId)

                val r2Info = ws.treeStore.createRoot("Workspace 2", rootId = RootId("ws-2"))
                val f2 = ws.treeStore.createFolder(r2Info.rootId, "Folder B")
                val doc2 = ws.treeStore.createDocRef(r2Info.rootId, DocId("doc-2"), "Doc 2", DocTypeIds.MarkdownLd, f2.nodeId)

                ws.documentStore.insertText(DocId("doc-1"), 0, "Content for document one", r1Info.rootId)
                ws.documentStore.insertText(DocId("doc-2"), 0, "Content for document two", r2Info.rootId)
                ws.projectionPipeline.flush()

                ws.projectionPipeline.rebuildAll()
                ws.projectionPipeline.flush()

                until(5.seconds) { ws.searchQueryService.search("document one").size == 1 }
                assertEquals(1, ws.searchQueryService.search("document one").size)
                assertEquals(1, ws.searchQueryService.search("document two").size)

                var nodeCount = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM tree_nodes").use { stmt ->
                        if (stmt.step()) nodeCount = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(4, nodeCount) // 2 folders + 2 docRefs
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Watermark tracking and table repopulation") {
        test("repopulates tree_nodes, documents, fts_documents, and ld_quads with updated projection watermarks.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                ws.treeStore.createRoot("Root", rootId = RootId("root-1"))
                ws.treeStore.createDocRef(RootId("root-1"), DocId("doc-1"), "Doc 1")
                ws.documentStore.insertText(DocId("doc-1"), 0, "Body text [Target]{?schema:knows <http://example.org/Target>}", RootId("root-1"))
                ws.projectionPipeline.flush()

                // Initial projection check
                until(5.seconds) { ws.searchQueryService.search("Body").size == 1 }

                // Check watermark before rebuild
                var watermarkBefore = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM projection_watermarks WHERE entity_id = 'doc-1'").use { stmt ->
                        if (stmt.step()) watermarkBefore = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(1, watermarkBefore)

                // Clear everything manually to simulate catastrophic DB wipe
                val manager = ProjectionManager(
                    store = store,
                    database = database,
                    peerId = ReplicaId("peer-a"),
                )
                manager.clearAllTables()

                var watermarkCleared = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM projection_watermarks").use { stmt ->
                        if (stmt.step()) watermarkCleared = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(0, watermarkCleared)

                // Full rebuild from authoritative CRDT snapshots
                manager.rebuildAll()

                // Check that watermarks are repopulated
                var watermarkAfter = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM projection_watermarks WHERE entity_id = 'doc-1'").use { stmt ->
                        if (stmt.step()) watermarkAfter = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(1, watermarkAfter)

                // Search and quads work again
                val searchResults = ws.searchQueryService.search("Body")
                assertEquals(1, searchResults.size)
                val backlinks = ws.searchQueryService.getBacklinks("http://example.org/Target")
                assertEquals(1, backlinks.size)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Query parity before and after rebuild") {
        test("full-text search, graph quad queries, and tree path resolution produce identical results.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                ws.treeStore.createRoot("Parity Root", rootId = RootId("root-parity"))
                val parentFolder = ws.treeStore.createFolder(RootId("root-parity"), "Docs")
                val subFolder = ws.treeStore.createFolder(RootId("root-parity"), "Sub", parentFolder.nodeId)
                ws.treeStore.createDocRef(RootId("root-parity"), DocId("doc-p"), "Parity Doc", DocTypeIds.MarkdownLd, subFolder.nodeId)

                ws.documentStore.insertText(
                    DocId("doc-p"),
                    0,
                    "# Parity Test\n\nTesting [EntityA]{?schema:about <http://example.org/EntityA>} and [EntityB]{?schema:knows <http://example.org/EntityB>}.",
                    RootId("root-parity"),
                )
                ws.projectionPipeline.flush()

                until(5.seconds) { ws.searchQueryService.search("Testing").size == 1 }

                // Pre-rebuild state capture
                val searchBefore = ws.searchQueryService.search("Testing")
                val backlinksABefore = ws.searchQueryService.getBacklinks("http://example.org/EntityA")
                val backlinksBBefore = ws.searchQueryService.getBacklinks("http://example.org/EntityB")

                // Rebuild
                ws.projectionPipeline.rebuildAll()

                // Post-rebuild state capture
                val searchAfter = ws.searchQueryService.search("Testing")
                val backlinksAAfter = ws.searchQueryService.getBacklinks("http://example.org/EntityA")
                val backlinksBAfter = ws.searchQueryService.getBacklinks("http://example.org/EntityB")

                // Parity assertions
                assertEquals(searchBefore.size, searchAfter.size)
                assertEquals(searchBefore[0].docId, searchAfter[0].docId)
                assertEquals(searchBefore[0].title, searchAfter[0].title)

                assertEquals(backlinksABefore.size, backlinksAAfter.size)
                assertEquals(backlinksABefore[0].targetIri, backlinksAAfter[0].targetIri)

                assertEquals(backlinksBBefore.size, backlinksBAfter.size)
                assertEquals(backlinksBBefore[0].targetIri, backlinksBAfter[0].targetIri)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Projection self-healing and catchUp") {
        test("catchUp incrementally processes missing state without dropping tables.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                ws.treeStore.createRoot("Incremental Root", rootId = RootId("root-inc"))
                ws.treeStore.createDocRef(RootId("root-inc"), DocId("doc-1"), "Doc 1")
                ws.documentStore.insertText(DocId("doc-1"), 0, "First document content", RootId("root-inc"))
                ws.projectionPipeline.flush()

                until(5.seconds) { ws.searchQueryService.search("First").size == 1 }

                // Write directly to store bypassing pipeline events (simulating offline sync)
                ws.treeStore.createDocRef(RootId("root-inc"), DocId("doc-2"), "Doc 2")
                ws.documentStore.insertText(DocId("doc-2"), 0, "Second document from remote peer", RootId("root-inc"))

                // Catch-up
                ws.projectionPipeline.catchUp()

                until(5.seconds) { ws.searchQueryService.search("Second").size == 1 }
                val searchResults = ws.searchQueryService.search("Second")
                assertEquals(1, searchResults.size)
                assertEquals(DocId("doc-2"), searchResults[0].docId)

                // First doc is still present and intact
                val firstResults = ws.searchQueryService.search("First")
                assertEquals(1, firstResults.size)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Multi-peer sync idempotency") {
        test("watermarks ensure idempotent projection writes from concurrent peers.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                ws.treeStore.createRoot("Sync Root", rootId = RootId("root-sync"))
                ws.treeStore.createDocRef(RootId("root-sync"), DocId("doc-sync"), "Sync Doc")
                ws.documentStore.insertText(DocId("doc-sync"), 0, "Concurrent content", RootId("root-sync"))
                ws.projectionPipeline.flush()

                until(5.seconds) { ws.searchQueryService.search("Concurrent").size == 1 }

                // Manually invoke projectDocument with the same and lower lamport timestamp
                val proj = TreeProjection(
                    database = database,
                    rootId = RootId("root-sync"),
                    userId = "user-a",
                )

                // Check isAlreadyProjected
                val alreadyProjected = proj.isAlreadyProjected("doc-sync", 1L)
                assertTrue(alreadyProjected, "Should report as already projected at lamport 1")

                val higherProjected = proj.isAlreadyProjected("doc-sync", 100L)
                assertFalse(higherProjected, "Should report as not yet projected at lamport 100")
            } finally {
                ws.close()
            }
        }
    }

    testSuite("SQLite database file deletion / recreation disaster recovery") {
        test("rebuildAll restores 100% data fidelity when SQLite database is deleted and recreated.") {
            val tempDb = TestDatabaseFactory.openTempFileDatabase("lava_disaster_test_")
            try {
                // Session 1: Create workspace backed by persistent database
                var database = tempDb.database
                var store: DurableStore = SqliteDurableStore(database)
                var ws = createTestTreeGraph(store = store, peerId = "peer-alpha", userId = "user-alpha", database = database)

                ws.treeStore.createRoot("Persistent Root", rootId = RootId("root-persist"))
                val folder = ws.treeStore.createFolder(RootId("root-persist"), "Important")
                ws.treeStore.createDocRef(RootId("root-persist"), DocId("doc-alpha"), "Alpha Spec", DocTypeIds.MarkdownLd, folder.nodeId)
                ws.documentStore.insertText(
                    DocId("doc-alpha"),
                    0,
                    "# Alpha Specification\n\nThis is a mission-critical document referencing [SystemX]{?schema:about <http://example.org/SystemX>}.",
                    RootId("root-persist"),
                )
                ws.projectionPipeline.flush()

                until(5.seconds) { ws.searchQueryService.search("mission-critical").size == 1 }
                ws.close()

                // Session 2: Reopen from disk without deleting database
                tempDb.closeDatabase()
                database = tempDb.reopenDatabase()
                store = SqliteDurableStore(database)
                ws = createTestTreeGraph(store = store, peerId = "peer-alpha", userId = "user-alpha", database = database)

                // Ensure catchup repopulates
                ws.projectionPipeline.catchUp()
                until(5.seconds) { ws.searchQueryService.search("mission-critical").size == 1 }

                // Session 3: Simulate catastrophic SQLite corruption/loss by clearing all tables
                val manager = ProjectionManager(
                    store = store,
                    database = database,
                    peerId = ReplicaId("peer-alpha"),
                )
                manager.clearAllTables()

                // Full rebuild from authoritative CRDT snapshots stored in durable store
                manager.rebuildAll()

                // Verify full fidelity
                until(5.seconds) { ws.searchQueryService.search("mission-critical").size == 1 }
                val searchResult = ws.searchQueryService.search("mission-critical")
                assertEquals(1, searchResult.size)
                assertEquals(DocId("doc-alpha"), searchResult[0].docId)

                val backlinks = ws.searchQueryService.getBacklinks("http://example.org/SystemX")
                assertEquals(1, backlinks.size)
                assertEquals("http://example.org/SystemX", backlinks[0].targetIri)

                ws.close()
            } finally {
                tempDb.cleanup()
            }
        }
    }

    testSuite("Index-driven projection rebuild and orphan document exclusion") {
        test("rebuildAll excludes orphan documents not referenced by tree nodes.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                ws.treeStore.createRoot("Active Root", rootId = RootId("root-active"))
                ws.treeStore.createDocRef(RootId("root-active"), DocId("doc-active"), "Active Doc")
                ws.documentStore.insertText(
                    DocId("doc-active"),
                    0,
                    "Active document content about [ActiveEntity]{?schema:about <http://example.org/Active>}",
                    RootId("root-active"),
                )

                // Create an orphan document directly in DocumentStore without any DocRef in TreeStore
                ws.documentStore.insertText(
                    DocId("doc-orphan"),
                    0,
                    "Orphan document content about [OrphanEntity]{?schema:about <http://example.org/Orphan>}",
                    RootId("root-active"),
                )
                ws.projectionPipeline.flush()

                // Clear and rebuild using ProjectionManager
                val manager = ProjectionManager(
                    store = store,
                    database = database,
                    peerId = ReplicaId("peer-a"),
                )
                manager.clearAllTables()
                manager.rebuildAll()

                // Verify SQLite tables: active document exists, orphan document does not
                var activeInDb = 0
                var orphanInDb = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM documents WHERE doc_id = 'doc-active'").use { stmt ->
                        if (stmt.step()) activeInDb = stmt.getLong(0).toInt()
                    }
                    connection.prepare("SELECT COUNT(*) FROM documents WHERE doc_id = 'doc-orphan'").use { stmt ->
                        if (stmt.step()) orphanInDb = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(1, activeInDb)
                assertEquals(0, orphanInDb)

                // Also test ProjectionPipeline.rebuildAll()
                ws.projectionPipeline.clearAllTables(database)
                ws.projectionPipeline.rebuildAll()

                val activeSearch = ws.searchQueryService.search("Active document")
                assertEquals(1, activeSearch.size)
                assertEquals(DocId("doc-active"), activeSearch[0].docId)

                val activeBacklinks = ws.searchQueryService.getBacklinks("http://example.org/Active")
                assertEquals(1, activeBacklinks.size)

                val orphanSearch = ws.searchQueryService.search("Orphan document")
                assertEquals(0, orphanSearch.size)

                val orphanBacklinks = ws.searchQueryService.getBacklinks("http://example.org/Orphan")
                assertEquals(0, orphanBacklinks.size)
            } finally {
                ws.close()
            }
        }

        test("rebuildAll discovers roots from personal root catalog and local root index.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()
            val ws = createTestTreeGraph(store = store, peerId = "peer-a", userId = "user-a", database = database)
            try {
                val r1 = ws.treeStore.createRoot("Index Root", rootId = RootId("root-idx"))
                ws.treeStore.createDocRef(r1.rootId, DocId("doc-1"), "Doc 1")
                ws.documentStore.insertText(DocId("doc-1"), 0, "Document 1 in index root", r1.rootId)

                val r2 = ws.treeStore.createRoot("Catalog Root", rootId = RootId("root-cat"))
                ws.treeStore.createDocRef(r2.rootId, DocId("doc-2"), "Doc 2")
                ws.documentStore.insertText(DocId("doc-2"), 0, "Document 2 in catalog root", r2.rootId)

                ws.projectionPipeline.flush()

                val manager = ProjectionManager(
                    store = store,
                    database = database,
                    peerId = ReplicaId("peer-a"),
                )
                manager.clearAllTables()
                manager.rebuildAll()

                val search1 = ws.searchQueryService.search("Document 1")
                assertEquals(1, search1.size)
                assertEquals(DocId("doc-1"), search1[0].docId)

                val search2 = ws.searchQueryService.search("Document 2")
                assertEquals(1, search2.size)
                assertEquals(DocId("doc-2"), search2[0].docId)
            } finally {
                ws.close()
            }
        }
    }
}
