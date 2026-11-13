package io.github.ptitjes.lava.core.document.text.md

import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import kotlinx.serialization.Serializable

/** Inline formatting style mark for Stage 2 and Stage 3 Markdown documents. */
@Serializable
public sealed interface MdSpanStyle {
    @Serializable public data object Bold : MdSpanStyle

    @Serializable public data object Italic : MdSpanStyle

    @Serializable public data object Underline : MdSpanStyle

    @Serializable public data object Strikethrough : MdSpanStyle

    @Serializable public data object InlineCode : MdSpanStyle

    @Serializable
    public data class Link(
        public val url: String,
        public val title: String = "",
    ) : MdSpanStyle

    public val defaultExpandBehavior: ExpandBehavior
        get() =
            when (this) {
                Bold,
                Italic,
                Underline,
                Strikethrough -> ExpandBehavior.Both
                InlineCode,
                is Link -> ExpandBehavior.None
            }

    public fun isSameCategory(other: MdSpanStyle): Boolean = this::class == other::class
}
