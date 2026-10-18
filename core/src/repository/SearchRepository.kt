package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.coalescing.debounceQuery
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

public interface SearchRepository {
    public fun observeSearch(query: String): Flow<List<SearchResultItemState>>
    public fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>>
    public fun observeSearch(queryFlow: Flow<String>, debounceMs: Long = 50L): Flow<List<SearchResultItemState>>
    public fun observeBacklinks(objectIri: String): Flow<List<BacklinkItemState>>
    public fun observeBacklinks(objectIri: String, debounceMs: Long): Flow<List<BacklinkItemState>>
    public fun observeBacklinks(objectIriFlow: Flow<String>, debounceMs: Long = 150L): Flow<List<BacklinkItemState>>
    public fun observeForwardConnections(subjectIri: String): Flow<List<ForwardConnectionState>>
    public fun observeForwardConnections(subjectIri: String, debounceMs: Long): Flow<List<ForwardConnectionState>>
    public fun observeForwardConnections(subjectIriFlow: Flow<String>, debounceMs: Long = 150L): Flow<List<ForwardConnectionState>>
    public fun observeTypedRelationships(subjectIri: String): Flow<List<TypedRelationshipState>>
    public fun observeTypedRelationships(subjectIri: String, debounceMs: Long): Flow<List<TypedRelationshipState>>
    public fun observeTypedRelationships(subjectIriFlow: Flow<String>, debounceMs: Long = 150L): Flow<List<TypedRelationshipState>>
    public suspend fun search(query: String): List<SearchResultItemState>
    public suspend fun getBacklinks(objectIri: String): List<BacklinkItemState>
    public suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState>
    public suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState>
}

public class LavaSearchRepository(
    private val engine: LavaEngine,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SearchRepository {

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> = observeSearch(query, 0L)

    override fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(search(query))
    }.flowOn(dispatcher)

    override fun observeSearch(queryFlow: Flow<String>, debounceMs: Long): Flow<List<SearchResultItemState>> {
        return queryFlow.debounceQuery(debounceMs) { query ->
            search(query)
        }.flowOn(dispatcher)
    }

    override fun observeBacklinks(objectIri: String): Flow<List<BacklinkItemState>> = observeBacklinks(objectIri, 0L)

    override fun observeBacklinks(objectIri: String, debounceMs: Long): Flow<List<BacklinkItemState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getBacklinks(objectIri))
    }.flowOn(dispatcher)

    override fun observeBacklinks(objectIriFlow: Flow<String>, debounceMs: Long): Flow<List<BacklinkItemState>> {
        return objectIriFlow.debounceQuery(debounceMs) { iri ->
            getBacklinks(iri)
        }.flowOn(dispatcher)
    }

    override fun observeForwardConnections(subjectIri: String): Flow<List<ForwardConnectionState>> =
        observeForwardConnections(subjectIri, 0L)

    override fun observeForwardConnections(subjectIri: String, debounceMs: Long): Flow<List<ForwardConnectionState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getForwardConnections(subjectIri))
    }.flowOn(dispatcher)

    override fun observeForwardConnections(
        subjectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>> {
        return subjectIriFlow.debounceQuery(debounceMs) { iri ->
            getForwardConnections(iri)
        }.flowOn(dispatcher)
    }

    override fun observeTypedRelationships(subjectIri: String): Flow<List<TypedRelationshipState>> =
        observeTypedRelationships(subjectIri, 0L)

    override fun observeTypedRelationships(subjectIri: String, debounceMs: Long): Flow<List<TypedRelationshipState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getTypedRelationships(subjectIri))
    }.flowOn(dispatcher)

    override fun observeTypedRelationships(
        subjectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<TypedRelationshipState>> {
        return subjectIriFlow.debounceQuery(debounceMs) { iri ->
            getTypedRelationships(iri)
        }.flowOn(dispatcher)
    }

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
