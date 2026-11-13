package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.MdRichText
import io.github.ptitjes.lava.core.document.text.MdLdRichText
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ClearJumpHighlight
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.StopFollowingCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleIncognito
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleRosterPopover
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateActiveHeading
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
@AssistedInject
public class DocumentEditorPresenter(
    private val documentStore: DocumentStore,
    private val presenceService: PresenceService,
    private val treeStore: TreeStore,
    private val collaboratorPresenceProducer: CollaboratorPresenceStateProducer,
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
        collaboratorPresenceProducer = CollaboratorPresenceStateProducer(presenceService),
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
        docId: String,
        docState: DocumentState,
        treeNodes: List<TreeNodeItemState> = emptyList(),
    ): StageEditorController {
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
                        is TreeNodeItemState.DocRef -> it.docTypeId
                        is TreeNodeItemState.DocAlias -> it.docTypeId
                        else -> null
                    }
                }
        val effectiveDocTypeId =
            docState.docTypeId.takeIf { docState.isLoaded }
                ?: treeDocTypeId
                ?: documentStore.peekDocTypeId(docId)
                ?: DocTypeIds.MARKDOWN_LD

        val stageController: StageEditorController =
            retain(docId, hasLiveDoc, effectiveDocTypeId) {
                val liveDoc = documentStore.peekDocument(docId)
                when {
                    liveDoc is Text ->
                        StageEditorController.TextStage(TextEditorController(document = liveDoc))
                    liveDoc != null && effectiveDocTypeId == DocTypeIds.MARKDOWN -> {
                        @Suppress("UNCHECKED_CAST")
                        StageEditorController.MarkdownStage(
                            MdEditorController(document = liveDoc as MdRichText),
                        )
                    }
                    liveDoc != null -> {
                        @Suppress("UNCHECKED_CAST")
                        StageEditorController.MdLdStage(
                            MdLdEditorController(document = liveDoc as MdLdRichText, docId = docId),
                        )
                    }
                    effectiveDocTypeId == DocTypeIds.TEXT -> {
                        StageEditorController.TextStage(
                            TextEditorController(
                                document =
                                    Text(
                                        replicaId =
                                            us.tractat.kuilt.crdt.ReplicaId("local-fallback"),
                                    ),
                            ),
                        )
                    }
                    effectiveDocTypeId == DocTypeIds.MARKDOWN -> {
                        val fallbackDoc =
                            io.github.ptitjes.lava.core.format.markdown.MarkdownCodec.parse(
                                "local-fallback",
                                docState.text,
                            )
                        StageEditorController.MarkdownStage(
                            MdEditorController(document = fallbackDoc),
                        )
                    }
                    else -> {
                        val fallbackDoc = MDLDCodec.parse("local-fallback", docState.text)
                        StageEditorController.MdLdStage(
                            MdLdEditorController(document = fallbackDoc, docId = docId),
                        )
                    }
                }
            }

        DisposableEffect(stageController) {
            onDispose {
                stageController.baseController.close()
            }
        }

        return stageController
    }

    @Composable
    private fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot {
        return when (stageController) {
            is StageEditorController.MarkdownStage -> {
                val toc by stageController.controller.toc.collectAsState()
                val tocTree by stageController.controller.tocTree.collectAsState()
                val activeTocEntry by stageController.controller.activeTocEntry.collectAsState()
                TocSnapshot(toc = toc, tocTree = tocTree, activeTocEntry = activeTocEntry)
            }
            is StageEditorController.MdLdStage -> {
                val toc by stageController.controller.toc.collectAsState()
                val tocTree by stageController.controller.tocTree.collectAsState()
                val activeTocEntry by stageController.controller.activeTocEntry.collectAsState()
                TocSnapshot(toc = toc, tocTree = tocTree, activeTocEntry = activeTocEntry)
            }
            is StageEditorController.TextStage -> {
                TocSnapshot()
            }
        }
    }

    @Composable
    override fun present(): DocumentEditorScreen.State {
        val scope = rememberStableCoroutineScope()

        val docState by
            documentStore
                .observeDocument(screen.docId, screen.rootId)
                .collectAsRetainedState(
                    DocumentState(
                        docId = screen.docId,
                        rootId = screen.rootId,
                        title = screen.docId,
                        text = "",
                        isLoaded = false,
                    ),
                )

        val treeNodes by
            remember(screen.rootId) {
                    if (screen.rootId.isNotBlank()) {
                        treeStore.observeTree(screen.rootId)
                    } else {
                        kotlinx.coroutines.flow.MutableStateFlow(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val stageController = rememberStageController(screen.docId, docState, treeNodes)
        val baseController = stageController.baseController
        val rope by baseController.rope.collectAsState()
        val mode by baseController.mode.collectAsState()
        val selection by baseController.selection.collectAsState()
        val imeComposition by baseController.imeComposition.collectAsState()
        val activeOverlay by baseController.activeOverlay.collectAsState()
        val revealRequest by baseController.revealRequest.collectAsState()

        val tocSnapshot = observeTocSnapshot(stageController)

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

        val presence =
            collaboratorPresenceProducer.produce(
                docId = screen.docId,
                rope = rope,
                onRevealBlock = { baseController.revealBlock(it) },
                getCurrentSelection = { baseController.selection.value },
            )

        DisposableEffect(baseController, presence.isIncognito) {
            baseController.onSelectionBroadcast = { offset, start, end ->
                presence.broadcastCaret(offset, start, end)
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
                    it.nodeId == screen.docId ||
                        (it is TreeNodeItemState.DocRef && it.docId == screen.docId) ||
                        (it is TreeNodeItemState.DocAlias && it.docId == screen.docId)
                }
                ?.name
        val effectiveTitle =
            localTitleOverride ?: treeTitle?.ifBlank { docState.title } ?: docState.title
        val hasLiveDoc = documentStore.peekDocument(screen.docId) != null
        val effectiveText = if (hasLiveDoc) rope.text() else docState.text
        val effectiveCanUndo =
            if (hasLiveDoc) baseController.canUndo.collectAsState().value else docState.canUndo
        val effectiveCanRedo =
            if (hasLiveDoc) baseController.canRedo.collectAsState().value else docState.canRedo

        return DocumentEditorScreen.State(
            docId = screen.docId,
            rootId = screen.rootId,
            docTypeId = docState.docTypeId,
            title = effectiveTitle,
            text = effectiveText,
            stageController = stageController,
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
            eventSink = { event ->
                handleEditingMutation(session, event, presence.onDisengageFollow)
                when (event) {
                    is UpdateCaret ->
                        handleCaretUpdate(
                            session,
                            event,
                            presence.isIncognito,
                            presence.onDisengageFollow,
                        )
                    is RenameDocument -> {
                        val trimmed = event.newTitle.trim()
                        if (trimmed.isNotBlank()) {
                            localTitleOverride = trimmed
                            session.renameDocument(trimmed, treeNodes)
                        }
                    }
                    is JumpToCollaborator -> presence.onJumpToCollaborator(event.peerId)
                    is FollowCollaborator -> presence.onFollowCollaborator(event.peerId)
                    is StopFollowingCollaborator -> presence.onStopFollowingCollaborator()
                    is SetPresenceDensity -> presence.onSetPresenceDensity(event.density)
                    is ToggleIncognito -> presence.onToggleIncognito(event.enabled)
                    is ToggleRosterPopover -> presence.onToggleRosterPopover()
                    is ClearJumpHighlight -> {
                        presence.onClearJumpHighlight()
                        session.clearRevealRequest()
                    }
                    is UpdateActiveHeading -> currentActiveHeading = event.heading
                    else ->
                        handleNavigationAction(
                            session = session,
                            event = event,
                            currentActiveFragment = currentActiveFragment,
                            onUpdateActiveFragment = { currentActiveFragment = it },
                            onUpdateCopiedUrl = { lastCopiedUrlState = it },
                        )
                }
            },
        )
    }
}
