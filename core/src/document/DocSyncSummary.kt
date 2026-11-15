package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.document.util.crdt.CausalWatermark
import io.github.ptitjes.lava.core.repository.DocTypeId
import kotlinx.serialization.Serializable

/** Compact cold sync summary for a persisted or hot [Document]. */
@Serializable
public data class DocSyncSummary(
    public val docTypeId: DocTypeId,
    public val watermark: CausalWatermark,
    public val stateRoot: Long,
)
