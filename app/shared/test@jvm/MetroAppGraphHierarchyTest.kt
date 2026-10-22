package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DevicePairingScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.EditorGridScreen
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.core.circuit.OmnisearchScreen
import io.github.ptitjes.lava.core.circuit.PeerKeyringScreen
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyScreen
import io.github.ptitjes.lava.core.circuit.TreeNavigatorScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val MetroAppGraphHierarchyTest by testSuite {

    test("instantiates isolated JvmAppGraphs with distinct peerIds and independent storage") {
        val dir1 = Files.createTempDirectory("lava-profile-1").toFile().absolutePath
        val dir2 = Files.createTempDirectory("lava-profile-2").toFile().absolutePath

        val graph1 = JvmAppGraphs.create(dataDir = dir1)
        val graph2 = JvmAppGraphs.create(dataDir = dir2)

        try {
            val peerId1 = graph1.engine.peerId
            val peerId2 = graph2.engine.peerId

            assertTrue(peerId1.isNotBlank(), "PeerId 1 should not be blank")
            assertTrue(peerId2.isNotBlank(), "PeerId 2 should not be blank")
            assertNotEquals(peerId1, peerId2, "Graphs with separate profiles must have distinct peerIds")

            // Verify all repository and presenter factory dependencies are bound and injected
            assertNotNull(graph1.treeRepository)
            assertNotNull(graph1.documentRepository)
            assertNotNull(graph1.searchRepository)
            assertNotNull(graph1.identityRepository)
            assertNotNull(graph1.accessRepository)
            assertNotNull(graph1.syncRepository)
            assertNotNull(graph1.sessionManager)
            assertNotNull(graph1.loom)

            // Modify state in graph1
            graph1.engine.createRoot("AlphaRoot", rootId = "root-alpha")
            val doc = graph1.engine.openDocument("AlphaDoc.md", "root-alpha")
            doc.appendText("Content from Graph Alpha")
            doc.save(graph1.engine.store, "AlphaDoc.md")

            // Verify isolation: graph2 does not see graph1's roots
            val roots2 = graph2.engine.listRoots()
            assertTrue(roots2.none { it.rootId == "root-alpha" }, "Graph 2 should not see roots created in Graph 1")

            // Create root in graph2
            graph2.engine.createRoot("BetaRoot", rootId = "root-beta")
            val roots1 = graph1.engine.listRoots()
            assertTrue(roots1.none { it.rootId == "root-beta" }, "Graph 1 should not see roots created in Graph 2")
        } finally {
            graph1.engine.close()
            graph2.engine.close()
        }
    }

    test("persists peerId, workspace roots, and document state across graph teardown and recreation") {
        val dir = Files.createTempDirectory("lava-persist-profile").toFile().absolutePath

        val originalPeerId: String
        val initialGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            originalPeerId = initialGraph.engine.peerId
            assertTrue(originalPeerId.isNotBlank())

            initialGraph.engine.createRoot("PersistentWorkspace", rootId = "root-p1")
            val doc = initialGraph.engine.openDocument("Note.md", "root-p1")
            doc.appendText("Persistent Note Content")
            doc.save(initialGraph.engine.store, "Note.md")
        } finally {
            initialGraph.engine.close()
        }

        // Recreate graph on same profile directory
        val recreatedGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            assertEquals(originalPeerId, recreatedGraph.engine.peerId, "Persistent peerId must survive graph restart")

            val roots = recreatedGraph.engine.listRoots()
            assertTrue(roots.any { it.rootId == "root-p1" }, "Roots must survive graph restart")

            val reopenedDoc = recreatedGraph.engine.openDocument("Note.md", "root-p1")
            assertNotNull(reopenedDoc)
            assertEquals("Persistent Note Content", reopenedDoc.text())
        } finally {
            recreatedGraph.engine.close()
        }
    }

    test("CircuitPresenterFactory correctly constructs presenters for all screens") {
        val graph = JvmAppGraphs.createInMemory()
        try {
            val factory = graph.presenterFactory

            assertNotNull(factory.createPresenter(WorkbenchScreen()))
            assertNotNull(factory.createPresenter(TreeNavigatorScreen(initialRootId = "root-1")))
            assertNotNull(factory.createPresenter(DocumentEditorScreen("root-1", "doc-1")))
            assertNotNull(factory.createPresenter(OmnisearchScreen()))
            assertNotNull(factory.createPresenter(PeerKeyringScreen))
            assertNotNull(factory.createPresenter(RootAccessPolicyScreen("root-1")))
            assertNotNull(factory.createPresenter(DevicePairingScreen()))
            assertNotNull(factory.createPresenter(NetworkDiagnosticsScreen))
            assertNotNull(factory.createPresenter(EditorGridScreen()))
        } finally {
            graph.engine.close()
        }
    }
}
