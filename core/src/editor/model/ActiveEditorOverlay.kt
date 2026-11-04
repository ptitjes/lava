package io.github.ptitjes.lava.core.editor.model

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.editor.style.IntRangeAsPairSerializer
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractionTarget
import kotlinx.serialization.Serializable

/**
 * Local uncommitted IME composition state buffered in the editor controller.
 */
@Serializable
public data class RopeImeCompositionState(
    public val blockId: BlockId,
    public val offsetInBlock: Int,
    public val anchor: CaretAnchor,
    public val composingText: String,
    @Serializable(with = IntRangeAsPairSerializer::class)
    public val compositionSelection: IntRange = composingText.length..composingText.length,
)

/**
 * Block-local IME composition overlay included in `BlockLayoutKey`.
 */
@Serializable
public data class BlockImeOverlay(
    public val offsetInBlock: Int,
    public val composingText: String,
    @Serializable(with = IntRangeAsPairSerializer::class)
    public val compositionSelection: IntRange = composingText.length..composingText.length,
)

/**
 * Action executed when a slash command item is chosen in Stage 2 or Stage 3.
 */
@Serializable
public sealed interface EditorSlashAction {
    @Serializable
    public data class SetKind(public val kind: BlockKind) : EditorSlashAction

    @Serializable
    public data class ToggleList(public val kind: BlockListKind) : EditorSlashAction

    @Serializable
    public data object ToggleQuote : EditorSlashAction

    @Serializable
    public data class WrapCallout(public val kind: BlockCalloutKind) : EditorSlashAction

    @Serializable
    public data object InsertHorizontalRule : EditorSlashAction

    @Serializable
    public data class InsertSemanticRole(
        public val role: SemanticRole,
        public val defaultText: String = "",
    ) : EditorSlashAction

    @Serializable
    public data object InsertPrefixDeclaration : EditorSlashAction
}

/**
 * Entry in the `/` slash command palette.
 */
@Serializable
public data class EditorSlashCommandItem(
    public val id: String,
    public val title: String,
    public val description: String,
    public val icon: String,
    public val category: String,
    public val keywords: List<String> = emptyList(),
    public val action: EditorSlashAction,
)

/**
 * State of the `/` slash command palette popup.
 */
@Serializable
public data class SlashCommandState(
    public val blockId: BlockId,
    public val triggerIndex: Int,
    public val query: String = "",
    public val items: List<EditorSlashCommandItem> = emptyList(),
    public val selectedIndex: Int = 0,
) {
    public val selectedItem: EditorSlashCommandItem?
        get() = items.getOrNull(selectedIndex)
}

/**
 * State of the inline link editor / viewer popover.
 */
@Serializable
public data class LinkPopoverState(
    @Serializable(with = IntRangeAsPairSerializer::class)
    public val range: IntRange,
    public val spanId: SpanId? = null,
    public val carrierText: String = "",
    public val url: String = "",
    public val title: String = "",
)

/**
 * Kind of MD-LD completion popup trigger.
 */
@Serializable
public enum class MdldCompletionKind {
    /** Triggered by `@` in prose — inserts `[label] {+iri}` or `[label] {=iri}`. */
    EntityMention,

    /** Triggered inside `{...}` — completes `=IRI`, `+IRI`, `.Class`, `p`, `?p`, `!p`, `^^datatype`, `@lang`. */
    AttributeToken,
}

/**
 * Source tier of an MD-LD completion candidate.
 */
@Serializable
public enum class MdldCompletionSource {
    ActiveDocument,
    LocalWorkspace,
    OntologyVocabulary,
}

/**
 * Single candidate in the MD-LD autocomplete popup.
 */
@Serializable
public data class MdldCompletionCandidate(
    public val iriOrCurie: String,
    public val fullIri: String = iriOrCurie,
    public val label: String = iriOrCurie,
    public val description: String = "",
    public val role: SemanticRole = SemanticRole.Subject,
    public val source: MdldCompletionSource = MdldCompletionSource.ActiveDocument,
    public val tokenToInsert: String = iriOrCurie,
)

/**
 * State of the `@` / `{` MD-LD autocomplete popup.
 */
@Serializable
public data class MdldCompletionState(
    public val kind: MdldCompletionKind,
    public val blockId: BlockId,
    public val triggerIndex: Int,
    public val tokenPrefix: String = "",
    public val query: String = "",
    public val candidates: List<MdldCompletionCandidate> = emptyList(),
    public val selectedIndex: Int = 0,
) {
    public val selectedCandidate: MdldCompletionCandidate?
        get() = candidates.getOrNull(selectedIndex)
}

/**
 * State of the anchored `QuadInspectorPopover` for inspecting or editing an `MdldSpan.Semantic` pill
 * or `MdldBlock.ld` badge.
 */
@Serializable
public data class MdldQuadInspectorState(
    public val targetBlockId: BlockId,
    public val targetSpanId: SpanId? = null,
    public val carrierText: String,
    public val payload: MDLDPayload,
    public val previewQuads: List<Quad> = emptyList(),
    public val docId: String = "",
    public val readOnly: Boolean = false,
) {
    public val extractionTarget: QuadExtractionTarget
        get() = if (targetSpanId != null) {
            QuadExtractionTarget.SpanTarget(targetSpanId)
        } else {
            QuadExtractionTarget.BlockTarget(targetBlockId)
        }
}

/**
 * Mutually exclusive active floating overlay in the document editor.
 */
@Serializable
public sealed interface ActiveEditorOverlay {
    @Serializable
    public data object None : ActiveEditorOverlay

    @Serializable
    public data class InlineActionBar(
        @Serializable(with = IntRangeAsPairSerializer::class)
        public val selectionRange: IntRange,
    ) : ActiveEditorOverlay

    @Serializable
    public data class SlashCommandMenu(
        public val state: SlashCommandState,
    ) : ActiveEditorOverlay

    @Serializable
    public data class MdldCompletion(
        public val state: MdldCompletionState,
    ) : ActiveEditorOverlay

    @Serializable
    public data class LinkPopover(
        public val state: LinkPopoverState,
    ) : ActiveEditorOverlay

    @Serializable
    public data class QuadInspector(
        public val state: MdldQuadInspectorState,
    ) : ActiveEditorOverlay

    @Serializable
    public data class CodeLanguagePicker(
        public val blockId: BlockId,
        public val currentLanguage: String,
        public val query: String = "",
    ) : ActiveEditorOverlay
}

/**
 * Request emitted by an editor controller to scroll a target [BlockId] into the viewport and
 * pulse-highlight the block or inline [SpanId] pill.
 */
@Serializable
public data class EditorRevealRequest(
    public val blockId: BlockId,
    public val spanId: SpanId? = null,
    public val timestampMs: Long = 0L,
)
