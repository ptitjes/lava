package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.LavaEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

public interface SearchRepository {
    public fun observeSearch(query: String): Flow<List<SearchResultItemState>>
    public suspend fun search(query: String): List<SearchResultItemState>
    public suspend fun getBacklinks(objectIri: String): List<BacklinkItemState>
    public suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState>
    public suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState>
}

public class LavaSearchRepository(
    private val engine: LavaEngine,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SearchRepository {

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> = flow {
        emit(search(query))
    }.flowOn(dispatcher)

    override suspend fun search(query: String): List<SearchResultItemState> = withContext(dispatcher) {
        if (query.isBlank()) return@withContext emptyList()
        val results = engine.searchDocuments(query)
        results.map {
            SearchResultItemState(
                docId = it.docId,
                rootId = it.rootId ?: "",
                title = it.docId,
                snippet = it.snippet,
                score = it.rank,
            )
        }
    }

    override suspend fun getBacklinks(objectIri: String): List<BacklinkItemState> = withContext(dispatcher) {
        val quads = engine.backlinks(objectIri)
        quads.map {
            BacklinkItemState(
                sourceDocId = it.graph,
                sourceTitle = it.graph,
                predicate = it.predicate,
                snippet = "${it.subject} ${it.predicate} ${it.obj}",
            )
        }
    }

    override suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState> = withContext(dispatcher) {
        val quads = engine.forwardConnections(subjectIri)
        quads.map {
            ForwardConnectionState(
                targetIri = it.obj,
                predicate = it.predicate,
                label = it.obj,
            )
        }
    }

    override suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState> = withContext(dispatcher) {
        val quads = engine.typedRelationships(subjectIri)
        quads.map {
            TypedRelationshipState(
                subjectIri = it.subject,
                typeIri = it.obj,
                typeLabel = it.obj,
            )
        }
    }
}
