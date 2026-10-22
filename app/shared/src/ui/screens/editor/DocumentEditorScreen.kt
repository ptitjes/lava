package io.github.ptitjes.lava.ui.screens.editor

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.editor.AutoTransformRecord
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.DualCoordinateTranslator
import io.github.ptitjes.lava.core.editor.EditorBlock
import io.github.ptitjes.lava.core.editor.EditorShortcut
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.ImeCompositionState
import io.github.ptitjes.lava.core.editor.IncrementalTextLayoutCache
import io.github.ptitjes.lava.core.editor.QuadInspectorState
import io.github.ptitjes.lava.core.editor.SlashMenuItem
import io.github.ptitjes.lava.core.editor.SlashMenuState
import io.github.ptitjes.lava.core.editor.SpanStyleType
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
) : Screen

public sealed interface DocumentEditorUiEvent : CircuitUiEvent {
    public data class InsertText(val offset: Int, val text: String) : DocumentEditorUiEvent
    public data class DeleteText(val offset: Int, val length: Int) : DocumentEditorUiEvent
    public data class UpdateCaret(val offset: Int, val selectionStart: Int? = null, val selectionEnd: Int? = null) : DocumentEditorUiEvent
    public data class ApplyFormat(val start: Int, val end: Int, val style: SpanStyleType) : DocumentEditorUiEvent
    public data class RemoveFormat(val spanId: String) : DocumentEditorUiEvent
    public data class ToggleFormat(val style: SpanStyleType, val range: IntRange? = null) : DocumentEditorUiEvent
    public data class ClearFormatting(val range: IntRange? = null) : DocumentEditorUiEvent
    public data class ToggleTaskItem(val blockId: String) : DocumentEditorUiEvent
    public data class ChangeBlockType(val blockId: String, val newType: BlockType) : DocumentEditorUiEvent
    public data class SplitBlock(val blockId: String, val offsetInBlock: Int) : DocumentEditorUiEvent
    public data class UpdateImeComposition(
        val blockId: String,
        val offsetInBlock: Int,
        val composingText: String,
        val selectionStart: Int? = null,
        val selectionEnd: Int? = null,
    ) : DocumentEditorUiEvent
    public data class CommitImeComposition(val blockId: String, val offsetInBlock: Int, val text: String) : DocumentEditorUiEvent
    public data object CancelImeComposition : DocumentEditorUiEvent
    public data class HandleShortcut(val shortcut: EditorShortcut) : DocumentEditorUiEvent
    public data class HandleBackspace(val offset: Int) : DocumentEditorUiEvent
    public data object Undo : DocumentEditorUiEvent
    public data object Redo : DocumentEditorUiEvent
    public data object Save : DocumentEditorUiEvent
    public data class OpenSlashMenu(val blockId: String, val offsetInBlock: Int) : DocumentEditorUiEvent
    public data class UpdateSlashQuery(val query: String) : DocumentEditorUiEvent
    public data class SelectSlashItem(val item: SlashMenuItem) : DocumentEditorUiEvent
    public data class MoveSlashSelection(val delta: Int) : DocumentEditorUiEvent
    public data object ExecuteSelectedSlashItem : DocumentEditorUiEvent
    public data object CloseSlashMenu : DocumentEditorUiEvent
    public data class InspectQuad(val spanId: String) : DocumentEditorUiEvent
    public data class UpdateQuadSpan(val spanId: String, val newStyle: SpanStyleType) : DocumentEditorUiEvent
    public data object CloseQuadInspector : DocumentEditorUiEvent
    public data class JumpToCollaborator(val peerId: String) : DocumentEditorUiEvent
    public data class FollowCollaborator(val peerId: String) : DocumentEditorUiEvent
    public data object StopFollowingCollaborator : DocumentEditorUiEvent
    public data class SetPresenceDensity(val density: PresenceDensity) : DocumentEditorUiEvent
    public data class ToggleIncognito(val enabled: Boolean) : DocumentEditorUiEvent
    public data object ToggleRosterPopover : DocumentEditorUiEvent
    public data object ClearJumpHighlight : DocumentEditorUiEvent
    public data class NavigateToFragment(val fragment: String) : DocumentEditorUiEvent
    public data class CopyCanonicalUrl(val fragment: String? = null) : DocumentEditorUiEvent
    public data class CopyPathAlias(val fragment: String? = null) : DocumentEditorUiEvent
    public data class UpdateActiveHeading(val heading: String?) : DocumentEditorUiEvent
}

public data class DocumentEditorUiState(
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
    val eventSink: (DocumentEditorUiEvent) -> Unit,
) : CircuitUiState {
    public val hasSelection: Boolean
        get() = selectionRange != null && !selectionRange.isEmpty()
}
