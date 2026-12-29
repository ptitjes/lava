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
    public val digestVersion: Int = LEGACY_DIGEST_VERSION,
) {
    public companion object {
        /** Sidecars written before deterministic content-based digests (#311). */
        public const val LEGACY_DIGEST_VERSION: Int = 0

        /**
         * Current deterministic digest version (content-based, independent of JVM `hashCode()`).
         */
        public const val CURRENT_DIGEST_VERSION: Int = 1
    }
}
