package io.github.ptitjes.lava.core.editor.style

import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.BlockRope
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.markdown.BlockWrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure

/** Custom [KSerializer] for [IntRange]. */
public object IntRangeAsPairSerializer : KSerializer<IntRange> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("kotlin.ranges.IntRange") {
            element<Int>("first")
            element<Int>("last")
        }

    override fun serialize(encoder: Encoder, value: IntRange) {
        encoder.encodeStructure(descriptor) {
            encodeIntElement(descriptor, 0, value.first)
            encodeIntElement(descriptor, 1, value.last)
        }
    }

    override fun deserialize(decoder: Decoder): IntRange =
        decoder.decodeStructure(descriptor) {
            var first = 0
            var last = -1
            while (true) {
                when (val idx = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> first = decodeIntElement(descriptor, 0)
                    1 -> last = decodeIntElement(descriptor, 1)
                    else -> error("Unexpected index: $idx")
                }
            }
            first..last
        }
}

/** Semantic role classification for Linked Data (`MD-LD`) annotations. */
@Serializable
public enum class SemanticRole {
    Subject,
    Predicate,
    ClassAnnotation,
}

/**
 * Inline formatting run within a single block's local character coordinates
 * (`0..blockText.length`).
 */
@Serializable
public data class InlineStyleRun(
    @Serializable(with = IntRangeAsPairSerializer::class) public val localRange: IntRange,
    @Serializable(with = IntRangeAsPairSerializer::class)
    public val docRange: IntRange = localRange,
    public val spanId: SpanId? = null,
    public val bold: Boolean = false,
    public val italic: Boolean = false,
    public val underline: Boolean = false,
    public val strikethrough: Boolean = false,
    public val inlineCode: Boolean = false,
    public val linkUrl: String? = null,
    public val linkTitle: String = "",
    public val semanticRole: SemanticRole? = null,
)

/**
 * Zero-offset Semantic Pill canvas decoration for a single `MdldSpan.Semantic` span within a block.
 */
@Serializable
public data class SemanticPillDecoration(
    public val spanId: SpanId,
    @Serializable(with = IntRangeAsPairSerializer::class) public val localRange: IntRange,
    @Serializable(with = IntRangeAsPairSerializer::class) public val docRange: IntRange,
    public val role: SemanticRole,
    public val payload: MDLDPayload,
)

/**
 * Block-local styled runs, syntax tokens, semantic pill decorations, and wrapper chrome produced by
 * a [BlockStyleProvider] for a single visible block.
 */
@Serializable
public data class BlockStyledRuns(
    public val blockKind: MdBlockKind = MdBlockKind.Paragraph,
    public val wrapperProjection: BlockWrapperProjection? = null,
    public val orderedItemNumber: Int? = null,
    public val inlineRuns: List<InlineStyleRun> = emptyList(),
    public val syntaxTokens: List<io.github.ptitjes.lava.core.editor.syntax.SyntaxTokenRange> =
        emptyList(),
    public val semanticPills: List<SemanticPillDecoration> = emptyList(),
    public val blockLdPayload: MDLDPayload? = null,
    public val blockPrefixDeclaration: Pair<String, String>? = null,
) {
    public companion object {
        public val EMPTY: BlockStyledRuns = BlockStyledRuns()
    }
}

/**
 * Pluggable block styling strategy bridging `TextRope` (`Stage 1`) and `RichTextRope` (`Stages 2 &
 * 3`) in the shared virtualized block layout pipeline.
 */
public fun interface BlockStyleProvider<in R : BlockRope<*>, in B : BlockRange<*>> {
    public fun provideStyledRuns(rope: R, block: B): BlockStyledRuns
}

/** Default [BlockStyleProvider] for plain-text documents (`Stage 1`), producing unstyled runs. */
public object PlainTextStyleProvider : BlockStyleProvider<TextRope, BlockRange<Unit>> {
    override fun provideStyledRuns(rope: TextRope, block: BlockRange<Unit>): BlockStyledRuns =
        BlockStyledRuns.EMPTY
}
