package io.github.ptitjes.lava.core.document.text.base

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId
import kotlin.jvm.JvmInline

/**
 * Type-safe identifier for a document block.
 *
 * Every `\n` character has a `BlockId(newlineId)` equal to its [FugueId], and the first block of a
 * document is identified by [BlockId.HEAD].
 */
@Serializable
@JvmInline
public value class BlockId(public val id: FugueId) : Comparable<BlockId> {
    override fun compareTo(other: BlockId): Int = id.compareTo(other.id)

    override fun toString(): String = id.toString()

    public companion object {
        public val HEAD: BlockId = BlockId(FugueId.HEAD)
    }
}
