package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.editor.navigation.resolveEntity
import io.github.ptitjes.lava.core.format.markdown.toc
import io.github.ptitjes.lava.core.format.markdown.tocWith
import kotlinx.serialization.Serializable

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
 *
 * This ensures deep links navigate directly to the intended context.
 */
public object FragmentResolver {

    /**
     * Resolve a fragment identifier (`#slug`, semantic entity IRI/CURIE, or `SpanId`) directly
     * against a Stage 3 [MdldRichTextRope] without scanning raw text lines.
     */
    public fun resolve(
        rope: MdldRichTextRope,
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
            rope
                .tocWith { it.markdown }
                .firstOrNull {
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
     * Resolve a heading fragment identifier directly against a Stage 2
     * [RichTextRope]`<BlockAttributes, *>`.
     */
    public fun resolveHeading(
        rope: RichTextRope<BlockAttributes, *>,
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

    /**
     * Resolve a fragment identifier within a [RichText] document.
     *
     * @param richText the rich-text document to search
     * @param fragment the fragment identifier to resolve (without the leading `#`)
     * @return the resolution result, or null if the fragment is not found
     */
    public fun resolve(richText: RichText<*, MDLDPayload>, fragment: String): FragmentResolution? {
        val cleanFragment = fragment.removePrefix("#")

        // Priority 1: Linked Data entity IRIs/anchors
        val entityMatch = resolveByEntityIRI(richText, cleanFragment)
        if (entityMatch != null) return entityMatch

        // Priority 2: CommonMark heading slugs
        val headingMatch = resolveByHeadingSlug(richText, cleanFragment)
        if (headingMatch != null) return headingMatch

        // Priority 3: CRDT span identifiers / Fugue sequence anchors
        val spanMatch = resolveBySpanId(richText, cleanFragment)
        if (spanMatch != null) return spanMatch

        return null
    }

    /**
     * Resolve against Linked Data entity IRIs.
     *
     * Checks if the fragment matches the IRI of any entity annotation. Also supports matching
     * against the full IRI path (last path segment), or `#=IRI` / `#=entity-id` formats.
     */
    private fun resolveByEntityIRI(
        richText: RichText<*, MDLDPayload>,
        fragment: String,
    ): FragmentResolution? {
        val normalized = fragment.removePrefix("=")

        for (span in richText.currentRope.spans) {
            val payload = span.payload
            val unicodePos = span.start

            // Match against full IRI
            if (payload.iri.isNotEmpty()) {
                if (payload.iri == fragment || payload.iri == normalized) {
                    return FragmentResolution(
                        type = FragmentType.ENTITY_IRI,
                        spanId = span.spanId.value,
                        unicodePosition = unicodePos,
                        label = payload.label.ifEmpty { payload.iri },
                    )
                }

                // Match against last path segment of IRI (e.g., "Concept" from
                // "http://example.org/Concept")
                val lastSegment = payload.iri.substringAfterLast('/')
                val lastHash =
                    if ('#' in lastSegment) lastSegment.substringAfterLast('#') else lastSegment
                if (lastHash == fragment || lastHash == normalized) {
                    return FragmentResolution(
                        type = FragmentType.ENTITY_IRI,
                        spanId = span.spanId.value,
                        unicodePosition = unicodePos,
                        label = payload.label.ifEmpty { payload.iri },
                    )
                }
            }

            // Match against label
            if (
                payload.label.isNotEmpty() &&
                    (slugify(payload.label) == fragment || slugify(payload.label) == normalized)
            ) {
                return FragmentResolution(
                    type = FragmentType.ENTITY_IRI,
                    spanId = span.spanId.value,
                    unicodePosition = unicodePos,
                    label = payload.label,
                )
            }
        }
        return null
    }

    /**
     * Resolve against CommonMark heading slugs with duplicate disambiguation.
     *
     * Scans the text content for heading patterns (`# Heading`, `## Heading`, etc.) and matches the
     * slugified heading text against the fragment. Duplicate heading titles are disambiguated
     * deterministically with numerical suffixes (`-1`, `-2`, etc.).
     */
    private fun resolveByHeadingSlug(
        richText: RichText<*, MDLDPayload>,
        fragment: String,
    ): FragmentResolution? {
        val text = richText.text()
        val lines = text.split('\n')
        var charOffset = 0
        val slugCounts = mutableMapOf<String, Int>()

        for (line in lines) {
            // Match CommonMark ATX headings: ^#{1,6}\s+(.+)$
            val headingMatch = Regex("^(#{1,6})\\s+(.+?)\\s*$").find(line)
            if (headingMatch != null) {
                val headingText = headingMatch.groupValues[2]
                val baseSlug = slugify(headingText)
                val count = slugCounts[baseSlug] ?: 0
                slugCounts[baseSlug] = count + 1

                val disambiguatedSlug = if (count == 0) baseSlug else "$baseSlug-$count"

                if (fragment == disambiguatedSlug || (count == 0 && fragment == baseSlug)) {
                    return FragmentResolution(
                        type = FragmentType.HEADING_SLUG,
                        spanId = null,
                        unicodePosition = charOffset,
                        label = headingText,
                    )
                }
            }
            charOffset += line.length + 1 // +1 for the newline
        }
        return null
    }

    /**
     * Resolve against CRDT span identifiers or Fugue sequence anchors.
     *
     * Checks if the fragment matches any span ID in the document's anchor sequence or sequence
     * anchor format (`#a:peerId-seq` / `a:peerId-seq`).
     */
    private fun resolveBySpanId(
        richText: RichText<*, MDLDPayload>,
        fragment: String,
    ): FragmentResolution? {
        val normalized = fragment.removePrefix("a:").removePrefix("span:")

        for (span in richText.currentRope.spans) {
            if (
                span.spanId.value == fragment ||
                    span.spanId.value == normalized ||
                    span.spanId.value == "a:$fragment"
            ) {
                val payload = span.payload
                return FragmentResolution(
                    type = FragmentType.SPAN_ID,
                    spanId = span.spanId.value,
                    unicodePosition = span.start,
                    label = payload.label.ifEmpty { span.spanId.value },
                )
            }
        }
        return null
    }

    /**
     * Convert a heading text or label to a URL-friendly slug.
     *
     * Lowercases the text, replaces non-alphanumeric characters with hyphens, and collapses
     * consecutive hyphens.
     */
    private fun slugify(text: String): String {
        return text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }
}
