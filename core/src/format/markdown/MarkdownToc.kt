package io.github.ptitjes.lava.core.format.markdown

import io.github.ptitjes.lava.core.document.text.RichTextRope
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.document.text.base.Position
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.editor.style.IntRangeAsPairSerializer
import kotlinx.serialization.Serializable

/**
 * Flat Table of Contents entry extracted from a [MdBlockKind.Heading] block in a [RichTextRope].
 */
@Serializable
public data class TocEntry(
    public val blockId: BlockId,
    public val blockIndex: Int,
    public val level: Int,
    public val title: String,
    public val slug: String,
    @Serializable(with = IntRangeAsPairSerializer::class) public val charRange: IntRange,
    @Serializable(with = IntRangeAsPairSerializer::class) public val lineRange: IntRange,
)

/** Hierarchical Table of Contents tree node nested by heading [TocEntry.level] (`1..6`). */
@Serializable
public data class TocNode(
    public val entry: TocEntry,
    public val children: List<TocNode> = emptyList(),
)

/** Convert a heading title or label into a CommonMark-compatible URL slug. */
public fun slugifyHeadingTitle(title: String): String =
    title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

/**
 * Extract the flat ordered list of [TocEntry] headings from any [RichTextRope] whose block
 * attributes carry or project [MdBlock].
 */
public fun <B> RichTextRope<B, *>.tocWith(
    extractBlockAttributes: (B) -> MdBlock,
): List<TocEntry> {
    val result = ArrayList<TocEntry>()
    val slugCounts = HashMap<String, Int>()
    for (block in blocks) {
        val raw = block.attributes
        val attrs: MdBlock =
            if (raw is MarkdownBlock<*>) {
                raw.markdown
            } else {
                extractBlockAttributes(raw)
            }
        val kind = attrs.kind
        if (kind is MdBlockKind.Heading) {
            val title = text(block.charRange).trim()
            val baseSlug = slugifyHeadingTitle(title)
            val count = slugCounts[baseSlug] ?: 0
            slugCounts[baseSlug] = count + 1
            val disambiguatedSlug = if (count == 0) baseSlug else "$baseSlug-$count"
            result.add(
                TocEntry(
                    blockId = block.id,
                    blockIndex = block.blockIndex,
                    level = kind.level,
                    title = title,
                    slug = disambiguatedSlug,
                    charRange = block.charRange,
                    lineRange = block.lineRange,
                ),
            )
        }
    }
    return result
}

/**
 * Extract the flat ordered list of [TocEntry] headings from a [RichTextRope] whose blocks implement
 * [MarkdownBlock].
 */
public fun <B : MarkdownBlock<*>> RichTextRope<B, *>.toc(): List<TocEntry> = tocWith { it.markdown }

/**
 * Fold a flat list of [TocEntry] items into a hierarchical [TocNode] forest nested by heading level
 * (`1..6`).
 */
public fun buildTocTree(entries: List<TocEntry>): List<TocNode> {
    if (entries.isEmpty()) return emptyList()
    data class MutableTocNode(
        val entry: TocEntry,
        val children: MutableList<MutableTocNode> = mutableListOf(),
    ) {
        fun toImmutable(): TocNode = TocNode(entry, children.map { it.toImmutable() })
    }

    val roots = mutableListOf<MutableTocNode>()
    val stack = ArrayDeque<MutableTocNode>()

    for (entry in entries) {
        val node = MutableTocNode(entry)
        while (stack.isNotEmpty() && stack.last().entry.level >= entry.level) {
            stack.removeLast()
        }
        if (stack.isEmpty()) {
            roots.add(node)
        } else {
            stack.last().children.add(node)
        }
        stack.addLast(node)
    }
    return roots.map { it.toImmutable() }
}

/**
 * Extract the hierarchical [TocNode] forest from a [RichTextRope] whose blocks implement
 * [MarkdownBlock].
 */
public fun <B : MarkdownBlock<*>> RichTextRope<B, *>.tocTree(): List<TocNode> = buildTocTree(toc())

/**
 * Resolve the active [TocEntry] covering visible character [index] (or `null` if [index] precedes
 * the first heading).
 */
public fun resolveActiveTocEntry(entries: List<TocEntry>, index: Int, ropeLength: Int): TocEntry? {
    if (entries.isEmpty()) return null
    val clamped = index.coerceIn(0, ropeLength)
    var low = 0
    var high = entries.lastIndex
    var best: TocEntry? = null
    while (low <= high) {
        val mid = (low + high) ushr 1
        val entry = entries[mid]
        if (entry.charRange.first <= clamped) {
            best = entry
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

public fun <B : MarkdownBlock<*>> RichTextRope<B, *>.activeTocEntryAt(index: Int): TocEntry? =
    resolveActiveTocEntry(toc(), index, length)

public fun <B : MarkdownBlock<*>> RichTextRope<B, *>.activeTocEntryAt(
    position: Position,
): TocEntry? = activeTocEntryAt(positionToIndex(position))

public fun <B : MarkdownBlock<*>> RichTextRope<B, *>.tocEntryBySlug(slug: String): TocEntry? {
    val clean = slug.removePrefix("#")
    return toc().firstOrNull { it.slug == clean }
}

public fun <B : MarkdownBlock<*>> RichTextRope<B, *>.tocEntryByBlockId(
    blockId: BlockId,
): TocEntry? = toc().firstOrNull { it.blockId == blockId }
