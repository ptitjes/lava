package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.slack.circuit.retained.collectAsRetainedState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.sync.PresenceState
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer.State
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlin.time.Clock
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

@ContributesBinding(AppScope::class)
@Inject
public class RealCollaboratorPresenceStateProducer(
    private val presenceService: PresenceService,
) : CollaboratorPresenceStateProducer {
    @Composable
    override fun produce(
        docId: DocId,
        rope: TextRope<*>?,
        onRevealBlock: ((BlockId) -> Unit)?,
        getCurrentSelection: (() -> EditorSelection)?,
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

        val currentDensity by presenceService.presenceDensity.collectAsRetainedState()
        val isIncognitoMode by presenceService.isIncognito.collectAsRetainedState()
        var currentFollowingPeerId by retain(docId) { mutableStateOf<ReplicaId?>(null) }
        var currentJumpTargetBlockId by retain(docId) { mutableStateOf<String?>(null) }
        var currentFocusPulseTimestamp by retain(docId) { mutableStateOf(0L) }
        var isRosterPopoverOpenState by retain(docId) { mutableStateOf(false) }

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
                            personaId = caret.personaId,
                            actingForPersonaId = caret.actingForPersonaId,
                            actingForDisplayName = caret.actingForDisplayName,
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

        val latestRemoteCarets by rememberUpdatedState(presenceState.remoteCarets)
        val latestRope by rememberUpdatedState(rope)
        val latestOnRevealBlock by rememberUpdatedState(onRevealBlock)
        val latestFollowingPeerId by rememberUpdatedState(currentFollowingPeerId)
        val latestIsIncognito by rememberUpdatedState(isIncognitoMode)

        val jumpToPeer: (ReplicaId) -> Unit =
            remember(docId) {
                { peerId ->
                    val caret = latestRemoteCarets.firstOrNull { it.peerId == peerId }
                    val currentRope = latestRope
                    if (caret != null && currentRope != null && currentRope.blocks.isNotEmpty()) {
                        val resolved = caret.resolveOffset(currentRope)
                        val targetBlock =
                            currentRope.blockAt(resolved.coerceIn(0, currentRope.length))
                        currentJumpTargetBlockId = targetBlock.id.id.toString()
                        currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        latestOnRevealBlock?.invoke(targetBlock.id)
                    }
                }
            }

        val followPeer: (ReplicaId) -> Unit =
            remember(docId, jumpToPeer) {
                { peerId ->
                    if (latestFollowingPeerId == peerId) {
                        currentFollowingPeerId = null
                    } else {
                        currentFollowingPeerId = peerId
                        jumpToPeer(peerId)
                    }
                }
            }

        val toggleIncognito: (Boolean) -> Unit =
            remember(docId, scope, presenceService) {
                { enabled ->
                    presenceService.setIncognito(enabled)
                    if (enabled) {
                        scope.launch {
                            presenceService.removePeerPresence(docId, presenceService.localPeerId)
                        }
                    }
                }
            }

        val currentSelectionProvider by rememberUpdatedState(getCurrentSelection)
        val hasSelectionProvider = getCurrentSelection != null
        LaunchedEffect(docId, isIncognitoMode, hasSelectionProvider) {
            if (!isIncognitoMode && hasSelectionProvider) {
                val sel = currentSelectionProvider?.invoke()
                if (sel != null) {
                    val startAnchor =
                        if (sel.isCollapsed) null
                        else if (sel.anchor.index <= sel.focus.index) sel.anchor.anchor
                        else sel.focus.anchor
                    val endAnchor =
                        if (sel.isCollapsed) null
                        else if (sel.anchor.index <= sel.focus.index) sel.focus.anchor
                        else sel.anchor.anchor
                    presenceService.updateLocalCaret(
                        docId = docId,
                        offset = sel.focus.index,
                        anchor = sel.focus.anchor,
                        selectionStart = if (sel.isCollapsed) null else sel.minIndex,
                        selectionEnd = if (sel.isCollapsed) null else sel.maxIndex,
                        selectionStartAnchor = startAnchor,
                        selectionEndAnchor = endAnchor,
                    )
                }
            }
        }

        var lastBroadcastOffset by retain(docId) { mutableStateOf(-1) }
        var lastBroadcastStart by retain(docId) { mutableStateOf<Int?>(null) }
        var lastBroadcastEnd by retain(docId) { mutableStateOf<Int?>(null) }
        var lastBroadcastAnchor by retain(docId) { mutableStateOf<CaretAnchor?>(null) }
        var lastBroadcastStartAnchor by retain(docId) { mutableStateOf<CaretAnchor?>(null) }
        var lastBroadcastEndAnchor by retain(docId) { mutableStateOf<CaretAnchor?>(null) }

        val broadcastCaret: (Int, Int?, Int?, CaretAnchor?, CaretAnchor?, CaretAnchor?) -> Unit =
            remember(docId, scope, presenceService) {
                { offset, start, end, anchor, startAnchor, endAnchor ->
                    if (
                        offset != lastBroadcastOffset ||
                            start != lastBroadcastStart ||
                            end != lastBroadcastEnd ||
                            anchor != lastBroadcastAnchor ||
                            startAnchor != lastBroadcastStartAnchor ||
                            endAnchor != lastBroadcastEndAnchor
                    ) {
                        lastBroadcastOffset = offset
                        lastBroadcastStart = start
                        lastBroadcastEnd = end
                        lastBroadcastAnchor = anchor
                        lastBroadcastStartAnchor = startAnchor
                        lastBroadcastEndAnchor = endAnchor
                        if (
                            latestFollowingPeerId != null &&
                                FollowModeCoordinator.shouldDisengage(true)
                        ) {
                            currentFollowingPeerId = null
                        }
                        if (!latestIsIncognito) {
                            scope.launch {
                                presenceService.updateLocalCaret(
                                    docId = docId,
                                    offset = offset,
                                    anchor = anchor,
                                    selectionStart = start,
                                    selectionEnd = end,
                                    selectionStartAnchor = startAnchor,
                                    selectionEndAnchor = endAnchor,
                                )
                            }
                        }
                    }
                }
            }

        val disengageFollow: () -> Unit =
            remember(docId) {
                {
                    if (
                        latestFollowingPeerId != null && FollowModeCoordinator.shouldDisengage(true)
                    ) {
                        currentFollowingPeerId = null
                    }
                }
            }

        val stopFollowingCollaborator: () -> Unit =
            remember(docId) { { currentFollowingPeerId = null } }
        val setPresenceDensity: (PresenceDensity) -> Unit =
            remember(presenceService) { { presenceService.setPresenceDensity(it) } }
        val toggleRosterPopover: () -> Unit =
            remember(docId) { { isRosterPopoverOpenState = !isRosterPopoverOpenState } }
        val clearJumpHighlight: () -> Unit = remember(docId) { { currentJumpTargetBlockId = null } }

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
            onStopFollowingCollaborator = stopFollowingCollaborator,
            onSetPresenceDensity = setPresenceDensity,
            onToggleIncognito = toggleIncognito,
            onToggleRosterPopover = toggleRosterPopover,
            onClearJumpHighlight = clearJumpHighlight,
            onDisengageFollow = disengageFollow,
            broadcastCaret = broadcastCaret,
        )
    }
}
