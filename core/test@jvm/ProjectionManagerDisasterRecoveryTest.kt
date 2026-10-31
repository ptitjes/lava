package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.SqliteTreeExpansionStorage
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.kotest.assertions.nondeterministic.until
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private fun createInMemorySqliteDriver(): SqlDriver {
    return JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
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

            ws.treeRepository.createRoot("Research", rootId = "root-res")
            val folder = ws.treeRepository.createFolder("root-res", "Papers")
            ws.treeRepository.createDocRef("root-res", "doc-crdt", "CRDT Survey", "lava:type:markdown-ld", folder.nodeId)

            ws.documentRepository.insertText("root-res", "doc-crdt", 0, "Conflict-free replicated data types provide strong eventual consistency {.schema:Concept}.")
            ws.projectionPipeline.flush()

            // Verify initial projection state
            assertEquals(1, ws.searchRepository.search("eventual").size)
            assertEquals(1, ws.projectionPipeline.backlinks("schema:Concept").size)

            // Rebuild all projections
            ws.projectionPipeline.rebuildAll()

            // Verify projections are intact after clear and replay
            val searchResults = ws.searchRepository.search("eventual")
            assertEquals(1, searchResults.size)
            assertEquals("doc-crdt", searchResults[0].docId)

            val quads = ws.projectionPipeline.backlinks("schema:Concept")
            assertEquals(1, quads.size)
            assertEquals("schema:Concept", quads[0].obj)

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

            ws.close()
        }

        test("rebuilds multiple roots with nested hierarchies and aliases.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            ws.treeRepository.createRoot("Workspace 1", rootId = "ws-1")
            val f1 = ws.treeRepository.createFolder("ws-1", "Folder A")
            ws.treeRepository.createDocRef("ws-1", "doc-1", "Doc 1", "markdown", f1.nodeId)

            ws.treeRepository.createRoot("Workspace 2", rootId = "ws-2")
            val f2 = ws.treeRepository.createFolder("ws-2", "Folder B")
            ws.treeRepository.createDocRef("ws-2", "doc-2", "Doc 2", "markdown", f2.nodeId)

            ws.documentRepository.insertText("ws-1", "doc-1", 0, "Content for document one")
            ws.documentRepository.insertText("ws-2", "doc-2", 0, "Content for document two")
            ws.projectionPipeline.flush()

            ws.projectionPipeline.rebuildAll()

            assertEquals(1, ws.searchRepository.search("document one").size)
            assertEquals(1, ws.searchRepository.search("document two").size)

            ws.close()
        }
    }

    testSuite("Watermark tracking and table repopulation") {
        test("repopulates tree_nodes, documents, fts_documents, and ld_quads with updated projection watermarks.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            ws.treeRepository.createRoot("Engineering", rootId = "root-eng")
            val node = ws.treeRepository.createDocRef("root-eng", "doc-arch", "Architecture", "markdown", null)

            ws.documentRepository.insertText("root-eng", "doc-arch", 0, "Lava {=http://lava.io/Engine}Engine{/} Architecture")
            ws.projectionPipeline.flush()

            ws.projectionPipeline.rebuildAll()

            // Verify projection_watermarks table has entries for both node and document
            val watermarks = mutableMapOf<String, Long>()
            driver.executeQuery(0, "SELECT entity_id, watermark_lamport FROM projection_watermarks", { cur ->
                while (cur.next().value) {
                    val entityId = cur.getString(0) ?: continue
                    val lamport = cur.getLong(1) ?: 0L
                    watermarks[entityId] = lamport
                }
                app.cash.sqldelight.db.QueryResult.Value(Unit)
            }, 0)

            assertTrue(watermarks.containsKey(node.nodeId), "Watermark for tree node must exist")
            assertTrue(watermarks.containsKey("doc-arch"), "Watermark for document must exist")

            ws.close()
        }
    }

    testSuite("Query parity before and after rebuild") {
        test("full-text search, graph quad queries, and tree path resolution produce identical results.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val ws = TestLavaWorkspace(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            ws.treeRepository.createRoot("KnowledgeBase", rootId = "kb")
            val coreFolder = ws.treeRepository.createFolder("kb", "Core")
            ws.treeRepository.createDocRef("kb", "doc-storage", "Storage", "markdown", coreFolder.nodeId)

            ws.documentRepository.insertText("kb", "doc-storage", 0, "Storage Engine uses {.http://lava.io/DurableStore} and SQLite projections.")
            ws.projectionPipeline.flush()

            val root = requireNotNull(ws.treeRepository.getInternalRootForTesting("kb"))
            // Capture pre-rebuild query results
            val preSearch = ws.searchRepository.search("Storage Engine")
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
            val postSearch = ws.searchRepository.search("Storage Engine")
            val postQuads = ws.projectionPipeline.backlinks("http://lava.io/DurableStore")
            val postCanonical = root.resolveCanonicalUrl("doc-storage")
            val postPathAlias = root.resolvePathAlias("lava:user-a/kb/Core/Storage")

            // Assert 100% parity
            assertEquals(preSearch.size, postSearch.size)
            assertEquals(preSearch[0].docId, postSearch[0].docId)
            assertEquals(preSearch[0].snippet, postSearch[0].snippet)

            assertEquals(preQuads.size, postQuads.size)
            assertEquals(preQuads[0].subject, postQuads[0].subject)
            assertEquals(preQuads[0].predicate, postQuads[0].predicate)
            assertEquals(preQuads[0].obj, postQuads[0].obj)

            assertEquals(preCanonical, postCanonical)
            assertEquals(prePathAlias, postPathAlias)

            ws.close()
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

                ws.treeRepository.createRoot("Personal", rootId = "root-pers")
                val notes = ws.treeRepository.createFolder("root-pers", "Notes")
                ws.treeRepository.createDocRef("root-pers", "doc-ideas", "Ideas", "markdown", notes.nodeId)

                ws.documentRepository.insertText("root-pers", "doc-ideas", 0, "Exploring decentralized {.http://schema.org/Topic} with Kotlin Multiplatform.")
                ws.projectionPipeline.flush()

                // Verify healthy state
                assertEquals(1, ws.searchRepository.search("decentralized").size)
                assertEquals(1, ws.projectionPipeline.backlinks("http://schema.org/Topic").size)

                ws.close()
                driver.close()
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

                // Trigger self-healing projection rebuild
                ws.projectionPipeline.rebuildAll()

                // Verify complete restoration of search and query capabilities with zero data loss
                val searchResults = ws.searchRepository.search("decentralized")
                assertEquals(1, searchResults.size, "FTS5 search index must be completely restored")
                assertEquals("doc-ideas", searchResults[0].docId)
                assertTrue(searchResults[0].snippet.contains("decentralized"))

                val quads = ws.projectionPipeline.backlinks("http://schema.org/Topic")
                assertEquals(1, quads.size, "Quad store semantic index must be completely restored")
                assertEquals("http://schema.org/Topic", quads[0].obj)

                ws.treeRepository.getOrOpenRoot("root-pers")
                val root = requireNotNull(ws.treeRepository.getInternalRootForTesting("root-pers"))
                val canonical = root.resolveCanonicalUrl("doc-ideas")
                assertNotNull(canonical, "Canonical URL resolution must be completely restored")
                assertEquals("doc-ideas", canonical.docId)

                val pathAlias = root.resolvePathAlias("lava:user-alpha/root-pers/Notes/Ideas")
                assertNotNull(pathAlias, "Path alias resolution must be completely restored")
                assertEquals("doc-ideas", pathAlias.targetDocId)

                ws.close()
                driver.close()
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

                ws.treeRepository.createRoot("Research Workspace", "root-research")
                val folder = ws.treeRepository.createFolder("root-research", "Articles")
                ws.treeRepository.createDocRef("root-research", "doc-crdt", "CRDT Deep Dive", "markdown-ld", folder.nodeId)
                ws.documentRepository.insertText("root-research", "doc-crdt", 0, "# CRDT Deep Dive\nExplaining state-based replication.")

                // Update expansion state in SQLite
                expansionStorage.setNodeExpanded("root-research", folder.nodeId, true)
                val expandedBefore = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedBefore.contains(folder.nodeId))

                // Flush projections
                ws.projectionPipeline.catchUp()

                val searchRes1 = ws.searchRepository.search("replication")
                assertEquals(1, searchRes1.size)
                assertEquals("doc-crdt", searchRes1[0].docId)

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
                val searchRes2 = ws.searchRepository.search("replication")
                assertEquals(1, searchRes2.size)
                assertEquals("doc-crdt", searchRes2[0].docId)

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

                val searchRes3 = ws.searchRepository.search("replication")
                assertEquals(1, searchRes3.size)
                assertEquals("doc-crdt", searchRes3[0].docId)

                ws.treeRepository.getOrOpenRoot("root-research")
                val treeFlow = ws.treeRepository.observeTree("root-research")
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
