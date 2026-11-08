package io.github.ptitjes.lava.core.editor.coords

import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.editor.model.EditorBlock
import io.github.ptitjes.lava.core.editor.model.EditorSpan
import io.github.ptitjes.lava.core.editor.model.SpanStyleType

/** Coordinate pointing to a specific character offset within a specific block. */
public data class BlockCoordinate(
    val blockId: String,
    val offsetInBlock: Int,
)

/** Caret placement bias when resolving positions at span boundaries. */
public enum class CaretBias {
    /** Place caret before boundary or inside backward span */
    Backward,
    /** Place caret after boundary or outside non-expanding span */
    Forward,
}

/** Result of resolving an insertion target at a given coordinate. */
public data class InsertionTarget(
    val unicodeIndex: Int,
    val entityIndex: Int,
    val blockCoordinate: BlockCoordinate,
    val inheritedStyles: List<SpanStyleType>,
    val nonExpandingSpansAtBoundary: List<EditorSpan>,
)

/**
 * Dual-Coordinate Caret Translator and Peritext Boundary Expansion engine.
 *
 * Provides bidirectional translation between visible Unicode Caret Indices and internal CRDT Entity
 * Indices, mapping document and block coordinates, and strictly enforcing Peritext boundary
 * expansion rules:
 * - Formatting styles (Bold, Italic, Code, etc. with ExpandBehavior.Both/After) inherit across
 *   contiguous typing boundaries.
 * - Linked Data semantic annotations (Subject, Predicate, Class with ExpandBehavior.None) strictly
 *   prevent style expansion outside anchor boundaries.
 */
public class DualCoordinateTranslator(
    private var blocks: List<EditorBlock> = emptyList(),
    private var globalSpans: List<EditorSpan> = emptyList(),
) {

    public fun updateBlocks(
        newBlocks: List<EditorBlock>,
        newGlobalSpans: List<EditorSpan> = emptyList(),
    ) {
        blocks = newBlocks
        globalSpans = newGlobalSpans
    }

    /** Map a document-level Unicode offset to a [BlockCoordinate]. */
    public fun unicodeToBlockCoordinate(docUnicodeIndex: Int): BlockCoordinate {
        if (blocks.isEmpty()) return BlockCoordinate("block-0", 0)

        for (block in blocks) {
            val start = block.docStartIndex
            val end = block.docStartIndex + block.docLength
            if (docUnicodeIndex in start..end) {
                val offsetInBlock = (docUnicodeIndex - start).coerceIn(0, block.text.length)
                return BlockCoordinate(block.id, offsetInBlock)
            }
        }

        val lastBlock = blocks.last()
        return BlockCoordinate(lastBlock.id, lastBlock.text.length)
    }

    /** Map a [BlockCoordinate] back to a document-level Unicode offset. */
    public fun blockCoordinateToUnicode(coordinate: BlockCoordinate): Int {
        val block = blocks.firstOrNull { it.id == coordinate.blockId }
        return if (block != null) {
            block.docStartIndex + coordinate.offsetInBlock.coerceIn(0, block.text.length)
        } else {
            0
        }
    }

    /**
     * Convert visible Unicode index to CRDT Entity Index. Takes into account anchor pairs
     * (start/end) stored before or at this position.
     */
    public fun unicodeToEntityIndex(
        unicodeIndex: Int,
        bias: CaretBias = CaretBias.Backward,
    ): Int {
        var entityIndex = unicodeIndex

        // Count anchor markers that appear before or at this Unicode index
        for (span in globalSpans) {
            // Start anchor marker
            if (span.start < unicodeIndex) {
                entityIndex++
            } else if (
                span.start == unicodeIndex &&
                    bias == CaretBias.Backward &&
                    span.expand != ExpandBehavior.None
            ) {
                entityIndex++
            }

            // End anchor marker
            if (span.end < unicodeIndex) {
                entityIndex++
            } else if (span.end == unicodeIndex) {
                if (span.expand == ExpandBehavior.None) {
                    // For ExpandBehavior.None (semantic annotations), insertion at trailing
                    // boundary
                    // must place the character AFTER the EndAnchor to prevent style expansion.
                    entityIndex++
                } else if (bias == CaretBias.Forward) {
                    entityIndex++
                }
            }
        }

        return entityIndex
    }

    /** Convert CRDT Entity Index back to visible Unicode index. */
    public fun entityToUnicodeIndex(entityIndex: Int): Int {
        var unicodeIndex = entityIndex

        // Subtract anchor entities
        for (span in globalSpans) {
            val startEntity = unicodeToEntityIndex(span.start)
            val endEntity = unicodeToEntityIndex(span.end) + 1
            if (startEntity < entityIndex) {
                unicodeIndex = (unicodeIndex - 1).coerceAtLeast(0)
            }
            if (endEntity < entityIndex) {
                unicodeIndex = (unicodeIndex - 1).coerceAtLeast(0)
            }
        }

        return unicodeIndex.coerceAtLeast(0)
    }

    /** Resolve insertion target and formatting style inheritance at a Unicode index. */
    public fun resolveInsertion(
        unicodeIndex: Int,
        bias: CaretBias = CaretBias.Backward,
    ): InsertionTarget {
        val blockCoord = unicodeToBlockCoordinate(unicodeIndex)
        val entityIdx = unicodeToEntityIndex(unicodeIndex, bias)

        val inheritedStyles = mutableListOf<SpanStyleType>()
        val nonExpanding = mutableListOf<EditorSpan>()

        for (span in globalSpans) {
            val isInside = unicodeIndex > span.start && unicodeIndex < span.end
            val isAtStart = unicodeIndex == span.start
            val isAtEnd = unicodeIndex == span.end

            when {
                isInside -> {
                    inheritedStyles.add(span.style)
                }
                isAtStart -> {
                    if (
                        span.expand == ExpandBehavior.Both || span.expand == ExpandBehavior.Before
                    ) {
                        inheritedStyles.add(span.style)
                    } else if (span.expand == ExpandBehavior.None) {
                        nonExpanding.add(span)
                    }
                }
                isAtEnd -> {
                    if (span.expand == ExpandBehavior.Both || span.expand == ExpandBehavior.After) {
                        inheritedStyles.add(span.style)
                    } else if (span.expand == ExpandBehavior.None) {
                        nonExpanding.add(span)
                    }
                }
            }
        }

        return InsertionTarget(
            unicodeIndex = unicodeIndex,
            entityIndex = entityIdx,
            blockCoordinate = blockCoord,
            inheritedStyles = inheritedStyles,
            nonExpandingSpansAtBoundary = nonExpanding,
        )
    }

    /** Check if typing at [unicodeIndex] should expand a given [span]. */
    public fun shouldExpandSpanAt(span: EditorSpan, unicodeIndex: Int): Boolean {
        if (unicodeIndex < span.start || unicodeIndex > span.end) return false
        if (unicodeIndex > span.start && unicodeIndex < span.end) return true

        return when (span.expand) {
            ExpandBehavior.None -> false
            ExpandBehavior.Before -> unicodeIndex == span.start
            ExpandBehavior.After -> unicodeIndex == span.end
            ExpandBehavior.Both -> true
        }
    }
}
