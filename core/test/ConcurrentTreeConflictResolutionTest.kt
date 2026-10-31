package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.projection.TreeProjection
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaRoot
import io.github.ptitjes.lava.core.tree.ReplicatedTree
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

// -----------------------------------------------------------------------
// Test helpers
// -----------------------------------------------------------------------

private fun syncTrees(rootA: LavaRoot, rootB: LavaRoot) {
    rootA.tree.piece(rootB.tree)
    rootB.tree.piece(rootA.tree)
}

private fun syncTo(source: LavaRoot, target: LavaRoot) {
    target.tree.piece(source.tree)
}

private fun collectTopology(root: LavaRoot): List<Triple<String, String, String>> {
    val allNodeIds = mutableSetOf<String>()
    fun collectChildren(parent: String) {
        for (childId in root.tree.childrenOf(parent)) {
            allNodeIds.add(childId)
            collectChildren(childId)
        }
    }
    collectChildren(ReplicatedTree.ROOT_ID)

    val result = mutableListOf<Triple<String, String, String>>()
    for (nodeId in allNodeIds) {
        val kind = root.tree.getKind(nodeId) ?: continue
        val meta = root.tree.getMetadata(nodeId) ?: continue
        val parent = root.tree.parentOf(nodeId) ?: ReplicatedTree.ROOT_ID
        val kindLabel = when (kind) {
            is LavaNodeKind.Folder -> "Folder"
            is LavaNodeKind.DocRef -> "DocRef"
            is LavaNodeKind.DocAlias -> "DocAlias"
        }
        result.add(Triple(nodeId, parent, "${kindLabel}:${meta.name}"))
    }
    return result.sortedBy { it.first }
}

// -----------------------------------------------------------------------
// In-memory SQLite driver for watermark testing
// -----------------------------------------------------------------------

private data class WatermarkRecord(
    val entityId: String,
    val lamport: Long,
    val hash: String,
)

private class InMemorySqlDriver : SqlDriver {
    private val watermarks = mutableMapOf<String, WatermarkRecord>()

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ) = QueryResult.Value(executeImpl(sql))

    private fun executeImpl(sql: String): Long {
        val upper = sql.uppercase()

        if (upper.contains("CREATE TABLE")) {
            return 0L
        }

        if (upper.contains("PROJECTION_WATERMARKS") && upper.contains("INSERT")) {
            val entityId = extractEntityId(sql)
            val lamportStr = extractLamport(sql)
            val hash = extractHash(sql)
            if (entityId != null && lamportStr != null && hash != null) {
                val lamport = lamportStr.toLongOrNull() ?: 0L
                val existing = watermarks[entityId]
                watermarks[entityId] = WatermarkRecord(
                    entityId = entityId,
                    lamport = if (existing != null) maxOf(existing.lamport, lamport) else lamport,
                    hash = hash,
                )
            }
            return 0L
        }

        if (upper.contains("INSERT INTO")) {
            return 0L
        }

        if (upper.startsWith("DELETE")) {
            return 0L
        }

        return 0L
    }

    private fun extractEntityId(sql: String): String? {
        // The SQL is: INSERT INTO projection_watermarks (...) VALUES ('<entityId>', <lamport>, '<hash>', <timestamp>)
        // Find the VALUES clause and extract the first quoted string
        val valuesIdx = sql.indexOf("VALUES (")
        if (valuesIdx == -1) return null
        val afterValues = sql.substring(valuesIdx + 8).trimStart()
        if (!afterValues.startsWith("'")) return null
        val end = afterValues.indexOf("'", 1)
        if (end == -1) return null
        return afterValues.substring(1, end)
    }

    private fun extractLamport(sql: String): String? {
        // After VALUES ('<entityId>', <lamport>, '<hash>', <timestamp>)
        val valuesIdx = sql.indexOf("VALUES (")
        if (valuesIdx == -1) return null
        val afterValues = sql.substring(valuesIdx + 8).trimStart()
        // Skip first quoted value (entity_id)
        if (!afterValues.startsWith("'")) return null
        val firstEnd = afterValues.indexOf("'", 1)
        if (firstEnd == -1) return null
        val afterFirst = afterValues.substring(firstEnd + 1).trimStart(',', ' ')
        // Next value is the lamport (a number)
        return afterFirst.takeWhile { it.isDigit() || it == '-' }
    }

    private fun extractHash(sql: String): String? {
        // After VALUES ('<entityId>', <lamport>, '<hash>', <timestamp>)
        val valuesIdx = sql.indexOf("VALUES (")
        if (valuesIdx == -1) return null
        val afterValues = sql.substring(valuesIdx + 8).trimStart()
        // Skip first quoted value (entity_id)
        if (!afterValues.startsWith("'")) return null
        val firstEnd = afterValues.indexOf("'", 1)
        if (firstEnd == -1) return null
        val afterFirst = afterValues.substring(firstEnd + 1).trimStart(',', ' ')
        // Skip lamport number
        val afterLamport = afterFirst.dropWhile { it.isDigit() || it == '-' }.trimStart(',', ' ')
        // Next is the hash (quoted string)
        if (!afterLamport.startsWith("'")) return null
        val hashEnd = afterLamport.indexOf("'", 1)
        if (hashEnd == -1) return null
        return afterLamport.substring(1, hashEnd)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val cursor = InMemoryCursor(sql, watermarks)
        return mapper(cursor)
    }

    override fun newTransaction() = throw UnsupportedOperationException()
    override fun currentTransaction(): app.cash.sqldelight.Transacter.Transaction? = null
    override fun addListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) {}
    override fun removeListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) {}
    override fun notifyListeners(vararg queryKeys: String) {}
    override fun close() {}

    fun readWatermark(entityId: String): WatermarkRecord? = watermarks[entityId]
}

private class InMemoryCursor(
    private val sql: String,
    private val watermarks: Map<String, WatermarkRecord>,
) : SqlCursor {
    private var hasRow = false
    private var positioned = false

    init {
        if (sql.uppercase().contains("PROJECTION_WATERMARKS")) {
            val entityId = runCatching {
                val idx = sql.indexOf("entity_id = '")
                if (idx == -1) return@runCatching null
                val start = idx + 13
                val end = sql.indexOf("'", start)
                if (end == -1) return@runCatching null
                sql.substring(start, end)
            }.getOrNull()
            hasRow = entityId != null && watermarks.containsKey(entityId)
        }
    }

    override fun next(): QueryResult<Boolean> {
        if (positioned) return QueryResult.Value(false)
        positioned = true
        return QueryResult.Value(hasRow)
    }

    override fun getString(index: Int): String? = null

    override fun getLong(index: Int): Long? {
        if (!hasRow || !positioned) return null
        val entityId = runCatching {
            val idx = sql.indexOf("entity_id = '")
            if (idx == -1) return@runCatching null
            val start = idx + 13
            val end = sql.indexOf("'", start)
            if (end == -1) return@runCatching null
            sql.substring(start, end)
        }.getOrNull()
        return watermarks[entityId]?.lamport
    }

    override fun getBytes(index: Int): ByteArray? = null
    override fun getDouble(index: Int): Double? = null
    override fun getBoolean(index: Int): Boolean? = null
}

// -----------------------------------------------------------------------
// Test suites
// -----------------------------------------------------------------------

val ConcurrentTreeConflictResolutionTest by testSuite {

    // -----------------------------------------------------------------------
    // 1. Concurrent cross-moves (cycle-safe resolution)
    // -----------------------------------------------------------------------
    testSuite("Concurrent cross-moves") {
        test("Peer A moves Folder1 into Folder2 while Peer B moves Folder2 into Folder1 — resolves cycle-safely.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeRepoA = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeA, peerId = "peer-a")
            val treeRepoB = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeB, peerId = "peer-b")

            treeRepoA.createRoot("Shared Root", rootId = "shared-root")
            treeRepoB.createRoot("Shared Root", rootId = "shared-root")
            val rootA = requireNotNull(treeRepoA.getInternalRootForTesting("shared-root"))
            val rootB = requireNotNull(treeRepoB.getInternalRootForTesting("shared-root"))

            // Both peers create the same two folders at root level
            val folder1A = rootA.createFolder("Folder1", sortOrder = 0.0)
            val folder2A = rootA.createFolder("Folder2", sortOrder = 1.0)
            syncTo(rootA, rootB)

            val folder1Id = folder1A.nodeId
            val folder2Id = folder2A.nodeId

            // Peer A: move Folder1 into Folder2
            rootA.move(folder1Id, folder2Id)

            // Peer B: move Folder2 into Folder1 (concurrent — would create a cycle)
            rootB.move(folder2Id, folder1Id)

            // Sync both directions
            syncTrees(rootA, rootB)

            // Both peers converge to identical topology
            val topologyA = collectTopology(rootA)
            val topologyB = collectTopology(rootB)
            assertEquals(topologyA, topologyB, "Peers must converge to identical tree topology")

            // Verify no cycle
            val folder1ParentA = rootA.tree.parentOf(folder1Id)
            val folder2ParentA = rootA.tree.parentOf(folder2Id)

            if (folder1ParentA == folder2Id) {
                assertTrue(folder2ParentA == ReplicatedTree.ROOT_ID, "Folder2 must be at root if Folder1 is inside it")
            } else if (folder2ParentA == folder1Id) {
                assertTrue(folder1ParentA == ReplicatedTree.ROOT_ID, "Folder1 must be at root if Folder2 is inside it")
            } else {
                assertTrue(folder1ParentA == ReplicatedTree.ROOT_ID && folder2ParentA == ReplicatedTree.ROOT_ID)
            }

            // Same invariant on Peer B
            val folder1ParentB = rootB.tree.parentOf(folder1Id)
            val folder2ParentB = rootB.tree.parentOf(folder2Id)
            assertEquals(folder1ParentA, folder1ParentB, "Folder1 parent must match across peers")
            assertEquals(folder2ParentA, folder2ParentB, "Folder2 parent must match across peers")
        }

        test("Concurrent cross-moves with nested children preserve subtree integrity.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeRepoA = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeA, peerId = "peer-a")
            val treeRepoB = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeB, peerId = "peer-b")

            treeRepoA.createRoot("Shared Root", rootId = "shared-root")
            treeRepoB.createRoot("Shared Root", rootId = "shared-root")
            val rootA = requireNotNull(treeRepoA.getInternalRootForTesting("shared-root"))
            val rootB = requireNotNull(treeRepoB.getInternalRootForTesting("shared-root"))

            val folder1A = rootA.createFolder("Folder1", sortOrder = 0.0)
            val folder2A = rootA.createFolder("Folder2", sortOrder = 1.0)
            rootA.createFolder("ChildOf1", parentFolderId = folder1A.nodeId, sortOrder = 0.0)
            rootA.createFolder("ChildOf2", parentFolderId = folder2A.nodeId, sortOrder = 0.0)
            syncTo(rootA, rootB)

            val folder1Id = folder1A.nodeId
            val folder2Id = folder2A.nodeId

            // Concurrent cross-moves
            rootA.move(folder1Id, folder2Id)
            rootB.move(folder2Id, folder1Id)

            syncTrees(rootA, rootB)

            // Children remain under their original parents
            val childOf1 = rootA.listChildren(folder1Id).find { it.name == "ChildOf1" }
            val childOf2 = rootA.listChildren(folder2Id).find { it.name == "ChildOf2" }
            assertNotNull(childOf1, "ChildOf1 must remain under Folder1")
            assertNotNull(childOf2, "ChildOf2 must remain under Folder2")

            // Same on Peer B
            val childOf1B = rootB.listChildren(folder1Id).find { it.name == "ChildOf1" }
            val childOf2B = rootB.listChildren(folder2Id).find { it.name == "ChildOf2" }
            assertNotNull(childOf1B)
            assertNotNull(childOf2B)

            assertEquals(collectTopology(rootA), collectTopology(rootB))
        }
    }

    // -----------------------------------------------------------------------
    // 2. Concurrent renames (LWW resolution)
    // -----------------------------------------------------------------------
    testSuite("Concurrent renames") {
        test("Concurrent renames of the same node resolve deterministically via LWWMap.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeRepoA = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeA, peerId = "peer-a")
            val treeRepoB = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeB, peerId = "peer-b")

            treeRepoA.createRoot("Shared Root", rootId = "shared-root")
            treeRepoB.createRoot("Shared Root", rootId = "shared-root")
            val rootA = requireNotNull(treeRepoA.getInternalRootForTesting("shared-root"))
            val rootB = requireNotNull(treeRepoB.getInternalRootForTesting("shared-root"))

            rootA.createFolder("Original", sortOrder = 0.0)
            syncTo(rootA, rootB)

            val folderId = rootA.listChildren()[0].nodeId

            // Peer A renames to "NameA"
            rootA.rename(folderId, "NameA")
            // Peer B renames to "NameB" (concurrent)
            rootB.rename(folderId, "NameB")

            syncTrees(rootA, rootB)

            val nameA = rootA.listChildren().find { it.nodeId == folderId }?.name
            val nameB = rootB.listChildren().find { it.nodeId == folderId }?.name
            assertNotNull(nameA)
            assertNotNull(nameB)
            assertEquals(nameA, nameB, "Concurrent renames must converge to the same name")
            assertTrue(
                nameA == "NameA" || nameA == "NameB",
                "Final name must be one of the concurrent rename values",
            )
        }

        test("Three-way concurrent renames converge deterministically.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()
            val storeC = InMemoryDurableStore()

            val treeRepoA = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeA, peerId = "peer-a")
            val treeRepoB = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeB, peerId = "peer-b")
            val treeRepoC = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeC, peerId = "peer-c")

            treeRepoA.createRoot("Shared", rootId = "shared")
            treeRepoB.createRoot("Shared", rootId = "shared")
            treeRepoC.createRoot("Shared", rootId = "shared")
            val rootA = requireNotNull(treeRepoA.getInternalRootForTesting("shared"))
            val rootB = requireNotNull(treeRepoB.getInternalRootForTesting("shared"))
            val rootC = requireNotNull(treeRepoC.getInternalRootForTesting("shared"))

            rootA.createFolder("Original", sortOrder = 0.0)
            syncTo(rootA, rootB)
            syncTo(rootA, rootC)

            val folderId = rootA.listChildren()[0].nodeId

            rootA.rename(folderId, "Alpha")
            rootB.rename(folderId, "Beta")
            rootC.rename(folderId, "Gamma")

            // Full mesh sync
            syncTo(rootA, rootB); syncTo(rootA, rootC)
            syncTo(rootB, rootA); syncTo(rootB, rootC)
            syncTo(rootC, rootA); syncTo(rootC, rootB)

            val nameA = rootA.listChildren().find { it.nodeId == folderId }?.name
            val nameB = rootB.listChildren().find { it.nodeId == folderId }?.name
            val nameC = rootC.listChildren().find { it.nodeId == folderId }?.name

            assertNotNull(nameA)
            assertNotNull(nameB)
            assertNotNull(nameC)
            assertEquals(nameA, nameB, "Peer A and B must agree")
            assertEquals(nameB, nameC, "Peer B and C must agree")
            assertTrue(
                nameA == "Alpha" || nameA == "Beta" || nameA == "Gamma",
                "Final name must be one of the concurrent rename values",
            )
        }
    }

    // -----------------------------------------------------------------------
    // 3. Projection watermarks
    // -----------------------------------------------------------------------
    testSuite("Projection watermarks") {
        test("Watermarks track Lamport timestamps and prevent duplicate projections.") {
            val store = InMemoryDurableStore()
            val driver = InMemorySqlDriver()
            TreeProjection.createTables(driver)

            val ws = TestLavaWorkspace(
                store = store,
                peerId = "peer-test",
                userId = "user-test",
                projectionDriver = driver,
            )
            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            val folder = ws.treeRepository.createFolder(root.rootId, "Test Folder", sortOrder = 0.0)

            until(5.seconds) { driver.readWatermark(folder.nodeId) != null }
            val watermark = driver.readWatermark(folder.nodeId)
            assertNotNull(watermark, "Watermark should be recorded after projection")
            assertTrue(watermark.lamport > 0, "Lamport timestamp should be positive")
            assertNotNull(watermark.hash, "State hash should be recorded")
            ws.close()
        }

        test("Re-projecting the same node at the same Lamport timestamp is a no-op.") {
            val store = InMemoryDurableStore()
            val driver = InMemorySqlDriver()
            TreeProjection.createTables(driver)

            val ws = TestLavaWorkspace(
                store = store,
                peerId = "peer-test",
                userId = "user-test",
                projectionDriver = driver,
            )
            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            val folder = ws.treeRepository.createFolder(root.rootId, "Test Folder", sortOrder = 0.0)

            until(5.seconds) { driver.readWatermark(folder.nodeId) != null }
            val initialWatermark = driver.readWatermark(folder.nodeId)
            assertNotNull(initialWatermark)

            // Re-project the same node (simulating a redundant projection call)
            val internalRoot = requireNotNull(ws.treeRepository.getInternalRootForTesting("ws-1"))
            projectNodeForTest(driver, internalRoot, folder.nodeId)

            val afterWatermark = driver.readWatermark(folder.nodeId)
            assertNotNull(afterWatermark)
            assertEquals(
                initialWatermark.lamport,
                afterWatermark.lamport,
                "Watermark Lamport should not change for redundant projection",
            )
            ws.close()
        }

        test("Renaming a node advances the watermark Lamport timestamp.") {
            val store = InMemoryDurableStore()
            val driver = InMemorySqlDriver()
            TreeProjection.createTables(driver)

            val ws = TestLavaWorkspace(
                store = store,
                peerId = "peer-test",
                userId = "user-test",
                projectionDriver = driver,
            )
            val root = ws.treeRepository.createRoot("Workspace", rootId = "ws-1")
            val folder = ws.treeRepository.createFolder(root.rootId, "Original", sortOrder = 0.0)

            until(5.seconds) { driver.readWatermark(folder.nodeId) != null }
            val initialWatermark = driver.readWatermark(folder.nodeId)
            assertNotNull(initialWatermark)

            ws.treeRepository.renameNode(root.rootId, folder.nodeId, "Renamed")

            until(5.seconds) {
                val wm = driver.readWatermark(folder.nodeId)
                wm != null && wm.lamport > initialWatermark.lamport
            }
            val afterWatermark = driver.readWatermark(folder.nodeId)
            assertNotNull(afterWatermark)
            assertTrue(
                afterWatermark.lamport > initialWatermark.lamport,
                "Watermark Lamport should advance after rename",
            )
            ws.close()
        }
    }

    // -----------------------------------------------------------------------
    // 4. End-to-end convergence tests
    // -----------------------------------------------------------------------
    testSuite("End-to-end convergence") {
        test("Simulated concurrent reorganization storm converges to identical tree topologies.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeRepoA = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeA, peerId = "peer-a")
            val treeRepoB = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeB, peerId = "peer-b")

            treeRepoA.createRoot("Shared", rootId = "shared")
            treeRepoB.createRoot("Shared", rootId = "shared")
            val rootA = requireNotNull(treeRepoA.getInternalRootForTesting("shared"))
            val rootB = requireNotNull(treeRepoB.getInternalRootForTesting("shared"))

            val f1 = rootA.createFolder("Folder1", sortOrder = 0.0)
            val f2 = rootA.createFolder("Folder2", sortOrder = 1.0)
            val f3 = rootA.createFolder("Folder3", sortOrder = 2.0)
            val sub1 = rootA.createFolder("Sub1", parentFolderId = f1.nodeId, sortOrder = 0.0)
            val sub2 = rootA.createFolder("Sub2", parentFolderId = f2.nodeId, sortOrder = 0.0)
            rootA.createDocRef("Doc1", "doc-1", "lava:type:markdown-ld", parentFolderId = f3.nodeId)
            rootA.createDocRef("Doc2", "doc-2", "lava:type:markdown-ld", parentFolderId = sub1.nodeId)

            syncTo(rootA, rootB)

            // Concurrent reorganization storm
            rootA.move(sub1.nodeId, f2.nodeId)
            rootA.move(sub2.nodeId, f1.nodeId)
            rootA.rename(f1.nodeId, "Renamed F1")
            rootA.createFolder("NewOnA", parentFolderId = f3.nodeId, sortOrder = 0.0)

            rootB.move(f3.nodeId, f1.nodeId)
            rootB.rename(f2.nodeId, "Renamed F2")
            rootB.createFolder("NewOnB", parentFolderId = f1.nodeId, sortOrder = 0.0)

            syncTrees(rootA, rootB)

            val topologyA = collectTopology(rootA)
            val topologyB = collectTopology(rootB)
            assertEquals(topologyA, topologyB, "Topologies must be identical after storm")

            // Verify no cycles
            fun checkNoCycles(root: LavaRoot, nodeId: String, visited: MutableSet<String>): Boolean {
                if (nodeId in visited) return false
                visited.add(nodeId)
                val children = root.listChildren(nodeId)
                for (child in children) {
                    if (!checkNoCycles(root, child.nodeId, visited)) return false
                }
                return true
            }

            assertTrue(checkNoCycles(rootA, ReplicatedTree.ROOT_ID, mutableSetOf()), "Peer A must have no cycles")
            assertTrue(checkNoCycles(rootB, ReplicatedTree.ROOT_ID, mutableSetOf()), "Peer B must have no cycles")
        }

        test("Partition and reconnection with concurrent reorganization converges.") {
            val storeA = InMemoryDurableStore()
            val storeB = InMemoryDurableStore()

            val treeRepoA = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeA, peerId = "peer-a")
            val treeRepoB = io.github.ptitjes.lava.core.repository.LavaTreeRepository(store = storeB, peerId = "peer-b")

            treeRepoA.createRoot("Shared", rootId = "shared")
            treeRepoB.createRoot("Shared", rootId = "shared")
            val rootA = requireNotNull(treeRepoA.getInternalRootForTesting("shared"))
            val rootB = requireNotNull(treeRepoB.getInternalRootForTesting("shared"))

            val folderA = rootA.createFolder("FolderA", sortOrder = 0.0)
            val folderB = rootA.createFolder("FolderB", sortOrder = 1.0)
            syncTo(rootA, rootB)

            // Partition
            rootA.createFolder("ChildA", parentFolderId = folderA.nodeId, sortOrder = 0.0)
            rootA.rename(folderA.nodeId, "RenamedA")

            rootB.createFolder("ChildB", parentFolderId = folderB.nodeId, sortOrder = 0.0)
            rootB.rename(folderB.nodeId, "RenamedB")

            // Heal partition
            syncTrees(rootA, rootB)

            val topologyA = collectTopology(rootA)
            val topologyB = collectTopology(rootB)
            assertEquals(topologyA, topologyB, "Topologies must converge after partition heal")

            val namesA = topologyA.map { it.third.split(":")[1] }.toSet()
            assertTrue(namesA.contains("RenamedA"), "Peer A rename must be visible")
            assertTrue(namesA.contains("RenamedB"), "Peer B rename must be visible")
            assertTrue(namesA.contains("ChildA"), "Peer A child must be visible")
            assertTrue(namesA.contains("ChildB"), "Peer B child must be visible")
        }

    }
}

// -----------------------------------------------------------------------
// Helper: re-project a node for watermark idempotency testing
// -----------------------------------------------------------------------
private suspend fun projectNodeForTest(driver: SqlDriver, root: LavaRoot, nodeId: String) {
    val proj = TreeProjection(driver, root.rootId, "user-test")
    val kind = root.tree.getKind(nodeId) ?: return
    val meta = root.tree.getMetadata(nodeId) ?: return
    val parent = root.tree.parentOf(nodeId)
    val parentForDb = if (parent == ReplicatedTree.ROOT_ID) null else parent

    val stateContent = "${parent}:${meta.name}:${meta.sortOrder}:${kind}"
    val stateHash = stateContent.hashCode().toString()
    val lamportTimestamp = root.tree.lamportClock

    if (!proj.isAlreadyProjected(nodeId, lamportTimestamp)) {
        when (kind) {
            is LavaNodeKind.Folder -> {
                proj.upsertNode(nodeId, parentForDb, meta.name, "Folder", null, null, meta.sortOrder, meta.updatedAt)
            }
            is LavaNodeKind.DocRef -> {
                proj.upsertNode(nodeId, parentForDb, meta.name, "DocRef", kind.docId, kind.docTypeId, meta.sortOrder, meta.updatedAt)
            }
            is LavaNodeKind.DocAlias -> {
                proj.upsertNode(nodeId, parentForDb, meta.name, "DocAlias", kind.docId, kind.docTypeId, meta.sortOrder, meta.updatedAt)
            }
        }
        proj.upsertWatermark(nodeId, lamportTimestamp, stateHash)
    }
}
