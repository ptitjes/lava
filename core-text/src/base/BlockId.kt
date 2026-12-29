package io.github.ptitjes.lava.core.text.base

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId

/**
 * Type-safe identifier for a document block.
 *
 * Every `\n` character has a `BlockId(newlineId)` equal to its [FugueId], and the first block of a
 * document is identified by [BlockId.HEAD].
 */
@Serializable
@JvmInline
public value class BlockId(public val id: FugueId) : Comparable<BlockId>, DeterministicHashable {
    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateFugueId(id)
    }

    override fun compareTo(other: BlockId): Int = id.compareTo(other.id)

    override fun toString(): String = id.toString()

    public companion object {
        public val HEAD: BlockId = BlockId(FugueId.HEAD)
    }
}
