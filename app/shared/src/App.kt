package io.github.ptitjes.lava

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.tooling.preview.Preview
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.circuit.ActivityItem
import io.github.ptitjes.lava.core.circuit.DevicePairingPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.EditorGridPresenter
import io.github.ptitjes.lava.core.circuit.EditorGridScreen
import io.github.ptitjes.lava.core.circuit.EditorGridUiEvent
import io.github.ptitjes.lava.core.circuit.EditorTab
import io.github.ptitjes.lava.core.circuit.TreeItemRow
import io.github.ptitjes.lava.core.circuit.TreeNavigatorPresenter
import io.github.ptitjes.lava.core.circuit.TreeNavigatorScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchPresenter
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.editor.DocumentEditorView
import io.github.ptitjes.lava.ui.grid.MultiWindowEditorHost
import io.github.ptitjes.lava.ui.pairing.DevicePairingView
import io.github.ptitjes.lava.ui.tree.TreeNavigatorView
import io.github.ptitjes.lava.ui.workbench.WorkbenchShell
import org.jetbrains.compose.reload.DevelopmentEntryPoint

@Composable
@Preview
@DevelopmentEntryPoint
public fun App(
    engine: LavaEngine = remember {
        LavaEngine.createInMemory(peerId = "peer-desktop-1")
    },
) {
    val scope = rememberCoroutineScope()

    val treeRepo = remember(engine) { LavaTreeRepository(engine) }
    val docRepo = remember(engine) { LavaDocumentRepository(engine) }
    val identityRepo = remember(engine) { LavaIdentityRepository(engine) }
    val searchRepo = remember(engine) { LavaSearchRepository(engine) }
    val syncRepo = remember(engine) { LavaSyncRepository(engine) }
    val accessRepo = remember(engine) { LavaAccessRepository(engine) }

    val presenter = remember(searchRepo, docRepo, syncRepo) {
        WorkbenchPresenter(
            initialScreen = WorkbenchScreen(
                initialRootId = "MainWorkspace",
                initialDocId = "Welcome.md",
            ),
            searchRepository = searchRepo,
            documentRepository = docRepo,
            syncRepository = syncRepo,
        )
    }

    val gridPresenter = remember(engine) {
        EditorGridPresenter(
            sessionManager = engine.sessionManager,
            initialScreen = EditorGridScreen(
                initialRootId = "MainWorkspace",
                initialDocId = "Welcome.md",
            ),
        )
    }

    val treePresenter = remember(treeRepo) {
        TreeNavigatorPresenter(
            repository = treeRepo,
            screen = TreeNavigatorScreen(initialRootId = "MainWorkspace"),
        )
    }

    val pairingPresenter = remember(identityRepo) {
        DevicePairingPresenter(
            repository = identityRepo,
        )
    }

    val stateFlow = remember(presenter, scope) { presenter.present(scope) }
    val state by stateFlow.collectAsState()

    val gridStateFlow = remember(gridPresenter, scope) { gridPresenter.present(scope) }
    val gridState by gridStateFlow.collectAsState()

    val treeStateFlow = remember(treePresenter, scope) { treePresenter.present(scope) }
    val treeState by treeStateFlow.collectAsState()

    val pairingStateFlow = remember(pairingPresenter, scope) { pairingPresenter.present(scope) }
    val pairingState by pairingStateFlow.collectAsState()

    // Initialize default workspace hierarchy and welcome document
    LaunchedEffect(Unit) {
        val roots = engine.listRoots()
        if (roots.isEmpty()) {
            engine.createRoot("MainWorkspace", rootId = "MainWorkspace")
            treeRepo.refreshRoots()
            treeRepo.createDocRef(
                rootId = "MainWorkspace",
                docId = "Welcome.md",
                name = "Welcome.md",
            )
            docRepo.insertText(
                rootId = "MainWorkspace",
                docId = "Welcome.md",
                offset = 0,
                text = "# Welcome to Lava\n\nThis is your local-first collaborative rich-text editor and linked-data workspace.\n\n- Create notes and organize them in folders\n- Connect peers securely via cryptographic keyrings\n- Pair secondary devices using QR code handshakes\n",
            )
        }
    }

    // Sync tree selection to workbench document selection
    LaunchedEffect(treeState.selectedNodeId, treeState.activeDocId, treeState.previewDocId, treeState.linearizedItems) {
        val targetDocId = treeState.activeDocId ?: treeState.previewDocId ?: run {
            val selectedId = treeState.selectedNodeId
            val row = treeState.linearizedItems.find { it.id == selectedId }
            when (row) {
                is TreeItemRow.DocRefRow -> row.docId
                is TreeItemRow.DocAliasRow -> row.docId
                else -> null
            }
        } ?: run {
            // Default to first document if nothing selected yet
            val firstDoc = treeState.linearizedItems.filterIsInstance<TreeItemRow.DocRefRow>().firstOrNull()
            firstDoc?.docId
        }
        val rootId = treeState.activeRootId ?: "MainWorkspace"
        if (targetDocId != null) {
            val targetRow = treeState.linearizedItems.find {
                (it is TreeItemRow.DocRefRow && it.docId == targetDocId) ||
                (it is TreeItemRow.DocAliasRow && it.docId == targetDocId)
            }
            val title = when (targetRow) {
                is TreeItemRow.DocRefRow -> targetRow.name
                is TreeItemRow.DocAliasRow -> targetRow.name
                else -> targetDocId
            }
            if (targetDocId != state.activeDocId || rootId != state.activeRootId) {
                state.eventSink(
                    WorkbenchUiEvent.SelectDocument(
                        rootId = rootId,
                        docId = targetDocId,
                    )
                )
            }
            gridState.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = rootId,
                    docId = targetDocId,
                    title = title,
                    isPreview = true,
                )
            )
        }
    }

    // Sync active document selection from workbench state into editor grid
    LaunchedEffect(state.activeDocId, state.activeRootId) {
        val rootId = state.activeRootId
        val docId = state.activeDocId
        if (rootId != null && docId != null) {
            val targetRow = treeState.linearizedItems.find {
                (it is TreeItemRow.DocRefRow && it.docId == docId) ||
                (it is TreeItemRow.DocAliasRow && it.docId == docId)
            }
            val title = when (targetRow) {
                is TreeItemRow.DocRefRow -> targetRow.name
                is TreeItemRow.DocAliasRow -> targetRow.name
                else -> docId
            }
            gridState.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = rootId,
                    docId = docId,
                    title = title,
                    isPreview = true,
                )
            )
        }
    }

    LavaTheme {
        WorkbenchShell(
            state = state,
            sidebarContent = {
                when (state.activeActivity) {
                    ActivityItem.EXPLORER -> TreeNavigatorView(state = treeState)
                    ActivityItem.SETTINGS, ActivityItem.KEYRING -> DevicePairingView(state = pairingState)
                    else -> Unit
                }
            },
            editorContent = {
                MultiWindowEditorHost(
                    state = gridState,
                    editorContent = { tab ->
                        DocumentEditorPane(
                            repository = docRepo,
                            tab = tab,
                        )
                    }
                )
            }
        )
    }
}

@Composable
private fun DocumentEditorPane(
    repository: DocumentRepository,
    tab: EditorTab,
) {
    val scope = rememberCoroutineScope()
    val presenter = remember(repository, tab.rootId, tab.docId) {
        DocumentEditorPresenter(
            repository = repository,
            screen = DocumentEditorScreen(
                rootId = tab.rootId,
                docId = tab.docId,
            ),
        )
    }
    val stateFlow = remember(presenter, scope) { presenter.present(scope) }
    val state by stateFlow.collectAsState()

    DocumentEditorView(state = state)
}
