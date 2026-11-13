package io.github.ptitjes.lava.core.editor.navigation

import io.github.ptitjes.lava.core.document.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.editor.style.IntRangeAsPairSerializer
import io.github.ptitjes.lava.core.format.markdown.toc
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import kotlinx.serialization.Serializable

/** Resolved location of an entity or fragment inside an [MdLdRichTextRope]. */
@Serializable
public data class MdLdEntityLocation(
    public val iri: String,
    public val blockId: BlockId,
    public val spanId: SpanId? = null,
    @Serializable(with = IntRangeAsPairSerializer::class) public val charRange: IntRange,
)

/** Resolved navigation target for a semantic pill or link click. */
@Serializable
public sealed interface SemanticNavigationTarget {
    @Serializable
    public data class InDocumentEntity(
        public val location: MdLdEntityLocation,
    ) : SemanticNavigationTarget

    @Serializable
    public data class InDocumentHeading(
        public val blockId: BlockId,
        @Serializable(with = IntRangeAsPairSerializer::class) public val charRange: IntRange,
    ) : SemanticNavigationTarget

    @Serializable
    public data class CrossDocumentEntity(
        public val targetDocId: String,
        public val entityIri: String,
    ) : SemanticNavigationTarget

    @Serializable
    public data class ExternalUrl(
        public val url: String,
    ) : SemanticNavigationTarget
}

/**
 * Locate the first block or inline `MdLdSpan.Semantic` declaration matching [iriOrFragment] (by
 * full IRI, compacted CURIE, or `#fragment` suffix) in this [MdLdRichTextRope].
 */
public fun MdLdRichTextRope.resolveEntity(iriOrFragment: String): MdLdEntityLocation? {
    val cleanQuery = iriOrFragment.trim()
    if (cleanQuery.isEmpty()) return null
    val prefixes = QuadExtractor.collectActivePrefixes(this)
    var currentSubjectBase = "lava:doc:active"
    val expandedQuery = QuadExtractor.expandCurieOrIri(cleanQuery, prefixes, currentSubjectBase)
    val fragmentSuffix = if (cleanQuery.startsWith("#")) cleanQuery else "#$cleanQuery"

    fun matchesIri(rawDeclaredIri: String, base: String): Pair<Boolean, String> {
        if (rawDeclaredIri.isEmpty()) return false to ""
        val expanded = QuadExtractor.expandCurieOrIri(rawDeclaredIri, prefixes, base)
        val lastSegment = expanded.substringAfterLast('/')
        val lastHash = if ('#' in lastSegment) lastSegment.substringAfterLast('#') else lastSegment
        val matches =
            rawDeclaredIri == cleanQuery ||
                expanded == cleanQuery ||
                expanded == expandedQuery ||
                rawDeclaredIri == fragmentSuffix ||
                expanded.endsWith(fragmentSuffix) ||
                lastHash == cleanQuery
        return matches to expanded
    }

    for (block in blocks) {
        val blockLd = block.attributes.ld
        if (blockLd != null && blockLd.iri.isNotEmpty()) {
            val (matched, expanded) = matchesIri(blockLd.iri, currentSubjectBase)
            currentSubjectBase = expanded.substringBefore('#')
            if (matched) {
                return MdLdEntityLocation(
                    iri = expanded,
                    blockId = block.id,
                    spanId = null,
                    charRange = block.charRange,
                )
            }
        }

        if (!block.charRange.isEmpty()) {
            for (span in spansIn(block.charRange)) {
                val sem = span.payload as? MdLdSpan.Semantic ?: continue
                val rawIri = sem.payload.iri
                if (rawIri.isNotEmpty()) {
                    val (matched, expanded) = matchesIri(rawIri, currentSubjectBase)
                    if (matched) {
                        return MdLdEntityLocation(
                            iri = expanded,
                            blockId = block.id,
                            spanId = span.spanId,
                            charRange = span.start..<span.end,
                        )
                    }
                }
            }
        }
    }
    // Also check if any semantic span has a matching label slug
    for (span in spans) {
        val sem = span.payload as? MdLdSpan.Semantic ?: continue
        if (sem.payload.label.isNotEmpty()) {
            val labelSlug =
                sem.payload.label.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val queryClean = cleanQuery.removePrefix("#")
            if (labelSlug.isNotEmpty() && labelSlug == queryClean) {
                val block = blockAt(span.start.coerceIn(0, length))
                return MdLdEntityLocation(
                    iri = sem.payload.iri.ifEmpty { sem.payload.label },
                    blockId = block.id,
                    spanId = span.spanId,
                    charRange = span.start..<span.end,
                )
            }
        }
    }
    return null
}

/**
 * Routes semantic pill and link activations across:
 * 1. In-document entities (`rope.resolveEntity(iri)`) and heading `#slug` fragments
 * 2. Cross-document workspace entities (`findDocumentForEntityIri`)
 * 3. External URLs (`http://`, `https://`, `mailto:`)
 */
public class SemanticLinkRouter(
    private val findDocumentForEntityIri: (String) -> String? = { null },
) {

    public fun resolveTarget(
        rope: MdLdRichTextRope,
        targetIriOrUrl: String,
    ): SemanticNavigationTarget? {
        val trimmed = targetIriOrUrl.trim()
        if (trimmed.isEmpty()) return null

        // 1. Check in-document entity declaration first
        val inDocEntity = rope.resolveEntity(trimmed)
        if (inDocEntity != null) {
            return SemanticNavigationTarget.InDocumentEntity(inDocEntity)
        }

        // 2. Check in-document heading `#slug`
        if (trimmed.startsWith("#")) {
            val slug = trimmed.removePrefix("#")
            val tocEntry = rope.toc().firstOrNull { it.slug == slug }
            if (tocEntry != null) {
                return SemanticNavigationTarget.InDocumentHeading(
                    blockId = tocEntry.blockId,
                    charRange = tocEntry.charRange,
                )
            }
        }

        // 3. Check cross-document workspace entity in QuadStore
        val prefixes = QuadExtractor.collectActivePrefixes(rope)
        val expandedIri = QuadExtractor.expandCurieOrIri(trimmed, prefixes, "lava:doc:active")
        val targetDocId = findDocumentForEntityIri(expandedIri) ?: findDocumentForEntityIri(trimmed)
        if (targetDocId != null) {
            return SemanticNavigationTarget.CrossDocumentEntity(
                targetDocId = targetDocId,
                entityIri = expandedIri,
            )
        }

        // 4. External URL fallback
        return SemanticNavigationTarget.ExternalUrl(trimmed)
    }
}
