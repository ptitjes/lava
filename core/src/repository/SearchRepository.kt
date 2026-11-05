package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.format.mdld.FragmentResolution
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.projection.CanonicalUrlResolution
import io.github.ptitjes.lava.core.projection.LavaSearchQueryService
import io.github.ptitjes.lava.core.projection.PathAliasResolution
import io.github.ptitjes.lava.core.projection.SearchQueryService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.time.Clock

public interface SearchRepository : AutoCloseable {
    override fun close() {}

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
    public fun registerDocumentMetadata(metadata: SearchDocumentMetadata) {}
    public fun unregisterDocumentMetadata(docId: String) {}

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
    public suspend fun flush()

    public fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String> = emptyList()): Flow<List<BacklinkGroupState>>
    public fun observeOutgoingReferences(docId: String, content: String): Flow<List<OutgoingReferenceState>>
    public fun observeSemanticAssertionGroups(docId: String, entityIris: List<String> = emptyList()): Flow<List<SemanticAssertionGroupState>>
    public fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String> = emptyList()): Flow<List<UnlinkedMentionItemState>>

    public suspend fun getIncomingBacklinkGroups(docId: String, entityIris: List<String> = emptyList()): List<BacklinkGroupState>
    public suspend fun getOutgoingReferences(docId: String, content: String): List<OutgoingReferenceState>
    public suspend fun getSemanticAssertionGroups(docId: String, entityIris: List<String> = emptyList()): List<SemanticAssertionGroupState>
    public suspend fun getUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String> = emptyList()): List<UnlinkedMentionItemState>

    public suspend fun convertUnlinkedMentionToLink(
        rootId: String,
        sourceDocId: String,
        offset: Int,
        length: Int,
        mentionText: String,
        targetDocId: String,
        docRepo: DocumentRepository? = null,
    ): Boolean

    public suspend fun convertUnlinkedMentionToEntity(
        rootId: String,
        sourceDocId: String,
        offset: Int,
        length: Int,
        mentionText: String,
        entityIri: String,
        predicate: String? = null,
        docRepo: DocumentRepository? = null,
    ): Boolean
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class LavaSearchRepository(
    public val searchQueryService: SearchQueryService,
    public val projectionPipeline: ProjectionPipeline,
    public val documentRepository: DocumentRepository,
    public val peerId: String = "peer-default",
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : SearchRepository {

    public constructor(
        projectionPipeline: ProjectionPipeline,
        treeRepository: TreeRepository,
        documentRepository: DocumentRepository,
        peerId: String = "peer-default",
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        searchQueryService = LavaSearchQueryService(projectionPipeline, peerId, dispatcher),
        projectionPipeline = projectionPipeline,
        documentRepository = documentRepository,
        peerId = peerId,
        dispatcher = dispatcher,
    )

    override fun close() {
        searchQueryService.close()
    }

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> =
        searchQueryService.observeSearch(query)

    override fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>> =
        searchQueryService.observeSearch(query, debounceMs)

    override fun observeSearch(queryFlow: Flow<String>, debounceMs: Long): Flow<List<SearchResultItemState>> =
        searchQueryService.observeSearch(queryFlow, debounceMs)

    override fun observeBacklinks(objectIri: String): Flow<List<BacklinkItemState>> =
        searchQueryService.observeBacklinks(objectIri)

    override fun observeBacklinks(objectIri: String, debounceMs: Long): Flow<List<BacklinkItemState>> =
        searchQueryService.observeBacklinks(objectIri, debounceMs)

    override fun observeBacklinks(objectIriFlow: Flow<String>, debounceMs: Long): Flow<List<BacklinkItemState>> =
        searchQueryService.observeBacklinks(objectIriFlow, debounceMs)

    override fun observeForwardConnections(subjectIri: String): Flow<List<ForwardConnectionState>> =
        searchQueryService.observeForwardConnections(subjectIri)

    override fun observeForwardConnections(subjectIri: String, debounceMs: Long): Flow<List<ForwardConnectionState>> =
        searchQueryService.observeForwardConnections(subjectIri, debounceMs)

    override fun observeForwardConnections(subjectIriFlow: Flow<String>, debounceMs: Long): Flow<List<ForwardConnectionState>> =
        searchQueryService.observeForwardConnections(subjectIriFlow, debounceMs)

    override fun observeForwardLinks(subjectIri: String): Flow<List<ForwardConnectionState>> =
        searchQueryService.observeForwardLinks(subjectIri)

    override fun observeForwardLinks(subjectIri: String, debounceMs: Long): Flow<List<ForwardConnectionState>> =
        searchQueryService.observeForwardLinks(subjectIri, debounceMs)

    override fun observeForwardLinks(subjectIriFlow: Flow<String>, debounceMs: Long): Flow<List<ForwardConnectionState>> =
        searchQueryService.observeForwardLinks(subjectIriFlow, debounceMs)

    override fun observeEntities(query: String): Flow<List<EntityItemState>> =
        searchQueryService.observeEntities(query)

    override fun observeEntities(query: String, debounceMs: Long): Flow<List<EntityItemState>> =
        searchQueryService.observeEntities(query, debounceMs)

    override fun observeEntities(queryFlow: Flow<String>, debounceMs: Long): Flow<List<EntityItemState>> =
        searchQueryService.observeEntities(queryFlow, debounceMs)

    override fun observeTypedRelationships(subjectIri: String): Flow<List<TypedRelationshipState>> =
        searchQueryService.observeTypedRelationships(subjectIri)

    override fun observeTypedRelationships(subjectIri: String, debounceMs: Long): Flow<List<TypedRelationshipState>> =
        searchQueryService.observeTypedRelationships(subjectIri, debounceMs)

    override fun observeTypedRelationships(subjectIriFlow: Flow<String>, debounceMs: Long): Flow<List<TypedRelationshipState>> =
        searchQueryService.observeTypedRelationships(subjectIriFlow, debounceMs)

    override suspend fun search(query: String): List<SearchResultItemState> =
        searchQueryService.search(query)

    override suspend fun searchComposite(query: String, now: Long): List<SearchResultItemState> =
        searchQueryService.searchComposite(query, now)

    override suspend fun getBacklinks(objectIri: String): List<BacklinkItemState> =
        searchQueryService.getBacklinks(objectIri)

    override suspend fun getForwardConnections(subjectIri: String): List<ForwardConnectionState> =
        searchQueryService.getForwardConnections(subjectIri)

    override suspend fun getTypedRelationships(subjectIri: String): List<TypedRelationshipState> =
        searchQueryService.getTypedRelationships(subjectIri)

    override suspend fun getEntities(query: String): List<EntityItemState> =
        searchQueryService.getEntities(query)

    override suspend fun queryQuads(
        subject: String?,
        predicate: String?,
        objectIri: String?,
        graph: String?,
        docId: String?,
    ): List<Quad> =
        searchQueryService.queryQuads(subject, predicate, objectIri, graph, docId)

    override suspend fun resolveFragment(docId: String, fragment: String): FragmentResolution? = withContext(dispatcher) {
        val text = documentRepository.readDocumentText(docId, "")
        if (text.isNotEmpty()) {
            val richText = io.github.ptitjes.lava.core.format.mdld.MDLDParser().parse(peerId, text)
            io.github.ptitjes.lava.core.format.mdld.FragmentResolver.resolve(richText, fragment)
        } else {
            searchQueryService.resolveFragment(docId, fragment)
        }
    }

    override suspend fun rebuildProjections(): Unit = withContext(dispatcher) {
        projectionPipeline.rebuildAll()
    }

    override suspend fun flush(): Unit = withContext(dispatcher) {
        projectionPipeline.flush()
    }

    override fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String>): Flow<List<BacklinkGroupState>> =
        searchQueryService.observeIncomingBacklinkGroups(docId, entityIris)

    override fun observeOutgoingReferences(docId: String, content: String): Flow<List<OutgoingReferenceState>> =
        searchQueryService.observeOutgoingReferences(docId, content)

    override fun observeSemanticAssertionGroups(docId: String, entityIris: List<String>): Flow<List<SemanticAssertionGroupState>> =
        searchQueryService.observeSemanticAssertionGroups(docId, entityIris)

    override fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>): Flow<List<UnlinkedMentionItemState>> =
        searchQueryService.observeUnlinkedMentions(activeDocId, activeDocTitle, aliases)

    override suspend fun getIncomingBacklinkGroups(docId: String, entityIris: List<String>): List<BacklinkGroupState> =
        searchQueryService.getIncomingBacklinkGroups(docId, entityIris)

    override suspend fun getOutgoingReferences(docId: String, content: String): List<OutgoingReferenceState> =
        searchQueryService.getOutgoingReferences(docId, content)

    override suspend fun getSemanticAssertionGroups(docId: String, entityIris: List<String>): List<SemanticAssertionGroupState> =
        searchQueryService.getSemanticAssertionGroups(docId, entityIris)

    override suspend fun getUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>): List<UnlinkedMentionItemState> =
        searchQueryService.getUnlinkedMentions(activeDocId, activeDocTitle, aliases)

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
}
