package io.github.ptitjes.lava.core.tree

import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.tree.projection.SearchResult

/**
 * Narrow interface seam over [ProjectionPipeline] for consumers that only need projection queries,
 * document/driver access, or full index reconstruction.
 */
public interface ProjectionService {
    public val documentStore: DocumentStore
    public val database: LavaDatabase

    public suspend fun rebuildAll()

    public suspend fun search(query: String): List<SearchResult>

    public suspend fun forwardConnections(subject: String): List<Quad>

    public suspend fun backlinks(`object`: String): List<Quad>

    public suspend fun typedRelationships(subject: String): List<Quad>

    public suspend fun allQuads(): List<Quad>

    public suspend fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        `object`: String? = null,
        graph: String? = null,
        docId: DocId? = null,
    ): List<Quad>
}
