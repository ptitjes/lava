package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.format.markdown.toc
import io.github.ptitjes.lava.core.foundation.IntRangeAsPairSerializer
import io.github.ptitjes.lava.core.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.text.RichTextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import kotlinx.serialization.Serializable

/** Resolved location of an entity or fragment inside an [MdLdRichTextRope]. */
@Serializable
public data class MdLdEntityLocation(
    public val iri: String,
    public val blockId: BlockId,
    public val spanId: SpanId? = null,
    @Serializable(with = IntRangeAsPairSerializer::class) public val charRange: IntRange,
)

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
 * The result of resolving a fragment identifier within a document.
 *
 * @param type the type of fragment match (IRI, heading, or span)
 * @param spanId the anchor span ID if matched against an entity annotation
 * @param unicodePosition the Unicode character position where the fragment target begins
 * @param label the human-readable label for the fragment target
 */
@Serializable
public data class FragmentResolution(
    val type: FragmentType,
    val spanId: String?,
    val unicodePosition: Int,
    val label: String,
)

/** Type of fragment resolution match. */
@Serializable
public enum class FragmentType {
    /** Matched against a Linked Data entity IRI or anchor. */
    ENTITY_IRI,
    /** Matched against a CommonMark heading slug. */
    HEADING_SLUG,
    /** Matched against a CRDT span identifier. */
    SPAN_ID,
}

/**
 * Resolves fragment identifiers within a document deterministically.
 *
 * Fragment URLs (`<docId>#<fragment>`) resolve in strict priority order:
 * 1. **Linked Data entity IRIs/anchors**: If the fragment matches an entity IRI or span ID from an
 *    MD-LD annotation, resolve to that entity's position.
 * 2. **CommonMark heading slugs**: If the fragment matches a heading slug (e.g., `#introduction`),
 *    resolve to the heading's position.
 * 3. **CRDT span identifiers**: If the fragment matches a CRDT span anchor ID, resolve to that
 *    span's position.
 */
public object FragmentResolver {

    /**
     * Resolve a fragment identifier (`#slug`, semantic entity IRI/CURIE, or `SpanId`) directly
     * against a Stage 3 [MdLdRichTextRope] without scanning raw text lines.
     */
    public fun resolve(
        rope: MdLdRichTextRope,
        fragment: String,
    ): FragmentResolution? {
        val clean = fragment.removePrefix("#").trim()
        if (clean.isEmpty()) return null

        // 1. Check semantic entity IRIs first
        val entityLoc = rope.resolveEntity(clean) ?: rope.resolveEntity("#$clean")
        if (entityLoc != null) {
            return FragmentResolution(
                type = FragmentType.ENTITY_IRI,
                spanId = entityLoc.spanId?.value,
                unicodePosition = entityLoc.charRange.first,
                label = rope.text(entityLoc.charRange),
            )
        }

        // 2. Check heading slugs via MarkdownToc
        val tocEntry =
            rope.toc().firstOrNull {
                it.slug.equals(clean, ignoreCase = true) ||
                    it.title.equals(clean, ignoreCase = true)
            }
        if (tocEntry != null) {
            return FragmentResolution(
                type = FragmentType.HEADING_SLUG,
                spanId = null,
                unicodePosition = tocEntry.charRange.first,
                label = tocEntry.title,
            )
        }

        // 2b. Check CommonMark ATX headings in text lines if blocks were not partitioned into
        // Heading kinds
        val lines = rope.text().split('\n')
        var charOffset = 0
        val slugCounts = mutableMapOf<String, Int>()
        for (line in lines) {
            val headingMatch = Regex("^(#{1,6})\\s+(.+?)\\s*$").find(line)
            if (headingMatch != null) {
                val headingText = headingMatch.groupValues[2]
                val baseSlug = slugify(headingText)
                val count = slugCounts[baseSlug] ?: 0
                slugCounts[baseSlug] = count + 1
                val disambiguatedSlug = if (count == 0) baseSlug else "$baseSlug-$count"
                if (
                    disambiguatedSlug.equals(clean, ignoreCase = true) ||
                        baseSlug.equals(clean, ignoreCase = true) ||
                        headingText.equals(clean, ignoreCase = true)
                ) {
                    return FragmentResolution(
                        type = FragmentType.HEADING_SLUG,
                        spanId = null,
                        unicodePosition = charOffset,
                        label = headingText,
                    )
                }
            }
            charOffset += line.length + 1
        }

        // 3. Check CRDT spanId
        val bySpanId = rope.spans.firstOrNull { it.spanId.value == clean }
        if (bySpanId != null) {
            return FragmentResolution(
                type = FragmentType.SPAN_ID,
                spanId = bySpanId.spanId.value,
                unicodePosition = bySpanId.start,
                label = rope.text(bySpanId.start..<bySpanId.end),
            )
        }

        return null
    }

    /**
     * Resolve a heading fragment identifier directly against any [RichTextRope] whose blocks
     * implement [MarkdownBlock].
     */
    public fun <B : MarkdownBlock<*>> resolveHeading(
        rope: RichTextRope<B, *>,
        fragment: String,
    ): FragmentResolution? {
        val clean = fragment.removePrefix("#").trim()
        if (clean.isEmpty()) return null
        val tocEntry =
            rope.toc().firstOrNull {
                it.slug.equals(clean, ignoreCase = true) ||
                    it.title.equals(clean, ignoreCase = true)
            } ?: return null
        return FragmentResolution(
            type = FragmentType.HEADING_SLUG,
            spanId = null,
            unicodePosition = tocEntry.charRange.first,
            label = tocEntry.title,
        )
    }

    private fun slugify(text: String): String {
        return text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }
}
