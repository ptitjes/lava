package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.ClearJumpHighlight
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.StopFollowingCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.ToggleIncognito
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.ToggleRosterPopover
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.UpdateActiveHeading
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.UpdateScrollPosition
import io.github.ptitjes.lava.ui.contracts.DocumentModeRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentOutlineRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentScrollPositionRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.DocumentStageRegistry
import io.github.ptitjes.lava.ui.contracts.EditorScrollPosition
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlin.concurrent.atomics.ExperimentalAtomicApi

public val DEFAULT_STAGE_ADAPTERS: Map<String, DocumentStageAdapter> by lazy {
    mapOf(
        DocTypeIds.TEXT to TextDocumentStageAdapter(),
        DocTypeIds.MARKDOWN to MarkdownDocumentStageAdapter(),
        DocTypeIds.MARKDOWN_LD to MdLdDocumentStageAdapter(),
    )
}

@OptIn(ExperimentalAtomicApi::class)
@AssistedInject
public class DocumentEditorPresenter(
    private val documentStore: DocumentStore,
    private val presenceService: PresenceService,
    private val treeStore: TreeStore,
    private val collaboratorPresenceProducer: CollaboratorPresenceStateProducer,
    private val stageRegistry: DocumentStageRegistry =
        DocumentStageRegistry(DEFAULT_STAGE_ADAPTERS),
    private val outlineRegistry: DocumentOutlineRegistry = DocumentOutlineRegistry(),
    private val modeRegistry: DocumentModeRegistry = DocumentModeRegistry(),
    private val scrollPositionRegistry: DocumentScrollPositionRegistry =
        DocumentScrollPositionRegistry(),
    @Assisted private val screen: DocumentEditorScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<DocumentEditorScreen.State> {

    public constructor(
        documentStore: DocumentStore,
        presenceService: PresenceService,
        treeStore: TreeStore,
        screen: DocumentEditorScreen,
        navigator: Navigator,
    ) : this(
        documentStore = documentStore,
        presenceService = presenceService,
        treeStore = treeStore,
        collaboratorPresenceProducer = RealCollaboratorPresenceStateProducer(presenceService),
        stageRegistry = DocumentStageRegistry(DEFAULT_STAGE_ADAPTERS),
        outlineRegistry = DocumentOutlineRegistry(),
        modeRegistry = DocumentModeRegistry(),
        scrollPositionRegistry = DocumentScrollPositionRegistry(),
        screen = screen,
        navigator = navigator,
    )

    @CircuitInject(DocumentEditorScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: DocumentEditorScreen,
            navigator: Navigator,
        ): DocumentEditorPresenter
    }

    @Composable
    private fun rememberStageController(
        docId: io.github.ptitjes.lava.core.foundation.DocId,
        docState: DocumentState,
        treeNodes: List<TreeNodeItemState> = emptyList(),
    ): Pair<StageEditorController, DocumentStageAdapter> {
        val hasLiveDoc = documentStore.peekDocument(docId) != null
        val treeDocTypeId =
            treeNodes
                .firstOrNull {
                    when (it) {
                        is TreeNodeItemState.DocRef -> it.docId == docId
                        is TreeNodeItemState.DocAlias -> it.docId == docId
                        else -> false
                    }
                }
                ?.let {
                    when (it) {
                        is TreeNodeItemState.DocRef -> it.docTypeId.value
                        is TreeNodeItemState.DocAlias -> it.docTypeId.value
                        else -> null
                    }
                }
        val effectiveDocTypeId =
            docState.docTypeId.value.takeIf { docState.isLoaded }
                ?: treeDocTypeId
                ?: documentStore.peekDocTypeId(docId)?.value
                ?: DocTypeIds.MARKDOWN_LD

        val adapter = stageRegistry.adapterFor(effectiveDocTypeId)

        val stageController: StageEditorController =
            retain(docId.value, hasLiveDoc, effectiveDocTypeId) {
                val liveDoc = documentStore.peekDocument(docId)
                adapter.createStageController(
                    docId = docId.value,
                    document = liveDoc,
                    fallbackText = docState.text,
                )
            }

        DisposableEffect(stageController) {
            onDispose {
                stageController.baseController.close()
            }
        }

        return stageController to adapter
    }

    @Composable
    override fun present(): DocumentEditorScreen.State {
        val scope = rememberStableCoroutineScope()

        val docState by
            remember(screen.docId, screen.rootId) {
                    documentStore.observeDocument(
                        screen.docId,
                        if (screen.rootId.value.isEmpty()) null else screen.rootId,
                    )
                }
                .collectAsRetainedState(
                    DocumentState(
                        docId = screen.docId,
                        rootId = screen.rootId,
                        title = screen.docId.value,
                        text = "",
                        isLoaded = false,
                    ),
                )

        val treeNodes by
            remember(screen.rootId) {
                    if (screen.rootId.value.isNotBlank()) {
                        treeStore.observeTree(screen.rootId)
                    } else {
                        kotlinx.coroutines.flow.MutableStateFlow(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val (stageController, stageAdapter) =
            rememberStageController(screen.docId, docState, treeNodes)
        val baseController = stageController.baseController
        val rope by baseController.rope.collectAsState()
        val mode by baseController.mode.collectAsState()
        val selection by baseController.selection.collectAsState()
        val imeComposition by baseController.imeComposition.collectAsState()
        val activeOverlay by baseController.activeOverlay.collectAsState()
        val revealRequest by baseController.revealRequest.collectAsState()

        val tocSnapshot = stageAdapter.observeTocSnapshot(stageController)

        val session: DocumentSession =
            remember(screen.docId, screen.rootId, stageController, scope) {
                DefaultDocumentSession(
                    docId = screen.docId,
                    rootId = screen.rootId,
                    stageController = stageController,
                    documentStore = documentStore,
                    presenceService = presenceService,
                    treeStore = treeStore,
                    coroutineScope = scope,
                )
            }

        val revealHeadingHandler: (BlockId) -> Unit =
            remember(session) {
                { blockId ->
                    session.revealHeading(blockId)
                }
            }
        LaunchedEffect(screen.docId, tocSnapshot, revealHeadingHandler) {
            outlineRegistry.update(
                docId = screen.docId,
                snapshot = tocSnapshot,
                onRevealHeading = revealHeadingHandler,
            )
        }
        DisposableEffect(screen.docId, revealHeadingHandler) {
            onDispose {
                outlineRegistry.clear(screen.docId, revealHeadingHandler)
            }
        }

        val setModeHandler: (EditorMode) -> Unit =
            remember(session) {
                { targetMode ->
                    session.setEditorMode(targetMode)
                }
            }
        LaunchedEffect(screen.docId, mode, setModeHandler) {
            modeRegistry.update(
                docId = screen.docId,
                mode = mode,
                onSetMode = setModeHandler,
            )
        }
        DisposableEffect(screen.docId, setModeHandler) {
            onDispose {
                modeRegistry.clear(screen.docId, setModeHandler)
            }
        }

        val onRevealBlock: (BlockId) -> Unit =
            remember(baseController) { { blockId -> baseController.revealBlock(blockId) } }
        val getCurrentSelection: (() -> EditorSelection)? =
            remember(baseController, docState.isLoaded) {
                if (docState.isLoaded) ({ baseController.selection.value }) else null
            }
        val presence =
            collaboratorPresenceProducer.produce(
                docId = screen.docId,
                rope = rope,
                onRevealBlock = onRevealBlock,
                getCurrentSelection = getCurrentSelection,
            )

        DisposableEffect(baseController, presence.isIncognito) {
            baseController.onSelectionBroadcast =
                { offset, start, end, anchor, startAnchor, endAnchor ->
                    presence.broadcastCaret(offset, start, end, anchor, startAnchor, endAnchor)
                }
            onDispose {
                baseController.onSelectionBroadcast = null
            }
        }

        var currentActiveHeading by retain { mutableStateOf<String?>(null) }
        var currentActiveFragment by retain { mutableStateOf(screen.initialFragment) }
        var lastCopiedUrlState by retain { mutableStateOf<String?>(null) }
        var localTitleOverride by retain { mutableStateOf<String?>(null) }

        // Resolve initial fragment on load
        LaunchedEffect(screen.initialFragment, docState.isLoaded) {
            val frag = screen.initialFragment
            if (frag != null && docState.isLoaded) {
                currentActiveFragment = frag
                session.navigateToFragment(frag)
            }
        }

        val treeTitle =
            treeNodes
                .find {
                    it.nodeId == screen.docId.value ||
                        (it is TreeNodeItemState.DocRef && it.docId == screen.docId) ||
                        (it is TreeNodeItemState.DocAlias && it.docId == screen.docId)
                }
                ?.name
        val effectiveTitle =
            localTitleOverride ?: treeTitle?.ifBlank { docState.title } ?: docState.title
        val hasLiveDoc = documentStore.peekDocument(screen.docId) != null
        val effectiveCanUndo =
            if (hasLiveDoc) baseController.canUndo.collectAsState().value else docState.canUndo
        val effectiveCanRedo =
            if (hasLiveDoc) baseController.canRedo.collectAsState().value else docState.canRedo
        val initialScrollPosition =
            remember(screen.docId) { scrollPositionRegistry.get(screen.docId) }
        val latestTreeNodes by rememberUpdatedState(treeNodes)
        val latestPresence by rememberUpdatedState(presence)
        val latestActiveFragment by rememberUpdatedState(currentActiveFragment)
        val eventSink: (DocumentEditorScreen.Event) -> Unit =
            remember(screen.docId, session, scrollPositionRegistry) {
                { event ->
                    val currentPresence = latestPresence
                    handleEditingMutation(session, event, currentPresence.onDisengageFollow)
                    when (event) {
                        is UpdateCaret ->
                            handleCaretUpdate(
                                session,
                                event,
                                currentPresence.isIncognito,
                                currentPresence.onDisengageFollow,
                            )
                        is RenameDocument -> {
                            val trimmed = event.newTitle.trim()
                            if (trimmed.isNotBlank()) {
                                localTitleOverride = trimmed
                                session.renameDocument(trimmed, latestTreeNodes)
                            }
                        }
                        is JumpToCollaborator -> currentPresence.onJumpToCollaborator(event.peerId)
                        is FollowCollaborator -> currentPresence.onFollowCollaborator(event.peerId)
                        is StopFollowingCollaborator ->
                            currentPresence.onStopFollowingCollaborator()
                        is SetPresenceDensity -> currentPresence.onSetPresenceDensity(event.density)
                        is ToggleIncognito -> currentPresence.onToggleIncognito(event.enabled)
                        is ToggleRosterPopover -> currentPresence.onToggleRosterPopover()
                        is ClearJumpHighlight -> {
                            currentPresence.onClearJumpHighlight()
                            session.clearRevealRequest()
                        }
                        is UpdateActiveHeading -> currentActiveHeading = event.heading
                        is UpdateScrollPosition ->
                            scrollPositionRegistry.update(
                                docId = screen.docId,
                                position =
                                    EditorScrollPosition(
                                        firstVisibleItemIndex = event.firstVisibleItemIndex,
                                        firstVisibleItemScrollOffset =
                                            event.firstVisibleItemScrollOffset,
                                    ),
                            )
                        else ->
                            handleNavigationAction(
                                session = session,
                                event = event,
                                currentActiveFragment = latestActiveFragment,
                                onUpdateActiveFragment = { currentActiveFragment = it },
                                onUpdateCopiedUrl = { lastCopiedUrlState = it },
                            )
                    }
                }
            }

        return DocumentEditorScreen.State(
            docId = screen.docId,
            rootId = screen.rootId,
            docTypeId = docState.docTypeId,
            title = effectiveTitle,
            stageController = stageController,
            stageAdapter = stageAdapter,
            mode = mode,
            selection = selection,
            imeComposition = imeComposition,
            activeOverlay = activeOverlay,
            toc = tocSnapshot.toc,
            tocTree = tocSnapshot.tocTree,
            activeTocEntry = tocSnapshot.activeTocEntry,
            lamportClock = docState.lamportClock,
            isLoaded = docState.isLoaded,
            canUndo = effectiveCanUndo,
            canRedo = effectiveCanRedo,
            remoteCarets = presence.remoteCarets,
            collaborators = presence.collaborators,
            presenceDensity = presence.presenceDensity,
            isIncognito = presence.isIncognito,
            followingPeerId = presence.followingPeerId,
            jumpTargetBlockId =
                revealRequest?.blockId?.id?.toString() ?: presence.jumpTargetBlockId,
            focusPulseTimestamp = revealRequest?.timestampMs ?: presence.focusPulseTimestamp,
            isRosterPopoverOpen = presence.isRosterPopoverOpen,
            scrollbarMarkers = presence.scrollbarMarkers,
            activeHeading = currentActiveHeading ?: tocSnapshot.activeTocEntry?.title,
            activeFragment = currentActiveFragment,
            lastCopiedUrl = lastCopiedUrlState,
            initialScrollPosition = initialScrollPosition,
            eventSink = eventSink,
        )
    }
}
