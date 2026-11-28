package io.github.ptitjes.lava.core.editor.navigation

import io.github.ptitjes.lava.core.format.markdown.toc
import io.github.ptitjes.lava.core.format.mdld.MdLdEntityLocation
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.format.mdld.resolveEntity
import io.github.ptitjes.lava.core.foundation.IntRangeAsPairSerializer
import io.github.ptitjes.lava.core.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import kotlinx.serialization.Serializable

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
