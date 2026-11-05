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
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.MdDocumentSession
import io.github.ptitjes.lava.core.session.MdldDocumentSession
import io.github.ptitjes.lava.core.session.TextDocumentSession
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

@AssistedInject
public class DocumentEditorPresenter(
    private val repository: DocumentRepository,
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

        val docState by repository.observeDocument(screen.rootId, screen.docId).collectAsRetainedState(
            DocumentState(
                docId = screen.docId,
                rootId = screen.rootId,
                title = screen.docId,
                text = "",
                isLoaded = false,
            ),
        )

        val presenceState by repository.observePresence(screen.docId).collectAsRetainedState(
            PresenceState(
                docId = screen.docId,
                localPeerId = "local",
                remoteCarets = emptyList(),
            ),
        )

        var currentDensity by retain { mutableStateOf(PresenceDensity.FullAwareness) }
        var isIncognitoMode by retain { mutableStateOf(false) }
        var currentFollowingPeerId by retain { mutableStateOf<String?>(null) }
        var currentJumpTargetBlockId by retain { mutableStateOf<String?>(null) }
        var currentFocusPulseTimestamp by retain { mutableStateOf(0L) }
        var isRosterPopoverOpenState by retain { mutableStateOf(false) }
        var currentActiveHeading by retain { mutableStateOf<String?>(null) }
        var currentActiveFragment by retain { mutableStateOf(screen.initialFragment) }
        var lastCopiedUrlState by retain { mutableStateOf<String?>(null) }

        // Resolve or create the stage-specific editor controller bound to the active DocumentSession
        val lavaRepo = repository as? LavaDocumentRepository
        val liveSession = remember(screen.rootId, screen.docId, docState.docTypeId) {
            lavaRepo?.sessionManager?.getOrCreateSessionSync(screen.rootId, screen.docId)
        }

        // Acquire a session handle for the lifetime of this presenter composition when backed by LavaDocumentRepository
        DisposableEffect(screen.rootId, screen.docId) {
            var acquiredHandle: DocumentSessionHandle? = null
            if (lavaRepo != null) {
                scope.launch {
                    val _ = runCatching {
                        acquiredHandle = lavaRepo.acquireSession(screen.rootId, screen.docId)
                    }
                }
            }
            onDispose {
                acquiredHandle?.release()
            }
        }

        val stageController: StageEditorController = retain(screen.docId, liveSession?.docTypeId ?: docState.docTypeId) {
            when (val s = liveSession) {
                is TextDocumentSession -> StageEditorController.TextStage(
                    TextEditorController(document = s.document),
                )
                is MdDocumentSession -> StageEditorController.MarkdownStage(
                    MdEditorController(document = s.document),
                )
                is MdldDocumentSession -> StageEditorController.MdldStage(
                    MdldEditorController(document = s.document, docId = screen.docId),
                )
                null -> {
                    // Fallback for lightweight test doubles implementing DocumentRepository without LavaDocumentRepository
                    val fallbackDoc = MDLDCodec.parse("local-fallback", docState.text)
                    StageEditorController.MdldStage(
                        MdldEditorController(document = fallbackDoc, docId = screen.docId),
                    )
                }
            }
        }

        // If using a lightweight test double without LavaDocumentRepository, keep fallback controller synced with docState.text
        LaunchedEffect(docState.text, liveSession == null) {
            if (liveSession == null && stageController is StageEditorController.MdldStage) {
                val ctrl = stageController.controller
                val currentSerialized = MDLDCodec.serialize(ctrl.rope.value)
                if (docState.text != currentSerialized && docState.text != ctrl.rope.value.text()) {
                    val reparsed = MDLDCodec.parse("local-fallback", docState.text)
                    ctrl.document.edit(coalesce = false) {
                        replace(0..<length, "")
                    }
                    ctrl.document.piece(reparsed.currentState)
                    ctrl.syncWithDocument()
                }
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
        DisposableEffect(baseController, isIncognitoMode) {
            baseController.onSelectionBroadcast = { offset, start, end ->
                if (currentFollowingPeerId != null && FollowModeCoordinator.shouldDisengage(true)) {
                    currentFollowingPeerId = null
                }
                if (!isIncognitoMode) {
                    scope.launch {
                        repository.updateLocalCaret(screen.docId, offset, start, end)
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

        val effectiveTitle = liveSession?.title ?: docState.title
        val effectiveText = remember(rope, liveSession, docState.text) {
            if (liveSession != null) rope.text() else docState.text
        }
        val effectiveCanUndo = if (liveSession != null) baseController.canUndo.collectAsState().value else docState.canUndo
        val effectiveCanRedo = if (liveSession != null) baseController.canRedo.collectAsState().value else docState.canRedo

        return DocumentEditorScreen.State(
            docId = screen.docId,
            rootId = screen.rootId,
            docTypeId = liveSession?.docTypeId ?: docState.docTypeId,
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
                        if (liveSession == null) {
                            scope.launch {
                                repository.insertText(screen.rootId, screen.docId, event.offset, event.text)
                            }
                        }
                    }
                    is DeleteText -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.setSelection(event.offset, event.offset + event.length, triggerInlineBarSettle = false)
                        baseController.deleteBackward()
                        if (liveSession == null) {
                            scope.launch {
                                repository.deleteText(screen.rootId, screen.docId, event.offset, event.length)
                            }
                        }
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
                                repository.updateLocalCaret(screen.docId, event.offset, event.selectionStart, event.selectionEnd)
                            }
                        }
                    }
                    is SetEditorMode -> {
                        baseController.setMode(event.mode)
                    }
                    is RenameDocument -> {
                        val trimmed = event.newTitle.trim()
                        if (trimmed.isNotBlank()) {
                            scope.launch {
                                repository.renameDocument(screen.rootId, screen.docId, trimmed)
                            }
                        }
                    }
                    is Undo -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.undo()
                        if (liveSession == null) {
                            scope.launch {
                                repository.undo(screen.rootId, screen.docId)
                            }
                        }
                    }
                    is Redo -> {
                        if (currentFollowingPeerId != null) currentFollowingPeerId = null
                        baseController.redo()
                        if (liveSession == null) {
                            scope.launch {
                                repository.redo(screen.rootId, screen.docId)
                            }
                        }
                    }
                    is Save -> {
                        scope.launch {
                            repository.saveDocument(screen.rootId, screen.docId)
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
                                repository.updateLocalCaret(
                                    screen.docId,
                                    sel.focus.index,
                                    if (sel.isCollapsed) null else sel.minIndex,
                                    if (sel.isCollapsed) null else sel.maxIndex,
                                )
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
