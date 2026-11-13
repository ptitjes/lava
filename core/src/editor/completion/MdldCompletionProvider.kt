package io.github.ptitjes.lava.core.editor.completion

import io.github.ptitjes.lava.core.document.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.editor.model.MdLdCompletionCandidate
import io.github.ptitjes.lava.core.editor.model.MdLdCompletionKind
import io.github.ptitjes.lava.core.editor.model.MdLdCompletionSource
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import kotlinx.serialization.Serializable

/**
 * Context passed to [MdLdCompletionProvider] when querying `@` entity mentions or `{` attribute
 * tokens.
 */
public data class MdLdCompletionContext(
    public val rope: MdLdRichTextRope,
    public val kind: MdLdCompletionKind,
    public val tokenPrefix: String = "",
    public val query: String = "",
    public val maxResults: Int = 25,
)

/** Pluggable completion provider for Stage 3 MD-LD semantic authoring. */
public fun interface MdLdCompletionProvider {
    public fun complete(context: MdLdCompletionContext): List<MdLdCompletionCandidate>
}

/** Entity entry from the local workspace (`QuadStoreProjection` / `SearchRepository`). */
@Serializable
public data class LocalWorkspaceEntityItem(
    public val iri: String,
    public val label: String = iri,
    public val docId: String = "",
    public val classes: List<String> = emptyList(),
)

/** Ontology vocabulary term descriptor (`Class`, `Property`, or `Datatype`). */
@Serializable
public data class OntologyTermDescriptor(
    public val curie: String,
    public val fullIri: String,
    public val label: String,
    public val description: String,
    public val role: MdLdSemanticRole,
    public val isDatatype: Boolean = false,
)

/** Pluggable provider of external or built-in ontology vocabulary terms. */
public fun interface OntologyVocabularyProvider {
    public fun terms(): List<OntologyTermDescriptor>
}

/**
 * Built-in ontology vocabulary covering `rdf:`, `rdfs:`, `xsd:`, `schema:`, `skos:`, `foaf:`, and
 * `dcterms:`.
 */
public object BuiltInOntologyVocabularyProvider : OntologyVocabularyProvider {

    private val builtInTerms: List<OntologyTermDescriptor> =
        listOf(
            // Classes (SemanticRole.ClassAnnotation)
            OntologyTermDescriptor(
                "schema:Person",
                "http://schema.org/Person",
                "Person",
                "A person (alive, dead, undead, or fictional)",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Organization",
                "http://schema.org/Organization",
                "Organization",
                "An organization such as a school, NGO, corporation, or club",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Project",
                "http://schema.org/Project",
                "Project",
                "An enterprise (potentially individual) of collaborative effort",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:SoftwareSourceCode",
                "http://schema.org/SoftwareSourceCode",
                "SoftwareSourceCode",
                "Computer programming source code",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:SoftwareApplication",
                "http://schema.org/SoftwareApplication",
                "SoftwareApplication",
                "A software application",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Article",
                "http://schema.org/Article",
                "Article",
                "An article, such as a news article or technical report",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Thing",
                "http://schema.org/Thing",
                "Thing",
                "The most generic type of item",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "skos:Concept",
                "http://www.w3.org/2004/02/skos/core#Concept",
                "Concept",
                "An idea or notion; a unit of thought",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "foaf:Person",
                "http://xmlns.com/foaf/0.1/Person",
                "Person (FOAF)",
                "A person in Friend of a Friend",
                MdLdSemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "rdfs:Class",
                "http://www.w3.org/2000/01/rdf-schema#Class",
                "Class",
                "The class of classes",
                MdLdSemanticRole.ClassAnnotation,
            ),
            // Properties / Predicates (SemanticRole.Predicate)
            OntologyTermDescriptor(
                "schema:name",
                "http://schema.org/name",
                "name",
                "The name of the item",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:description",
                "http://schema.org/description",
                "description",
                "A description of the item",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:author",
                "http://schema.org/author",
                "author",
                "The author of this content",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:maintainer",
                "http://schema.org/maintainer",
                "maintainer",
                "A maintainer of a Dataset or Software",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:about",
                "http://schema.org/about",
                "about",
                "The subject matter of the content",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:memberOf",
                "http://schema.org/memberOf",
                "memberOf",
                "An Organization to which this Person or Organization belongs",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:url",
                "http://schema.org/url",
                "url",
                "URL of the item",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdfs:label",
                "http://www.w3.org/2000/01/rdf-schema#label",
                "label",
                "A human-readable name for the subject",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdfs:comment",
                "http://www.w3.org/2000/01/rdf-schema#comment",
                "comment",
                "A description of the subject resource",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdfs:seeAlso",
                "http://www.w3.org/2000/01/rdf-schema#seeAlso",
                "seeAlso",
                "Further information about the subject resource",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdf:type",
                "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                "type",
                "The subject is an instance of a class",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "skos:prefLabel",
                "http://www.w3.org/2004/02/skos/core#prefLabel",
                "prefLabel",
                "The preferred lexical label for a resource",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "skos:broader",
                "http://www.w3.org/2004/02/skos/core#broader",
                "broader",
                "Broader concept in hierarchy",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "foaf:knows",
                "http://xmlns.com/foaf/0.1/knows",
                "knows",
                "A person known by this person",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "dcterms:title",
                "http://purl.org/dc/terms/title",
                "title",
                "A name given to the resource",
                MdLdSemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "dcterms:created",
                "http://purl.org/dc/terms/created",
                "created",
                "Date of creation of the resource",
                MdLdSemanticRole.Predicate,
            ),
            // Datatypes
            OntologyTermDescriptor(
                "xsd:string",
                "http://www.w3.org/2001/XMLSchema#string",
                "string",
                "XML Schema string datatype",
                MdLdSemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:integer",
                "http://www.w3.org/2001/XMLSchema#integer",
                "integer",
                "XML Schema integer datatype",
                MdLdSemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:boolean",
                "http://www.w3.org/2001/XMLSchema#boolean",
                "boolean",
                "XML Schema boolean datatype",
                MdLdSemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:date",
                "http://www.w3.org/2001/XMLSchema#date",
                "date",
                "XML Schema date datatype",
                MdLdSemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:dateTime",
                "http://www.w3.org/2001/XMLSchema#dateTime",
                "dateTime",
                "XML Schema dateTime datatype",
                MdLdSemanticRole.Predicate,
                isDatatype = true,
            ),
        )

    override fun terms(): List<OntologyTermDescriptor> = builtInTerms
}

/**
 * 3-tier composite MD-LD completion provider merging:
 * 1. [MdLdCompletionSource.ActiveDocument]: subjects, soft objects, classes, predicates, and
 *    prefixes declared in the active [MdLdRichTextRope]
 * 2. [MdLdCompletionSource.LocalWorkspace]: entities from `QuadStoreProjection` /
 *    `SearchRepository`
 * 3. [MdLdCompletionSource.OntologyVocabulary]: built-in and custom [OntologyVocabularyProvider]
 *    terms
 *
 * Automatically compacts full IRIs to `prefix:localName` CURIEs whenever a matching prefix is
 * active.
 */
public class CompositeMdLdCompletionProvider(
    private val workspaceEntitiesProvider: () -> List<LocalWorkspaceEntityItem> = { emptyList() },
    private val vocabularyProviders: List<OntologyVocabularyProvider> =
        listOf(BuiltInOntologyVocabularyProvider),
) : MdLdCompletionProvider {

    public fun compactIriToCurie(fullOrCurieIri: String, prefixes: Map<String, String>): String {
        val trimmed = fullOrCurieIri.trim()
        for ((prefix, ns) in prefixes) {
            if (ns.isNotEmpty() && trimmed.startsWith(ns) && trimmed.length > ns.length) {
                val local = trimmed.substring(ns.length)
                if (!local.contains('/') && !local.contains('#')) {
                    return "$prefix:$local"
                }
            }
        }
        return trimmed
    }

    override fun complete(context: MdLdCompletionContext): List<MdLdCompletionCandidate> {
        val rope = context.rope
        val prefixes = QuadExtractor.collectActivePrefixes(rope)
        val q = context.query.trim().lowercase()
        val prefixSym = context.tokenPrefix

        val results = ArrayList<MdLdCompletionCandidate>()
        val seenCuries = HashSet<String>()

        fun addCandidate(cand: MdLdCompletionCandidate) {
            if (seenCuries.add("${cand.tokenPrefixKey()}:${cand.iriOrCurie}")) {
                results.add(cand)
            }
        }

        // Determine what role/category is requested by context.kind and context.tokenPrefix
        val wantEntities =
            context.kind == MdLdCompletionKind.EntityMention ||
                prefixSym == "=" ||
                prefixSym == "+" ||
                prefixSym == ""
        val wantClasses =
            context.kind == MdLdCompletionKind.AttributeToken &&
                (prefixSym == "." || prefixSym == "-." || prefixSym == "")
        val wantPredicates =
            context.kind == MdLdCompletionKind.AttributeToken &&
                (prefixSym == "" ||
                    prefixSym == "?" ||
                    prefixSym == "!" ||
                    prefixSym == "-" ||
                    prefixSym == "-?" ||
                    prefixSym == "-!")
        val wantDatatypes = context.kind == MdLdCompletionKind.AttributeToken && prefixSym == "^^"

        // Tier 1: Active Document rope entities, classes, and predicates
        var currentSubjectBase = "lava:doc:active"
        for (block in rope.blocks) {
            val blockLd = block.attributes.ld
            val blockText = rope.text(block.charRange).trim()
            if (blockLd != null) {
                if (blockLd.iri.isNotEmpty()) {
                    val expanded =
                        QuadExtractor.expandCurieOrIri(blockLd.iri, prefixes, currentSubjectBase)
                    currentSubjectBase = expanded.substringBefore('#')
                    if (wantEntities) {
                        val compacted = compactIriToCurie(expanded, prefixes)
                        val lbl = blockLd.label.ifEmpty { blockText.ifEmpty { compacted } }
                        val token =
                            if (context.kind == MdLdCompletionKind.AttributeToken) {
                                "${prefixSym.ifEmpty { "=" }}$compacted"
                            } else {
                                compacted
                            }
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = expanded,
                                label = lbl,
                                description = "In this document",
                                role = MdLdSemanticRole.Subject,
                                source = MdLdCompletionSource.ActiveDocument,
                                tokenToInsert = token,
                            ),
                        )
                    }
                }
                if (wantClasses) {
                    for (cls in blockLd.typeSpecs) {
                        val exp =
                            QuadExtractor.expandCurieOrIri(
                                cls.classIri,
                                prefixes,
                                currentSubjectBase,
                            )
                        val comp = compactIriToCurie(exp, prefixes)
                        val tok = "${prefixSym.ifEmpty { "." }}$comp"
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = comp,
                                fullIri = exp,
                                label = comp,
                                description = "Class in this document",
                                role = MdLdSemanticRole.ClassAnnotation,
                                source = MdLdCompletionSource.ActiveDocument,
                                tokenToInsert = tok,
                            ),
                        )
                    }
                }
                if (wantPredicates) {
                    for (pred in blockLd.predicates) {
                        val exp =
                            QuadExtractor.expandCurieOrIri(
                                pred.predicate,
                                prefixes,
                                currentSubjectBase,
                            )
                        val comp = compactIriToCurie(exp, prefixes)
                        val tok = "$prefixSym$comp"
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = comp,
                                fullIri = exp,
                                label = comp,
                                description = "Predicate in this document",
                                role = MdLdSemanticRole.Predicate,
                                source = MdLdCompletionSource.ActiveDocument,
                                tokenToInsert = tok,
                            ),
                        )
                    }
                }
            }

            if (!block.charRange.isEmpty()) {
                for (span in rope.spansIn(block.charRange)) {
                    val sem = span.payload as? MdLdSpan.Semantic ?: continue
                    val p = sem.payload
                    val carrier = rope.text(span.start..<span.end).trim()
                    if (p.iri.isNotEmpty() && wantEntities) {
                        val expanded =
                            QuadExtractor.expandCurieOrIri(p.iri, prefixes, currentSubjectBase)
                        val compacted = compactIriToCurie(expanded, prefixes)
                        val lbl = p.label.ifEmpty { carrier.ifEmpty { compacted } }
                        val token =
                            if (context.kind == MdLdCompletionKind.AttributeToken) {
                                "${prefixSym.ifEmpty { "+" }}$compacted"
                            } else {
                                compacted
                            }
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = expanded,
                                label = lbl,
                                description = "In this document",
                                role = p.semanticRole,
                                source = MdLdCompletionSource.ActiveDocument,
                                tokenToInsert = token,
                            ),
                        )
                    }
                    if (wantClasses) {
                        for (cls in p.typeSpecs) {
                            val exp =
                                QuadExtractor.expandCurieOrIri(
                                    cls.classIri,
                                    prefixes,
                                    currentSubjectBase,
                                )
                            val comp = compactIriToCurie(exp, prefixes)
                            addCandidate(
                                MdLdCompletionCandidate(
                                    iriOrCurie = comp,
                                    fullIri = exp,
                                    label = comp,
                                    description = "Class in this document",
                                    role = MdLdSemanticRole.ClassAnnotation,
                                    source = MdLdCompletionSource.ActiveDocument,
                                    tokenToInsert = "${prefixSym.ifEmpty { "." }}$comp",
                                ),
                            )
                        }
                    }
                    if (wantPredicates) {
                        for (pred in p.predicates) {
                            val exp =
                                QuadExtractor.expandCurieOrIri(
                                    pred.predicate,
                                    prefixes,
                                    currentSubjectBase,
                                )
                            val comp = compactIriToCurie(exp, prefixes)
                            addCandidate(
                                MdLdCompletionCandidate(
                                    iriOrCurie = comp,
                                    fullIri = exp,
                                    label = comp,
                                    description = "Predicate in this document",
                                    role = MdLdSemanticRole.Predicate,
                                    source = MdLdCompletionSource.ActiveDocument,
                                    tokenToInsert = "$prefixSym$comp",
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Tier 2: Local Workspace entities
        if (wantEntities) {
            for (wsItem in workspaceEntitiesProvider()) {
                val compacted = compactIriToCurie(wsItem.iri, prefixes)
                val token =
                    if (context.kind == MdLdCompletionKind.AttributeToken) {
                        "${prefixSym.ifEmpty { "+" }}$compacted"
                    } else {
                        compacted
                    }
                addCandidate(
                    MdLdCompletionCandidate(
                        iriOrCurie = compacted,
                        fullIri = wsItem.iri,
                        label = wsItem.label.ifEmpty { compacted },
                        description =
                            if (wsItem.docId.isNotEmpty()) "Workspace (${wsItem.docId})"
                            else "Workspace entity",
                        role = MdLdSemanticRole.Subject,
                        source = MdLdCompletionSource.LocalWorkspace,
                        tokenToInsert = token,
                    ),
                )
            }
        }

        // Tier 3: Built-in and external Ontology Vocabulary terms
        for (vocab in vocabularyProviders) {
            for (term in vocab.terms()) {
                val compacted = compactIriToCurie(term.fullIri, prefixes).ifEmpty { term.curie }
                when {
                    term.isDatatype && wantDatatypes -> {
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = term.fullIri,
                                label = term.label,
                                description = term.description,
                                role = MdLdSemanticRole.Predicate,
                                source = MdLdCompletionSource.OntologyVocabulary,
                                tokenToInsert = "^^$compacted",
                            ),
                        )
                    }
                    !term.isDatatype &&
                        term.role == MdLdSemanticRole.ClassAnnotation &&
                        wantClasses -> {
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = term.fullIri,
                                label = term.label,
                                description = term.description,
                                role = MdLdSemanticRole.ClassAnnotation,
                                source = MdLdCompletionSource.OntologyVocabulary,
                                tokenToInsert = "${prefixSym.ifEmpty { "." }}$compacted",
                            ),
                        )
                    }
                    !term.isDatatype &&
                        term.role == MdLdSemanticRole.Predicate &&
                        wantPredicates -> {
                        addCandidate(
                            MdLdCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = term.fullIri,
                                label = term.label,
                                description = term.description,
                                role = MdLdSemanticRole.Predicate,
                                source = MdLdCompletionSource.OntologyVocabulary,
                                tokenToInsert = "$prefixSym$compacted",
                            ),
                        )
                    }
                }
            }
        }

        val filtered =
            if (q.isEmpty()) {
                results
            } else {
                results.filter { cand ->
                    cand.iriOrCurie.lowercase().contains(q) ||
                        cand.fullIri.lowercase().contains(q) ||
                        cand.label.lowercase().contains(q) ||
                        cand.description.lowercase().contains(q)
                }
            }

        return filtered
            .sortedWith(
                compareBy<MdLdCompletionCandidate> { it.source.ordinal }
                    .thenByDescending {
                        q.isNotEmpty() &&
                            (it.label.lowercase().startsWith(q) ||
                                it.iriOrCurie.lowercase().startsWith(q) ||
                                it.iriOrCurie.substringAfter(':').lowercase().startsWith(q))
                    }
                    .thenBy { it.iriOrCurie },
            )
            .take(context.maxResults)
    }

    private fun MdLdCompletionCandidate.tokenPrefixKey(): String = tokenToInsert.take(2)
}
