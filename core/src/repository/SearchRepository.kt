package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.FragmentResolution
import io.github.ptitjes.lava.core.FragmentResolver
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.MDLDParser
import io.github.ptitjes.lava.core.MDLDSerializer
import io.github.ptitjes.lava.core.Quad
import io.github.ptitjes.lava.core.coalescing.debounceQuery
import kotlin.time.Clock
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
    public fun observeForwardLinks(subjectIri: String): Flow<List<ForwardConnectionState>>
    public fun observeForwardLinks(subjectIri: String, debounceMs: Long): Flow<List<ForwardConnectionState>>
    public fun observeForwardLinks(subjectIriFlow: Flow<String>, debounceMs: Long = 150L): Flow<List<ForwardConnectionState>>
    public fun observeEntities(query: String = ""): Flow<List<EntityItemState>>
    public fun observeEntities(query: String, debounceMs: Long): Flow<List<EntityItemState>>
    public fun observeEntities(queryFlow: Flow<String>, debounceMs: Long = 150L): Flow<List<EntityItemState>>
    public fun observeTypedRelationships(subjectIri: String): Flow<List<TypedRelationshipState>>
    public fun observeTypedRelationships(subjectIri: String, debounceMs: Long): Flow<List<TypedRelationshipState>>
    public fun observeTypedRelationships(subjectIriFlow: Flow<String>, debounceMs: Long = 150L): Flow<List<TypedRelationshipState>>
    public suspend fun search(query: String): List<SearchResultItemState>
    public suspend fun searchComposite(query: String, now: Long = Clock.System.now().toEpochMilliseconds()): List<SearchResultItemState>
    public fun registerDocumentMetadata(metadata: SearchDocumentMetadata)
    public fun unregisterDocumentMetadata(docId: String)
    public suspend fun getBacklinks(objectIri: String): List<BacklinkItemState>
    public suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState>
    public suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState>
    public suspend fun getEntities(query: String = ""): List<EntityItemState>
    public suspend fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        objectIri: String? = null,
        graph: String? = null,
        docId: String? = null,
    ): List<Quad>
    public suspend fun resolveFragment(docId: String, fragment: String): FragmentResolution?
    public suspend fun rebuildProjections()
    public fun flush()

    public fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String> = emptyList()): Flow<List<BacklinkGroupState>>
    public fun observeOutgoingReferences(docId: String, content: String): Flow<List<OutgoingReferenceState>>
    public fun observeSemanticAssertionGroups(docId: String, entityIris: List<String> = emptyList()): Flow<List<SemanticAssertionGroupState>>
    public fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String> = emptyList()): Flow<List<UnlinkedMentionItemState>>

    public suspend fun getIncomingBacklinkGroups(docId: String, entityIris: List<String> = emptyList()): List<BacklinkGroupState>
    public suspend fun getOutgoingReferences(docId: String, content: String): List<OutgoingReferenceState>
    public suspend fun getSemanticAssertionGroups(docId: String, entityIris: List<String> = emptyList()): List<SemanticAssertionGroupState>
    public suspend fun getUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String> = emptyList()): List<UnlinkedMentionItemState>
    public suspend fun convertUnlinkedMentionToLink(rootId: String, sourceDocId: String, offset: Int, length: Int, mentionText: String, targetDocId: String, docRepo: DocumentRepository? = null): Boolean
    public suspend fun convertUnlinkedMentionToEntity(rootId: String, sourceDocId: String, offset: Int, length: Int, mentionText: String, entityIri: String, predicate: String? = null, docRepo: DocumentRepository? = null): Boolean
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class LavaSearchRepository(
    public val projectionPipeline: ProjectionPipeline,
    public val treeRepository: TreeRepository,
    public val documentRepository: DocumentRepository,
    public val peerId: String = "peer-default",
    public val engine: LavaEngine? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SearchRepository {

    @Inject
    public constructor(
        projectionPipeline: ProjectionPipeline,
        treeRepository: TreeRepository,
        documentRepository: DocumentRepository,
        peerId: String,
    ) : this(
        projectionPipeline = projectionPipeline,
        treeRepository = treeRepository,
        documentRepository = documentRepository,
        peerId = peerId,
        engine = null,
    )

    public constructor(
        engine: LavaEngine,
        projectionPipeline: ProjectionPipeline? = engine.projectionPipeline,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        projectionPipeline = projectionPipeline ?: io.github.ptitjes.lava.core.repository.ProjectionPipeline(
            store = engine.store,
            treeRepository = engine.treeRepository,
            documentRepository = engine.documentRepository,
            projectionDriver = null,
            peerId = engine.peerId,
        ),
        treeRepository = engine.treeRepository,
        documentRepository = engine.documentRepository,
        peerId = engine.peerId,
        engine = engine,
        dispatcher = dispatcher,
    )

    private val documentMetadata = mutableMapOf<String, SearchDocumentMetadata>()
    private val parser = MDLDParser()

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

    override fun observeForwardLinks(subjectIri: String): Flow<List<ForwardConnectionState>> =
        observeForwardConnections(subjectIri)

    override fun observeForwardLinks(subjectIri: String, debounceMs: Long): Flow<List<ForwardConnectionState>> =
        observeForwardConnections(subjectIri, debounceMs)

    override fun observeForwardLinks(
        subjectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>> = observeForwardConnections(subjectIriFlow, debounceMs)

    override fun observeEntities(query: String): Flow<List<EntityItemState>> = observeEntities(query, 0L)

    override fun observeEntities(query: String, debounceMs: Long): Flow<List<EntityItemState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getEntities(query))
    }.flowOn(dispatcher)

    override fun observeEntities(queryFlow: Flow<String>, debounceMs: Long): Flow<List<EntityItemState>> {
        return queryFlow.debounceQuery(debounceMs) { query ->
            getEntities(query)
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

    override fun flush() {
        projectionPipeline.flush()
    }

    override suspend fun search(query: String): List<SearchResultItemState> = searchComposite(query)

    override suspend fun searchComposite(query: String, now: Long): List<SearchResultItemState> = withContext(dispatcher) {
        projectionPipeline.flush()
        val trimmed = query.trim()

        val allMetadata = mutableMapOf<String, SearchDocumentMetadata>()
        allMetadata.putAll(documentMetadata)

        treeRepository.roots.value.forEach { root ->
            val treeNodes = treeRepository.observeTree(root.rootId).value
            for (node in treeNodes) {
                val (docId, docTypeId) = when (node) {
                    is TreeNodeItemState.DocRef -> Pair(node.docId, node.docTypeId)
                    is TreeNodeItemState.DocAlias -> Pair(node.docId, node.docTypeId)
                    is TreeNodeItemState.Folder -> Pair(null, null)
                }
                if (docId != null && !allMetadata.containsKey(docId)) {
                    allMetadata[docId] = SearchDocumentMetadata(
                        docId = docId,
                        rootId = root.rootId,
                        title = node.name,
                        path = node.name,
                        docTypeId = docTypeId ?: "lava:type:markdown-ld",
                    )
                }
            }
        }

        // Empty query: Return recent documents sorted by recency and pinned status
        if (trimmed.isEmpty()) {
            return@withContext allMetadata.values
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
            return@withContext allMetadata.values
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
        val ftsResults = projectionPipeline.ftsProjection?.search(trimmed)
            ?: engine?.searchDocuments(trimmed)
            ?: emptyList()
        val ftsMap = ftsResults.associateBy { it.docId }

        val candidateDocIds = (allMetadata.keys + ftsMap.keys).toSet()
        val results = mutableListOf<SearchResultItemState>()

        for (docId in candidateDocIds) {
            val fts = ftsMap[docId]
            val meta = allMetadata[docId] ?: SearchDocumentMetadata(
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
        val quads = projectionPipeline.quadStore?.backlinks(objectIri) ?: engine?.backlinks(objectIri) ?: emptyList()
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
        val quads = projectionPipeline.quadStore?.forwardConnections(subjectIri) ?: engine?.forwardConnections(subjectIri) ?: emptyList()
        quads.map {
            ForwardConnectionState(
                targetIri = it.obj,
                predicate = it.predicate,
                label = it.obj,
            )
        }
    }

    override suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState> = withContext(dispatcher) {
        val quads = projectionPipeline.quadStore?.typedRelationships(subjectIri) ?: engine?.typedRelationships(subjectIri) ?: emptyList()
        quads.map {
            TypedRelationshipState(
                subjectIri = it.subject,
                typeIri = it.obj,
                typeLabel = it.obj,
            )
        }
    }

    override suspend fun getEntities(query: String): List<EntityItemState> = withContext(dispatcher) {
        val quads = projectionPipeline.quadStore?.allQuads() ?: engine?.allQuads() ?: emptyList()
        val typeQuads = quads.filter { it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" }
        val labelQuads = quads.filter { it.predicate == "http://www.w3.org/2000/01/rdf-schema#label" }.associateBy { it.subject }
        val commentQuads = quads.filter { it.predicate == "http://www.w3.org/2000/01/rdf-schema#comment" }.associateBy { it.subject }

        val subjects = (quads.map { it.subject } + quads.map { it.obj }.filter { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("lava:") }).distinct()
        val entities = mutableListOf<EntityItemState>()

        for (subject in subjects) {
            val label = labelQuads[subject]?.obj ?: formatIriLabel(subject)
            val type = typeQuads.firstOrNull { it.subject == subject }?.obj
            val comment = commentQuads[subject]?.obj
            val docId = quads.firstOrNull { it.subject == subject }?.graph?.ifEmpty { null }

            if (query.isEmpty() ||
                subject.contains(query, ignoreCase = true) ||
                label.contains(query, ignoreCase = true) ||
                (type != null && type.contains(query, ignoreCase = true))
            ) {
                entities.add(
                    EntityItemState(
                        iri = subject,
                        label = label,
                        type = type,
                        comment = comment,
                        docId = docId,
                    )
                )
            }
        }

        entities.sortedBy { it.label }
    }

    override suspend fun queryQuads(
        subject: String?,
        predicate: String?,
        objectIri: String?,
        graph: String?,
        docId: String?,
    ): List<Quad> = withContext(dispatcher) {
        projectionPipeline.queryQuads(
            subject = subject,
            predicate = predicate,
            `object` = objectIri,
            graph = graph,
            docId = docId,
        )
    }

    override suspend fun resolveFragment(docId: String, fragment: String): FragmentResolution? {
        val text = getDocText(docId)
        if (text.isEmpty()) return null
        val richText = parser.parse(peerId, text)
        return FragmentResolver.resolve(richText, fragment)
    }

    override suspend fun rebuildProjections(): Unit = withContext(dispatcher) {
        projectionPipeline.rebuildAll()
    }

    override fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String>): Flow<List<BacklinkGroupState>> = flow {
        emit(getIncomingBacklinkGroups(docId, entityIris))
    }.flowOn(dispatcher)

    override fun observeOutgoingReferences(docId: String, content: String): Flow<List<OutgoingReferenceState>> = flow {
        emit(getOutgoingReferences(docId, content))
    }.flowOn(dispatcher)

    override fun observeSemanticAssertionGroups(docId: String, entityIris: List<String>): Flow<List<SemanticAssertionGroupState>> = flow {
        emit(getSemanticAssertionGroups(docId, entityIris))
    }.flowOn(dispatcher)

    override fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>): Flow<List<UnlinkedMentionItemState>> = flow {
        emit(getUnlinkedMentions(activeDocId, activeDocTitle, aliases))
    }.flowOn(dispatcher)

    override suspend fun getIncomingBacklinkGroups(
        docId: String,
        entityIris: List<String>,
    ): List<BacklinkGroupState> = withContext(dispatcher) {
        val targetIris = (setOf(docId, "lava:doc:$docId") + entityIris).toSet()
        val allBacklinkQuads = mutableListOf<Quad>()
        for (target in targetIris) {
            val q = projectionPipeline.quadStore?.backlinks(target) ?: engine?.backlinks(target) ?: emptyList()
            allBacklinkQuads.addAll(q)
        }

        val items = mutableListOf<BacklinkItemState>()
        for (quad in allBacklinkQuads) {
            val srcDocId = quad.graph.ifEmpty { quad.subject }
            val srcTitle = documentMetadata[srcDocId]?.title ?: srcDocId
            val snippet = "${quad.subject} ${quad.predicate} ${quad.obj}"
            items.add(
                BacklinkItemState(
                    sourceDocId = srcDocId,
                    sourceTitle = srcTitle,
                    predicate = quad.predicate,
                    snippet = snippet,
                    targetIri = quad.obj,
                )
            )
        }

        // Search in document texts for explicit links like [Title](lava:doc:docId) or [Title](docId)
        val linkPattern = Regex("""\[(.*?)\]\((lava:doc:)?(${Regex.escape(docId)})\)""")
        for (meta in documentMetadata.values) {
            if (meta.docId == docId) continue
            val text = getDocText(meta.docId, meta.rootId)
            if (text.isNotEmpty()) {
                val lines = text.lines()
                lines.forEachIndexed { lineIdx, line ->
                    if (linkPattern.containsMatchIn(line)) {
                        val snippet = line.trim()
                        if (items.none { it.sourceDocId == meta.docId && it.snippet == snippet }) {
                            items.add(
                                BacklinkItemState(
                                    sourceDocId = meta.docId,
                                    sourceTitle = meta.title,
                                    predicate = "lava:linksTo",
                                    snippet = snippet,
                                    line = lineIdx + 1,
                                    targetIri = "lava:doc:$docId",
                                )
                            )
                        }
                    }
                }
            }
        }

        val groups = items.groupBy { it.sourceDocId }.map { (srcId, backlinkItems) ->
            val srcTitle = documentMetadata[srcId]?.title ?: srcId
            BacklinkGroupState(
                sourceDocId = srcId,
                sourceTitle = srcTitle,
                isExpanded = true,
                items = backlinkItems,
            )
        }.sortedBy { it.sourceTitle }

        groups
    }

    override suspend fun getOutgoingReferences(
        docId: String,
        content: String,
    ): List<OutgoingReferenceState> = withContext(dispatcher) {
        val results = mutableListOf<OutgoingReferenceState>()
        val seen = mutableSetOf<String>()

        val linkRegex = Regex("""\[(.*?)\]\((.*?)\)""")
        val lines = content.lines()
        lines.forEachIndexed { lineIdx, line ->
            for (match in linkRegex.findAll(line)) {
                val label = match.groupValues[1]
                val target = match.groupValues[2].trim()
                val kind = when {
                    target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true) ->
                        OutgoingReferenceKind.WEB_LINK
                    target.startsWith("lava:doc:", ignoreCase = true) ->
                        OutgoingReferenceKind.CANONICAL_URL
                    target.startsWith("lava:type:", ignoreCase = true) || target.startsWith("lava:tag:", ignoreCase = true) ->
                        OutgoingReferenceKind.ENTITY
                    else -> OutgoingReferenceKind.DOCUMENT
                }
                val key = "$target|$kind|$label"
                if (seen.add(key)) {
                    results.add(
                        OutgoingReferenceState(
                            target = target,
                            kind = kind,
                            label = label.ifEmpty { target },
                            line = lineIdx + 1,
                        )
                    )
                }
            }
        }

        val canonicalRegex = Regex("""(?<!\()lava:doc:([a-zA-Z0-9_\-]+)""")
        lines.forEachIndexed { lineIdx, line ->
            for (match in canonicalRegex.findAll(line)) {
                val target = match.value
                val key = "$target|${OutgoingReferenceKind.CANONICAL_URL}|$target"
                if (seen.add(key)) {
                    results.add(
                        OutgoingReferenceState(
                            target = target,
                            kind = OutgoingReferenceKind.CANONICAL_URL,
                            label = target,
                            line = lineIdx + 1,
                        )
                    )
                }
            }
        }

        val targetIris = setOf(docId, "lava:doc:$docId")
        for (target in targetIris) {
            val forwardQuads = projectionPipeline.quadStore?.forwardConnections(target) ?: engine?.forwardConnections(target) ?: emptyList()
            for (quad in forwardQuads) {
                val key = "${quad.obj}|${OutgoingReferenceKind.ENTITY}|${quad.predicate}"
                if (seen.add(key)) {
                    results.add(
                        OutgoingReferenceState(
                            target = quad.obj,
                            kind = OutgoingReferenceKind.ENTITY,
                            label = quad.obj,
                            predicate = quad.predicate,
                        )
                    )
                }
            }
        }

        results
    }

    override suspend fun getSemanticAssertionGroups(
        docId: String,
        entityIris: List<String>,
    ): List<SemanticAssertionGroupState> = withContext(dispatcher) {
        val targetIris = (setOf(docId, "lava:doc:$docId") + entityIris).toSet()
        val docQuads = projectionPipeline.quadStore?.quadsForDocument(docId) ?: engine?.quadsForDocument(docId) ?: emptyList()
        val allStoredQuads = projectionPipeline.quadStore?.allQuads() ?: engine?.allQuads() ?: emptyList()
        val extractedQuads: List<Quad> = if (docQuads.isEmpty() && allStoredQuads.isEmpty()) {
            val text = getDocText(docId)
            if (text.isNotEmpty()) {
                val serializer = MDLDSerializer()
                val richText = parser.parse(peerId, text)
                serializer.extractQuads(richText, docId)
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        val allQuads: List<Quad> = (docQuads + extractedQuads + allStoredQuads.filter { it.graph == docId || it.subject in targetIris || it.obj in targetIris }).distinct()

        val grouped = allQuads.groupBy { it.predicate }
        grouped.map { (predicate, quads) ->
            val label = formatPredicateLabel(predicate)
            val assertions = quads.map { quad ->
                SemanticAssertionItemState(
                    subject = quad.subject,
                    predicate = quad.predicate,
                    obj = quad.obj,
                    graph = quad.graph,
                    isSubject = quad.subject in targetIris || quad.graph == docId,
                    subjectLabel = formatIriLabel(quad.subject),
                    objectLabel = formatIriLabel(quad.obj),
                )
            }
            SemanticAssertionGroupState(
                predicate = predicate,
                predicateLabel = label,
                assertions = assertions,
            )
        }.sortedBy { it.predicateLabel }
    }

    override suspend fun getUnlinkedMentions(
        activeDocId: String,
        activeDocTitle: String,
        aliases: List<String>,
    ): List<UnlinkedMentionItemState> = withContext(dispatcher) {
        val targets = (listOf(activeDocTitle) + aliases).map { it.trim() }.filter { it.length >= 2 }.distinct()
        if (targets.isEmpty()) return@withContext emptyList()

        val results = mutableListOf<UnlinkedMentionItemState>()

        for (meta in documentMetadata.values) {
            if (meta.docId == activeDocId) continue
            val text = getDocText(meta.docId, meta.rootId)
            if (text.isEmpty()) continue

            val lines = text.lines()
            var currentOffset = 0
            lines.forEachIndexed { lineIdx, line ->
                for (target in targets) {
                    val pattern = Regex("""\b${Regex.escape(target)}\b""", RegexOption.IGNORE_CASE)
                    for (match in pattern.findAll(line)) {
                        val matchStart = match.range.first
                        val matchEnd = match.range.last + 1
                        val matchedText = match.value

                        val beforeMatch = line.substring(0, matchStart)
                        val afterMatch = line.substring(matchEnd)

                        val insideMdLink = (beforeMatch.contains("[") && beforeMatch.lastIndexOf("[") > beforeMatch.lastIndexOf("]")) ||
                            (beforeMatch.contains("(") && afterMatch.contains(")"))
                        val insideMdLd = (beforeMatch.contains("{") && !beforeMatch.contains("}"))

                        if (!insideMdLink && !insideMdLd) {
                            val charOffset = currentOffset + matchStart
                            results.add(
                                UnlinkedMentionItemState(
                                    sourceDocId = meta.docId,
                                    sourceTitle = meta.title,
                                    snippet = line.trim(),
                                    matchedText = matchedText,
                                    line = lineIdx + 1,
                                    charOffset = charOffset,
                                )
                            )
                        }
                    }
                }
                currentOffset += line.length + 1
            }
        }

        results
    }

    override suspend fun convertUnlinkedMentionToLink(
        rootId: String,
        sourceDocId: String,
        offset: Int,
        length: Int,
        mentionText: String,
        targetDocId: String,
        docRepo: DocumentRepository?,
    ): Boolean = withContext(dispatcher) {
        val replacement = "[$mentionText](lava:doc:$targetDocId)"
        val repo = docRepo ?: documentRepository
        repo.replaceRange(rootId, sourceDocId, offset, length, replacement)
        true
    }

    override suspend fun convertUnlinkedMentionToEntity(
        rootId: String,
        sourceDocId: String,
        offset: Int,
        length: Int,
        mentionText: String,
        entityIri: String,
        predicate: String?,
        docRepo: DocumentRepository?,
    ): Boolean = withContext(dispatcher) {
        val predicatePart = if (predicate != null) " {+$predicate}" else ""
        val replacement = "{=$entityIri$predicatePart}$mentionText{/}"
        val repo = docRepo ?: documentRepository
        repo.replaceRange(rootId, sourceDocId, offset, length, replacement)
        true
    }

    private suspend fun getDocText(docId: String, rootId: String = ""): String {
        val fromRepo = documentRepository.readDocumentText(docId, rootId)
        if (fromRepo.isNotEmpty()) return fromRepo
        val fromEngine = engine?.openDocuments?.get(docId)?.text()
        if (!fromEngine.isNullOrEmpty()) return fromEngine
        return ""
    }

    private fun formatPredicateLabel(predicate: String): String {
        return when {
            predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" -> "rdf:type"
            predicate == "http://www.w3.org/2000/01/rdf-schema#label" -> "rdfs:label"
            predicate == "http://www.w3.org/2000/01/rdf-schema#comment" -> "rdfs:comment"
            predicate == "http://www.w3.org/2004/02/skos/core#related" -> "skos:related"
            predicate.contains("#") -> predicate.substringAfterLast("#")
            predicate.contains("/") -> predicate.substringAfterLast("/")
            else -> predicate
        }
    }

    private fun formatIriLabel(iri: String): String {
        return when {
            iri.startsWith("lava:doc:") -> iri.removePrefix("lava:doc:")
            iri.contains("#") -> iri.substringAfterLast("#")
            iri.contains("/") -> iri.substringAfterLast("/")
            else -> iri
        }
    }
}
