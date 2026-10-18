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
    public suspend fun searchComposite(query: String, now: Long = System.currentTimeMillis()): List<SearchResultItemState>
    public fun registerDocumentMetadata(metadata: SearchDocumentMetadata)
    public fun unregisterDocumentMetadata(docId: String)
    public suspend fun getBacklinks(objectIri: String): List<BacklinkItemState>
    public suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState>
    public suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState>
}

public class LavaSearchRepository(
    private val engine: LavaEngine,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SearchRepository {

    private val documentMetadata = mutableMapOf<String, SearchDocumentMetadata>()

    public companion object {
        private const val RECENCY_TAU_MILLIS: Double = 7.0 * 24.0 * 3600.0 * 1000.0 // 7 days in ms
    }

    override fun registerDocumentMetadata(metadata: SearchDocumentMetadata) {
        documentMetadata[metadata.docId] = metadata
    }

    override fun unregisterDocumentMetadata(docId: String) {
        documentMetadata.remove(docId)
    }

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> = observeSearch(query, 0L)

    override fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(searchComposite(query))
    }.flowOn(dispatcher)

    override fun observeSearch(queryFlow: Flow<String>, debounceMs: Long): Flow<List<SearchResultItemState>> {
        return queryFlow.debounceQuery(debounceMs) { query ->
            searchComposite(query)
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

    override suspend fun search(query: String): List<SearchResultItemState> = searchComposite(query)

    override suspend fun searchComposite(query: String, now: Long): List<SearchResultItemState> = withContext(dispatcher) {
        val trimmed = query.trim()

        // Empty query: Return recent documents sorted by recency and pinned status
        if (trimmed.isEmpty()) {
            return@withContext documentMetadata.values
                .map { meta ->
                    val deltaT = kotlin.math.max(0L, now - meta.lastModified)
                    val recencyScore = 200.0 * kotlin.math.exp(-deltaT.toDouble() / RECENCY_TAU_MILLIS)
                    val pinnedScore = if (meta.isPinned) 150.0 else 0.0
                    val score = 1.0 + recencyScore + pinnedScore
                    SearchResultItemState(
                        docId = meta.docId,
                        rootId = meta.rootId,
                        title = meta.title,
                        snippet = meta.title,
                        score = score,
                        docTypeId = meta.docTypeId,
                        path = meta.path,
                        isPinned = meta.isPinned,
                        lastModified = meta.lastModified,
                    )
                }
                .sortedByDescending { it.score }
        }

        // Path alias filter mode (@)
        if (trimmed.startsWith("@")) {
            val aliasQuery = trimmed.removePrefix("@").trim()
            return@withContext documentMetadata.values
                .filter { meta ->
                    aliasQuery.isEmpty() ||
                        meta.path.contains(aliasQuery, ignoreCase = true) ||
                        meta.title.contains(aliasQuery, ignoreCase = true)
                }
                .map { meta ->
                    var pathScore = 300.0
                    if (meta.path.equals(aliasQuery, ignoreCase = true) || meta.path.endsWith("/$aliasQuery")) {
                        pathScore += 700.0
                    }
                    val deltaT = kotlin.math.max(0L, now - meta.lastModified)
                    val recencyScore = 200.0 * kotlin.math.exp(-deltaT.toDouble() / RECENCY_TAU_MILLIS)
                    val pinnedScore = if (meta.isPinned) 150.0 else 0.0
                    val score = pathScore + recencyScore + pinnedScore
                    SearchResultItemState(
                        docId = meta.docId,
                        rootId = meta.rootId,
                        title = meta.title,
                        snippet = if (meta.path.isNotBlank()) meta.path else meta.title,
                        score = score,
                        docTypeId = meta.docTypeId,
                        path = meta.path,
                        isPinned = meta.isPinned,
                        lastModified = meta.lastModified,
                    )
                }
                .sortedByDescending { it.score }
        }

        // Standard multi-criteria composite search
        val ftsResults = engine.searchDocuments(trimmed)
        val ftsMap = ftsResults.associateBy { it.docId }

        val candidateDocIds = (documentMetadata.keys + ftsMap.keys).toSet()
        val results = mutableListOf<SearchResultItemState>()

        for (docId in candidateDocIds) {
            val fts = ftsMap[docId]
            val meta = documentMetadata[docId] ?: SearchDocumentMetadata(
                docId = docId,
                rootId = fts?.rootId ?: "",
                title = docId,
            )

            val exactTitlePrefix = meta.title.startsWith(trimmed, ignoreCase = true)
            val wordBoundaryMatch = !exactTitlePrefix && (
                meta.title.split(Regex("\\s+")).any { it.startsWith(trimmed, ignoreCase = true) } ||
                    Regex("""\b${Regex.escape(trimmed)}""", RegexOption.IGNORE_CASE).containsMatchIn(meta.title)
            )
            val titleContains = !exactTitlePrefix && !wordBoundaryMatch && meta.title.contains(trimmed, ignoreCase = true)

            val titleScore = when {
                exactTitlePrefix -> 1000.0
                wordBoundaryMatch -> 500.0
                titleContains -> 200.0
                else -> 0.0
            }

            val pathScore = if (meta.path.isNotBlank() && meta.path.contains(trimmed, ignoreCase = true)) 300.0 else 0.0

            val bm25Score = if (fts != null) {
                val normalized = 300.0 / (1.0 + kotlin.math.abs(fts.rank))
                normalized.coerceIn(0.0, 300.0)
            } else 0.0

            // Skip candidates that matched nothing
            if (titleScore == 0.0 && pathScore == 0.0 && fts == null) {
                continue
            }

            val deltaT = kotlin.math.max(0L, now - meta.lastModified)
            val recencyScore = 200.0 * kotlin.math.exp(-deltaT.toDouble() / RECENCY_TAU_MILLIS)
            val pinnedScore = if (meta.isPinned) 150.0 else 0.0

            val totalScore = titleScore + pathScore + bm25Score + recencyScore + pinnedScore

            val snippet = when {
                fts?.snippet != null && fts.snippet.isNotBlank() -> fts.snippet
                exactTitlePrefix || wordBoundaryMatch || titleContains -> {
                    meta.title.replace(Regex("(?i)(${Regex.escape(trimmed)})"), "[HIGHLIGHT]$1[/HIGHLIGHT]")
                }
                else -> meta.title
            }

            results.add(
                SearchResultItemState(
                    docId = meta.docId,
                    rootId = meta.rootId,
                    title = meta.title,
                    snippet = snippet,
                    score = totalScore,
                    docTypeId = meta.docTypeId,
                    path = meta.path,
                    isPinned = meta.isPinned,
                    lastModified = meta.lastModified,
                )
            )
        }

        results.sortedByDescending { it.score }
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
