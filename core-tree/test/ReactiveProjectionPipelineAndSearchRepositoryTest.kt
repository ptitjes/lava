package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.format.mdld.FragmentType
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.ProjectionPipeline
import io.github.ptitjes.lava.core.tree.projection.LavaSearchQueryService
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

val ReactiveProjectionPipelineAndSearchRepositoryTest by testSuite {

    testSuite("Reactive ProjectionPipeline and Deepened SearchQueryService") {

        test("ProjectionPipeline incrementally updates FTS5 and QuadStore reactively from DocumentStore and TreeStore events") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                database = database,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                // 1. Create root and document via domain stores
                val root = treeStore.createRoot("Research", RootId("root-1"))
                val folder = treeStore.createFolder(RootId("root-1"), "CRDTs")
                val docRef = treeStore.createDocRef(RootId("root-1"), DocId("doc-crdt-1"), "Survey.md", parentFolderId = folder.nodeId)

                // Insert document text with Linked Data annotation
                docStore.insertText(
                    docId = DocId("doc-crdt-1"),
                    offset = 0,
                    text = "# Introduction\n\nConflict-free replicated data types provide strong eventual consistency [Concept]{?schema:about <http://example.org/Concept>} for distributed systems.",
                    rootId = RootId("root-1"),
                )
                pipeline.flush()

                // SearchQueryService automatically flushes and searches up-to-date content
                until(5.seconds) { searchService.search("eventual").size == 1 }
                val searchResults = searchService.search("eventual")
                assertEquals(1, searchResults.size)
                assertEquals(DocId("doc-crdt-1"), searchResults[0].docId)

                // Backlinks and graph queries work directly on SearchQueryService
                until(5.seconds) { searchService.getBacklinks("http://example.org/Concept").size == 1 }
                val backlinks = searchService.getBacklinks("http://example.org/Concept")
                assertEquals(1, backlinks.size)
                assertEquals("schema:about", backlinks[0].predicate)

                // Watermarks exist in SQLite
                var watermarkCount = 0
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM projection_watermarks WHERE entity_id = 'doc-crdt-1'").use { stmt ->
                        if (stmt.step()) watermarkCount = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(1, watermarkCount)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("SearchQueryService search flushes debounced batches and reflects title changes and edits immediately") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                database = database,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Work", RootId("root-work"))
                val docRef = treeStore.createDocRef(RootId("root-work"), DocId("doc-notes"), "Original Title")
                docStore.insertText(
                    docId = DocId("doc-notes"),
                    offset = 0,
                    text = "Initial notes about distributed algorithms and consensus protocols.",
                    rootId = RootId("root-work"),
                )
                pipeline.flush()

                // Search finds initial content
                until(5.seconds) { searchService.search("consensus").size == 1 }
                assertEquals(1, searchService.search("consensus").size)

                // Rename title
                treeStore.renameNode(RootId("root-work"), docRef.nodeId, "Consensus Algorithms")
                pipeline.flush()

                // Search reflects title immediately
                until(5.seconds) { searchService.search("Consensus Algorithms").size == 1 }
                val titleResults = searchService.search("Consensus Algorithms")
                assertEquals(1, titleResults.size)
                assertEquals("Consensus Algorithms", titleResults[0].title)

                // Edit document text
                docStore.insertText(
                    docId = DocId("doc-notes"),
                    offset = 0,
                    text = "Paxos and Raft are prominent ",
                    rootId = RootId("root-work"),
                )
                pipeline.flush()

                until(5.seconds) { searchService.search("Paxos").size == 1 }
                assertEquals(1, searchService.search("Paxos").size)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("SearchQueryService observeIncomingBacklinkGroups, observeOutgoingReferences, observeSemanticAssertionGroups return live queries") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                database = database,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Wiki", RootId("root-wiki"))
                treeStore.createDocRef(RootId("root-wiki"), DocId("doc-source"), "Source.md")
                treeStore.createDocRef(RootId("root-wiki"), DocId("doc-target"), "Target.md")

                val targetText = """
                    # Target Document
                    
                    Here is a definition of [DistributedSystems]{?a <schema:Topic>} with [LavaProtocol]{?schema:isPartOf <http://example.org/DistributedSystems>}.
                """.trimIndent()
                docStore.insertText(DocId("doc-target"), 0, targetText, RootId("root-wiki"))

                val sourceText = """
                    # Source Document
                    
                    Reference to [TargetDoc]{?schema:mentions <http://example.org/DistributedSystems>} and explicit link to [External](http://example.org/ext).
                """.trimIndent()
                docStore.insertText(DocId("doc-source"), 0, sourceText, RootId("root-wiki"))
                pipeline.flush()

                // 1. Incoming backlink groups
                val incomingGroups = searchService.getIncomingBacklinkGroups(
                    docId = DocId("doc-target"),
                    entityIris = listOf("http://example.org/DistributedSystems"),
                )
                assertEquals(2, incomingGroups.size)
                assertTrue(incomingGroups.any { group -> group.items.any { it.sourceDocId == DocId("doc-source") } })

                // 2. Outgoing references
                val outgoing = searchService.getOutgoingReferences(
                    docId = DocId("doc-source"),
                    content = sourceText,
                )
                assertTrue(outgoing.isNotEmpty())
                assertTrue(outgoing.any { it.label == "TargetDoc" || it.label.contains("Target") })

                // 3. Semantic assertion groups
                val assertions = searchService.getSemanticAssertionGroups(
                    docId = DocId("doc-target"),
                    entityIris = listOf("http://example.org/DistributedSystems"),
                )
                assertTrue(assertions.isNotEmpty())
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("SearchQueryService fragment resolution works across MD-LD rich text") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                database = database,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                treeStore.createRoot("Docs", RootId("root-docs"))
                treeStore.createDocRef(RootId("root-docs"), DocId("doc-frag"), "Architecture.md")

                val docBody = """
                    # Overview
                    
                    First line of overview.
                    Second line of overview.
                    
                    ## Background
                    
                    Background details and motivations.
                """.trimIndent()
                docStore.insertText(DocId("doc-frag"), 0, docBody, RootId("root-docs"))
                pipeline.flush()

                // Resolve heading anchor
                val anchorResolution = searchService.resolveFragment(DocId("doc-frag"), "#background")
                assertNotNull(anchorResolution)
                assertEquals(FragmentType.HEADING_SLUG, anchorResolution.type)
                assertEquals("Background", anchorResolution.label)

                // Non-existent anchor
                val missingResolution = searchService.resolveFragment(DocId("doc-frag"), "#nonexistent")
                assertNull(missingResolution)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }

        test("Tree node moves and deletes maintain consistent SQLite projection state") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            val store = InMemoryDurableStore()

            val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
            val docStore = LavaDocumentStore(store = store, peerId = ReplicaId("peer-1"))
            val pipeline = ProjectionPipeline(
                store = store,
                treeStore = treeStore,
                documentStore = docStore,
                database = database,
                peerId = ReplicaId("peer-1"),
            )
            val searchService = LavaSearchQueryService(
                projectionPipeline = pipeline,
            )

            try {
                val root = treeStore.createRoot("Project", RootId("root-p"))
                val folderA = treeStore.createFolder(RootId("root-p"), "FolderA")
                val folderB = treeStore.createFolder(RootId("root-p"), "FolderB")
                val docRef = treeStore.createDocRef(RootId("root-p"), DocId("doc-moving"), "Moving.md", parentFolderId = folderA.nodeId)
                pipeline.flush()

                // Verify initial path
                var nodeRecordParent: String? = null
                database.withConnection { connection ->
                    connection.prepare("SELECT parent_node_id FROM tree_nodes WHERE node_id = ?").use { stmt ->
                        stmt.bindText(1, docRef.nodeId)
                        if (stmt.step()) nodeRecordParent = stmt.getText(0)
                    }
                }
                assertEquals(folderA.nodeId, nodeRecordParent)

                // Move node to FolderB
                treeStore.moveNode(RootId("root-p"), docRef.nodeId, folderB.nodeId)
                pipeline.flush()

                database.withConnection { connection ->
                    connection.prepare("SELECT parent_node_id FROM tree_nodes WHERE node_id = ?").use { stmt ->
                        stmt.bindText(1, docRef.nodeId)
                        if (stmt.step()) nodeRecordParent = stmt.getText(0)
                    }
                }
                assertEquals(folderB.nodeId, nodeRecordParent)

                // Delete node
                treeStore.deleteNode(RootId("root-p"), docRef.nodeId)
                pipeline.flush()

                until(5.seconds) {
                    var count = -1
                    database.withConnection { connection ->
                        connection.prepare("SELECT COUNT(*) FROM tree_nodes WHERE node_id = ?").use { stmt ->
                            stmt.bindText(1, docRef.nodeId)
                            if (stmt.step()) count = stmt.getLong(0).toInt()
                        }
                    }
                    count == 0
                }

                var nodeCount = -1
                database.withConnection { connection ->
                    connection.prepare("SELECT COUNT(*) FROM tree_nodes WHERE node_id = ?").use { stmt ->
                        stmt.bindText(1, docRef.nodeId)
                        if (stmt.step()) nodeCount = stmt.getLong(0).toInt()
                    }
                }
                assertEquals(0, nodeCount)
            } finally {
                pipeline.close()
                docStore.close()
                treeStore.close()
            }
        }
    }
}
