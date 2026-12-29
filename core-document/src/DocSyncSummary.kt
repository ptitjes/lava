package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.text.Document
import kotlinx.serialization.Serializable

/** Compact cold sync summary for a persisted or hot [Document]. */
@Serializable
public data class DocSyncSummary(
    public val docTypeId: DocTypeId,
    public val watermark: CausalWatermark,
    public val stateRoot: Long,
    public val contentByteSize: Long = 0L,
    public val contentHash: Long = 0L,
)
