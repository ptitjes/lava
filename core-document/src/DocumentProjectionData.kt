package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.format.mdld.Quad

/**
 * Extracted full-text search content, semantic RDF quads, and primary metadata produced during
 * search/projection pipeline indexing for a document.
 */
public data class DocumentProjectionData(
    public val ftsContent: String,
    public val quads: List<Quad> = emptyList(),
    public val primarySubject: String? = null,
    public val primaryType: String? = null,
    public val primaryLabel: String? = null,
    public val primaryComment: String? = null,
)
