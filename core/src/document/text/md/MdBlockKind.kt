package io.github.ptitjes.lava.core.document.text.md

import kotlinx.serialization.Serializable

/** Leaf block kind within a rich-text Markdown document. */
@Serializable
public sealed interface MdBlockKind {

    @Serializable public data object Paragraph : MdBlockKind

    @Serializable
    public data class Heading(public val level: Int = 1) : MdBlockKind {
        init {
            require(level in 1..6) { "Heading level must be between 1 and 6, got $level" }
        }
    }

    @Serializable public data class CodeBlock(public val language: String = "") : MdBlockKind

    @Serializable public data object HorizontalRule : MdBlockKind

    @Serializable public data class TableEmbed(public val tableId: String) : MdBlockKind

    @Serializable
    public data class Embed(public val embedId: String, public val kind: String = "") : MdBlockKind
}
