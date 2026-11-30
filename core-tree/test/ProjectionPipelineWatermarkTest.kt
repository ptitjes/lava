package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.TestDatabaseFactory
import io.github.ptitjes.lava.core.tree.ProjectionPipeline
import io.github.ptitjes.lava.core.tree.projection.TreeProjection
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import us.tractat.kuilt.crdt.ReplicaId

private data class WatermarkRow(
    val entityId: String,
    val lamport: Long,
    val hash: String,
)

private suspend fun readWatermark(database: LavaDatabase, entityId: String): WatermarkRow? {
    return database.withConnection { connection ->
        connection.prepare("SELECT entity_id, watermark_lamport, watermark_hash FROM projection_watermarks WHERE entity_id = ?").use { stmt ->
            stmt.bindText(1, entityId)
            if (stmt.step()) {
                WatermarkRow(
                    entityId = stmt.getText(0),
                    lamport = stmt.getLong(1),
                    hash = stmt.getText(2),
                )
            } else {
                null
            }
        }
    }
}

private fun makeMockTreeStore(): TreeStore {
    val treeStore = mock<TreeStore>(MockMode.autofill)
    every { treeStore.treeEvents } returns MutableSharedFlow()
    return treeStore
}

private fun makeMockDocumentStore(): DocumentStore {
    val documentStore = mock<DocumentStore>(MockMode.autofill)
    every { documentStore.documentEvents } returns MutableSharedFlow()
    return documentStore
}

val ProjectionPipelineWatermarkTest by testSuite {

    testSuite("Projection watermarks") {
        test("Watermarks track Lamport timestamps and prevent duplicate projections.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            TreeProjection.createTables(database)
            val pipeline =
                ProjectionPipeline(
                    store = InMemoryDurableStore(),
                    treeStore = makeMockTreeStore(),
                    documentStore = makeMockDocumentStore(),
                    database = database,
                    peerId = ReplicaId("peer-test"),
                )

            val rootId = RootId("ws-1")
            val node =
                TreeNodeItemState.Folder(
                    nodeId = "node-1",
                    rootId = rootId,
                    parentId = null,
                    name = "Test Folder",
                    sortOrder = 0.0,
                )

            pipeline.projectNode(rootId, node, causalWatermark = 5L)

            val watermark = readWatermark(database, "node-1")
            assertNotNull(watermark, "Watermark should be recorded after projection")
            assertEquals(5L, watermark.lamport, "Lamport timestamp should match projected value")
            assertTrue(watermark.hash.isNotEmpty(), "State hash should be recorded")

            pipeline.close()
            database.close()
        }

        test("Re-projecting the same node at the same or lower Lamport timestamp is a no-op.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            TreeProjection.createTables(database)
            val pipeline =
                ProjectionPipeline(
                    store = InMemoryDurableStore(),
                    treeStore = makeMockTreeStore(),
                    documentStore = makeMockDocumentStore(),
                    database = database,
                    peerId = ReplicaId("peer-test"),
                )

            val rootId = RootId("ws-1")
            val node =
                TreeNodeItemState.Folder(
                    nodeId = "node-1",
                    rootId = rootId,
                    parentId = null,
                    name = "Test Folder",
                    sortOrder = 0.0,
                )

            pipeline.projectNode(rootId, node, causalWatermark = 5L)
            val initialWatermark = readWatermark(database, "node-1")
            assertNotNull(initialWatermark)

            // Re-project the same node at the same or lower Lamport timestamp
            pipeline.projectNode(rootId, node, causalWatermark = 5L)
            pipeline.projectNode(rootId, node, causalWatermark = 3L)

            val afterWatermark = readWatermark(database, "node-1")
            assertNotNull(afterWatermark)
            assertEquals(
                initialWatermark.lamport,
                afterWatermark.lamport,
                "Watermark Lamport should not change for redundant projection",
            )

            pipeline.close()
            database.close()
        }

        test("Advancing Lamport timestamp updates the watermark.") {
            val database = TestDatabaseFactory.openInMemoryDatabase()
            TreeProjection.createTables(database)
            val pipeline =
                ProjectionPipeline(
                    store = InMemoryDurableStore(),
                    treeStore = makeMockTreeStore(),
                    documentStore = makeMockDocumentStore(),
                    database = database,
                    peerId = ReplicaId("peer-test"),
                )

            val rootId = RootId("ws-1")
            val originalNode =
                TreeNodeItemState.Folder(
                    nodeId = "node-1",
                    rootId = rootId,
                    parentId = null,
                    name = "Original",
                    sortOrder = 0.0,
                )

            pipeline.projectNode(rootId, originalNode, causalWatermark = 5L)
            val initialWatermark = readWatermark(database, "node-1")
            assertNotNull(initialWatermark)

            val renamedNode = originalNode.copy(name = "Renamed")
            pipeline.projectNode(rootId, renamedNode, causalWatermark = 8L)

            val afterWatermark = readWatermark(database, "node-1")
            assertNotNull(afterWatermark)
            assertEquals(8L, afterWatermark.lamport, "Watermark Lamport should advance")

            pipeline.close()
            database.close()
        }
    }
}
