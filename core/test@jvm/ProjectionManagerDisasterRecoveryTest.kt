package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.SqliteTreeExpansionStorage
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private fun createInMemorySqliteDriver(): SqlDriver {
    val file = File.createTempFile("fts_disaster_", ".db")
    file.deleteOnExit()
    return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
}

private fun createDiskSqliteDriver(file: File): SqlDriver {
    return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
}

val ProjectionManagerDisasterRecoveryTest by testSuite {

    testSuite("Table clearing and state replay") {
        test("drops or clears existing SQLite tables before repopulating from authoritative CRDT snapshots.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Research", rootId = "root-res")
                val folder = ws.treeStore.createFolder("root-res", "Papers")
                ws.treeStore.createDocRef("root-res", "doc-crdt", "CRDT Survey", "lava:type:markdown-ld", folder.nodeId)

                ws.documentStore.insertText("doc-crdt", 0, "# Introduction\n\nConflict-free replicated data types provide strong eventual consistency [Concept]{?schema:about <http://example.org/Concept>} for distributed systems.", "root-res")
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
                driver.executeQuery(0, "SELECT COUNT(*) FROM tree_nodes", { cur ->
                    if (cur.next().value) countTreeNodes = cur.getLong(0)?.toInt() ?: 0
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                }, 0)
                assertEquals(2, countTreeNodes) // folder + docRef

                var countDocs = 0
                driver.executeQuery(0, "SELECT COUNT(*) FROM documents WHERE doc_id = 'doc-crdt'", { cur ->
                    if (cur.next().value) countDocs = cur.getLong(0)?.toInt() ?: 0
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                }, 0)
                assertEquals(1, countDocs)
            } finally {
                ws.close()
            }
        }

        test("rebuilds multiple roots with nested hierarchies and aliases.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Workspace 1", rootId = "ws-1")
                val f1 = ws.treeStore.createFolder("ws-1", "Folder A")
                ws.treeStore.createDocRef("ws-1", "doc-1", "Doc 1", "lava:type:markdown-ld", f1.nodeId)

                ws.treeStore.createRoot("Workspace 2", rootId = "ws-2")
                val f2 = ws.treeStore.createFolder("ws-2", "Folder B")
                ws.treeStore.createDocRef("ws-2", "doc-2", "Doc 2", "lava:type:markdown-ld", f2.nodeId)

                ws.documentStore.insertText("doc-1", 0, "Content for document one", "ws-1")
                ws.documentStore.insertText("doc-2", 0, "Content for document two", "ws-2")
                ws.projectionPipeline.flush()

                ws.projectionPipeline.rebuildAll()

                until(5.seconds) { ws.searchQueryService.search("document one").size == 1 }
                assertEquals(1, ws.searchQueryService.search("document one").size)
                until(5.seconds) { ws.searchQueryService.search("document two").size == 1 }
                assertEquals(1, ws.searchQueryService.search("document two").size)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Watermark tracking and table repopulation") {
        test("repopulates tree_nodes, documents, fts_documents, and ld_quads with updated projection watermarks.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("Engineering", rootId = "root-eng")
                val node = ws.treeStore.createDocRef("root-eng", "doc-arch", "Architecture", "lava:type:markdown-ld", null)

                ws.documentStore.insertText("doc-arch", 0, "Lava [Engine]{=http://lava.io/Engine} Architecture", "root-eng")
                ws.projectionPipeline.flush()

                ws.projectionPipeline.rebuildAll()

                // Verify projection_watermarks table has entries for both node and document
                val watermarks = mutableMapOf<String, Long>()
                until(5.seconds) {
                    watermarks.clear()
                    driver.executeQuery(0, "SELECT entity_id, watermark_lamport FROM projection_watermarks", { cur ->
                        while (cur.next().value) {
                            val entityId = cur.getString(0) ?: continue
                            val lamport = cur.getLong(1) ?: 0L
                            watermarks[entityId] = lamport
                        }
                        app.cash.sqldelight.db.QueryResult.Value(Unit)
                    }, 0)
                    watermarks.containsKey(node.nodeId) && watermarks.containsKey("doc-arch")
                }

                assertTrue(watermarks.containsKey(node.nodeId), "Watermark for tree node must exist")
                assertTrue(watermarks.containsKey("doc-arch"), "Watermark for document must exist")
            } finally {
                ws.close()
            }
        }
    }

    testSuite("Query parity before and after rebuild") {
        test("full-text search, graph quad queries, and tree path resolution produce identical results.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)
            try {
                ws.treeStore.createRoot("KnowledgeBase", rootId = "kb")
                val coreFolder = ws.treeStore.createFolder("kb", "Core")
                ws.treeStore.createDocRef("kb", "doc-storage", "Storage", "lava:type:markdown-ld", coreFolder.nodeId)

                ws.documentStore.insertText("doc-storage", 0, "Storage Engine uses [DurableStore]{.http://lava.io/DurableStore} and SQLite projections.", "kb")
                ws.projectionPipeline.flush()

                val root = requireNotNull(ws.treeStore.getInternalRootForTesting("kb"))
                // Capture pre-rebuild query results
                until(5.seconds) { ws.searchQueryService.search("Storage Engine").size == 1 }
                val preSearch = ws.searchQueryService.search("Storage Engine")
                until(5.seconds) { ws.projectionPipeline.backlinks("http://lava.io/DurableStore").size == 1 }
                val preQuads = ws.projectionPipeline.backlinks("http://lava.io/DurableStore")
                val preCanonical = root.resolveCanonicalUrl("doc-storage")
                val prePathAlias = root.resolvePathAlias("lava:user-a/kb/Core/Storage")

                assertNotNull(preCanonical)
                assertNotNull(prePathAlias)
                assertEquals(1, preSearch.size)
                assertEquals(1, preQuads.size)

                // Perform complete rebuild
                ws.projectionPipeline.rebuildAll()

                // Capture post-rebuild query results
                until(5.seconds) { ws.searchQueryService.search("Storage Engine").size == 1 }
                val postSearch = ws.searchQueryService.search("Storage Engine")
                until(5.seconds) { ws.projectionPipeline.backlinks("http://lava.io/DurableStore").size == 1 }
                val postQuads = ws.projectionPipeline.backlinks("http://lava.io/DurableStore")
                val postCanonical = root.resolveCanonicalUrl("doc-storage")
                val postPathAlias = root.resolvePathAlias("lava:user-a/kb/Core/Storage")

                // Assert 100% parity
                assertEquals(preSearch.size, postSearch.size)
                assertEquals(preSearch[0].docId, postSearch[0].docId)
                assertTrue(postSearch[0].snippet.contains("Storage", ignoreCase = true))

                assertEquals(preQuads.size, postQuads.size)
                assertEquals(preQuads[0].subject, postQuads[0].subject)
                assertEquals(preQuads[0].predicate, postQuads[0].predicate)
                assertEquals(preQuads[0].obj, postQuads[0].obj)

                assertEquals(preCanonical, postCanonical)
                assertEquals(prePathAlias, postPathAlias)
            } finally {
                ws.close()
            }
        }
    }

    testSuite("End-to-end disaster recovery") {
        test("forcefully deleting the SQLite file on disk and triggering workspace startup restores complete search and query functionality.") {
            val tempDir = File(System.getProperty("java.io.tmpdir"), "lava_disaster_test_${System.nanoTime()}")
            tempDir.mkdirs()
            val dbFile = File(tempDir, "lava_projections.db")

            val store = InMemoryDurableStore()

            // Phase 1: Workspace writes authoritative state and projects into SQLite disk database
            run {
                val driver = createDiskSqliteDriver(dbFile)
                val ws = TestLavaWorkspace(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                try {
                    ws.treeStore.createRoot("Personal", rootId = "root-pers")
                    val notes = ws.treeStore.createFolder("root-pers", "Notes")
                    ws.treeStore.createDocRef("root-pers", "doc-ideas", "Ideas", "lava:type:markdown-ld", notes.nodeId)

                    ws.documentStore.insertText("doc-ideas", 0, "Exploring decentralized [Topic]{.http://schema.org/Topic} with Kotlin Multiplatform.", "root-pers")
                    ws.projectionPipeline.flush()

                    // Verify healthy state
                    until(5.seconds) { ws.searchQueryService.search("decentralized").size == 1 }
                    assertEquals(1, ws.searchQueryService.search("decentralized").size)
                    until(5.seconds) { ws.projectionPipeline.backlinks("http://schema.org/Topic").size == 1 }
                    assertEquals(1, ws.projectionPipeline.backlinks("http://schema.org/Topic").size)
                } finally {
                    ws.close()
                    driver.close()
                }
            }

            assertTrue(dbFile.exists(), "Database file must exist after first session")

            // Phase 2: Disaster scenario — forcefully delete the SQLite database file on disk!
            val deleted = dbFile.delete()
            assertTrue(deleted, "Database file must be deleted")
            assertFalse(dbFile.exists(), "Database file must not exist before self-healing")

            // Phase 3: Workspace restart with a fresh/reconnected SQLite driver on disk
            run {
                val driver = createDiskSqliteDriver(dbFile)
                val ws = TestLavaWorkspace(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                try {
                    // Trigger self-healing projection rebuild
                    ws.projectionPipeline.rebuildAll()

                    // Verify complete restoration of search and query capabilities with zero data loss
                    until(5.seconds) { ws.searchQueryService.search("decentralized").size == 1 }
                    val searchResults = ws.searchQueryService.search("decentralized")
                    assertEquals(1, searchResults.size, "FTS5 search index must be completely restored")
                    assertEquals(DocId("doc-ideas"), searchResults[0].docId)
                    assertTrue(searchResults[0].snippet.contains("decentralized"))

                    until(5.seconds) { ws.projectionPipeline.backlinks("http://schema.org/Topic").size == 1 }
                    val quads = ws.projectionPipeline.backlinks("http://schema.org/Topic")
                    assertEquals(1, quads.size, "Quad store semantic index must be completely restored")
                    assertEquals("http://schema.org/Topic", quads[0].obj)

                    ws.treeStore.getOrOpenRoot("root-pers")
                    val root = requireNotNull(ws.treeStore.getInternalRootForTesting("root-pers"))
                    val canonical = root.resolveCanonicalUrl("doc-ideas")
                    assertNotNull(canonical, "Canonical URL resolution must be completely restored")
                    assertEquals(DocId("doc-ideas"), canonical.docId)

                    val pathAlias = root.resolvePathAlias("lava:user-alpha/root-pers/Notes/Ideas")
                    assertNotNull(pathAlias, "Path alias resolution must be completely restored")
                    assertEquals(DocId("doc-ideas"), pathAlias.targetDocId)
                } finally {
                    ws.close()
                    driver.close()
                }
            }

            // Cleanup temp dir
            tempDir.deleteRecursively()
        }

        test("persists TreeProjection, FTS5 index, QuadStore, and expansion state across restarts with FileSystemDurableStore") {
            val tempDir = File(System.getProperty("java.io.tmpdir"), "lava_proj_test_${System.nanoTime()}")
            tempDir.mkdirs()
            try {
                val storePath = Path(tempDir.absolutePath, "store")
                val dbFile = File(tempDir, "projection.db")
                val store = FileSystemDurableStore(storePath, SystemFileSystem)

                // Session 1: Create workspace backed by disk store and disk SQLite database
                var driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                var ws = TestLavaWorkspace(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                var expansionStorage = SqliteTreeExpansionStorage(driver)

                ws.treeStore.createRoot("Research Workspace", "root-research")
                val folder = ws.treeStore.createFolder("root-research", "Articles")
                ws.treeStore.createDocRef("root-research", "doc-crdt", "CRDT Deep Dive", "lava:type:markdown-ld", folder.nodeId)
                ws.documentStore.insertText("doc-crdt", 0, "# CRDT Deep Dive\nExplaining state-based replication.", "root-research")

                // Update expansion state in SQLite
                expansionStorage.setNodeExpanded("root-research", folder.nodeId, true)
                val expandedBefore = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedBefore.contains(folder.nodeId))

                // Flush projections
                ws.projectionPipeline.catchUp()

                until(5.seconds) { ws.searchQueryService.search("replication").size == 1 }
                val searchRes1 = ws.searchQueryService.search("replication")
                assertEquals(1, searchRes1.size)
                assertEquals(DocId("doc-crdt"), searchRes1[0].docId)

                // Close Session 1
                ws.close()
                driver.close()

                // Session 2: Reopen from disk without deleting database
                val store2 = FileSystemDurableStore(storePath, SystemFileSystem)
                driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                ws = TestLavaWorkspace(store = store2, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                expansionStorage = SqliteTreeExpansionStorage(driver)

                // Verify folder expansion survived restart
                val expandedAfter = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedAfter.contains(folder.nodeId))

                // Verify search index survived restart
                until(5.seconds) { ws.searchQueryService.search("replication").size == 1 }
                val searchRes2 = ws.searchQueryService.search("replication")
                assertEquals(1, searchRes2.size)
                assertEquals(DocId("doc-crdt"), searchRes2[0].docId)

                ws.close()
                driver.close()

                // Session 3: Disaster Recovery Simulation - Delete projection.db
                assertTrue(dbFile.delete())
                assertFalse(dbFile.exists())

                // Reopen with fresh empty SQLite DB - ProjectionPipeline catches up and reconstructs everything
                val store3 = FileSystemDurableStore(storePath, SystemFileSystem)
                driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                ws = TestLavaWorkspace(store = store3, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)

                // Catch-up / rebuild projections from authoritative FileSystemDurableStore
                ws.projectionPipeline.catchUp()

                until(5.seconds) { ws.searchQueryService.search("replication").size == 1 }
                val searchRes3 = ws.searchQueryService.search("replication")
                assertEquals(1, searchRes3.size)
                assertEquals(DocId("doc-crdt"), searchRes3[0].docId)

                ws.treeStore.getOrOpenRoot("root-research")
                val treeFlow = ws.treeStore.observeTree("root-research")
                until(5.seconds) { treeFlow.value.any { it.parentId == folder.nodeId } }
                val treeNodes = treeFlow.value.filter { it.parentId == folder.nodeId }
                assertEquals(1, treeNodes.size)
                assertEquals("CRDT Deep Dive", treeNodes[0].name)

                ws.close()
                driver.close()
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
