package io.github.ptitjes.lava.core.editor.completion

import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.editor.model.MdldCompletionCandidate
import io.github.ptitjes.lava.core.editor.model.MdldCompletionKind
import io.github.ptitjes.lava.core.editor.model.MdldCompletionSource
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import kotlinx.serialization.Serializable

/**
 * Context passed to [MdldCompletionProvider] when querying `@` entity mentions or `{` attribute
 * tokens.
 */
public data class MdldCompletionContext(
    public val rope: MdldRichTextRope,
    public val kind: MdldCompletionKind,
    public val tokenPrefix: String = "",
    public val query: String = "",
    public val maxResults: Int = 25,
)

/** Pluggable completion provider for Stage 3 MD-LD semantic authoring. */
public fun interface MdldCompletionProvider {
    public fun complete(context: MdldCompletionContext): List<MdldCompletionCandidate>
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
    public val role: SemanticRole,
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
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Organization",
                "http://schema.org/Organization",
                "Organization",
                "An organization such as a school, NGO, corporation, or club",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Project",
                "http://schema.org/Project",
                "Project",
                "An enterprise (potentially individual) of collaborative effort",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:SoftwareSourceCode",
                "http://schema.org/SoftwareSourceCode",
                "SoftwareSourceCode",
                "Computer programming source code",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:SoftwareApplication",
                "http://schema.org/SoftwareApplication",
                "SoftwareApplication",
                "A software application",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Article",
                "http://schema.org/Article",
                "Article",
                "An article, such as a news article or technical report",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "schema:Thing",
                "http://schema.org/Thing",
                "Thing",
                "The most generic type of item",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "skos:Concept",
                "http://www.w3.org/2004/02/skos/core#Concept",
                "Concept",
                "An idea or notion; a unit of thought",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "foaf:Person",
                "http://xmlns.com/foaf/0.1/Person",
                "Person (FOAF)",
                "A person in Friend of a Friend",
                SemanticRole.ClassAnnotation,
            ),
            OntologyTermDescriptor(
                "rdfs:Class",
                "http://www.w3.org/2000/01/rdf-schema#Class",
                "Class",
                "The class of classes",
                SemanticRole.ClassAnnotation,
            ),
            // Properties / Predicates (SemanticRole.Predicate)
            OntologyTermDescriptor(
                "schema:name",
                "http://schema.org/name",
                "name",
                "The name of the item",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:description",
                "http://schema.org/description",
                "description",
                "A description of the item",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:author",
                "http://schema.org/author",
                "author",
                "The author of this content",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:maintainer",
                "http://schema.org/maintainer",
                "maintainer",
                "A maintainer of a Dataset or Software",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:about",
                "http://schema.org/about",
                "about",
                "The subject matter of the content",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:memberOf",
                "http://schema.org/memberOf",
                "memberOf",
                "An Organization to which this Person or Organization belongs",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "schema:url",
                "http://schema.org/url",
                "url",
                "URL of the item",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdfs:label",
                "http://www.w3.org/2000/01/rdf-schema#label",
                "label",
                "A human-readable name for the subject",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdfs:comment",
                "http://www.w3.org/2000/01/rdf-schema#comment",
                "comment",
                "A description of the subject resource",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdfs:seeAlso",
                "http://www.w3.org/2000/01/rdf-schema#seeAlso",
                "seeAlso",
                "Further information about the subject resource",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "rdf:type",
                "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                "type",
                "The subject is an instance of a class",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "skos:prefLabel",
                "http://www.w3.org/2004/02/skos/core#prefLabel",
                "prefLabel",
                "The preferred lexical label for a resource",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "skos:broader",
                "http://www.w3.org/2004/02/skos/core#broader",
                "broader",
                "Broader concept in hierarchy",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "foaf:knows",
                "http://xmlns.com/foaf/0.1/knows",
                "knows",
                "A person known by this person",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "dcterms:title",
                "http://purl.org/dc/terms/title",
                "title",
                "A name given to the resource",
                SemanticRole.Predicate,
            ),
            OntologyTermDescriptor(
                "dcterms:created",
                "http://purl.org/dc/terms/created",
                "created",
                "Date of creation of the resource",
                SemanticRole.Predicate,
            ),
            // Datatypes
            OntologyTermDescriptor(
                "xsd:string",
                "http://www.w3.org/2001/XMLSchema#string",
                "string",
                "XML Schema string datatype",
                SemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:integer",
                "http://www.w3.org/2001/XMLSchema#integer",
                "integer",
                "XML Schema integer datatype",
                SemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:boolean",
                "http://www.w3.org/2001/XMLSchema#boolean",
                "boolean",
                "XML Schema boolean datatype",
                SemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:date",
                "http://www.w3.org/2001/XMLSchema#date",
                "date",
                "XML Schema date datatype",
                SemanticRole.Predicate,
                isDatatype = true,
            ),
            OntologyTermDescriptor(
                "xsd:dateTime",
                "http://www.w3.org/2001/XMLSchema#dateTime",
                "dateTime",
                "XML Schema dateTime datatype",
                SemanticRole.Predicate,
                isDatatype = true,
            ),
        )

    override fun terms(): List<OntologyTermDescriptor> = builtInTerms
}

/**
 * 3-tier composite MD-LD completion provider merging:
 * 1. [MdldCompletionSource.ActiveDocument]: subjects, soft objects, classes, predicates, and
 *    prefixes declared in the active [MdldRichTextRope]
 * 2. [MdldCompletionSource.LocalWorkspace]: entities from `QuadStoreProjection` /
 *    `SearchRepository`
 * 3. [MdldCompletionSource.OntologyVocabulary]: built-in and custom [OntologyVocabularyProvider]
 *    terms
 *
 * Automatically compacts full IRIs to `prefix:localName` CURIEs whenever a matching prefix is
 * active.
 */
public class CompositeMdldCompletionProvider(
    private val workspaceEntitiesProvider: () -> List<LocalWorkspaceEntityItem> = { emptyList() },
    private val vocabularyProviders: List<OntologyVocabularyProvider> =
        listOf(BuiltInOntologyVocabularyProvider),
) : MdldCompletionProvider {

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

    override fun complete(context: MdldCompletionContext): List<MdldCompletionCandidate> {
        val rope = context.rope
        val prefixes = QuadExtractor.collectActivePrefixes(rope)
        val q = context.query.trim().lowercase()
        val prefixSym = context.tokenPrefix

        val results = ArrayList<MdldCompletionCandidate>()
        val seenCuries = HashSet<String>()

        fun addCandidate(cand: MdldCompletionCandidate) {
            if (seenCuries.add("${cand.tokenPrefixKey()}:${cand.iriOrCurie}")) {
                results.add(cand)
            }
        }

        // Determine what role/category is requested by context.kind and context.tokenPrefix
        val wantEntities =
            context.kind == MdldCompletionKind.EntityMention ||
                prefixSym == "=" ||
                prefixSym == "+" ||
                prefixSym == ""
        val wantClasses =
            context.kind == MdldCompletionKind.AttributeToken &&
                (prefixSym == "." || prefixSym == "-." || prefixSym == "")
        val wantPredicates =
            context.kind == MdldCompletionKind.AttributeToken &&
                (prefixSym == "" ||
                    prefixSym == "?" ||
                    prefixSym == "!" ||
                    prefixSym == "-" ||
                    prefixSym == "-?" ||
                    prefixSym == "-!")
        val wantDatatypes = context.kind == MdldCompletionKind.AttributeToken && prefixSym == "^^"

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
                            if (context.kind == MdldCompletionKind.AttributeToken) {
                                "${prefixSym.ifEmpty { "=" }}$compacted"
                            } else {
                                compacted
                            }
                        addCandidate(
                            MdldCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = expanded,
                                label = lbl,
                                description = "In this document",
                                role = SemanticRole.Subject,
                                source = MdldCompletionSource.ActiveDocument,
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
                            MdldCompletionCandidate(
                                iriOrCurie = comp,
                                fullIri = exp,
                                label = comp,
                                description = "Class in this document",
                                role = SemanticRole.ClassAnnotation,
                                source = MdldCompletionSource.ActiveDocument,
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
                            MdldCompletionCandidate(
                                iriOrCurie = comp,
                                fullIri = exp,
                                label = comp,
                                description = "Predicate in this document",
                                role = SemanticRole.Predicate,
                                source = MdldCompletionSource.ActiveDocument,
                                tokenToInsert = tok,
                            ),
                        )
                    }
                }
            }

            if (!block.charRange.isEmpty()) {
                for (span in rope.spansIn(block.charRange)) {
                    val sem = span.payload as? MdldSpan.Semantic ?: continue
                    val p = sem.payload
                    val carrier = rope.text(span.start..<span.end).trim()
                    if (p.iri.isNotEmpty() && wantEntities) {
                        val expanded =
                            QuadExtractor.expandCurieOrIri(p.iri, prefixes, currentSubjectBase)
                        val compacted = compactIriToCurie(expanded, prefixes)
                        val lbl = p.label.ifEmpty { carrier.ifEmpty { compacted } }
                        val token =
                            if (context.kind == MdldCompletionKind.AttributeToken) {
                                "${prefixSym.ifEmpty { "+" }}$compacted"
                            } else {
                                compacted
                            }
                        addCandidate(
                            MdldCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = expanded,
                                label = lbl,
                                description = "In this document",
                                role = p.semanticRole,
                                source = MdldCompletionSource.ActiveDocument,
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
                                MdldCompletionCandidate(
                                    iriOrCurie = comp,
                                    fullIri = exp,
                                    label = comp,
                                    description = "Class in this document",
                                    role = SemanticRole.ClassAnnotation,
                                    source = MdldCompletionSource.ActiveDocument,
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
                                MdldCompletionCandidate(
                                    iriOrCurie = comp,
                                    fullIri = exp,
                                    label = comp,
                                    description = "Predicate in this document",
                                    role = SemanticRole.Predicate,
                                    source = MdldCompletionSource.ActiveDocument,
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
                    if (context.kind == MdldCompletionKind.AttributeToken) {
                        "${prefixSym.ifEmpty { "+" }}$compacted"
                    } else {
                        compacted
                    }
                addCandidate(
                    MdldCompletionCandidate(
                        iriOrCurie = compacted,
                        fullIri = wsItem.iri,
                        label = wsItem.label.ifEmpty { compacted },
                        description =
                            if (wsItem.docId.isNotEmpty()) "Workspace (${wsItem.docId})"
                            else "Workspace entity",
                        role = SemanticRole.Subject,
                        source = MdldCompletionSource.LocalWorkspace,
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
                            MdldCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = term.fullIri,
                                label = term.label,
                                description = term.description,
                                role = SemanticRole.Predicate,
                                source = MdldCompletionSource.OntologyVocabulary,
                                tokenToInsert = "^^$compacted",
                            ),
                        )
                    }
                    !term.isDatatype &&
                        term.role == SemanticRole.ClassAnnotation &&
                        wantClasses -> {
                        addCandidate(
                            MdldCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = term.fullIri,
                                label = term.label,
                                description = term.description,
                                role = SemanticRole.ClassAnnotation,
                                source = MdldCompletionSource.OntologyVocabulary,
                                tokenToInsert = "${prefixSym.ifEmpty { "." }}$compacted",
                            ),
                        )
                    }
                    !term.isDatatype && term.role == SemanticRole.Predicate && wantPredicates -> {
                        addCandidate(
                            MdldCompletionCandidate(
                                iriOrCurie = compacted,
                                fullIri = term.fullIri,
                                label = term.label,
                                description = term.description,
                                role = SemanticRole.Predicate,
                                source = MdldCompletionSource.OntologyVocabulary,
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
                compareBy<MdldCompletionCandidate> { it.source.ordinal }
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

    private fun MdldCompletionCandidate.tokenPrefixKey(): String = tokenToInsert.take(2)
}
