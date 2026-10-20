package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsPresenter
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsScreen
import io.github.ptitjes.lava.core.circuit.NetworkDiagnosticsUiEvent
import io.github.ptitjes.lava.core.circuit.OmnisearchPresenter
import io.github.ptitjes.lava.core.circuit.OmnisearchScreen
import io.github.ptitjes.lava.core.circuit.OmnisearchUiEvent
import io.github.ptitjes.lava.core.circuit.PeerKeyringPresenter
import io.github.ptitjes.lava.core.circuit.PeerKeyringScreen
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiEvent
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyPresenter
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyScreen
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiEvent
import io.github.ptitjes.lava.core.circuit.TreeNavigatorPresenter
import io.github.ptitjes.lava.core.circuit.TreeNavigatorScreen
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val DomainRepositoriesAndCircuitTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 15000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Domain Repositories") {
        test("DocumentRepository provides reactive state flow and non-blocking mutations with undo/redo.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-rep-1")
            engine.createRoot("MainWorkspace", rootId = "root-1")
            val docRepo = LavaDocumentRepository(engine)

            val flow = docRepo.observeDocument("root-1", "doc-1")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            var lastText = ""
            val job = scope.launch {
                flow.collect { state ->
                    lastText = state.text
                }
            }

            // Insert text
            docRepo.insertText("root-1", "doc-1", 0, "Hello World")
            waitUntil { flow.value.text == "Hello World" }
            assertTrue(flow.value.canUndo)

            // Undo insertion
            val undone = docRepo.undo("root-1", "doc-1")
            assertTrue(undone)
            waitUntil { flow.value.text == "" && flow.value.canRedo }
            assertTrue(flow.value.canRedo)

            // Redo insertion
            val redone = docRepo.redo("root-1", "doc-1")
            assertTrue(redone)
            waitUntil { flow.value.text == "Hello World" }

            // Delete text
            docRepo.deleteText("root-1", "doc-1", 5, 6)
            waitUntil { flow.value.text == "Hello" }

            job.cancel()
            scope.cancel()
            engine.close()
        }

        test("TreeRepository manages roots, folders, docRefs, aliases, and pinning reactively.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-rep-2")
            val treeRepo = LavaTreeRepository(engine)

            val rootState = treeRepo.createRoot("Engineering", rootId = "root-eng")
            assertEquals("Engineering", rootState.name)

            val folder = treeRepo.createFolder("root-eng", "Architecture", sortOrder = 1.0)
            assertEquals("Architecture", folder.name)

            val docRef = treeRepo.createDocRef("root-eng", "doc-adr-01", "ADR 0001", parentFolderId = folder.nodeId)
            assertEquals("ADR 0001", docRef.name)
            assertEquals(folder.nodeId, docRef.parentId)

            val docAlias = treeRepo.createDocAlias("root-eng", "doc-adr-01", "Alias ADR 0001")
            assertEquals("Alias ADR 0001", docAlias.name)

            val treeFlow = treeRepo.observeTree("root-eng")
            waitUntil { treeFlow.value.size == 3 }
            val nodes = treeFlow.value
            assertTrue(nodes.any { it is TreeNodeItemState.Folder && it.name == "Architecture" })
            assertTrue(nodes.any { it is TreeNodeItemState.DocRef && it.name == "ADR 0001" })
            assertTrue(nodes.any { it is TreeNodeItemState.DocAlias && it.name == "Alias ADR 0001" })

            // Test pinning
            assertFalse(treeRepo.isPinned("root-eng", folder.nodeId))
            treeRepo.setPinned("root-eng", folder.nodeId, true)
            assertTrue(treeRepo.isPinned("root-eng", folder.nodeId))

            // Test renaming
            val renamed = treeRepo.renameNode("root-eng", folder.nodeId, "Arch & Design")
            assertTrue(renamed)
            waitUntil { treeFlow.value.any { it is TreeNodeItemState.Folder && it.name == "Arch & Design" } }

            engine.close()
        }

        test("IdentityRepository manages user master identity, device certs, pairing, and contacts.") {
            val store = InMemoryDurableStore()
            val identityRepo = LavaIdentityRepository(store)

            val identity = identityRepo.getOrCreateIdentity()
            assertNotNull(identity.userId)
            assertTrue(identity.masterPublicKeyHex.isNotBlank())

            val cert = identityRepo.createDeviceCertificate("01020304", "05060708")
            assertEquals(identity.userId, cert.userId)
            assertTrue(cert.signatureHex.isNotBlank())

            val pairing = identityRepo.generatePairingPayload()
            assertTrue(identityRepo.verifyPairingPayload(pairing))
            assertEquals(identity.masterPublicKeyHex, pairing.masterPublicKeyHex)

            val contact = ContactCardState(
                userId = "peer-alice",
                displayName = "Alice",
                masterPublicKeyHex = "aabbccddeeff",
                verifiedAt = 123456L,
            )
            identityRepo.addTrustedContact(contact)
            waitUntil { identityRepo.trustedContacts.value.size == 1 }
            assertEquals("Alice", identityRepo.trustedContacts.value[0].displayName)

            identityRepo.removeTrustedContact("peer-alice")
            waitUntil { identityRepo.trustedContacts.value.isEmpty() }
        }

        test("AccessRepository and SyncRepository provide reactive authorization and sync states.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-owner")
            engine.createRoot("Project", rootId = "root-proj")
            val accessRepo = LavaAccessRepository(engine)
            val syncRepo = LavaSyncRepository(engine)

            val policyFlow = accessRepo.observePolicy("root-proj")
            waitUntil { policyFlow.value.rootId == "root-proj" }

            accessRepo.grantAccess("root-proj", "peer-bob", AccessRole.Editor)
            waitUntil { policyFlow.value.members.any { it.userId == "peer-bob" && it.role == AccessRole.Editor } }

            val writeAllowed = accessRepo.checkWriteAccess("root-proj", "peer-bob")
            assertTrue(writeAllowed)

            val ratchet = accessRepo.revokeAccess("root-proj", "peer-bob")
            assertNotNull(ratchet)
            assertEquals("peer-bob", ratchet.revokedUserId)

            val syncState = syncRepo.syncState.value
            assertFalse(syncState.isConnected)

            engine.close()
        }
    }

    testSuite("Circuit Presentation Scaffold & Coroutine Flow Verification") {
        test("DocumentEditorPresenter emits deterministic state and processes asynchronous intents.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-test-ui")
            engine.createRoot("Workspace", rootId = "ws-ui")
            val docRepo = LavaDocumentRepository(engine)

            val screen = DocumentEditorScreen(rootId = "ws-ui", docId = "doc-circuit-1")
            val presenter = DocumentEditorPresenter(docRepo, screen)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val uiStateFlow = presenter.present(scope)

            // Initial state
            waitUntil { uiStateFlow.value.isLoaded }
            assertEquals("", uiStateFlow.value.text)

            // Dispatch insert intent via eventSink
            uiStateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(0, "Circuit Flow Content"))
            waitUntil { uiStateFlow.value.text == "Circuit Flow Content" && uiStateFlow.value.canUndo }
            assertTrue(uiStateFlow.value.canUndo)

            // Dispatch Undo intent
            uiStateFlow.value.eventSink(DocumentEditorUiEvent.Undo)
            waitUntil { uiStateFlow.value.text == "" && uiStateFlow.value.canRedo }
            assertTrue(uiStateFlow.value.canRedo)

            scope.cancel()
            engine.close()
        }

        test("TreeNavigatorPresenter emits reactive tree hierarchy and dispatches folder/doc creation.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-tree-ui")
            val treeRepo = LavaTreeRepository(engine)
            treeRepo.createRoot("Personal", rootId = "root-pers")

            val screen = TreeNavigatorScreen(initialRootId = "root-pers")
            val presenter = TreeNavigatorPresenter(treeRepo, screen)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val uiStateFlow = presenter.present(scope)

            waitUntil { uiStateFlow.value.activeRootId == "root-pers" }

            // Dispatch CreateFolder
            uiStateFlow.value.eventSink(TreeNavigatorUiEvent.CreateFolder(rootId = "root-pers", name = "Journal"))
            waitUntil { uiStateFlow.value.treeNodes.any { it.name == "Journal" } }

            // Dispatch SelectNode & ToggleExpand
            val folderNode = uiStateFlow.value.treeNodes.first { it.name == "Journal" }
            uiStateFlow.value.eventSink(TreeNavigatorUiEvent.SelectNode(folderNode.nodeId))
            uiStateFlow.value.eventSink(TreeNavigatorUiEvent.ToggleExpand(folderNode.nodeId))
            waitUntil {
                uiStateFlow.value.selectedNodeId == folderNode.nodeId &&
                    uiStateFlow.value.expandedNodeIds.contains(folderNode.nodeId)
            }

            scope.cancel()
            engine.close()
        }

        test("OmnisearchPresenter debounces search queries and emits matching state models.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-search-ui")
            val searchRepo = LavaSearchRepository(engine)

            val screen = OmnisearchScreen()
            val presenter = OmnisearchPresenter(searchRepo, screen)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val uiStateFlow = presenter.present(scope)

            waitUntil { uiStateFlow.value.query == "" && !uiStateFlow.value.isCommandMode }

            // Update query to command mode
            uiStateFlow.value.eventSink(OmnisearchUiEvent.UpdateQuery(">Toggle Sidebar"))
            waitUntil { uiStateFlow.value.query == ">Toggle Sidebar" && uiStateFlow.value.isCommandMode }

            // Clear query
            uiStateFlow.value.eventSink(OmnisearchUiEvent.ClearQuery)
            waitUntil { uiStateFlow.value.query == "" && !uiStateFlow.value.isCommandMode }

            scope.cancel()
            engine.close()
        }

        test("PeerKeyringPresenter, RootAccessPolicyPresenter, and WorkbenchPresenter emit deterministic UI models.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-all-ui")
            engine.createRoot("TeamRoot", rootId = "root-team")

            val identityRepo = LavaIdentityRepository(store)
            val accessRepo = LavaAccessRepository(engine)
            val syncRepo = LavaSyncRepository(engine)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            // 1. PeerKeyringPresenter
            val keyringPresenter = PeerKeyringPresenter(identityRepo)
            val keyringFlow = keyringPresenter.present(scope)
            waitUntil { keyringFlow.value.localUser != null }
            keyringFlow.value.eventSink(PeerKeyringUiEvent.StartPairing)
            waitUntil { keyringFlow.value.isPairingActive && keyringFlow.value.pairingPayload != null }

            // 2. RootAccessPolicyPresenter
            val policyPresenter = RootAccessPolicyPresenter(accessRepo, RootAccessPolicyScreen("root-team"), "peer-all-ui")
            val policyFlow = policyPresenter.present(scope)
            waitUntil { policyFlow.value.rootId == "root-team" && policyFlow.value.isOwner }

            // 3. WorkbenchPresenter
            val workbenchPresenter = WorkbenchPresenter(WorkbenchScreen(initialRootId = "root-team"))
            val workbenchFlow = workbenchPresenter.present(scope)
            waitUntil { workbenchFlow.value.isSidebarVisible && !workbenchFlow.value.isInspectorVisible }

            workbenchFlow.value.eventSink(WorkbenchUiEvent.ToggleSidebar)
            workbenchFlow.value.eventSink(WorkbenchUiEvent.ToggleInspector)
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SetStatus("Synced"))
            waitUntil {
                !workbenchFlow.value.isSidebarVisible &&
                    workbenchFlow.value.isInspectorVisible &&
                    workbenchFlow.value.statusText == "Synced"
            }

            // Test activity selection and sidebar width resizing
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SelectActivity(io.github.ptitjes.lava.core.circuit.ActivityItem.SEARCH))
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SetSidebarWidth(320f))
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SelectInspectorTab(io.github.ptitjes.lava.core.circuit.InspectorTab.OUTLINE))
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SetInspectorWidth(350f))
            workbenchFlow.value.eventSink(WorkbenchUiEvent.TriggerQuickSwitcher)
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SetBreadcrumbs(listOf("Workspace", "Folder", "Doc.md")))
            workbenchFlow.value.eventSink(WorkbenchUiEvent.SetSyncStatus(io.github.ptitjes.lava.core.circuit.SyncStatus.CONNECTED))
            workbenchFlow.value.eventSink(
                WorkbenchUiEvent.UpdateMetrics(
                    networkTopology = "Mesh (3 Peers)",
                    collaboratorCount = 3,
                    lamportEpoch = 42L,
                    cursorPosition = io.github.ptitjes.lava.core.circuit.CursorPosition(line = 10, column = 5, offset = 120),
                    wordCount = 450,
                )
            )

            waitUntil {
                workbenchFlow.value.isSidebarVisible &&
                    workbenchFlow.value.activeActivity == io.github.ptitjes.lava.core.circuit.ActivityItem.SEARCH &&
                    workbenchFlow.value.sidebarWidthDp == 320f &&
                    workbenchFlow.value.isInspectorVisible &&
                    workbenchFlow.value.activeInspectorTab == io.github.ptitjes.lava.core.circuit.InspectorTab.OUTLINE &&
                    workbenchFlow.value.inspectorWidthDp == 350f &&
                    workbenchFlow.value.isQuickSwitcherOpen &&
                    workbenchFlow.value.breadcrumbs == listOf("Workspace", "Folder", "Doc.md") &&
                    workbenchFlow.value.syncStatus == io.github.ptitjes.lava.core.circuit.SyncStatus.CONNECTED &&
                    workbenchFlow.value.networkTopology == "Mesh (3 Peers)" &&
                    workbenchFlow.value.collaboratorCount == 3 &&
                    workbenchFlow.value.lamportEpoch == 42L &&
                    workbenchFlow.value.cursorPosition == io.github.ptitjes.lava.core.circuit.CursorPosition(10, 5, 120) &&
                    workbenchFlow.value.wordCount == 450
            }

            workbenchFlow.value.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
            waitUntil { !workbenchFlow.value.isQuickSwitcherOpen }

            scope.cancel()
            engine.close()
        }

        test("NetworkDiagnosticsPresenter coordinates peer telemetry, force resync, and projection rebuilding.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-diag")
            engine.createRoot("DiagRoot", rootId = "root-diag")
            val syncRepo = LavaSyncRepository(engine)
            val presenter = NetworkDiagnosticsPresenter(syncRepo)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            // Update peer metrics
            val peer = io.github.ptitjes.lava.core.repository.PeerMetricsState(
                peerId = "peer-remote",
                displayName = "Remote Device",
                rttMillis = 42L,
                packetLossRate = 0.01,
                transportMode = io.github.ptitjes.lava.core.repository.NetworkTransportMode.DirectP2P,
            )
            syncRepo.updatePeerMetrics("peer-remote", peer)
            waitUntil { stateFlow.value.peerMetrics.containsKey("peer-remote") }

            assertEquals(42L, stateFlow.value.peerMetrics["peer-remote"]?.rttMillis)

            // Toggle drawer
            stateFlow.value.eventSink(NetworkDiagnosticsUiEvent.ToggleDrawer)
            waitUntil { stateFlow.value.isOpen }

            // Force resync
            stateFlow.value.eventSink(NetworkDiagnosticsUiEvent.ForceResync("root-diag"))
            waitUntil { stateFlow.value.lastActionStatus?.contains("completed successfully") == true }

            // Rebuild projections
            stateFlow.value.eventSink(NetworkDiagnosticsUiEvent.RebuildProjections)
            waitUntil { stateFlow.value.lastActionStatus?.contains("rebuilt successfully") == true }

            // Close drawer
            stateFlow.value.eventSink(NetworkDiagnosticsUiEvent.CloseDrawer)
            waitUntil { !stateFlow.value.isOpen }

            scope.cancel()
            engine.close()
        }
    }
}
