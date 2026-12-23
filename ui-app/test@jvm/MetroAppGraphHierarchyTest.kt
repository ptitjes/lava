package io.github.ptitjes.lava

import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.settings.set
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.identity.onboarding.CreateLocalVaultScreen
import io.github.ptitjes.lava.ui.identity.onboarding.OnboardingHubScreen
import io.github.ptitjes.lava.ui.identity.onboarding.RestoreRecoveryPhraseScreen
import io.github.ptitjes.lava.ui.identity.onboarding.SplashScreen
import io.github.ptitjes.lava.ui.workbench.diagnostics.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.ui.workbench.search.OmnisearchScreen
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val MetroAppGraphHierarchyTest by testSuite {

    test("instantiates isolated JvmAppGraphs with distinct peerIds and independent storage") {
        val dir1 = Files.createTempDirectory("lava-profile-1").toFile().absolutePath
        val dir2 = Files.createTempDirectory("lava-profile-2").toFile().absolutePath

        val (graph1, app1) = JvmAppGraphs.create(dataDir = dir1)
        val (graph2, app2) = JvmAppGraphs.create(dataDir = dir2)
        graph1.start()
        graph2.start()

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
            assertNotNull(app1.circuit)
            assertNotNull(graph1.documentTypeRegistry)
            assertEquals(3, graph1.documentTypeHandlers.size)
            assertTrue(graph1.documentTypeHandlers.containsKey(io.github.ptitjes.lava.core.document.DocTypeIds.TEXT))
            assertTrue(graph1.documentTypeHandlers.containsKey(io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN))
            assertTrue(graph1.documentTypeHandlers.containsKey(io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN_LD))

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
            app1.close()
            app2.close()
            graph1.close()
            graph2.close()
        }
    }

    test("persists peerId, workspace roots, and document state across graph teardown and recreation") {
        val dir = Files.createTempDirectory("lava-persist-profile").toFile().absolutePath

        val originalPeerId: String
        val (initialGraph, initialApp) = JvmAppGraphs.create(dataDir = dir)
        initialGraph.start()
        try {
            initialGraph.identityStore.getOrCreateIdentity()
            originalPeerId = initialGraph.identityStore.getPeerId()
            assertTrue(originalPeerId.isNotBlank())

            initialGraph.treeStore.createRoot("PersistentWorkspace", rootId = RootId("root-p1"))
            initialGraph.documentStore.insertText(DocId("Note.md"), 0, "Persistent Note Content", RootId("root-p1"))
        } finally {
            initialApp.close()
            initialGraph.close()
        }

        // Recreate graph on same profile directory
        val (recreatedGraph, recreatedApp) = JvmAppGraphs.create(dataDir = dir)
        recreatedGraph.start()
        try {
            assertEquals(originalPeerId, recreatedGraph.peerId, "Persistent peerId must survive graph restart")

            recreatedGraph.treeStore.refreshRoots()
            val roots = recreatedGraph.treeStore.roots.value
            assertTrue(roots.any { it.rootId == RootId("root-p1") }, "Roots must survive graph restart")

            val reopenedText = recreatedGraph.documentStore.readDocumentText(DocId("Note.md"))
            assertEquals("Persistent Note Content", reopenedText)
        } finally {
            recreatedApp.close()
            recreatedGraph.close()
        }
    }

    test("preserves document edits across close and reopen via DefaultWorkbenchBootstrapper") {
        val dir = Files.createTempDirectory("lava-bootstrapper-profile").toFile().absolutePath

        val (initialGraph, initialApp) = JvmAppGraphs.create(dataDir = dir)
        initialGraph.start()
        try {
            val bootstrapper =
                io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(
                    treeStore = initialGraph.treeStore,
                )
            val coords = bootstrapper.bootstrapIfNeeded(null, null)
            assertNull(coords)

            initialGraph.treeStore.createDocRef(RootId("MainWorkspace"), DocId("Custom.md"), "Custom.md")
            initialGraph.documentStore.insertText(DocId("Custom.md"), 0, "# Initial Title", RootId("MainWorkspace"))

            // User edits the document
            val lease = initialGraph.documentStore.acquireLease(DocId("Custom.md"))
            try {
                @Suppress("UNCHECKED_CAST")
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
            initialApp.close()
            initialGraph.close()
        }

        // Reopen app on same directory
        val (reopenedGraph, reopenedApp) = JvmAppGraphs.create(dataDir = dir)
        reopenedGraph.start()
        try {
            val bootstrapper =
                io.github.ptitjes.lava.ui.workbench.DefaultWorkbenchBootstrapper(
                    treeStore = reopenedGraph.treeStore,
                )
            val coords = bootstrapper.bootstrapIfNeeded(null, null)
            assertNotNull(coords)
            assertEquals("MainWorkspace", coords.rootId)
            assertEquals("Custom.md", coords.docId)

            val text = reopenedGraph.documentStore.readDocumentText(DocId("Custom.md"))
            assertEquals("# User Edited Title\n\nCustom user content that must not be lost.", text)
        } finally {
            reopenedApp.close()
            reopenedGraph.close()
        }
    }

    test("Circuit correctly constructs presenters for all nine screens via multibindings") {
        val (coreGraph, appGraph) = JvmAppGraphs.createInMemory()
        coreGraph.start()
        try {
            val circuit = appGraph.circuit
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
            val pSettings = circuit.presenter(SettingsScreen(), navigator)

            assertNotNull(pWorkbench, "WorkbenchPresenter")
            assertNotNull(pTree, "TreeNavigatorPresenter")
            assertNotNull(pEditor, "DocumentEditorPresenter")
            assertNotNull(pOmni, "OmnisearchPresenter")
            assertNotNull(pKeyring, "PeerKeyringPresenter")
            assertNotNull(pAccess, "RootAccessPolicyPresenter")
            assertNotNull(pPairing, "DevicePairingPresenter")
            assertNotNull(pDiag, "NetworkDiagnosticsPresenter")
            assertNotNull(pGrid, "EditorGridPresenter")
            assertNotNull(pSettings, "SettingsPresenter")

            assertNotNull(circuit.ui(PeerKeyringScreen), "PeerKeyringUi")
            assertNotNull(circuit.ui(RootAccessPolicyScreen("root-1")), "RootAccessPolicyUi")
            assertNotNull(circuit.ui(DevicePairingScreen()), "DevicePairingUi")
            assertNotNull(circuit.ui(SettingsScreen()), "SettingsUi")

            assertNotNull(circuit.presenter(SplashScreen, navigator), "SplashPresenter")
            assertNotNull(circuit.presenter(OnboardingHubScreen, navigator), "OnboardingHubPresenter")
            assertNotNull(circuit.presenter(CreateLocalVaultScreen, navigator), "CreateLocalVaultPresenter")
            assertNotNull(circuit.presenter(RestoreRecoveryPhraseScreen, navigator), "RestoreRecoveryPhrasePresenter")
            assertNotNull(circuit.ui(SplashScreen), "SplashUi")
            assertNotNull(circuit.ui(OnboardingHubScreen), "OnboardingHubUi")
            assertNotNull(circuit.ui(CreateLocalVaultScreen), "CreateLocalVaultUi")
            assertNotNull(circuit.ui(RestoreRecoveryPhraseScreen), "RestoreRecoveryPhraseUi")
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }

    test("AppGraph close is idempotent and gracefully closes all services") {
        val (coreGraph, appGraph) = JvmAppGraphs.createInMemory()
        coreGraph.start()
        coreGraph.treeStore.createRoot("MainWorkspace", rootId = RootId("root-appgraph-test"))
        coreGraph.documentStore.insertText(DocId("Doc.md"), 0, "Test content", RootId("root-appgraph-test"))

        // Initial close
        appGraph.close()
        coreGraph.close()

        // Consecutive close calls must be idempotent and not throw
        appGraph.close()
        coreGraph.close()
        appGraph.close()
        coreGraph.close()
    }

    test("bootstrap-only inspection detects first launch without instantiating sync or projections and closes cleanly") {
        val dir = Files.createTempDirectory("lava-bootstrap-only").toFile().absolutePath

        val (coreGraph, appGraph) = JvmAppGraphs.create(dataDir = dir)
        try {
            assertTrue(appGraph.bootstrap.isFirstLaunch(), "Fresh profile must report first launch")
            assertFalse(appGraph.bootstrap.hasPersistedIdentity(), "Fresh profile must not have persisted identity")
            assertNull(
                coreGraph.store.read(io.github.ptitjes.lava.core.identity.LavaIdentityStore.Companion.SelfIdentityKey),
                "Platform graph builder must not auto-generate a Persona identity before onboarding",
            )
        } finally {
            appGraph.close()
            coreGraph.close()
        }

        // Persist an identity, then verify returning launch detection
        val (coreGraph2, appGraph2) = JvmAppGraphs.create(dataDir = dir)
        try {
            io.github.ptitjes.lava.core.identity.IdentityStore.bootstrap(coreGraph2.store)
        } finally {
            appGraph2.close()
            coreGraph2.close()
        }

        val (coreGraph3, appGraph3) = JvmAppGraphs.create(dataDir = dir)
        try {
            assertFalse(appGraph3.bootstrap.isFirstLaunch(), "Profile with persisted identity must not report first launch")
            assertTrue(appGraph3.bootstrap.hasPersistedIdentity(), "Profile with persisted identity must report hasPersistedIdentity")
        } finally {
            appGraph3.close()
            coreGraph3.close()
        }
    }

    test("WorkbenchPresenter injected via Circuit receives SettingsStore and exposes UserProfileSettings displayName") {
        val (coreGraph, appGraph) = JvmAppGraphs.createInMemory()
        coreGraph.start()
        try {
            coreGraph.settingsStore
                .slice(UserProfileSettings.Key, SettingsScope.User)
                .set(UserProfileSettings(displayName = "Alice"))

            val navigator = FakeNavigator(WorkbenchScreen())
            @Suppress("UNCHECKED_CAST")
            val presenter =
                appGraph.circuit.presenter(WorkbenchScreen(), navigator)
                    as com.slack.circuit.runtime.presenter.Presenter<WorkbenchScreen.State>

            presenter.test {
                val state = awaitItem()
                assertEquals("Alice", state.localUsername)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }
}
