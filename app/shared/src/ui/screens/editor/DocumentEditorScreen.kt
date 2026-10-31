package io.github.ptitjes.lava.ui.screens.editor


import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.editor.command.QuadInspectorState
import io.github.ptitjes.lava.core.editor.command.SlashMenuItem
import io.github.ptitjes.lava.core.editor.command.SlashMenuState
import io.github.ptitjes.lava.core.editor.coords.DualCoordinateTranslator
import io.github.ptitjes.lava.core.editor.layout.IncrementalTextLayoutCache
import io.github.ptitjes.lava.core.editor.model.AutoTransformRecord
import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.EditorBlock
import io.github.ptitjes.lava.core.editor.model.EditorShortcut
import io.github.ptitjes.lava.core.editor.model.EditorSpan
import io.github.ptitjes.lava.core.editor.model.ImeCompositionState
import io.github.ptitjes.lava.core.editor.model.SpanStyleType
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.repository.PresenceCaret
import kotlinx.serialization.Serializable

@Serializable
public data class DocumentEditorScreen(
    val rootId: String,
    val docId: String,
    val initialFragment: String? = null,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class InsertText(val offset: Int, val text: String) : Event
        public data class DeleteText(val offset: Int, val length: Int) : Event
        public data class UpdateCaret(val offset: Int, val selectionStart: Int? = null, val selectionEnd: Int? = null) : Event
        public data class ApplyFormat(val start: Int, val end: Int, val style: SpanStyleType) : Event
        public data class RemoveFormat(val spanId: String) : Event
        public data class ToggleFormat(val style: SpanStyleType, val range: IntRange? = null) : Event
        public data class ClearFormatting(val range: IntRange? = null) : Event
        public data class ToggleTaskItem(val blockId: String) : Event
        public data class ChangeBlockType(val blockId: String, val newType: BlockType) : Event
        public data class SplitBlock(val blockId: String, val offsetInBlock: Int) : Event
        public data class UpdateImeComposition(
            val blockId: String,
            val offsetInBlock: Int,
            val composingText: String,
            val selectionStart: Int? = null,
            val selectionEnd: Int? = null,
        ) : Event
        public data class CommitImeComposition(val blockId: String, val offsetInBlock: Int, val text: String) : Event
        public data object CancelImeComposition : Event
        public data class HandleShortcut(val shortcut: EditorShortcut) : Event
        public data class HandleBackspace(val offset: Int) : Event
        public data class RenameDocument(val newTitle: String) : Event
        public data object Undo : Event
        public data object Redo : Event
        public data object Save : Event
        public data class OpenSlashMenu(val blockId: String, val offsetInBlock: Int) : Event
        public data class UpdateSlashQuery(val query: String) : Event
        public data class SelectSlashItem(val item: SlashMenuItem) : Event
        public data class MoveSlashSelection(val delta: Int) : Event
        public data object ExecuteSelectedSlashItem : Event
        public data object CloseSlashMenu : Event
        public data class InspectQuad(val spanId: String) : Event
        public data class UpdateQuadSpan(val spanId: String, val newStyle: SpanStyleType) : Event
        public data object CloseQuadInspector : Event
        public data class JumpToCollaborator(val peerId: String) : Event
        public data class FollowCollaborator(val peerId: String) : Event
        public data object StopFollowingCollaborator : Event
        public data class SetPresenceDensity(val density: PresenceDensity) : Event
        public data class ToggleIncognito(val enabled: Boolean) : Event
        public data object ToggleRosterPopover : Event
        public data object ClearJumpHighlight : Event
        public data class NavigateToFragment(val fragment: String) : Event
        public data class CopyCanonicalUrl(val fragment: String? = null) : Event
        public data class CopyPathAlias(val fragment: String? = null) : Event
        public data class UpdateActiveHeading(val heading: String?) : Event
    }

    public data class State(
        val docId: String,
        val rootId: String,
        val title: String,
        val text: String,
        val blocks: List<EditorBlock> = emptyList(),
        val spans: List<EditorSpan> = emptyList(),
        val activeBlockId: String? = null,
        val caretUnicodeIndex: Int = 0,
        val caretEntityIndex: Int = 0,
        val selectionRange: IntRange? = null,
        val imeComposition: ImeCompositionState? = null,
        val lastAutoTransform: AutoTransformRecord? = null,
        val slashMenu: SlashMenuState? = null,
        val quadInspector: QuadInspectorState? = null,
        val layoutCache: IncrementalTextLayoutCache = IncrementalTextLayoutCache(),
        val translator: DualCoordinateTranslator = DualCoordinateTranslator(),
        val lamportClock: Long = 0L,
        val isLoaded: Boolean = false,
        val canUndo: Boolean = false,
        val canRedo: Boolean = false,
        val remoteCarets: List<PresenceCaret> = emptyList(),
        val collaborators: List<CollaboratorRosterItem> = emptyList(),
        val presenceDensity: PresenceDensity = PresenceDensity.FullAwareness,
        val isIncognito: Boolean = false,
        val followingPeerId: String? = null,
        val jumpTargetBlockId: String? = null,
        val focusPulseTimestamp: Long = 0L,
        val isRosterPopoverOpen: Boolean = false,
        val scrollbarMarkers: List<ScrollbarMarker> = emptyList(),
        val activeHeading: String? = null,
        val activeFragment: String? = null,
        val lastCopiedUrl: String? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState {
        public val hasSelection: Boolean
            get() = selectionRange != null && !selectionRange.isEmpty()
    }
}
