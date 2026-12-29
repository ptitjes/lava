package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlinx.serialization.Serializable

/** Leaf block kind within a rich-text Markdown document. */
@Serializable
public sealed interface MdBlockKind : DeterministicHashable {

    @Serializable
    public data object Paragraph : MdBlockKind {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(1)
        }
    }

    @Serializable
    public data class Heading(public val level: Int = 1) : MdBlockKind {
        init {
            require(level in 1..6) { "Heading level must be between 1 and 6, got $level" }
        }

        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(2)
            hasher.updateInt(level)
        }
    }

    @Serializable
    public data class CodeBlock(public val language: String = "") : MdBlockKind {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(3)
            hasher.updateString(language)
        }
    }

    @Serializable
    public data object HorizontalRule : MdBlockKind {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(4)
        }
    }

    @Serializable
    public data class TableEmbed(public val tableId: String) : MdBlockKind {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(5)
            hasher.updateString(tableId)
        }
    }

    @Serializable
    public data class Embed(public val embedId: String, public val kind: String = "") :
        MdBlockKind {
        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(6)
            hasher.updateString(embedId)
            hasher.updateString(kind)
        }
    }
}
