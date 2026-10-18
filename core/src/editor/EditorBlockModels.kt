package io.github.ptitjes.lava.core.editor

import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.richtext.ExpandBehavior

/**
 * Type of a structured block within a rich-text document.
 */
@Serializable
public sealed class BlockType {

    @Serializable
    public data object Paragraph : BlockType()

    @Serializable
    public data class Heading(val level: Int = 1) : BlockType() {
        init {
            require(level in 1..6) { "Heading level must be between 1 and 6, got $level" }
        }
    }

    @Serializable
    public data class ListItem(
        val itemType: ListItemType = ListItemType.Bullet,
        val checked: Boolean? = null,
    ) : BlockType()

    @Serializable
    public data class CodeBlock(
        val language: String = "",
    ) : BlockType()

    @Serializable
    public data object Blockquote : BlockType()

    @Serializable
    public data class Callout(
        val flavor: CalloutFlavor = CalloutFlavor.Note,
    ) : BlockType()

    @Serializable
    public data class Table(
        val headers: List<String> = emptyList(),
        val rows: List<List<String>> = emptyList(),
    ) : BlockType()
}

/**
 * List item variants.
 */
@Serializable
public enum class ListItemType {
    Bullet,
    Ordered,
    Task,
}

/**
 * Callout flavor variants.
 */
@Serializable
public enum class CalloutFlavor {
    Note,
    Tip,
    Info,
    Warning,
    Danger,
}

/**
 * Style variants for inline formatting and semantic annotations.
 */
@Serializable
public sealed class SpanStyleType {
    @Serializable
    public data object Bold : SpanStyleType()

    @Serializable
    public data object Italic : SpanStyleType()

    @Serializable
    public data object Underline : SpanStyleType()

    @Serializable
    public data object Strikethrough : SpanStyleType()

    @Serializable
    public data object InlineCode : SpanStyleType()

    @Serializable
    public data class Link(val url: String) : SpanStyleType()

    // Linked Data Semantic Annotations (Peritext ExpandBehavior.None)
    @Serializable
    public data class Subject(val iri: String) : SpanStyleType()

    @Serializable
    public data class Predicate(val iri: String, val predicate: String) : SpanStyleType()

    @Serializable
    public data class ClassAnnotation(val className: String) : SpanStyleType()
}

/**
 * Inline span applied to text within a block or document.
 */
@Serializable
public data class EditorSpan(
    val spanId: String,
    val start: Int,
    val end: Int,
    val style: SpanStyleType,
    val expand: ExpandBehavior = when (style) {
        is SpanStyleType.Subject,
        is SpanStyleType.Predicate,
        is SpanStyleType.ClassAnnotation -> ExpandBehavior.None
        else -> ExpandBehavior.Both
    },
)

/**
 * An independent block composable model in the virtualized document representation.
 */
@Serializable
public data class EditorBlock(
    val id: String,
    val type: BlockType,
    val text: String,
    val spans: List<EditorSpan> = emptyList(),
    val revision: Long = 1L,
    val docStartIndex: Int = 0,
    val docLength: Int = text.length,
    val entityStartIndex: Int = 0,
)
