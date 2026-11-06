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
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.navigation.DocumentUrlHelper
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ClearJumpHighlight
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CopyCanonicalUrl
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CopyPathAlias
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.DeleteText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.InsertText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.NavigateToFragment
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Redo
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RevealEntity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RevealHeading
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Save
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetEditorMode
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.StopFollowingCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleIncognito
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleRosterPopover
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Undo
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateActiveHeading
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch
import kotlin.time.Clock

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
@AssistedInject
public class DocumentEditorPresenter(
    private val documentStore: DocumentStore,
    private val presenceService: PresenceService,
    private val treeStore: TreeStore,
    @Assisted private val screen: DocumentEditorScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<DocumentEditorScreen.State> {

    @CircuitInject(DocumentEditorScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: DocumentEditorScreen,
            navigator: Navigator,
        ): DocumentEditorPresenter
    }

    @Composable
    override fun present(): DocumentEditorScreen.State {
        val scope = rememberStableCoroutineScope()

        val docState by documentStore.observeDocument(screen.docId, screen.rootId).collectAsRetainedState(
            DocumentState(
                docId = screen.docId,
                rootId = screen.rootId,
                title = screen.docId,
                text = "",
                isLoaded = false,
            ),
        )

        val presenceState by presenceService.observePresenceState(screen.docId).collectAsRetainedState(
            PresenceState(
                docId = screen.docId,
                localPeerId = presenceService.localPeerId,
                remoteCarets = emptyList(),
            ),
        )

        val treeNodes by remember(screen.rootId) {
            if (screen.rootId.isNotBlank()) {
                treeStore.observeTree(screen.rootId)
            } else {
                kotlinx.coroutines.flow.MutableStateFlow(emptyList())
            }
        }.collectAsRetainedState(initial = emptyList())

        var currentDensity by retain { mutableStateOf(PresenceDensity.FullAwareness) }
        var isIncognitoMode by retain { mutableStateOf(false) }
        var currentFollowingPeerId by retain { mutableStateOf<String?>(null) }
        var currentJumpTargetBlockId by retain { mutableStateOf<String?>(null) }
        var currentFocusPulseTimestamp by retain { mutableStateOf(0L) }
        var isRosterPopoverOpenState by retain { mutableStateOf(false) }
        var currentActiveHeading by retain { mutableStateOf<String?>(null) }
        var currentActiveFragment by retain { mutableStateOf(screen.initialFragment) }
        var lastCopiedUrlState by retain { mutableStateOf<String?>(null) }
        var localTitleOverride by retain { mutableStateOf<String?>(null) }

        val hasLiveDoc = documentStore.peekDocument(screen.docId) != null

        val effectiveDocTypeId = docState.docTypeId.takeIf { docState.isLoaded }
            ?: documentStore.peekDocTypeId(screen.docId)
            ?: DocTypeIds.MARKDOWN_LD

        val stageController: StageEditorController = retain(screen.docId, hasLiveDoc, effectiveDocTypeId) {
            val liveDoc = documentStore.peekDocument(screen.docId)
            when {
                liveDoc is Text -> StageEditorController.TextStage(TextEditorController(document = liveDoc))
                liveDoc != null && effectiveDocTypeId == DocTypeIds.MARKDOWN -> {
                    @Suppress("UNCHECKED_CAST")
                    StageEditorController.MarkdownStage(MdEditorController(document = liveDoc as MdRichText))
                }
                liveDoc != null -> {
                    @Suppress("UNCHECKED_CAST")
                    StageEditorController.MdldStage(MdldEditorController(document = liveDoc as MdldRichText, docId = screen.docId))
                }
                effectiveDocTypeId == DocTypeIds.TEXT -> {
                    StageEditorController.TextStage(TextEditorController(document = Text(replicaId = us.tractat.kuilt.crdt.ReplicaId("local-fallback"))))
                }
                effectiveDocTypeId == DocTypeIds.MARKDOWN -> {
                    StageEditorController.MarkdownStage(MdEditorController(document = io.github.ptitjes.lava.core.crdt.markdown.mdRichText("local-fallback")))
                }
                else -> {
                    val fallbackDoc = MDLDCodec.parse("local-fallback", docState.text)
                    StageEditorController.MdldStage(MdldEditorController(document = fallbackDoc, docId = screen.docId))
                }
            }
        }

        DisposableEffect(stageController) {
            onDispose {
                stageController.baseController.close()
            }
        }

        val baseController = stageController.baseController
        val rope by baseController.rope.collectAsState()
        val mode by baseController.mode.collectAsState()
        val selection by baseController.selection.collectAsState()
        val imeComposition by baseController.imeComposition.collectAsState()
        val activeOverlay by baseController.activeOverlay.collectAsState()
        val revealRequest by baseController.revealRequest.collectAsState()

        val emptyToc = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<io.github.ptitjes.lava.core.format.markdown.TocEntry>()) }
        val emptyTocTree = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<io.github.ptitjes.lava.core.format.markdown.TocNode>()) }
        val emptyActiveToc = remember { kotlinx.coroutines.flow.MutableStateFlow<io.github.ptitjes.lava.core.format.markdown.TocEntry?>(null) }

        val toc by when (stageController) {
            is StageEditorController.MarkdownStage -> stageController.controller.toc
            is StageEditorController.MdldStage -> stageController.controller.toc
            is StageEditorController.TextStage -> emptyToc
        }.collectAsState()

        val tocTree by when (stageController) {
            is StageEditorController.MarkdownStage -> stageController.controller.tocTree
            is StageEditorController.MdldStage -> stageController.controller.tocTree
            is StageEditorController.TextStage -> emptyTocTree
        }.collectAsState()

        val activeTocEntry by when (stageController) {
            is StageEditorController.MarkdownStage -> stageController.controller.activeTocEntry
            is StageEditorController.MdldStage -> stageController.controller.activeTocEntry
            is StageEditorController.TextStage -> emptyActiveToc
        }.collectAsState()

        // Wire local caret broadcast to PresenceChannel unless incognito
        var lastBroadcastOffset by retain { mutableStateOf(-1) }
        var lastBroadcastStart by retain { mutableStateOf<Int?>(null) }
        var lastBroadcastEnd by retain { mutableStateOf<Int?>(null) }

        DisposableEffect(baseController, isIncognitoMode) {
            baseController.onSelectionBroadcast = { offset, start, end ->
                if (offset != lastBroadcastOffset || start != lastBroadcastStart || end != lastBroadcastEnd) {
                    lastBroadcastOffset = offset
                    lastBroadcastStart = start
                    lastBroadcastEnd = end
                    if (currentFollowingPeerId != null && FollowModeCoordinator.shouldDisengage(true)) {
                        currentFollowingPeerId = null
                    }
                    if (!isIncognitoMode) {
                        scope.launch {
                            presenceService.updateLocalCaret(docId = screen.docId, offset = offset, selectionStart = start, selectionEnd = end)
                        }
                    }
                }
            }
            onDispose {
                baseController.onSelectionBroadcast = null
            }
        }

        // Resolve initial fragment on load
        LaunchedEffect(screen.initialFragment, docState.isLoaded) {
            val frag = screen.initialFragment
            if (frag != null && docState.isLoaded) {
                currentActiveFragment = frag
                when (stageController) {
                    is StageEditorController.MdldStage -> {
                        if (stageController.controller.revealEntity(frag)) {
                            currentJumpTargetBlockId = stageController.controller.revealRequest.value?.blockId?.id?.toString()
                            currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        }
                    }
                    is StageEditorController.MarkdownStage -> {
                        val entry = stageController.controller.toc.value.firstOrNull {
                            it.slug.equals(frag.removePrefix("#"), ignoreCase = true)
                        }
                        if (entry != null) {
                            stageController.controller.revealHeading(entry.blockId)
                            currentJumpTargetBlockId = entry.blockId.id.toString()
                            currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        }
                    }
                    is StageEditorController.TextStage -> {}
                }
            }
        }

        // Follow mode tracking
        LaunchedEffect(currentFollowingPeerId, presenceState.remoteCarets, rope) {
            val followedId = currentFollowingPeerId ?: return@LaunchedEffect
            val followedCaret = presenceState.remoteCarets.firstOrNull { it.peerId == followedId } ?: return@LaunchedEffect
            val resolvedIdx = followedCaret.resolveOffset(rope)
            val targetBlock = rope.blockAt(resolvedIdx.coerceIn(0, rope.length))
            val targetIdStr = targetBlock.id.id.toString()
            if (targetIdStr != currentJumpTargetBlockId) {
                currentJumpTargetBlockId = targetIdStr
                currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                baseController.revealBlock(targetBlock.id)
            }
        }

        val (roster, markers) = remember(presenceState.remoteCarets, rope, currentFollowingPeerId) {
            val blockRanges = rope.blocks.map { b ->
                val endExcl = if (b.charRange.isEmpty()) b.charRange.first + 1 else b.charRange.last + 2
                b.id.id.toString() to (b.charRange.first until endExcl)
            }
            val now = Clock.System.now().toEpochMilliseconds()
            val rosterItems = presenceState.remoteCarets.map { caret ->
                val resolvedOffset = caret.resolveOffset(rope)
                val lifecycle = PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, now)
                val targetBlockId = FollowModeCoordinator.findTargetBlockId(resolvedOffset, blockRanges)
                CollaboratorRosterItem(
                    peerId = caret.peerId,
                    displayName = caret.displayName,
                    colorSlot = caret.colorIndex,
                    pingLatencyMs = caret.pingLatencyMs,
                    activeBlockId = targetBlockId,
                    cursorOffset = resolvedOffset,
                    lastActiveTimestamp = caret.lastActiveTimestamp,
                    lifecycleState = lifecycle,
                    isFollowed = caret.peerId == currentFollowingPeerId,
                )
            }
            val scrollbarMarkers = presenceState.remoteCarets.map { caret ->
                val resolvedOffset = caret.resolveOffset(rope)
                val normalizedPos = ScrollbarMarkerCalculator.calculateNormalizedPosition(resolvedOffset, rope.length)
                val targetBlockId = FollowModeCoordinator.findTargetBlockId(resolvedOffset, blockRanges)
                ScrollbarMarker(
                    peerId = caret.peerId,
                    colorSlot = caret.colorIndex,
                    normalizedPosition = normalizedPos,
                    blockId = targetBlockId,
                )
            }
            rosterItems to scrollbarMarkers
        }

        val treeTitle = treeNodes.find {
            it.nodeId == screen.docId ||
                (it is TreeNodeItemState.DocRef && it.docId == screen.docId) ||
                (it is TreeNodeItemState.DocAlias && it.docId == screen.docId)
        }?.name
        val effectiveTitle = localTitleOverride ?: treeTitle?.ifBlank { docState.title } ?: docState.title
        val effectiveText = if (hasLiveDoc) rope.text() else docState.text
        val effectiveCanUndo = if (hasLiveDoc) baseController.canUndo.collectAsState().value else docState.canUndo
        val effectiveCanRedo = if (hasLiveDoc) baseController.canRedo.collectAsState().value else docState.canRedo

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
            toc = toc,
            tocTree = tocTree,
            activeTocEntry = activeTocEntry,
            lamportClock = docState.lamportClock,
            isLoaded = docState.isLoaded,
            canUndo = effectiveCanUndo,
            canRedo = effectiveCanRedo,
            remoteCarets = presenceState.remoteCarets,
            collaborators = roster,
            presenceDensity = currentDensity,
            isIncognito = isIncognitoMode,
            followingPeerId = currentFollowingPeerId,
            jumpTargetBlockId = revealRequest?.blockId?.id?.toString() ?: currentJumpTargetBlockId,
            focusPulseTimestamp = revealRequest?.timestampMs ?: currentFocusPulseTimestamp,
            isRosterPopoverOpen = isRosterPopoverOpenState,
            scrollbarMarkers = markers,
            activeHeading = currentActiveHeading ?: activeTocEntry?.title,
            activeFragment = currentActiveFragment,
            lastCopiedUrl = lastCopiedUrlState,
            eventSink = { event ->
                when (event) {
                    is InsertText -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.setCollapsedCaret(event.offset)
                        baseController.typeText(event.text)
                        baseController.document.flushActiveGroup()
                    }
                    is DeleteText -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.setSelection(event.offset, event.offset + event.length, triggerInlineBarSettle = false)
                        baseController.deleteBackward()
                        baseController.document.flushActiveGroup()
                    }
                    is UpdateCaret -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        if (event.selectionStart != null && event.selectionEnd != null) {
                            baseController.setSelection(event.selectionStart, event.selectionEnd)
                        } else {
                            baseController.setCollapsedCaret(event.offset)
                        }
                        if (!isIncognitoMode) {
                            scope.launch {
                                presenceService.updateLocalCaret(
                                    docId = screen.docId,
                                    offset = event.offset,
                                    selectionStart = event.selectionStart,
                                    selectionEnd = event.selectionEnd,
                                )
                            }
                        }
                    }
                    is SetEditorMode -> {
                        baseController.setMode(event.mode)
                    }
                    is RenameDocument -> {
                        val trimmed = event.newTitle.trim()
                        if (trimmed.isNotBlank()) {
                            localTitleOverride = trimmed
                            scope.launch {
                                val targetNodeId = treeNodes.find {
                                    (it is TreeNodeItemState.DocRef && it.docId == screen.docId) ||
                                        (it is TreeNodeItemState.DocAlias && it.docId == screen.docId)
                                }?.nodeId ?: screen.docId
                                treeStore.renameNode(screen.rootId, targetNodeId, trimmed)
                            }
                        }
                    }
                    is Undo -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.undo()
                    }
                    is Redo -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.redo()
                    }
                    is Save -> {
                        scope.launch {
                            documentStore.saveDocument(screen.docId)
                        }
                    }
                    is RevealHeading -> {
                        when (stageController) {
                            is StageEditorController.MarkdownStage -> stageController.controller.revealHeading(event.blockId)
                            is StageEditorController.MdldStage -> stageController.controller.revealHeading(event.blockId)
                            is StageEditorController.TextStage -> stageController.controller.revealBlock(event.blockId)
                        }
                    }
                    is RevealEntity -> {
                        if (stageController is StageEditorController.MdldStage) {
                            stageController.controller.revealEntity(event.iriOrFragment)
                        }
                    }
                    is JumpToCollaborator -> {
                        val caret = presenceState.remoteCarets.firstOrNull { it.peerId == event.peerId }
                        if (caret != null) {
                            val resolved = caret.resolveOffset(rope)
                            val targetBlock = rope.blockAt(resolved.coerceIn(0, rope.length))
                            currentJumpTargetBlockId = targetBlock.id.id.toString()
                            currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                            baseController.revealBlock(targetBlock.id)
                        }
                    }
                    is FollowCollaborator -> {
                        if (currentFollowingPeerId == event.peerId) {
                            currentFollowingPeerId = null
                        } else {
                            currentFollowingPeerId = event.peerId
                            val caret = presenceState.remoteCarets.firstOrNull { it.peerId == event.peerId }
                            if (caret != null) {
                                val resolved = caret.resolveOffset(rope)
                                val targetBlock = rope.blockAt(resolved.coerceIn(0, rope.length))
                                currentJumpTargetBlockId = targetBlock.id.id.toString()
                                currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                                baseController.revealBlock(targetBlock.id)
                            }
                        }
                    }
                    is StopFollowingCollaborator -> {
                        currentFollowingPeerId = null
                    }
                    is SetPresenceDensity -> {
                        currentDensity = event.density
                    }
                    is ToggleIncognito -> {
                        isIncognitoMode = event.enabled
                        if (!isIncognitoMode) {
                            val sel = baseController.selection.value
                            scope.launch {
                                presenceService.updateLocalCaret(
                                    docId = screen.docId,
                                    offset = sel.focus.index,
                                    selectionStart = if (sel.isCollapsed) null else sel.minIndex,
                                    selectionEnd = if (sel.isCollapsed) null else sel.maxIndex,
                                )
                            }
                        } else {
                            scope.launch {
                                presenceService.removePeerPresence(screen.docId, presenceService.localPeerId)
                            }
                        }
                    }
                    is ToggleRosterPopover -> {
                        isRosterPopoverOpenState = !isRosterPopoverOpenState
                    }
                    is ClearJumpHighlight -> {
                        currentJumpTargetBlockId = null
                        baseController.clearRevealRequest()
                    }
                    is NavigateToFragment -> {
                        currentActiveFragment = event.fragment
                        when (stageController) {
                            is StageEditorController.MdldStage -> stageController.controller.revealEntity(event.fragment)
                            is StageEditorController.MarkdownStage -> {
                                val entry = stageController.controller.toc.value.firstOrNull {
                                    it.slug.equals(event.fragment.removePrefix("#"), ignoreCase = true)
                                }
                                if (entry != null) stageController.controller.revealHeading(entry.blockId)
                            }
                            is StageEditorController.TextStage -> {}
                        }
                    }
                    is CopyCanonicalUrl -> {
                        val url = DocumentUrlHelper.buildCanonicalUrl(screen.docId, event.fragment ?: currentActiveFragment)
                        lastCopiedUrlState = url
                    }
                    is CopyPathAlias -> {
                        val url = DocumentUrlHelper.buildPathAlias(screen.rootId, listOf(screen.docId), event.fragment ?: currentActiveFragment)
                        lastCopiedUrlState = url
                    }
                    is UpdateActiveHeading -> {
                        currentActiveHeading = event.heading
                    }
                }
            },
        )
    }
}
