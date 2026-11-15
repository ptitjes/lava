package io.github.ptitjes.lava.ui.screens.editor

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.editor.model.RopeImeCompositionState
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.RootId
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId

/** Sealed stage-specific controller wrapper exposed in [DocumentEditorScreen.State]. */
public sealed interface StageEditorController {
    public val baseController: BaseEditorController<*, *, *, *>

    public data class TextStage(
        public val controller: TextEditorController,
    ) : StageEditorController {
        override val baseController: BaseEditorController<*, *, *, *>
            get() = controller
    }

    public data class MarkdownStage(
        public val controller: MdEditorController,
    ) : StageEditorController {
        override val baseController: BaseEditorController<*, *, *, *>
            get() = controller
    }

    public data class MdLdStage(
        public val controller: MdLdEditorController,
    ) : StageEditorController {
        override val baseController: BaseEditorController<*, *, *, *>
            get() = controller
    }
}

@Serializable
public data class DocumentEditorScreen(
    val rootId: RootId,
    val docId: DocId,
    val initialFragment: String? = null,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class InsertText(val offset: Int, val text: String) : Event

        public data class DeleteText(val offset: Int, val length: Int) : Event

        public data class UpdateCaret(
            val offset: Int,
            val selectionStart: Int? = null,
            val selectionEnd: Int? = null,
        ) : Event

        public data class SetEditorMode(val mode: EditorMode) : Event

        public data class RenameDocument(val newTitle: String) : Event

        public data object Undo : Event

        public data object Redo : Event

        public data object Save : Event

        public data class RevealHeading(val blockId: BlockId) : Event

        public data class RevealEntity(val iriOrFragment: String) : Event

        public data class JumpToCollaborator(val peerId: ReplicaId) : Event

        public data class FollowCollaborator(val peerId: ReplicaId) : Event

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
        val docId: DocId,
        val rootId: RootId,
        val docTypeId: DocTypeId = DocTypeIds.MarkdownLd,
        val title: String,
        val text: String,
        val stageController: StageEditorController,
        val stageAdapter: DocumentStageAdapter =
            DocumentStageRegistry.INSTANCE.adapterFor(docTypeId),
        val mode: EditorMode = EditorMode.Edit,
        val selection: EditorSelection = EditorSelection.ZERO,
        val imeComposition: RopeImeCompositionState? = null,
        val activeOverlay: ActiveEditorOverlay = ActiveEditorOverlay.None,
        val toc: List<TocEntry> = emptyList(),
        val tocTree: List<TocNode> = emptyList(),
        val activeTocEntry: TocEntry? = null,
        val lamportClock: Long = 0L,
        val isLoaded: Boolean = false,
        val canUndo: Boolean = false,
        val canRedo: Boolean = false,
        val remoteCarets: List<PresenceCaret> = emptyList(),
        val collaborators: List<CollaboratorRosterItem> = emptyList(),
        val presenceDensity: PresenceDensity = PresenceDensity.FullAwareness,
        val isIncognito: Boolean = false,
        val followingPeerId: ReplicaId? = null,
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
            get() = !selection.isCollapsed

        public val selectionRange: IntRange?
            get() = if (selection.isCollapsed) null else selection.range

        public val caretUnicodeIndex: Int
            get() = selection.focus.index
    }
}
