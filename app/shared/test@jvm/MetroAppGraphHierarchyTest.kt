package io.github.ptitjes.lava

import com.slack.circuit.test.FakeNavigator
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.MdLdRichText
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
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
import kotlin.test.assertNull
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
            assertNotNull(graph1.treeStore)
            assertNotNull(graph1.documentStore)
            assertNotNull(graph1.searchQueryService)
            assertNotNull(graph1.identityStore)
            assertNotNull(graph1.accessPolicyStore)
            assertNotNull(graph1.syncCoordinator)
            assertNotNull(graph1.devicePairingCoordinator)
            assertNotNull(graph1.networkDiagnosticsService)
            assertNotNull(graph1.loom)
            assertNotNull(graph1.circuit)
            assertNotNull(graph1.documentTypeRegistry)
            assertEquals(3, graph1.documentTypeHandlers.size)
            assertTrue(graph1.documentTypeHandlers.containsKey(io.github.ptitjes.lava.core.repository.DocTypeIds.TEXT))
            assertTrue(graph1.documentTypeHandlers.containsKey(io.github.ptitjes.lava.core.repository.DocTypeIds.MARKDOWN))
            assertTrue(graph1.documentTypeHandlers.containsKey(io.github.ptitjes.lava.core.repository.DocTypeIds.MARKDOWN_LD))
            assertNotNull(graph1.documentStageRegistry)
            assertEquals(3, graph1.documentStageAdapters.size)
            assertTrue(graph1.documentStageAdapters.containsKey(io.github.ptitjes.lava.core.repository.DocTypeIds.TEXT))
            assertTrue(graph1.documentStageAdapters.containsKey(io.github.ptitjes.lava.core.repository.DocTypeIds.MARKDOWN))
            assertTrue(graph1.documentStageAdapters.containsKey(io.github.ptitjes.lava.core.repository.DocTypeIds.MARKDOWN_LD))

            // Modify state in graph1
            graph1.treeStore.createRoot("AlphaRoot", rootId = RootId("root-alpha"))
            graph1.documentStore.insertText(DocId("AlphaDoc.md"), 0, "Content from Graph Alpha", RootId("root-alpha"))

            // Verify isolation: graph2 does not see graph1's roots
            graph2.treeStore.refreshRoots()
            val roots2 = graph2.treeStore.roots.value
            assertTrue(roots2.none { it.rootId == RootId("root-alpha") }, "Graph 2 should not see roots created in Graph 1")

            // Create root in graph2
            graph2.treeStore.createRoot("BetaRoot", rootId = RootId("root-beta"))
            graph1.treeStore.refreshRoots()
            val roots1 = graph1.treeStore.roots.value
            assertTrue(roots1.none { it.rootId == RootId("root-beta") }, "Graph 1 should not see roots created in Graph 2")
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

            initialGraph.treeStore.createRoot("PersistentWorkspace", rootId = RootId("root-p1"))
            initialGraph.documentStore.insertText(DocId("Note.md"), 0, "Persistent Note Content", RootId("root-p1"))
        } finally {
            initialGraph.close()
        }

        // Recreate graph on same profile directory
        val recreatedGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            assertEquals(originalPeerId, recreatedGraph.peerId, "Persistent peerId must survive graph restart")

            recreatedGraph.treeStore.refreshRoots()
            val roots = recreatedGraph.treeStore.roots.value
            assertTrue(roots.any { it.rootId == RootId("root-p1") }, "Roots must survive graph restart")

            val reopenedText = recreatedGraph.documentStore.readDocumentText(DocId("Note.md"))
            assertEquals("Persistent Note Content", reopenedText)
        } finally {
            recreatedGraph.close()
        }
    }

    test("preserves document edits across close and reopen via DefaultWorkspaceBootstrapper") {
        val dir = Files.createTempDirectory("lava-bootstrapper-profile").toFile().absolutePath

        val initialGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            val bootstrapper =
                io.github.ptitjes.lava.ui.screens.workbench.DefaultWorkspaceBootstrapper(
                    treeStore = initialGraph.treeStore,
                )
            val coords = bootstrapper.bootstrapIfNeeded(null, null)
            assertNull(coords)

            initialGraph.treeStore.createDocRef(RootId("MainWorkspace"), DocId("Custom.md"), "Custom.md")
            initialGraph.documentStore.insertText(DocId("Custom.md"), 0, "# Initial Title", RootId("MainWorkspace"))

            // User edits the document
            val lease = initialGraph.documentStore.acquireLease(DocId("Custom.md"))
            try {
                val doc = lease.document as MdLdRichText
                doc.edit(coalesce = false) {
                    delete(0..<doc.currentView.length)
                    insertMdLd(0, "# User Edited Title\n\nCustom user content that must not be lost.")
                }
                initialGraph.documentStore.saveDocument(DocId("Custom.md"))
            } finally {
                lease.release()
            }
        } finally {
            initialGraph.close()
        }

        // Reopen app on same directory
        val reopenedGraph = JvmAppGraphs.create(dataDir = dir)
        try {
            val bootstrapper =
                io.github.ptitjes.lava.ui.screens.workbench.DefaultWorkspaceBootstrapper(
                    treeStore = reopenedGraph.treeStore,
                )
            val coords = bootstrapper.bootstrapIfNeeded(null, null)
            assertNotNull(coords)
            assertEquals("MainWorkspace", coords.rootId)
            assertEquals("Custom.md", coords.docId)

            val text = reopenedGraph.documentStore.readDocumentText(DocId("Custom.md"))
            assertEquals("# User Edited Title\n\nCustom user content that must not be lost.", text)
        } finally {
            reopenedGraph.close()
        }
    }

    test("Circuit correctly constructs presenters for all nine screens via multibindings") {
        val graph = JvmAppGraphs.createInMemory()
        try {
            val circuit = graph.circuit
            val navigator = FakeNavigator(WorkbenchScreen())

            val pWorkbench = circuit.presenter(WorkbenchScreen(), navigator)
            val pTree = circuit.presenter(TreeNavigatorScreen(initialRootId = "root-1"), navigator)
            val pEditor = circuit.presenter(DocumentEditorScreen(RootId("root-1"), DocId("doc-1")), navigator)
            val pOmni = circuit.presenter(OmnisearchScreen(), navigator)
            val pKeyring = circuit.presenter(PeerKeyringScreen, navigator)
            val pAccess = circuit.presenter(RootAccessPolicyScreen("root-1"), navigator)
            val pPairing = circuit.presenter(DevicePairingScreen(), navigator)
            val pDiag = circuit.presenter(NetworkDiagnosticsScreen(), navigator)
            val pGrid = circuit.presenter(EditorGridScreen(), navigator)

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

    test("AppGraph close is idempotent and gracefully closes all services") {
        val graph = JvmAppGraphs.createInMemory()
        graph.treeStore.createRoot("MainWorkspace", rootId = RootId("root-appgraph-test"))
        graph.documentStore.insertText(DocId("Doc.md"), 0, "Test content", RootId("root-appgraph-test"))

        // Initial close
        graph.close()

        // Consecutive close calls must be idempotent and not throw
        graph.close()
        graph.close()
    }
}
