package io.github.ptitjes.lava.ui.contracts

import androidx.compose.runtime.Composable
import com.slack.circuit.runtime.CircuitUiState
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.sync.PresenceCaret
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import us.tractat.kuilt.crdt.ReplicaId

public interface CollaboratorPresenceStateProducer {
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
        val broadcastCaret:
            (
                offset: Int,
                selectionStart: Int?,
                selectionEnd: Int?,
                anchor: CaretAnchor?,
                selectionStartAnchor: CaretAnchor?,
                selectionEndAnchor: CaretAnchor?,
            ) -> Unit =
            { _, _, _, _, _, _ ->
            },
    ) : CircuitUiState

    @Composable
    public fun produce(
        docId: DocId,
        rope: TextRope<*>? = null,
        onRevealBlock: ((BlockId) -> Unit)? = null,
        getCurrentSelection: (() -> EditorSelection)? = null,
    ): State

    @Composable
    public operator fun invoke(
        docId: DocId,
        rope: TextRope<*>? = null,
        onRevealBlock: ((BlockId) -> Unit)? = null,
        getCurrentSelection: (() -> EditorSelection)? = null,
    ): State = produce(docId, rope, onRevealBlock, getCurrentSelection)
}
