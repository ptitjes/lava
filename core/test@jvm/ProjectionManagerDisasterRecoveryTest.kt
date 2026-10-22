package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.SqliteTreeExpansionStorage
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.ext.tree.FileSystemDurableStore
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun createInMemorySqliteDriver(): SqlDriver {
    return JdbcSqliteDriver("jdbc:sqlite:file:proj_test_${System.nanoTime()}?mode=memory&cache=shared")
}

private fun createDiskSqliteDriver(file: File): SqlDriver {
    return JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
}

val ProjectionManagerDisasterRecoveryTest by testSuite {

    testSuite("Table clearing and state replay") {
        test("drops or clears existing SQLite tables before repopulating from authoritative CRDT snapshots.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            val root = engine.createRoot("Research", rootId = "root-res")
            val folder = root.createFolder("Papers")
            val docRef = root.createDocRef("CRDT Survey", "doc-crdt", "lava:type:markdown-ld", parentFolderId = folder.nodeId)

            val doc = engine.openDocument("doc-crdt", "root-res")
            doc.appendText("Conflict-free replicated data types provide strong eventual consistency {.schema:Concept}.")
            doc.save(store, "doc-crdt")
            engine.indexDocumentText("doc-crdt", "root-res", "CRDT Survey")
            engine.indexDocumentQuads("doc-crdt")
            engine.flushSearchIndex()
            engine.flushQuadStore()

            // Verify initial projection state
            assertEquals(1, engine.searchDocuments("eventual").size)
            assertEquals(1, engine.backlinks("schema:Concept").size)

            val projManager = engine.projectionManager
            assertNotNull(projManager)

            // Rebuild all projections
            projManager.rebuildAll()

            // Verify projections are intact after clear and replay
            val searchResults = engine.searchDocuments("eventual")
            assertEquals(1, searchResults.size)
            assertEquals("doc-crdt", searchResults[0].docId)

            val quads = engine.backlinks("schema:Concept")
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

            engine.close()
        }

        test("rebuilds multiple roots with nested hierarchies and aliases.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            val root1 = engine.createRoot("Workspace 1", rootId = "ws-1")
            val f1 = root1.createFolder("Folder A")
            root1.createDocRef("Doc 1", "doc-1", "markdown", parentFolderId = f1.nodeId)

            val root2 = engine.createRoot("Workspace 2", rootId = "ws-2")
            val f2 = root2.createFolder("Folder B")
            root2.createDocRef("Doc 2", "doc-2", "markdown", parentFolderId = f2.nodeId)

            val doc1 = engine.openDocument("doc-1", "ws-1")
            doc1.appendText("Content for document one")
            doc1.save(store, "doc-1")

            val doc2 = engine.openDocument("doc-2", "ws-2")
            doc2.appendText("Content for document two")
            doc2.save(store, "doc-2")

            val projManager = engine.projectionManager
            assertNotNull(projManager)
            projManager.rebuildAll()

            assertEquals(1, engine.searchDocuments("document one").size)
            assertEquals(1, engine.searchDocuments("document two").size)

            engine.close()
        }
    }

    testSuite("Watermark tracking and table repopulation") {
        test("repopulates tree_nodes, documents, fts_documents, and ld_quads with updated projection watermarks.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            val root = engine.createRoot("Engineering", rootId = "root-eng")
            val node = root.createDocRef("Architecture", "doc-arch", "markdown")

            val doc = engine.openDocument("doc-arch", "root-eng")
            doc.appendText("Lava {=http://lava.io/Engine}Engine{/} Architecture")
            doc.save(store, "doc-arch")

            val projManager = engine.projectionManager
            assertNotNull(projManager)
            projManager.rebuildAll()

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

            engine.close()
        }
    }

    testSuite("Query parity before and after rebuild") {
        test("full-text search, graph quad queries, and tree path resolution produce identical results.") {
            val driver = createInMemorySqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-a", userId = "user-a", projectionDriver = driver)

            val root = engine.createRoot("KnowledgeBase", rootId = "kb")
            val coreFolder = root.createFolder("Core")
            val docRef = root.createDocRef("Storage", "doc-storage", "markdown", parentFolderId = coreFolder.nodeId)

            val doc = engine.openDocument("doc-storage", "kb")
            doc.appendText("Storage Engine uses {.http://lava.io/DurableStore} and SQLite projections.")
            doc.save(store, "doc-storage")
            engine.indexDocumentText("doc-storage", "kb", "Storage")
            engine.indexDocumentQuads("doc-storage")
            engine.flushSearchIndex()
            engine.flushQuadStore()

            // Capture pre-rebuild query results
            val preSearch = engine.searchDocuments("Storage Engine")
            val preQuads = engine.backlinks("http://lava.io/DurableStore")
            val preCanonical = root.resolveCanonicalUrl("doc-storage")
            val prePathAlias = root.resolvePathAlias("lava:user-a/kb/Core/Storage")

            assertNotNull(preCanonical)
            assertNotNull(prePathAlias)
            assertEquals(1, preSearch.size)
            assertEquals(1, preQuads.size)

            // Perform complete rebuild
            engine.rebuildAllProjections()

            // Capture post-rebuild query results
            val postSearch = engine.searchDocuments("Storage Engine")
            val postQuads = engine.backlinks("http://lava.io/DurableStore")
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

            engine.close()
        }
    }

    testSuite("End-to-end disaster recovery") {
        test("forcefully deleting the SQLite file on disk and triggering engine startup restores complete search and query functionality.") {
            val tempDir = File(System.getProperty("java.io.tmpdir"), "lava_disaster_test_${System.nanoTime()}")
            tempDir.mkdirs()
            val dbFile = File(tempDir, "lava_projections.db")

            val store = InMemoryDurableStore()

            // Phase 1: Engine writes authoritative state and projects into SQLite disk database
            run {
                val driver = createDiskSqliteDriver(dbFile)
                val engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)

                val root = engine.createRoot("Personal", rootId = "root-pers")
                val notes = root.createFolder("Notes")
                root.createDocRef("Ideas", "doc-ideas", "markdown", parentFolderId = notes.nodeId)

                val doc = engine.openDocument("doc-ideas", "root-pers")
                doc.appendText("Exploring decentralized {.http://schema.org/Topic} with Kotlin Multiplatform.")
                doc.save(store, "doc-ideas")
                engine.indexDocumentText("doc-ideas", "root-pers", "Ideas")
                engine.indexDocumentQuads("doc-ideas")
                engine.flushSearchIndex()
                engine.flushQuadStore()

                // Verify healthy state
                assertEquals(1, engine.searchDocuments("decentralized").size)
                assertEquals(1, engine.backlinks("http://schema.org/Topic").size)

                engine.close()
                driver.close()
            }

            assertTrue(dbFile.exists(), "Database file must exist after first session")

            // Phase 2: Disaster scenario — forcefully delete the SQLite database file on disk!
            val deleted = dbFile.delete()
            assertTrue(deleted, "Database file must be deleted")
            assertFalse(dbFile.exists(), "Database file must not exist before self-healing")

            // Phase 3: Engine restart with a fresh/reconnected SQLite driver on disk
            run {
                val driver = createDiskSqliteDriver(dbFile)
                val engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)

                // Trigger self-healing projection rebuild
                engine.rebuildAllProjections()

                // Verify complete restoration of search and query capabilities with zero data loss
                val searchResults = engine.searchDocuments("decentralized")
                assertEquals(1, searchResults.size, "FTS5 search index must be completely restored")
                assertEquals("doc-ideas", searchResults[0].docId)
                assertTrue(searchResults[0].snippet.contains("decentralized"))

                val quads = engine.backlinks("http://schema.org/Topic")
                assertEquals(1, quads.size, "Quad store semantic index must be completely restored")
                assertEquals("http://schema.org/Topic", quads[0].obj)

                val root = engine.openRoot("root-pers")
                assertNotNull(root)
                val canonical = root.resolveCanonicalUrl("doc-ideas")
                assertNotNull(canonical, "Canonical URL resolution must be completely restored")
                assertEquals("doc-ideas", canonical.docId)

                val pathAlias = root.resolvePathAlias("lava:user-alpha/root-pers/Notes/Ideas")
                assertNotNull(pathAlias, "Path alias resolution must be completely restored")
                assertEquals("doc-ideas", pathAlias.targetDocId)

                engine.close()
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

                // Session 1: Create engine backed by disk store and disk SQLite database
                var driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                var engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                var expansionStorage = SqliteTreeExpansionStorage(driver)

                val root = engine.createRoot("Research Workspace", "root-research")
                val folder = root.createFolder("Articles")
                val docRef = root.createDocRef("CRDT Deep Dive", "doc-crdt", "markdown-ld", parentFolderId = folder.nodeId)
                val doc = engine.openDocument("doc-crdt", "root-research")
                doc.appendText("# CRDT Deep Dive\nExplaining state-based replication.")
                doc.save(store, "doc-crdt")

                // Update expansion state in SQLite
                expansionStorage.setNodeExpanded("root-research", folder.nodeId, true)
                val expandedBefore = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedBefore.contains(folder.nodeId))

                // Flush projections
                engine.projectionManager?.catchUp()

                val searchRes1 = engine.searchDocuments("replication")
                assertEquals(1, searchRes1.size)
                assertEquals("doc-crdt", searchRes1[0].docId)

                // Close Session 1
                engine.close()
                driver.close()

                // Session 2: Reopen from disk without deleting database
                driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                expansionStorage = SqliteTreeExpansionStorage(driver)

                // Verify folder expansion survived restart
                val expandedAfter = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedAfter.contains(folder.nodeId))

                // Verify search index survived restart
                val searchRes2 = engine.searchDocuments("replication")
                assertEquals(1, searchRes2.size)
                assertEquals("doc-crdt", searchRes2[0].docId)

                engine.close()
                driver.close()

                // Session 3: Disaster Recovery Simulation - Delete projection.db
                assertTrue(dbFile.delete())
                assertFalse(dbFile.exists())

                // Reopen with fresh empty SQLite DB - ProjectionManager catches up and reconstructs everything
                driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)

                // Catch-up / rebuild projections from authoritative FileSystemDurableStore
                engine.projectionManager?.catchUp()

                val searchRes3 = engine.searchDocuments("replication")
                assertEquals(1, searchRes3.size)
                assertEquals("doc-crdt", searchRes3[0].docId)

                val recoveredRoot = engine.openRoot("root-research")
                assertNotNull(recoveredRoot)
                val treeNodes = recoveredRoot.listChildren(folder.nodeId)
                assertEquals(1, treeNodes.size)
                assertEquals("CRDT Deep Dive", treeNodes[0].name)

                engine.close()
                driver.close()
                store.close()
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
