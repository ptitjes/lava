package io.github.ptitjes.lava.core
import io.github.ptitjes.lava.core.text.Document

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.projection.TreeProjection
import io.github.ptitjes.lava.core.repository.ProjectionPipeline
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.flow.MutableSharedFlow
import us.tractat.kuilt.crdt.ReplicaId
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private data class WatermarkRow(
    val entityId: String,
    val lamport: Long,
    val hash: String,
)

private suspend fun createWatermarkTestDriver(): SqlDriver {
    val file = File.createTempFile("watermark_test_", ".db")
    file.deleteOnExit()
    val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
    TreeProjection.createTables(driver)
    return driver
}

private fun readWatermark(driver: SqlDriver, entityId: String): WatermarkRow? {
    return driver.executeQuery(
        identifier = null,
        sql = "SELECT entity_id, watermark_lamport, watermark_hash FROM projection_watermarks WHERE entity_id = '$entityId'",
        mapper = { cursor ->
            val hasRow = cursor.next().value
            if (hasRow) {
                QueryResult.Value(
                    WatermarkRow(
                        entityId = cursor.getString(0) ?: "",
                        lamport = cursor.getLong(1) ?: 0L,
                        hash = cursor.getString(2) ?: "",
                    ),
                )
            } else {
                QueryResult.Value(null)
            }
        },
        parameters = 0,
    ).value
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
            val driver = createWatermarkTestDriver()
            val pipeline =
                ProjectionPipeline(
                    store = InMemoryDurableStore(),
                    treeStore = makeMockTreeStore(),
                    documentStore = makeMockDocumentStore(),
                    projectionDriver = driver,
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

            val watermark = readWatermark(driver, "node-1")
            assertNotNull(watermark, "Watermark should be recorded after projection")
            assertEquals(5L, watermark.lamport, "Lamport timestamp should match projected value")
            assertTrue(watermark.hash.isNotEmpty(), "State hash should be recorded")

            pipeline.close()
            driver.close()
        }

        test("Re-projecting the same node at the same or lower Lamport timestamp is a no-op.") {
            val driver = createWatermarkTestDriver()
            val pipeline =
                ProjectionPipeline(
                    store = InMemoryDurableStore(),
                    treeStore = makeMockTreeStore(),
                    documentStore = makeMockDocumentStore(),
                    projectionDriver = driver,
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
            val initialWatermark = readWatermark(driver, "node-1")
            assertNotNull(initialWatermark)

            // Re-project the same node at the same or lower Lamport timestamp
            pipeline.projectNode(rootId, node, causalWatermark = 5L)
            pipeline.projectNode(rootId, node, causalWatermark = 3L)

            val afterWatermark = readWatermark(driver, "node-1")
            assertNotNull(afterWatermark)
            assertEquals(
                initialWatermark.lamport,
                afterWatermark.lamport,
                "Watermark Lamport should not change for redundant projection",
            )

            pipeline.close()
            driver.close()
        }

        test("Advancing Lamport timestamp updates the watermark.") {
            val driver = createWatermarkTestDriver()
            val pipeline =
                ProjectionPipeline(
                    store = InMemoryDurableStore(),
                    treeStore = makeMockTreeStore(),
                    documentStore = makeMockDocumentStore(),
                    projectionDriver = driver,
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
            val initialWatermark = readWatermark(driver, "node-1")
            assertNotNull(initialWatermark)

            val renamedNode = originalNode.copy(name = "Renamed")
            pipeline.projectNode(rootId, renamedNode, causalWatermark = 8L)

            val afterWatermark = readWatermark(driver, "node-1")
            assertNotNull(afterWatermark)
            assertEquals(8L, afterWatermark.lamport, "Watermark Lamport should advance")

            pipeline.close()
            driver.close()
        }
    }
}
