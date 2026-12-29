package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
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
public sealed interface MdSpanStyle : DeterministicHashable {
    @Serializable
    public data object Bold : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(1)
        }
    }

    @Serializable
    public data object Italic : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(2)
        }
    }

    @Serializable
    public data object Underline : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(3)
        }
    }

    @Serializable
    public data object Strikethrough : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(4)
        }
    }

    @Serializable
    public data class Highlight(
        public val color: MdHighlightColor = MdHighlightColor.Yellow,
    ) : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(5)
            hasher.updateEnum(color)
        }
    }

    @Serializable
    public data object InlineCode : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(6)
        }
    }

    @Serializable
    public data class Link(
        public val url: String,
        public val title: String = "",
    ) : MdSpanStyle {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(7)
            hasher.updateString(url)
            hasher.updateString(title)
        }
    }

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
