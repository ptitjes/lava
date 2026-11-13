package io.github.ptitjes.lava.core.document.text.base

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector

/**
 * Trivial unit-like [Quilted] block attribute type for span-only rich-text consumers (such as MD-LD
 * tests or inline-only sequences that do not track rich block formatting).
 */
@Serializable
public data object NoBlock : Quilted<NoBlock> {
    override fun piece(other: NoBlock): NoBlock = NoBlock

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()
}
