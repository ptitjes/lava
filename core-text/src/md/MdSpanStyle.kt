package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import kotlinx.serialization.Serializable

/** Named background highlight colors for [MdSpanStyle.Highlight]. */
@Serializable
public enum class MdHighlightColor {
    Yellow,
    Green,
    Blue,
    Pink,
    Purple,
    Orange,
}

/** Inline formatting style mark for Stage 2 and Stage 3 Markdown documents. */
@Serializable
public sealed interface MdSpanStyle {
    @Serializable public data object Bold : MdSpanStyle

    @Serializable public data object Italic : MdSpanStyle

    @Serializable public data object Underline : MdSpanStyle

    @Serializable public data object Strikethrough : MdSpanStyle

    @Serializable
    public data class Highlight(
        public val color: MdHighlightColor = MdHighlightColor.Yellow,
    ) : MdSpanStyle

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
                Strikethrough,
                is Highlight -> ExpandBehavior.Both
                InlineCode,
                is Link -> ExpandBehavior.None
            }

    public fun isSameCategory(other: MdSpanStyle): Boolean = this::class == other::class
}
