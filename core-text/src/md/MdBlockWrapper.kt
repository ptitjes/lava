package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlinx.serialization.Serializable

/**
 * Ancestor wrapper container around a block, ordered from outermost (`depth = 0`) to innermost.
 *
 * Each wrapper carries a [WrapperId] equivalence-class token so multi-paragraph blockquotes,
 * callouts, and list items group contiguously without orphaned pointers.
 */
@Serializable
public sealed interface MdBlockWrapper : DeterministicHashable {
    public val id: WrapperId

    /** Return a copy of this wrapper with its equivalence-class [id] replaced by [newId]. */
    public fun withId(newId: WrapperId): MdBlockWrapper

    @Serializable
    public data class Blockquote(
        override val id: WrapperId = WrapperId.random(),
    ) : MdBlockWrapper {
        override fun withId(newId: WrapperId): Blockquote = copy(id = newId)

        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(1)
            hasher.updateString(id.value)
        }
    }

    @Serializable
    public data class Callout(
        override val id: WrapperId = WrapperId.random(),
        public val kind: MdCalloutKind = MdCalloutKind.Note,
    ) : MdBlockWrapper {
        override fun withId(newId: WrapperId): Callout = copy(id = newId)

        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(2)
            hasher.updateString(id.value)
            hasher.updateEnum(kind)
        }
    }

    @Serializable
    public data class ListItem(
        override val id: WrapperId = WrapperId.random(),
        public val kind: MdListKind = MdListKind.Bullet,
        public val checked: Boolean? = null,
        public val ordinal: Int? = null,
    ) : MdBlockWrapper {
        override fun withId(newId: WrapperId): ListItem = copy(id = newId)

        public val ordered: Boolean
            get() = kind == MdListKind.Ordered

        override fun hashInto(hasher: DeterministicHasher) {
            hasher.updateByte(3)
            hasher.updateString(id.value)
            hasher.updateEnum(kind)
            hasher.updateValue(checked)
            hasher.updateValue(ordinal)
        }
    }
}
