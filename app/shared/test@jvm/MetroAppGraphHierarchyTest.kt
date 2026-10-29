package io.github.ptitjes.lava

import com.slack.circuit.test.FakeNavigator
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.screens.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen
import io.github.ptitjes.lava.ui.screens.pairing.DevicePairingScreen
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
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
            val peerId1 = graph1.peerId
            val peerId2 = graph2.peerId

            assertTrue(peerId1.isNotBlank(), "PeerId 1 should not be blank")
            assertTrue(peerId2.isNotBlank(), "PeerId 2 should not be blank")
            assertNotEquals(peerId1, peerId2, "Graphs with separate profiles must have distinct peerIds")

            // Verify all repository and core dependencies are bound and injected
            assertNotNull(graph1.treeRepository)
            assertNotNull(graph1.documentRepository)
            assertNotNull(graph1.searchRepository)
            assertNotNull(graph1.identityRepository)
            assertNotNull(graph1.accessRepository)
            assertNotNull(graph1.syncRepository)
            assertNotNull(graph1.sessionManager)
            assertNotNull(graph1.loom)
            assertNotNull(graph1.circuit)

            // Modify state in graph1
            graph1.treeRepository.createRoot("AlphaRoot", rootId = "root-alpha")
            graph1.documentRepository.insertText("root-alpha", "AlphaDoc.md", 0, "Content from Graph Alpha")

            // Verify isolation: graph2 does not see graph1's roots
            graph2.treeRepository.refreshRoots()
            val roots2 = graph2.treeRepository.roots.value
            assertTrue(roots2.none { it.rootId == "root-alpha" }, "Graph 2 should not see roots created in Graph 1")

            // Create root in graph2
            graph2.treeRepository.createRoot("BetaRoot", rootId = "root-beta")
            graph1.treeRepository.refreshRoots()
            val roots1 = graph1.treeRepository.roots.value
            assertTrue(roots1.none { it.rootId == "root-beta" }, "Graph 1 should not see roots created in Graph 2")
        } finally {
            graph1.close()
            graph2.close()
        }
    }

    test("persists peerId, workspace roots, and document state across graph teardown and recreation") {
        val dir = Files.createTempDirectory("lava-persist-profile").toFile().absolutePath

        val originalPeerId: String
        val initialGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            originalPeerId = initialGraph.peerId
            assertTrue(originalPeerId.isNotBlank())

            initialGraph.treeRepository.createRoot("PersistentWorkspace", rootId = "root-p1")
            initialGraph.documentRepository.insertText("root-p1", "Note.md", 0, "Persistent Note Content")
        } finally {
            initialGraph.close()
        }

        // Recreate graph on same profile directory
        val recreatedGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            assertEquals(originalPeerId, recreatedGraph.peerId, "Persistent peerId must survive graph restart")

            recreatedGraph.treeRepository.refreshRoots()
            val roots = recreatedGraph.treeRepository.roots.value
            assertTrue(roots.any { it.rootId == "root-p1" }, "Roots must survive graph restart")

            val reopenedText = recreatedGraph.documentRepository.readDocumentText("Note.md", "root-p1")
            assertEquals("Persistent Note Content", reopenedText)
        } finally {
            recreatedGraph.close()
        }
    }

    test("Circuit correctly constructs presenters for all nine screens via multibindings") {
        val graph = JvmAppGraphs.createInMemory()
        try {
            val circuit = graph.circuit
            val navigator = FakeNavigator(WorkbenchScreen())

            println("--- TESTING CIRCUIT PRESENTERS ---")
            val pWorkbench = circuit.presenter(WorkbenchScreen(), navigator)
            println("WorkbenchPresenter: $pWorkbench")
            val pTree = circuit.presenter(TreeNavigatorScreen(initialRootId = "root-1"), navigator)
            println("TreeNavigatorPresenter: $pTree")
            val pEditor = circuit.presenter(DocumentEditorScreen("root-1", "doc-1"), navigator)
            println("DocumentEditorPresenter: $pEditor")
            val pOmni = circuit.presenter(OmnisearchScreen(), navigator)
            println("OmnisearchPresenter: $pOmni")
            val pKeyring = circuit.presenter(PeerKeyringScreen, navigator)
            println("PeerKeyringPresenter: $pKeyring")
            val pAccess = circuit.presenter(RootAccessPolicyScreen("root-1"), navigator)
            println("RootAccessPolicyPresenter: $pAccess")
            val pPairing = circuit.presenter(DevicePairingScreen(), navigator)
            println("DevicePairingPresenter: $pPairing")
            val pDiag = circuit.presenter(NetworkDiagnosticsScreen(), navigator)
            println("NetworkDiagnosticsPresenter: $pDiag")
            val pGrid = circuit.presenter(EditorGridScreen(), navigator)
            println("EditorGridPresenter: $pGrid")

            assertNotNull(pWorkbench, "WorkbenchPresenter")
            assertNotNull(pTree, "TreeNavigatorPresenter")
            assertNotNull(pEditor, "DocumentEditorPresenter")
            assertNotNull(pOmni, "OmnisearchPresenter")
            assertNotNull(pKeyring, "PeerKeyringPresenter")
            assertNotNull(pAccess, "RootAccessPolicyPresenter")
            assertNotNull(pPairing, "DevicePairingPresenter")
            assertNotNull(pDiag, "NetworkDiagnosticsPresenter")
            assertNotNull(pGrid, "EditorGridPresenter")
        } finally {
            graph.close()
        }
    }
}
