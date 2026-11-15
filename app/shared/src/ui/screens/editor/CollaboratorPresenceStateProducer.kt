package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.CircuitUiState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlin.time.Clock
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

@Inject
public class CollaboratorPresenceStateProducer(
    private val presenceService: PresenceService,
) {
    public data class State(
        val remoteCarets: List<PresenceCaret> = emptyList(),
        val collaborators: List<CollaboratorRosterItem> = emptyList(),
        val presenceDensity: PresenceDensity = PresenceDensity.FullAwareness,
        val isIncognito: Boolean = false,
        val followingPeerId: ReplicaId? = null,
        val jumpTargetBlockId: String? = null,
        val focusPulseTimestamp: Long = 0L,
        val isRosterPopoverOpen: Boolean = false,
        val scrollbarMarkers: List<ScrollbarMarker> = emptyList(),
        val onJumpToCollaborator: (peerId: ReplicaId) -> Unit = {},
        val onFollowCollaborator: (peerId: ReplicaId) -> Unit = {},
        val onStopFollowingCollaborator: () -> Unit = {},
        val onSetPresenceDensity: (density: PresenceDensity) -> Unit = {},
        val onToggleIncognito: (enabled: Boolean) -> Unit = {},
        val onToggleRosterPopover: () -> Unit = {},
        val onClearJumpHighlight: () -> Unit = {},
        val onDisengageFollow: () -> Unit = {},
        val broadcastCaret: (offset: Int, selectionStart: Int?, selectionEnd: Int?) -> Unit =
            { _, _, _ ->
            },
    ) : CircuitUiState

    @Composable
    public fun produce(
        docId: DocId,
        rope: io.github.ptitjes.lava.core.document.text.TextRope<*>? = null,
        onRevealBlock: ((BlockId) -> Unit)? = null,
        getCurrentSelection: (() -> EditorSelection)? = null,
    ): State {
        val scope = rememberStableCoroutineScope()

        val presenceState by
            presenceService
                .observePresenceState(docId)
                .collectAsRetainedState(
                    PresenceState(
                        docId = docId,
                        localPeerId = presenceService.localPeerId,
                        remoteCarets = emptyList(),
                    ),
                )

        var currentDensity by retain { mutableStateOf(PresenceDensity.FullAwareness) }
        var isIncognitoMode by retain { mutableStateOf(false) }
        var currentFollowingPeerId by retain { mutableStateOf<ReplicaId?>(null) }
        var currentJumpTargetBlockId by retain { mutableStateOf<String?>(null) }
        var currentFocusPulseTimestamp by retain { mutableStateOf(0L) }
        var isRosterPopoverOpenState by retain { mutableStateOf(false) }

        // Follow mode leader scroll tracking
        LaunchedEffect(currentFollowingPeerId, presenceState.remoteCarets, rope) {
            val followedId = currentFollowingPeerId ?: return@LaunchedEffect
            val followedCaret =
                presenceState.remoteCarets.firstOrNull { it.peerId == followedId }
                    ?: return@LaunchedEffect
            val currentRope = rope ?: return@LaunchedEffect
            val resolvedIdx = followedCaret.resolveOffset(currentRope)
            if (currentRope.blocks.isNotEmpty()) {
                val targetBlock = currentRope.blockAt(resolvedIdx.coerceIn(0, currentRope.length))
                val targetIdStr = targetBlock.id.id.toString()
                if (targetIdStr != currentJumpTargetBlockId) {
                    currentJumpTargetBlockId = targetIdStr
                    currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                    onRevealBlock?.invoke(targetBlock.id)
                }
            }
        }

        val (roster, markers) =
            remember(presenceState.remoteCarets, rope, currentFollowingPeerId) {
                val currentRope = rope
                val blockRanges =
                    currentRope?.blocks?.map { b ->
                        val endExcl =
                            if (b.charRange.isEmpty()) b.charRange.first + 1
                            else b.charRange.last + 2
                        b.id.id.toString() to (b.charRange.first until endExcl)
                    } ?: emptyList()
                val now = Clock.System.now().toEpochMilliseconds()
                val rosterItems =
                    presenceState.remoteCarets.map { caret ->
                        val resolvedOffset =
                            currentRope?.let { caret.resolveOffset(it) } ?: caret.offset
                        val lifecycle =
                            PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, now)
                        val targetBlockId =
                            FollowModeCoordinator.findTargetBlockId(resolvedOffset, blockRanges)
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
                val scrollbarMarkers =
                    presenceState.remoteCarets.map { caret ->
                        val resolvedOffset =
                            currentRope?.let { caret.resolveOffset(it) } ?: caret.offset
                        val normalizedPos =
                            currentRope?.let {
                                ScrollbarMarkerCalculator.calculateNormalizedPosition(
                                    resolvedOffset,
                                    it.length,
                                )
                            } ?: 0f
                        val targetBlockId =
                            FollowModeCoordinator.findTargetBlockId(resolvedOffset, blockRanges)
                        ScrollbarMarker(
                            peerId = caret.peerId,
                            colorSlot = caret.colorIndex,
                            normalizedPosition = normalizedPos,
                            blockId = targetBlockId,
                        )
                    }
                rosterItems to scrollbarMarkers
            }

        // Presence Density Mode filtering
        val filteredMarkers =
            remember(markers, currentDensity) {
                when (currentDensity) {
                    PresenceDensity.FullAwareness,
                    PresenceDensity.SubtleGutter -> markers
                    PresenceDensity.DistractionFree -> emptyList()
                }
            }

        val jumpToPeer: (ReplicaId) -> Unit = { peerId ->
            val caret = presenceState.remoteCarets.firstOrNull { it.peerId == peerId }
            val currentRope = rope
            if (caret != null && currentRope != null && currentRope.blocks.isNotEmpty()) {
                val resolved = caret.resolveOffset(currentRope)
                val targetBlock = currentRope.blockAt(resolved.coerceIn(0, currentRope.length))
                currentJumpTargetBlockId = targetBlock.id.id.toString()
                currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                onRevealBlock?.invoke(targetBlock.id)
            }
        }

        val followPeer: (ReplicaId) -> Unit = { peerId ->
            if (currentFollowingPeerId == peerId) {
                currentFollowingPeerId = null
            } else {
                currentFollowingPeerId = peerId
                jumpToPeer(peerId)
            }
        }

        val toggleIncognito: (Boolean) -> Unit = { enabled ->
            isIncognitoMode = enabled
            if (!isIncognitoMode) {
                val sel = getCurrentSelection?.invoke()
                if (sel != null) {
                    scope.launch {
                        presenceService.updateLocalCaret(
                            docId = docId,
                            offset = sel.focus.index,
                            selectionStart = if (sel.isCollapsed) null else sel.minIndex,
                            selectionEnd = if (sel.isCollapsed) null else sel.maxIndex,
                        )
                    }
                }
            } else {
                scope.launch {
                    presenceService.removePeerPresence(docId, presenceService.localPeerId)
                }
            }
        }

        var lastBroadcastOffset by retain { mutableStateOf(-1) }
        var lastBroadcastStart by retain { mutableStateOf<Int?>(null) }
        var lastBroadcastEnd by retain { mutableStateOf<Int?>(null) }

        val broadcastCaret: (Int, Int?, Int?) -> Unit = { offset, start, end ->
            if (
                offset != lastBroadcastOffset ||
                    start != lastBroadcastStart ||
                    end != lastBroadcastEnd
            ) {
                lastBroadcastOffset = offset
                lastBroadcastStart = start
                lastBroadcastEnd = end
                if (currentFollowingPeerId != null && FollowModeCoordinator.shouldDisengage(true)) {
                    currentFollowingPeerId = null
                }
                if (!isIncognitoMode) {
                    scope.launch {
                        presenceService.updateLocalCaret(
                            docId = docId,
                            offset = offset,
                            selectionStart = start,
                            selectionEnd = end,
                        )
                    }
                }
            }
        }

        val disengageFollow: () -> Unit = {
            if (currentFollowingPeerId != null && FollowModeCoordinator.shouldDisengage(true)) {
                currentFollowingPeerId = null
            }
        }

        return State(
            remoteCarets = presenceState.remoteCarets,
            collaborators = roster,
            presenceDensity = currentDensity,
            isIncognito = isIncognitoMode,
            followingPeerId = currentFollowingPeerId,
            jumpTargetBlockId = currentJumpTargetBlockId,
            focusPulseTimestamp = currentFocusPulseTimestamp,
            isRosterPopoverOpen = isRosterPopoverOpenState,
            scrollbarMarkers = filteredMarkers,
            onJumpToCollaborator = jumpToPeer,
            onFollowCollaborator = followPeer,
            onStopFollowingCollaborator = { currentFollowingPeerId = null },
            onSetPresenceDensity = { currentDensity = it },
            onToggleIncognito = toggleIncognito,
            onToggleRosterPopover = { isRosterPopoverOpenState = !isRosterPopoverOpenState },
            onClearJumpHighlight = { currentJumpTargetBlockId = null },
            onDisengageFollow = disengageFollow,
            broadcastCaret = broadcastCaret,
        )
    }

    @Composable
    public operator fun invoke(
        docId: DocId,
        rope: io.github.ptitjes.lava.core.document.text.TextRope<*>? = null,
        onRevealBlock: ((BlockId) -> Unit)? = null,
        getCurrentSelection: (() -> EditorSelection)? = null,
    ): State = produce(docId, rope, onRevealBlock, getCurrentSelection)
}
