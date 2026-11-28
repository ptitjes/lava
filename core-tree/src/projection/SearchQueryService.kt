@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "DestructuringDeclarationWithTooManyEntries",
)

package io.github.ptitjes.lava.core.tree.projection

import app.cash.sqldelight.db.SqlCursor
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.format.mdld.FragmentResolution
import io.github.ptitjes.lava.core.format.mdld.FragmentResolver
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.coalescing.debounceQuery
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.text.RichText
import io.github.ptitjes.lava.core.tree.BacklinkGroupState
import io.github.ptitjes.lava.core.tree.BacklinkItemState
import io.github.ptitjes.lava.core.tree.EntityItemState
import io.github.ptitjes.lava.core.tree.ForwardConnectionState
import io.github.ptitjes.lava.core.tree.OutgoingReferenceKind
import io.github.ptitjes.lava.core.tree.OutgoingReferenceState
import io.github.ptitjes.lava.core.tree.ProjectionService
import io.github.ptitjes.lava.core.tree.SearchResultItemState
import io.github.ptitjes.lava.core.tree.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.tree.SemanticAssertionItemState
import io.github.ptitjes.lava.core.tree.TypedRelationshipState
import io.github.ptitjes.lava.core.tree.UnlinkedMentionItemState
import kotlin.jvm.JvmName
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

public interface SearchQueryService : AutoCloseable {
    override fun close() {}

    public fun observeSearch(query: String): Flow<List<SearchResultItemState>>

    public fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>>

    public fun observeSearch(
        queryFlow: Flow<String>,
        debounceMs: Long = 50L,
    ): Flow<List<SearchResultItemState>>

    public fun observeBacklinks(objectIri: String): Flow<List<BacklinkItemState>>

    public fun observeBacklinks(objectIri: String, debounceMs: Long): Flow<List<BacklinkItemState>>

    public fun observeBacklinks(
        objectIriFlow: Flow<String>,
        debounceMs: Long = 150L,
    ): Flow<List<BacklinkItemState>>

    public fun observeForwardConnections(subjectIri: String): Flow<List<ForwardConnectionState>>

    public fun observeForwardConnections(
        subjectIri: String,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>>

    public fun observeForwardConnections(
        subjectIriFlow: Flow<String>,
        debounceMs: Long = 150L,
    ): Flow<List<ForwardConnectionState>>

    public fun observeForwardLinks(subjectIri: String): Flow<List<ForwardConnectionState>>

    public fun observeForwardLinks(
        subjectIri: String,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>>

    public fun observeForwardLinks(
        subjectIriFlow: Flow<String>,
        debounceMs: Long = 150L,
    ): Flow<List<ForwardConnectionState>>

    public fun observeEntities(query: String = ""): Flow<List<EntityItemState>>

    public fun observeEntities(query: String, debounceMs: Long): Flow<List<EntityItemState>>

    public fun observeEntities(
        queryFlow: Flow<String>,
        debounceMs: Long = 150L,
    ): Flow<List<EntityItemState>>

    public fun observeTypedRelationships(subjectIri: String): Flow<List<TypedRelationshipState>>

    public fun observeTypedRelationships(
        subjectIri: String,
        debounceMs: Long,
    ): Flow<List<TypedRelationshipState>>

    public fun observeTypedRelationships(
        subjectIriFlow: Flow<String>,
        debounceMs: Long = 150L,
    ): Flow<List<TypedRelationshipState>>

    public suspend fun search(query: String): List<SearchResultItemState>

    public suspend fun searchComposite(
        query: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): List<SearchResultItemState>

    public suspend fun getBacklinks(objectIri: String): List<BacklinkItemState>

    public suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState>

    public suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState>

    public suspend fun getEntities(query: String = ""): List<EntityItemState>

    public suspend fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        objectIri: String? = null,
        graph: String? = null,
        docId: DocId? = null,
    ): List<Quad>

    public suspend fun resolveFragment(docId: DocId, fragment: String): FragmentResolution?

    public suspend fun resolveCanonicalUrl(docId: DocId): CanonicalUrlResolution?

    public suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution?

    public suspend fun resolvePathAlias(url: String): PathAliasResolution?

    public fun observeIncomingBacklinkGroups(
        docId: DocId,
        entityIris: List<String> = emptyList(),
    ): Flow<List<BacklinkGroupState>>

    public fun observeOutgoingReferences(
        docId: DocId,
        content: String,
    ): Flow<List<OutgoingReferenceState>>

    public fun observeSemanticAssertionGroups(
        docId: DocId,
        entityIris: List<String> = emptyList(),
    ): Flow<List<SemanticAssertionGroupState>>

    public fun observeUnlinkedMentions(
        activeDocId: DocId,
        activeDocTitle: String,
        aliases: List<String> = emptyList(),
    ): Flow<List<UnlinkedMentionItemState>>

    public suspend fun getIncomingBacklinkGroups(
        docId: DocId,
        entityIris: List<String> = emptyList(),
    ): List<BacklinkGroupState>

    public suspend fun getOutgoingReferences(
        docId: DocId,
        content: String,
    ): List<OutgoingReferenceState>

    public suspend fun getSemanticAssertionGroups(
        docId: DocId,
        entityIris: List<String> = emptyList(),
    ): List<SemanticAssertionGroupState>

    public suspend fun getUnlinkedMentions(
        activeDocId: DocId,
        activeDocTitle: String,
        aliases: List<String> = emptyList(),
    ): List<UnlinkedMentionItemState>
}

// --- SearchQueryService String Bridges ---

@JvmName("queryQuadsServiceString")
public suspend fun SearchQueryService.queryQuads(
    subject: String? = null,
    predicate: String? = null,
    objectIri: String? = null,
    graph: String? = null,
    docId: String? = null,
): List<Quad> = queryQuads(subject, predicate, objectIri, graph, docId?.toDocId())

@JvmName("resolveFragmentServiceString")
public suspend fun SearchQueryService.resolveFragment(
    docId: String,
    fragment: String,
): FragmentResolution? = resolveFragment(docId.toDocId(), fragment)

@JvmName("resolveCanonicalUrlServiceString")
public suspend fun SearchQueryService.resolveCanonicalUrl(
    docId: String,
): CanonicalUrlResolution? = resolveCanonicalUrl(docId.toDocId())

@JvmName("observeIncomingBacklinkGroupsServiceString")
public fun SearchQueryService.observeIncomingBacklinkGroups(
    docId: String,
    entityIris: List<String> = emptyList(),
): Flow<List<BacklinkGroupState>> = observeIncomingBacklinkGroups(docId.toDocId(), entityIris)

@JvmName("observeOutgoingReferencesServiceString")
public fun SearchQueryService.observeOutgoingReferences(
    docId: String,
    content: String,
): Flow<List<OutgoingReferenceState>> = observeOutgoingReferences(docId.toDocId(), content)

@JvmName("observeSemanticAssertionGroupsServiceString")
public fun SearchQueryService.observeSemanticAssertionGroups(
    docId: String,
    entityIris: List<String> = emptyList(),
): Flow<List<SemanticAssertionGroupState>> =
    observeSemanticAssertionGroups(docId.toDocId(), entityIris)

@JvmName("observeUnlinkedMentionsServiceString")
public fun SearchQueryService.observeUnlinkedMentions(
    activeDocId: String,
    activeDocTitle: String,
    aliases: List<String> = emptyList(),
): Flow<List<UnlinkedMentionItemState>> =
    observeUnlinkedMentions(activeDocId.toDocId(), activeDocTitle, aliases)

@JvmName("getIncomingBacklinkGroupsServiceString")
public suspend fun SearchQueryService.getIncomingBacklinkGroups(
    docId: String,
    entityIris: List<String> = emptyList(),
): List<BacklinkGroupState> = getIncomingBacklinkGroups(docId.toDocId(), entityIris)

@JvmName("getOutgoingReferencesServiceString")
public suspend fun SearchQueryService.getOutgoingReferences(
    docId: String,
    content: String,
): List<OutgoingReferenceState> = getOutgoingReferences(docId.toDocId(), content)

@JvmName("getSemanticAssertionGroupsServiceString")
public suspend fun SearchQueryService.getSemanticAssertionGroups(
    docId: String,
    entityIris: List<String> = emptyList(),
): List<SemanticAssertionGroupState> = getSemanticAssertionGroups(docId.toDocId(), entityIris)

@JvmName("getUnlinkedMentionsServiceString")
public suspend fun SearchQueryService.getUnlinkedMentions(
    activeDocId: String,
    activeDocTitle: String,
    aliases: List<String> = emptyList(),
): List<UnlinkedMentionItemState> =
    getUnlinkedMentions(activeDocId.toDocId(), activeDocTitle, aliases)

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<SearchQueryService>())
@Inject
public class LavaSearchQueryService(
    public val projectionPipeline: ProjectionService,
    public val peerId: String = "peer-default",
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : SearchQueryService {

    init {
        lifecycle.registerCloseable { close() }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override fun close() {
        scope.cancel()
    }

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> =
        observeSearch(query, 0L)

    override fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>> =
        flow {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            emit(searchComposite(query))
        }
        .flowOn(dispatcher)

    override fun observeSearch(
        queryFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<SearchResultItemState>> {
        return queryFlow
            .debounceQuery(debounceMs) { query ->
                searchComposite(query)
            }
            .flowOn(dispatcher)
    }

    override fun observeBacklinks(objectIri: String): Flow<List<BacklinkItemState>> =
        observeBacklinks(objectIri, 0L)

    override fun observeBacklinks(
        objectIri: String,
        debounceMs: Long,
    ): Flow<List<BacklinkItemState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getBacklinks(objectIri))
    }
        .flowOn(dispatcher)

    override fun observeBacklinks(
        objectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<BacklinkItemState>> {
        return objectIriFlow
            .debounceQuery(debounceMs) { iri ->
                getBacklinks(iri)
            }
            .flowOn(dispatcher)
    }

    override fun observeForwardConnections(subjectIri: String): Flow<List<ForwardConnectionState>> =
        observeForwardConnections(subjectIri, 0L)

    override fun observeForwardConnections(
        subjectIri: String,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getForwardConnections(subjectIri))
    }
        .flowOn(dispatcher)

    override fun observeForwardConnections(
        subjectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>> {
        return subjectIriFlow
            .debounceQuery(debounceMs) { iri ->
                getForwardConnections(iri)
            }
            .flowOn(dispatcher)
    }

    override fun observeForwardLinks(subjectIri: String): Flow<List<ForwardConnectionState>> =
        observeForwardConnections(subjectIri)

    override fun observeForwardLinks(
        subjectIri: String,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>> = observeForwardConnections(subjectIri, debounceMs)

    override fun observeForwardLinks(
        subjectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<ForwardConnectionState>> = observeForwardConnections(subjectIriFlow, debounceMs)

    override fun observeEntities(query: String): Flow<List<EntityItemState>> =
        observeEntities(query, 0L)

    override fun observeEntities(query: String, debounceMs: Long): Flow<List<EntityItemState>> =
        flow {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            emit(getEntities(query))
        }
        .flowOn(dispatcher)

    override fun observeEntities(
        queryFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<EntityItemState>> {
        return queryFlow
            .debounceQuery(debounceMs) { query ->
                getEntities(query)
            }
            .flowOn(dispatcher)
    }

    override fun observeTypedRelationships(subjectIri: String): Flow<List<TypedRelationshipState>> =
        observeTypedRelationships(subjectIri, 0L)

    override fun observeTypedRelationships(
        subjectIri: String,
        debounceMs: Long,
    ): Flow<List<TypedRelationshipState>> = flow {
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        emit(getTypedRelationships(subjectIri))
    }
        .flowOn(dispatcher)

    override fun observeTypedRelationships(
        subjectIriFlow: Flow<String>,
        debounceMs: Long,
    ): Flow<List<TypedRelationshipState>> {
        return subjectIriFlow
            .debounceQuery(debounceMs) { iri ->
                getTypedRelationships(iri)
            }
            .flowOn(dispatcher)
    }

    override suspend fun search(query: String): List<SearchResultItemState> = searchComposite(query)

    override suspend fun searchComposite(query: String, now: Long): List<SearchResultItemState> =
        withContext(dispatcher) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()

            val ftsResults = projectionPipeline.search(trimmed)
            ftsResults.map { fts ->
                SearchResultItemState(
                    docId = fts.docId,
                    rootId = fts.rootId ?: RootId(""),
                    title = fts.title,
                    snippet = fts.snippet,
                    score = -fts.rank,
                    docTypeId = DocTypeIds.MarkdownLd,
                    path = "",
                    isPinned = false,
                    lastModified = 0L,
                )
            }
        }

    private fun contractIri(iri: String): String {
        for ((prefix, ns) in QuadExtractor.BUILT_IN_PREFIXES) {
            if (iri.startsWith(ns)) {
                return "$prefix:${iri.substring(ns.length)}"
            }
        }
        return iri
    }

    override suspend fun getBacklinks(objectIri: String): List<BacklinkItemState> =
        withContext(dispatcher) {
            val quads = projectionPipeline.backlinks(objectIri)
            quads.map {
                val srcDocId = it.graph.ifEmpty { it.subject.removePrefix("lava:doc:") }
                BacklinkItemState(
                    sourceDocId = srcDocId.toDocId(),
                    sourceTitle = srcDocId,
                    predicate = contractIri(it.predicate),
                    snippet = "${it.subject} ${it.predicate} ${it.obj}",
                    targetIri = it.obj,
                )
            }
        }

    override suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState> =
        withContext(dispatcher) {
            val quads = projectionPipeline.forwardConnections(subjectIri)
            quads.map {
                ForwardConnectionState(
                    targetIri = it.obj,
                    predicate = it.predicate,
                    label = it.obj,
                )
            }
        }

    override suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState> =
        withContext(dispatcher) {
            val quads = projectionPipeline.typedRelationships(subjectIri)
            quads.map {
                TypedRelationshipState(
                    subjectIri = it.subject,
                    typeIri = it.obj,
                    typeLabel = it.obj,
                )
            }
        }

    override suspend fun getEntities(query: String): List<EntityItemState> =
        withContext(dispatcher) {
            val quads = projectionPipeline.allQuads()
            val subjects =
                (quads.map { it.subject } +
                        quads
                            .map { it.obj }
                            .filter {
                                it.startsWith("http://") ||
                                    it.startsWith("https://") ||
                                    it.startsWith("lava:")
                            })
                    .distinct()
            val typeQuads = quads.filter {
                it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
            }
            val labelQuads =
                quads
                    .filter { it.predicate == "http://www.w3.org/2000/01/rdf-schema#label" }
                    .associateBy { it.subject }
            val commentQuads =
                quads
                    .filter { it.predicate == "http://www.w3.org/2000/01/rdf-schema#comment" }
                    .associateBy { it.subject }

            val filtered =
                if (query.isEmpty()) subjects
                else subjects.filter { it.contains(query, ignoreCase = true) }
            filtered.map { subject ->
                EntityItemState(
                    iri = subject,
                    label =
                        labelQuads[subject]?.obj
                            ?: subject.substringAfterLast("/").substringAfterLast("#"),
                    type = typeQuads.firstOrNull { it.subject == subject }?.obj,
                    comment = commentQuads[subject]?.obj,
                    docId =
                        quads
                            .firstOrNull { it.subject == subject }
                            ?.graph
                            ?.ifEmpty { null }
                            ?.toDocId(),
                )
            }
        }

    override suspend fun queryQuads(
        subject: String?,
        predicate: String?,
        objectIri: String?,
        graph: String?,
        docId: DocId?,
    ): List<Quad> =
        withContext(dispatcher) {
            projectionPipeline.queryQuads(
                subject = subject,
                predicate = predicate,
                `object` = objectIri,
                graph = graph,
                docId = docId,
            )
        }

    override suspend fun resolveFragment(docId: DocId, fragment: String): FragmentResolution? =
        withContext(dispatcher) {
            val liveDoc = projectionPipeline.documentStore.peekDocument(docId)
            @Suppress("UNCHECKED_CAST")
            val liveRope =
                (liveDoc as? io.github.ptitjes.lava.core.text.RichText<*, *>)?.currentView
                    as? MdLdRichTextRope
            if (liveRope != null) {
                return@withContext FragmentResolver.resolve(liveRope, fragment)
            }
            val rawText =
                runCatching { projectionPipeline.documentStore.readDocumentText(docId) }.getOrNull()
                    ?: return@withContext null
            if (rawText.isBlank()) return@withContext null
            val richText = MDLDCodec.parse(peerId, rawText)
            FragmentResolver.resolve(richText.currentView, fragment)
        }

    override suspend fun resolveCanonicalUrl(docId: DocId): CanonicalUrlResolution? =
        withContext(dispatcher) {
            val driver = projectionPipeline.projectionDriver ?: return@withContext null
            var found: CanonicalUrlResolution? = null
            driver.executeQuery(
                identifier = null,
                sql =
                    "SELECT root_id, node_id, parent_id, name, type, doc_type_id, path " +
                        "FROM tree_nodes WHERE doc_id = '${docId.value.replace("'", "''")}' LIMIT 1",
                mapper = { cur: SqlCursor ->
                    if (cur.next().value) {
                        val rootId = cur.getString(0) ?: ""
                        val nodeId = cur.getString(1) ?: ""
                        val parentId = cur.getString(2)
                        val name = cur.getString(3) ?: ""
                        val type = cur.getString(4) ?: "DocRef"
                        val docTypeId = cur.getString(5) ?: DocTypeIds.MARKDOWN_LD
                        val path = cur.getString(6) ?: name
                        found =
                            CanonicalUrlResolution(
                                docId = docId,
                                nodeId = nodeId,
                                parentNodeId = parentId,
                                name = name,
                                type = type,
                                docTypeId = docTypeId.toDocTypeId(),
                                pathAlias = path,
                            )
                    }
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                },
                parameters = 0,
            )
            found
        }

    override suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? =
        withContext(dispatcher) {
            if (pathSegments.isEmpty()) return@withContext null
            val path = "/" + pathSegments.joinToString("/")
            val driver = projectionPipeline.projectionDriver ?: return@withContext null
            var found: PathAliasResolution? = null
            driver.executeQuery(
                identifier = null,
                sql =
                    "SELECT node_id, parent_id, name, type, doc_id, doc_type_id " +
                        "FROM tree_nodes WHERE path = '${path.replace("'", "''")}' LIMIT 1",
                mapper = { cur: SqlCursor ->
                    if (cur.next().value) {
                        val nodeId = cur.getString(0) ?: ""
                        val parentId = cur.getString(1)
                        val name = cur.getString(2) ?: ""
                        val type = cur.getString(3) ?: "DocRef"
                        val docId = cur.getString(4)
                        val docTypeId = cur.getString(5)
                        found =
                            PathAliasResolution(
                                nodeId = nodeId,
                                parentNodeId = parentId,
                                name = name,
                                type = type,
                                targetDocId = docId?.toDocId(),
                                docTypeId = docTypeId?.toDocTypeId(),
                            )
                    }
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                },
                parameters = 0,
            )
            found
        }

    override suspend fun resolvePathAlias(url: String): PathAliasResolution? =
        withContext(dispatcher) {
            val stripped = url.removePrefix("lava:")
            val segments = stripped.split("/").filter { it.isNotBlank() }
            resolvePathAlias(segments)
        }

    override fun observeIncomingBacklinkGroups(
        docId: DocId,
        entityIris: List<String>,
    ): Flow<List<BacklinkGroupState>> = flow {
        emit(getIncomingBacklinkGroups(docId, entityIris))
    }
        .flowOn(dispatcher)

    override fun observeOutgoingReferences(
        docId: DocId,
        content: String,
    ): Flow<List<OutgoingReferenceState>> = flow {
        emit(getOutgoingReferences(docId, content))
    }
        .flowOn(dispatcher)

    override fun observeSemanticAssertionGroups(
        docId: DocId,
        entityIris: List<String>,
    ): Flow<List<SemanticAssertionGroupState>> = flow {
        emit(getSemanticAssertionGroups(docId, entityIris))
    }
        .flowOn(dispatcher)

    override fun observeUnlinkedMentions(
        activeDocId: DocId,
        activeDocTitle: String,
        aliases: List<String>,
    ): Flow<List<UnlinkedMentionItemState>> = flow {
        emit(getUnlinkedMentions(activeDocId, activeDocTitle, aliases))
    }
        .flowOn(dispatcher)

    override suspend fun getIncomingBacklinkGroups(
        docId: DocId,
        entityIris: List<String>,
    ): List<BacklinkGroupState> =
        withContext(dispatcher) {
            val targetIris = (setOf(docId.value, "lava:doc:${docId.value}") + entityIris).toSet()
            val allBacklinkQuads = mutableListOf<Quad>()
            for (target in targetIris) {
                allBacklinkQuads.addAll(projectionPipeline.backlinks(target))
            }

            val items = allBacklinkQuads.map { quad ->
                val srcDocId = quad.graph.ifEmpty { quad.subject.removePrefix("lava:doc:") }
                BacklinkItemState(
                    sourceDocId = srcDocId.toDocId(),
                    sourceTitle = srcDocId,
                    predicate = quad.predicate,
                    snippet = "${quad.subject} ${quad.predicate} ${quad.obj}",
                    targetIri = quad.obj,
                )
            }

            items
                .groupBy { it.sourceDocId }
                .map { (srcId, backlinkItems) ->
                    BacklinkGroupState(
                        sourceDocId = srcId,
                        sourceTitle = srcId.value,
                        isExpanded = true,
                        items = backlinkItems,
                    )
                }
        }

    override suspend fun getOutgoingReferences(
        docId: DocId,
        content: String,
    ): List<OutgoingReferenceState> =
        withContext(dispatcher) {
            val results = mutableListOf<OutgoingReferenceState>()
            val seen = mutableSetOf<String>()

            val linkRegex = Regex("""\[(.*?)\]\((.*?)\)""")
            for (match in linkRegex.findAll(content)) {
                val label = match.groupValues[1]
                val target = match.groupValues[2]
                if (seen.add(target)) {
                    val kind =
                        when {
                            target.startsWith("http://") || target.startsWith("https://") ->
                                OutgoingReferenceKind.WEB_LINK
                            target.startsWith("lava:doc:") -> OutgoingReferenceKind.CANONICAL_URL
                            target.startsWith("lava:") -> OutgoingReferenceKind.ENTITY
                            else -> OutgoingReferenceKind.DOCUMENT
                        }
                    results.add(
                        OutgoingReferenceState(
                            target = target,
                            kind = kind,
                            label = label.ifEmpty { target },
                            line = 1,
                        ),
                    )
                }
            }

            val mdldLinkRegex = Regex("""\[(.*?)\]\s*\{[^}]*?\+([^\s}]+)""")
            for (match in mdldLinkRegex.findAll(content)) {
                val label = match.groupValues[1]
                val target = match.groupValues[2].trim()
                if (seen.add(target)) {
                    val kind =
                        when {
                            target.startsWith("http://") || target.startsWith("https://") ->
                                OutgoingReferenceKind.WEB_LINK
                            target.startsWith("lava:doc:") -> OutgoingReferenceKind.CANONICAL_URL
                            target.startsWith("lava:") -> OutgoingReferenceKind.ENTITY
                            else -> OutgoingReferenceKind.DOCUMENT
                        }
                    results.add(
                        OutgoingReferenceState(
                            target = target,
                            kind = kind,
                            label = label.ifEmpty { target },
                            line = 1,
                        ),
                    )
                }
            }
            results
        }

    override suspend fun getSemanticAssertionGroups(
        docId: DocId,
        entityIris: List<String>,
    ): List<SemanticAssertionGroupState> =
        withContext(dispatcher) {
            val quads = queryQuads(docId = docId)
            val items = quads.map { q ->
                SemanticAssertionItemState(
                    subject = q.subject,
                    predicate = q.predicate,
                    obj = q.obj,
                    graph = q.graph,
                    isSubject = true,
                    subjectLabel = q.subject,
                    objectLabel = q.obj,
                )
            }
            items
                .groupBy { it.predicate }
                .map { (pred, assertionItems) ->
                    SemanticAssertionGroupState(
                        predicate = pred,
                        predicateLabel = pred.substringAfterLast("/").substringAfterLast("#"),
                        assertions = assertionItems,
                    )
                }
        }

    override suspend fun getUnlinkedMentions(
        activeDocId: DocId,
        activeDocTitle: String,
        aliases: List<String>,
    ): List<UnlinkedMentionItemState> =
        withContext(dispatcher) {
            val candidates = (listOf(activeDocTitle) + aliases).filter { it.length >= 3 }
            if (candidates.isEmpty()) return@withContext emptyList()

            val results = mutableListOf<UnlinkedMentionItemState>()
            for (candidate in candidates) {
                val searchResults = search(candidate)
                for (res in searchResults) {
                    if (candidate == activeDocTitle && res.docId == activeDocId) continue
                    results.add(
                        UnlinkedMentionItemState(
                            sourceDocId = res.docId,
                            sourceTitle = res.title,
                            snippet = res.snippet,
                            matchedText = candidate,
                            line = 1,
                            charOffset = 0,
                        ),
                    )
                }
            }
            results
        }

    @JvmName("queryQuadsServiceStringMember")
    public suspend fun queryQuads(
        subject: String? = null,
        predicate: String? = null,
        objectIri: String? = null,
        graph: String? = null,
        docId: String? = null,
    ): List<Quad> = queryQuads(subject, predicate, objectIri, graph, docId?.toDocId())

    @JvmName("resolveFragmentServiceStringMember")
    public suspend fun resolveFragment(
        docId: String,
        fragment: String,
    ): FragmentResolution? = resolveFragment(docId.toDocId(), fragment)

    @JvmName("resolveCanonicalUrlServiceStringMember")
    public suspend fun resolveCanonicalUrl(
        docId: String,
    ): CanonicalUrlResolution? = resolveCanonicalUrl(docId.toDocId())

    @JvmName("observeIncomingBacklinkGroupsServiceStringMember")
    public fun observeIncomingBacklinkGroups(
        docId: String,
        entityIris: List<String> = emptyList(),
    ): Flow<List<BacklinkGroupState>> = observeIncomingBacklinkGroups(docId.toDocId(), entityIris)

    @JvmName("observeOutgoingReferencesServiceStringMember")
    public fun observeOutgoingReferences(
        docId: String,
        content: String,
    ): Flow<List<OutgoingReferenceState>> = observeOutgoingReferences(docId.toDocId(), content)

    @JvmName("observeSemanticAssertionGroupsServiceStringMember")
    public fun observeSemanticAssertionGroups(
        docId: String,
        entityIris: List<String> = emptyList(),
    ): Flow<List<SemanticAssertionGroupState>> =
        observeSemanticAssertionGroups(docId.toDocId(), entityIris)

    @JvmName("observeUnlinkedMentionsServiceStringMember")
    public fun observeUnlinkedMentions(
        activeDocId: String,
        activeDocTitle: String,
        aliases: List<String> = emptyList(),
    ): Flow<List<UnlinkedMentionItemState>> =
        observeUnlinkedMentions(activeDocId.toDocId(), activeDocTitle, aliases)

    @JvmName("getIncomingBacklinkGroupsServiceStringMember")
    public suspend fun getIncomingBacklinkGroups(
        docId: String,
        entityIris: List<String> = emptyList(),
    ): List<BacklinkGroupState> = getIncomingBacklinkGroups(docId.toDocId(), entityIris)

    @JvmName("getOutgoingReferencesServiceStringMember")
    public suspend fun getOutgoingReferences(
        docId: String,
        content: String,
    ): List<OutgoingReferenceState> = getOutgoingReferences(docId.toDocId(), content)

    @JvmName("getSemanticAssertionGroupsServiceStringMember")
    public suspend fun getSemanticAssertionGroups(
        docId: String,
        entityIris: List<String> = emptyList(),
    ): List<SemanticAssertionGroupState> = getSemanticAssertionGroups(docId.toDocId(), entityIris)

    @JvmName("getUnlinkedMentionsServiceStringMember")
    public suspend fun getUnlinkedMentions(
        activeDocId: String,
        activeDocTitle: String,
        aliases: List<String> = emptyList(),
    ): List<UnlinkedMentionItemState> =
        getUnlinkedMentions(activeDocId.toDocId(), activeDocTitle, aliases)
}
