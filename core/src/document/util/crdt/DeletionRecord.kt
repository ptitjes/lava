package io.github.ptitjes.lava.core.document.util.crdt

import kotlinx.serialization.Serializable

/**
 * Record representing a deletion or undeletion operation authored by a replica at a Lamport
 * timestamp.
 */
@Serializable
public data class DeletionRecord(
    public val deleted: Boolean,
    public val lamport: Long,
)
