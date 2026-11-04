package io.github.ptitjes.lava.core.format.markdown

import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextEditor
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Parsed inline formatting span relative to a single block's plain text.
 */
internal data class ParsedInlineSpan(
    val start: Int,
    val end: Int,
    val style: MdSpanStyle,
)

/**
 * Parsed Markdown block before insertion into a [MdRichTextEditor].
 */
internal data class ParsedMarkdownBlock(
    val kind: BlockKind,
    val wrappers: List<BlockWrapper>,
    val plainText: String,
    val inlineSpans: List<ParsedInlineSpan>,
)

/**
 * CommonMark + GFM Markdown parser producing [MdRichText] documents and supporting
 * transactional [insertMarkdown] into an existing [MdRichTextEditor].
 */
public object MarkdownParser {

    public fun parse(replicaId: ReplicaId, markdown: String): MdRichText {
        val doc = mdRichText(replicaId)
        val parsedBlocks = parseBlocks(markdown)
        if (parsedBlocks.isEmpty()) return doc

        doc.edit(coalesce = false) {
            applyParsedBlocksAtStart(parsedBlocks)
        }
        return doc
    }

    public fun parse(replicaId: String, markdown: String): MdRichText =
        parse(ReplicaId(replicaId), markdown)

    private fun MdRichTextEditor.applyParsedBlocksAtStart(parsedBlocks: List<ParsedMarkdownBlock>) {
        for ((idx, block) in parsedBlocks.withIndex()) {
            val attrs = BlockAttributes(kind = block.kind, wrappers = block.wrappers)
            val blockId = if (idx == 0) {
                updateBlock(io.github.ptitjes.lava.core.crdt.BlockId.HEAD, attrs)
                io.github.ptitjes.lava.core.crdt.BlockId.HEAD
            } else {
                splitBlock(length, attrs)
            }
            val blockStartOffset = length
            if (block.plainText.isNotEmpty()) {
                insert(blockStartOffset, block.plainText)
            }
            for (span in block.inlineSpans) {
                val s = (blockStartOffset + span.start).coerceIn(blockStartOffset, length)
                val e = (blockStartOffset + span.end).coerceIn(s, length)
                if (s < e) {
                    addSpan(
                        range = s..<e,
                        attributes = MdSpan(span.style),
                        expand = span.style.defaultExpandBehavior,
                    )
                }
            }
        }
    }

    internal fun parseBlocks(markdown: String, parseInlines: Boolean = true): List<ParsedMarkdownBlock> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        if (normalized.isEmpty()) return emptyList()
        val lines = normalized.split('\n')

        // Active wrapper tracking across lines so continuation paragraphs/blocks share WrapperIds
        val activeQuoteWrappers = mutableMapOf<Int, BlockWrapper>() // quoteDepth -> Blockquote or Callout
        data class OpenListContext(
            val indentCols: Int,
            val contentIndentCols: Int,
            val wrapper: BlockWrapper.ListItem,
        )
        val openLists = mutableListOf<OpenListContext>()

        val blocks = mutableListOf<ParsedMarkdownBlock>()
        var lineIdx = 0

        fun stripQuotesAndResolveWrappers(rawLine: String): Triple<String, List<BlockWrapper>, Int> {
            var idx = 0
            val wrappers = mutableListOf<BlockWrapper>()

            // First check if we are inside open list items via leading indentation
            var leadingSpaces = 0
            while (idx < rawLine.length && rawLine[idx] == ' ') {
                leadingSpaces++
                idx++
            }
            val isBlankAfterSpaces = idx >= rawLine.length

            if (!isBlankAfterSpaces) {
                // Prune openLists whose contentIndentCols > leadingSpaces (unless this line starts a new list marker at that level)
                while (openLists.isNotEmpty() && leadingSpaces < openLists.last().contentIndentCols) {
                    openLists.removeAt(openLists.lastIndex)
                }
            }
            for (ctx in openLists) {
                wrappers.add(ctx.wrapper)
            }

            // Now check for '>' blockquote markers
            var quoteDepth = 0
            var scanIdx = idx
            while (scanIdx < rawLine.length) {
                // Skip up to 3 spaces before '>'
                var sp = 0
                while (scanIdx + sp < rawLine.length && rawLine[scanIdx + sp] == ' ' && sp < 3) {
                    sp++
                }
                if (scanIdx + sp < rawLine.length && rawLine[scanIdx + sp] == '>') {
                    scanIdx += sp + 1
                    if (scanIdx < rawLine.length && rawLine[scanIdx] == ' ') {
                        scanIdx++
                    }
                    quoteDepth++
                } else {
                    break
                }
            }

            if (quoteDepth == 0) {
                activeQuoteWrappers.clear()
            } else {
                // Remove deeper quote wrappers
                val keysToRemove = activeQuoteWrappers.keys.filter { it >= quoteDepth }
                for (k in keysToRemove) activeQuoteWrappers.remove(k)
            }

            val remaining = if (quoteDepth > 0) rawLine.substring(scanIdx) else rawLine.substring(idx)

            // Check if this is the opening line of a GFM Callout: `> [!NOTE]`
            if (quoteDepth > 0) {
                val calloutMatch = CALLOUT_HEADER_REGEX.matchEntire(remaining.trim())
                if (calloutMatch != null) {
                    val flavorStr = calloutMatch.groupValues[1].uppercase()
                    val calloutKind = when (flavorStr) {
                        "TIP" -> BlockCalloutKind.Tip
                        "INFO" -> BlockCalloutKind.Info
                        "WARNING" -> BlockCalloutKind.Warning
                        "DANGER" -> BlockCalloutKind.Danger
                        else -> BlockCalloutKind.Note
                    }
                    for (d in 0 until quoteDepth - 1) {
                        val w = activeQuoteWrappers.getOrPut(d) { BlockWrapper.Blockquote() }
                        wrappers.add(w)
                    }
                    val calloutWrapper = BlockWrapper.Callout(kind = calloutKind)
                    activeQuoteWrappers[quoteDepth - 1] = calloutWrapper
                    wrappers.add(calloutWrapper)
                    return Triple("\u0000CALLOUT_HEADER", wrappers, leadingSpaces)
                }
                for (d in 0 until quoteDepth) {
                    val w = activeQuoteWrappers.getOrPut(d) { BlockWrapper.Blockquote() }
                    wrappers.add(w)
                }
            }

            return Triple(remaining, wrappers, leadingSpaces)
        }

        while (lineIdx < lines.size) {
            val rawLine = lines[lineIdx]
            if (rawLine.isBlank()) {
                activeQuoteWrappers.clear()
                lineIdx++
                continue
            }

            val (stripped0, inheritedWrappers, leadingSpaces) = stripQuotesAndResolveWrappers(rawLine)
            if (stripped0 == "\u0000CALLOUT_HEADER") {
                lineIdx++
                // If the next line is part of the callout body, let the loop continue with activeQuoteWrappers populated;
                // if the callout has no body lines, emit an empty paragraph with the callout wrapper.
                if (lineIdx >= lines.size || !lines[lineIdx].trimStart().startsWith(">")) {
                    blocks.add(
                        ParsedMarkdownBlock(
                            kind = BlockKind.Paragraph,
                            wrappers = inheritedWrappers,
                            plainText = "",
                            inlineSpans = emptyList(),
                        ),
                    )
                }
                continue
            }

            var contentLine = stripped0
            var currentWrappers = inheritedWrappers

            // Check if contentLine starts with a list item marker (Task, Bullet, or Ordered)
            val listMatch = matchListItemPrefix(contentLine)
            if (listMatch != null) {
                // Pop any open list at the same or deeper indentCols
                while (openLists.isNotEmpty() && openLists.last().indentCols >= leadingSpaces) {
                    openLists.removeAt(openLists.lastIndex)
                }
                val newListWrapper = BlockWrapper.ListItem(
                    id = WrapperId.random(),
                    kind = listMatch.kind,
                    checked = listMatch.checked,
                    ordinal = listMatch.ordinal,
                )
                val contentIndent = leadingSpaces + listMatch.prefixLength
                openLists.add(
                    OpenListContext(
                        indentCols = leadingSpaces,
                        contentIndentCols = contentIndent,
                        wrapper = newListWrapper,
                    ),
                )
                currentWrappers = openLists.map { it.wrapper } +
                    currentWrappers.filter { it !is BlockWrapper.ListItem }
                contentLine = contentLine.substring(listMatch.prefixLength)
            }

            // If contentLine is blank (e.g. a bare `>` separator line inside a blockquote), skip it
            // while keeping activeQuoteWrappers intact so the next `> ...` line starts a new paragraph
            // sharing the same Blockquote WrapperId!
            if (contentLine.isBlank() && listMatch == null) {
                lineIdx++
                continue
            }

            // 1. Fenced Code Block (```lang or ~~~lang)
            val fenceMatch = FENCE_OPEN_REGEX.matchEntire(contentLine.trimEnd())
            if (fenceMatch != null) {
                val fenceChars = fenceMatch.groupValues[1]
                val fenceChar = fenceChars[0]
                val language = fenceMatch.groupValues[2].trim()
                lineIdx++
                val codeLines = mutableListOf<String>()
                while (lineIdx < lines.size) {
                    val nextRaw = lines[lineIdx]
                    val (nextStripped, _, _) = stripQuotesForContinuation(nextRaw, currentWrappers)
                    val trimmedNext = nextStripped.trim()
                    if (trimmedNext.length >= fenceChars.length && trimmedNext.all { it == fenceChar }) {
                        lineIdx++
                        break
                    }
                    codeLines.add(nextStripped)
                    lineIdx++
                }
                blocks.add(
                    ParsedMarkdownBlock(
                        kind = BlockKind.CodeBlock(language),
                        wrappers = currentWrappers,
                        plainText = codeLines.joinToString("\n"),
                        inlineSpans = emptyList(),
                    ),
                )
                continue
            }

            // 2. Horizontal Rule (---, ***, ___)
            if (listMatch == null && HR_REGEX.matches(contentLine.trim())) {
                blocks.add(
                    ParsedMarkdownBlock(
                        kind = BlockKind.HorizontalRule,
                        wrappers = currentWrappers,
                        plainText = "",
                        inlineSpans = emptyList(),
                    ),
                )
                lineIdx++
                continue
            }

            // 3. ATX Heading (# to ######)
            val headingMatch = ATX_HEADING_REGEX.matchEntire(contentLine)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
                val rawHeadingText = headingMatch.groupValues[2]
                val (plain, spans) = if (parseInlines) {
                    parseInlineSpans(rawHeadingText)
                } else {
                    rawHeadingText to emptyList()
                }
                blocks.add(
                    ParsedMarkdownBlock(
                        kind = BlockKind.Heading(level),
                        wrappers = currentWrappers,
                        plainText = plain,
                        inlineSpans = spans,
                    ),
                )
                lineIdx++
                continue
            }

            // 4. Paragraph (potentially spanning multiple soft-wrapped lines)
            val paragraphRawLines = mutableListOf(contentLine)
            lineIdx++
            while (lineIdx < lines.size) {
                val peekRaw = lines[lineIdx]
                if (peekRaw.isBlank()) break
                val (peekStripped, peekWrappers, _) = stripQuotesAndResolveWrappers(peekRaw)
                if (peekStripped == "\u0000CALLOUT_HEADER" || peekStripped.isBlank()) break
                if (peekWrappers != currentWrappers) break
                if (matchListItemPrefix(peekStripped) != null) break
                if (FENCE_OPEN_REGEX.matches(peekStripped.trimEnd())) break
                if (HR_REGEX.matches(peekStripped.trim())) break
                if (ATX_HEADING_REGEX.matches(peekStripped)) break
                paragraphRawLines.add(peekStripped)
                lineIdx++
            }

            val combinedRaw = paragraphRawLines.joinToString("\n")
            val (plain, spans) = if (parseInlines) {
                parseInlineSpans(combinedRaw)
            } else {
                combinedRaw to emptyList()
            }
            blocks.add(
                ParsedMarkdownBlock(
                    kind = BlockKind.Paragraph,
                    wrappers = currentWrappers,
                    plainText = plain,
                    inlineSpans = spans,
                ),
            )
        }

        return blocks
    }

    private fun stripQuotesForContinuation(
        rawLine: String,
        wrappers: List<BlockWrapper>,
    ): Triple<String, List<BlockWrapper>, Int> {
        var s = rawLine
        val listDepth = wrappers.count { it is BlockWrapper.ListItem }
        if (listDepth > 0) {
            val stripCols = (listDepth * 2).coerceAtMost(s.takeWhile { it == ' ' }.length)
            s = s.substring(stripCols)
        }
        val quoteDepth = wrappers.count { it is BlockWrapper.Blockquote || it is BlockWrapper.Callout }
        for (d in 0 until quoteDepth) {
            val trimmed = s.trimStart()
            if (trimmed.startsWith("> ")) {
                s = trimmed.substring(2)
            } else if (trimmed.startsWith(">")) {
                s = trimmed.substring(1)
            }
        }
        return Triple(s, wrappers, 0)
    }

    private data class ListPrefixMatch(
        val kind: BlockListKind,
        val checked: Boolean?,
        val ordinal: Int?,
        val prefixLength: Int,
    )

    private fun matchListItemPrefix(line: String): ListPrefixMatch? {
        val taskMatch = TASK_LIST_REGEX.find(line)
        if (taskMatch != null) {
            val checked = taskMatch.groupValues[2].equals("x", ignoreCase = true)
            return ListPrefixMatch(
                kind = BlockListKind.Task,
                checked = checked,
                ordinal = null,
                prefixLength = taskMatch.value.length,
            )
        }
        val bulletMatch = BULLET_LIST_REGEX.find(line)
        if (bulletMatch != null) {
            return ListPrefixMatch(
                kind = BlockListKind.Bullet,
                checked = null,
                ordinal = null,
                prefixLength = bulletMatch.value.length,
            )
        }
        val orderedMatch = ORDERED_LIST_REGEX.find(line)
        if (orderedMatch != null) {
            val ord = orderedMatch.groupValues[1].toIntOrNull() ?: 1
            return ListPrefixMatch(
                kind = BlockListKind.Ordered,
                checked = null,
                ordinal = ord,
                prefixLength = orderedMatch.value.length,
            )
        }
        return null
    }

    /**
     * Parse inline Markdown spans (`**bold**`, `__bold__`, `*italic*`, `_italic_`,
     * `~~strike~~`, `<u>underline</u>`, `` `code` ``, `[label](url "title")`) into
     * plain text and [ParsedInlineSpan]s.
     */
    internal fun parseInlineSpans(rawText: String): Pair<String, List<ParsedInlineSpan>> {
        val sb = StringBuilder(rawText.length)
        val spans = mutableListOf<ParsedInlineSpan>()

        fun parseSegment(segment: String) {
            var i = 0
            while (i < segment.length) {
                // 1. Inline code: `...`
                if (segment[i] == '`') {
                    val closeIdx = segment.indexOf('`', i + 1)
                    if (closeIdx > i + 1) {
                        val codeContent = segment.substring(i + 1, closeIdx)
                        val start = sb.length
                        sb.append(codeContent)
                        val end = sb.length
                        spans.add(ParsedInlineSpan(start, end, MdSpanStyle.InlineCode))
                        i = closeIdx + 1
                        continue
                    }
                }

                // 2. Link: [label](url "title") — only when not immediately followed by `{` (which is MD-LD `[carrier]{...}` if no `(`)
                if (segment[i] == '[') {
                    val closeBracket = findMatchingBracket(segment, i)
                    if (closeBracket > i && closeBracket + 1 < segment.length && segment[closeBracket + 1] == '(') {
                        val closeParen = segment.indexOf(')', closeBracket + 2)
                        if (closeParen > closeBracket + 1) {
                            val labelRaw = segment.substring(i + 1, closeBracket)
                            val urlAndTitle = segment.substring(closeBracket + 2, closeParen).trim()
                            val (url, title) = parseLinkTarget(urlAndTitle)
                            val start = sb.length
                            parseSegment(labelRaw)
                            val end = sb.length
                            if (start < end) {
                                spans.add(ParsedInlineSpan(start, end, MdSpanStyle.Link(url, title)))
                            }
                            i = closeParen + 1
                            continue
                        }
                    }
                }

                // 3. Bold: **...** or __...__
                if (segment.startsWith("**", i) || segment.startsWith("__", i)) {
                    val delim = segment.substring(i, i + 2)
                    val closeIdx = segment.indexOf(delim, i + 2)
                    if (closeIdx > i + 2) {
                        val inner = segment.substring(i + 2, closeIdx)
                        val start = sb.length
                        parseSegment(inner)
                        val end = sb.length
                        if (start < end) {
                            spans.add(ParsedInlineSpan(start, end, MdSpanStyle.Bold))
                        }
                        i = closeIdx + 2
                        continue
                    }
                }

                // 4. Strikethrough: ~~...~~
                if (segment.startsWith("~~", i)) {
                    val closeIdx = segment.indexOf("~~", i + 2)
                    if (closeIdx > i + 2) {
                        val inner = segment.substring(i + 2, closeIdx)
                        val start = sb.length
                        parseSegment(inner)
                        val end = sb.length
                        if (start < end) {
                            spans.add(ParsedInlineSpan(start, end, MdSpanStyle.Strikethrough))
                        }
                        i = closeIdx + 2
                        continue
                    }
                }

                // 5. Underline: <u>...</u>
                if (segment.startsWith("<u>", i)) {
                    val closeIdx = segment.indexOf("</u>", i + 3)
                    if (closeIdx > i + 3) {
                        val inner = segment.substring(i + 3, closeIdx)
                        val start = sb.length
                        parseSegment(inner)
                        val end = sb.length
                        if (start < end) {
                            spans.add(ParsedInlineSpan(start, end, MdSpanStyle.Underline))
                        }
                        i = closeIdx + 4
                        continue
                    }
                }

                // 6. Italic: *...* or _..._
                if ((segment[i] == '*' || segment[i] == '_') &&
                    !segment.startsWith(segment[i].toString().repeat(2), i)
                ) {
                    val ch = segment[i]
                    val closeIdx = findSingleDelimiterClose(segment, i + 1, ch)
                    if (closeIdx > i + 1) {
                        val inner = segment.substring(i + 1, closeIdx)
                        if (!inner.startsWith(" ") && !inner.endsWith(" ")) {
                            val start = sb.length
                            parseSegment(inner)
                            val end = sb.length
                            if (start < end) {
                                spans.add(ParsedInlineSpan(start, end, MdSpanStyle.Italic))
                            }
                            i = closeIdx + 1
                            continue
                        }
                    }
                }

                sb.append(segment[i])
                i++
            }
        }

        parseSegment(rawText)
        return sb.toString() to spans
    }

    private fun findMatchingBracket(text: String, openIdx: Int): Int {
        var depth = 0
        for (i in openIdx until text.length) {
            when (text[i]) {
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun findSingleDelimiterClose(text: String, startIdx: Int, delim: Char): Int {
        var i = startIdx
        while (i < text.length) {
            if (text[i] == '\n') return -1
            if (text[i] == delim) {
                val nextIsSame = i + 1 < text.length && text[i + 1] == delim
                val prevIsSame = i > startIdx && text[i - 1] == delim
                if (!nextIsSame && !prevIsSame) {
                    return i
                }
            }
            i++
        }
        return -1
    }

    private fun parseLinkTarget(raw: String): Pair<String, String> {
        val quoteStart = raw.indexOf('"')
        return if (quoteStart > 0 && raw.endsWith('"') && raw.lastIndexOf('"') > quoteStart) {
            val url = raw.substring(0, quoteStart).trim()
            val title = raw.substring(quoteStart + 1, raw.length - 1)
            url to title
        } else {
            raw to ""
        }
    }

    private val CALLOUT_HEADER_REGEX = Regex("""^\[!(NOTE|TIP|INFO|WARNING|DANGER)]\s*$""", RegexOption.IGNORE_CASE)
    private val FENCE_OPEN_REGEX = Regex("""^(`{3,}|~{3,})(.*)$""")
    private val HR_REGEX = Regex("""^(-\s*-\s*-[- ]*|\*\s*\*\s*\*[* ]*|_\s*_\s*_[_ ]*)$""")
    private val ATX_HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")
    private val TASK_LIST_REGEX = Regex("""^([-*+])\s+\[([ xX])]\s+""")
    private val BULLET_LIST_REGEX = Regex("""^([-*+])\s+""")
    private val ORDERED_LIST_REGEX = Regex("""^(\d+)\.\s+""")
}

/**
 * Insert structured CommonMark + GFM [markdown] into this [MdRichTextEditor] at [index].
 */
public fun MdRichTextEditor.insertMarkdown(index: Int, markdown: String) {
    val parsedBlocks = MarkdownParser.parseBlocks(markdown)
    if (parsedBlocks.isEmpty()) return

    var cursor = index.coerceIn(0, length)
    val startBlock = blockAt(cursor)
    val startBlockWasEmptyParagraph = startBlock.charRange.isEmpty() &&
        startBlock.attributes.kind == BlockKind.Paragraph &&
        startBlock.attributes.wrappers.isEmpty()

    for ((idx, pBlock) in parsedBlocks.withIndex()) {
        val attrs = BlockAttributes(kind = pBlock.kind, wrappers = pBlock.wrappers)
        if (idx == 0) {
            if (startBlockWasEmptyParagraph || parsedBlocks.size > 1 && cursor == startBlock.charRange.first) {
                updateBlock(startBlock.id, attrs)
            }
        } else {
            splitBlock(cursor, attrs)
            cursor += 1 // advance past the block-splitting '\n'
        }
        val blockInsertStart = cursor
        if (pBlock.plainText.isNotEmpty()) {
            insert(blockInsertStart, pBlock.plainText)
            cursor += pBlock.plainText.length
        }
        for (span in pBlock.inlineSpans) {
            val s = (blockInsertStart + span.start).coerceIn(blockInsertStart, cursor)
            val e = (blockInsertStart + span.end).coerceIn(s, cursor)
            if (s < e) {
                addSpan(
                    range = s..<e,
                    attributes = MdSpan(span.style),
                    expand = span.style.defaultExpandBehavior,
                )
            }
        }
    }
}

/**
 * CommonMark + GFM Markdown serializer over [MdRichTextRope].
 */
public object MarkdownSerializer {

    public fun serialize(
        rope: MdRichTextRope,
        range: IntRange = 0..<rope.length,
    ): String {
        val allBlocks = rope.blocks
        if (allBlocks.isEmpty()) return ""
        val projections = WrapperProjection.project(allBlocks.map { it.attributes })

        val targetBlocks = if (range.first <= 0 && range.last >= rope.length - 1) {
            allBlocks
        } else {
            allBlocks.filter { b ->
                if (b.charRange.isEmpty()) {
                    b.charRange.first in range.first..(range.last + 1)
                } else {
                    b.charRange.last >= range.first && b.charRange.first <= range.last
                }
            }
        }
        if (targetBlocks.isEmpty()) return ""

        // Track ordered list item counters per (depth, parentWrapperIds)
        val orderedCounters = HashMap<Pair<Int, List<WrapperId>>, Int>()
        val outputBlocks = ArrayList<String>(targetBlocks.size)

        for (i in targetBlocks.indices) {
            val block = targetBlocks[i]
            val proj = projections[block.blockIndex]
            val clipStart = if (block.charRange.isEmpty()) block.charRange.first else maxOf(block.charRange.first, range.first)
            val clipEndExclusive = if (block.charRange.isEmpty()) block.charRange.first else minOf(block.charRange.last + 1, range.last + 1)
            val blockPlainText = if (clipStart < clipEndExclusive) rope.text(clipStart..<clipEndExclusive) else ""
            val blockSpans = if (clipStart < clipEndExclusive) {
                rope.spansIn(clipStart..<clipEndExclusive)
            } else {
                emptyList()
            }

            val formattedInline = serializeInlineSpans(
                plainText = blockPlainText,
                blockStartOffset = clipStart,
                spans = blockSpans,
            )

            // Build outer wrapper prefixes for opening line vs continuation lines
            val firstLinePrefix = StringBuilder()
            val continuationLinePrefix = StringBuilder()
            var calloutHeaderLinePrefix: String? = null

            for (step in proj.steps) {
                val depth = step.depth
                when (val w = step.wrapper) {
                    is BlockWrapper.ListItem -> {
                        if (step.opensNewContainer) {
                            val marker = when (w.kind) {
                                BlockListKind.Bullet -> "- "
                                BlockListKind.Ordered -> {
                                    val parentIds = proj.wrappers.subList(0, depth).map { it.id }
                                    val key = depth to parentIds
                                    val nextNum = (orderedCounters[key] ?: ((w.ordinal ?: 1) - 1)) + 1
                                    orderedCounters[key] = nextNum
                                    "$nextNum. "
                                }
                                BlockListKind.Task -> if (w.checked == true) "- [x] " else "- [ ] "
                            }
                            firstLinePrefix.append(marker)
                            continuationLinePrefix.append(" ".repeat(marker.length))
                        } else {
                            val indent = when (w.kind) {
                                BlockListKind.Bullet -> "  "
                                BlockListKind.Ordered -> "   "
                                BlockListKind.Task -> "  "
                            }
                            firstLinePrefix.append(indent)
                            continuationLinePrefix.append(indent)
                        }
                    }
                    is BlockWrapper.Blockquote -> {
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                    is BlockWrapper.Callout -> {
                        if (step.opensNewContainer) {
                            calloutHeaderLinePrefix = "$firstLinePrefix> [!${w.kind.name.uppercase()}]"
                        }
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                }
            }

            // Reset ordered counters for deeper or ended lists
            val activeDepths = proj.steps.filter { it.wrapper is BlockWrapper.ListItem }.map { it.depth }.toSet()
            orderedCounters.keys.removeAll { (d, _) -> d !in activeDepths }

            val blockLines = mutableListOf<String>()
            if (calloutHeaderLinePrefix != null) {
                blockLines.add(calloutHeaderLinePrefix)
            }

            when (val kind = block.attributes.kind) {
                is BlockKind.Heading -> {
                    val hashes = "#".repeat(kind.level)
                    val prefix = if (calloutHeaderLinePrefix != null) continuationLinePrefix else firstLinePrefix
                    blockLines.add("$prefix$hashes $formattedInline")
                }
                is BlockKind.HorizontalRule -> {
                    val prefix = if (calloutHeaderLinePrefix != null) continuationLinePrefix else firstLinePrefix
                    blockLines.add("${prefix}---")
                }
                is BlockKind.CodeBlock -> {
                    val firstPre = if (calloutHeaderLinePrefix != null) continuationLinePrefix else firstLinePrefix
                    blockLines.add("$firstPre```${kind.language}")
                    val rawLines = blockPlainText.split('\n')
                    for (codeLine in rawLines) {
                        blockLines.add("$continuationLinePrefix$codeLine")
                    }
                    blockLines.add("$continuationLinePrefix```")
                }
                else -> {
                    val lines = formattedInline.split('\n')
                    for ((lineIdx, lineStr) in lines.withIndex()) {
                        val pre = if (lineIdx == 0 && calloutHeaderLinePrefix == null) firstLinePrefix else continuationLinePrefix
                        blockLines.add("$pre$lineStr")
                    }
                }
            }

            outputBlocks.add(blockLines.joinToString("\n"))
        }

        // Join blocks with appropriate separator (\n vs \n\n or > blank line)
        val sb = StringBuilder()
        for (i in outputBlocks.indices) {
            if (i > 0) {
                val prevBlock = targetBlocks[i - 1]
                val currBlock = targetBlocks[i]
                val currProj = projections[currBlock.blockIndex]
                val separator = computeBlockSeparator(prevBlock.attributes, currBlock.attributes, currProj)
                sb.append(separator)
            }
            sb.append(outputBlocks[i])
        }
        return sb.toString()
    }

    private fun computeBlockSeparator(
        prevAttrs: BlockAttributes,
        currAttrs: BlockAttributes,
        currProj: io.github.ptitjes.lava.core.crdt.block.BlockWrapperProjection,
    ): String {
        // If continuing a Blockquote or Callout at the outermost quote depth, emit `\n>\n`
        val continuesQuote = currProj.steps.any {
            (it.wrapper is BlockWrapper.Blockquote || it.wrapper is BlockWrapper.Callout) && it.continuesPreceding
        }
        if (continuesQuote) {
            val quotePrefix = buildString {
                for (step in currProj.steps) {
                    if (step.wrapper is BlockWrapper.Blockquote || step.wrapper is BlockWrapper.Callout) {
                        append(">")
                    }
                }
            }
            return "\n$quotePrefix\n"
        }

        // If continuing a multi-block ListItem (same WrapperId), separate with blank line `\n\n`
        val continuesListItem = currProj.steps.any {
            it.wrapper is BlockWrapper.ListItem && it.continuesPreceding
        }
        if (continuesListItem) {
            return "\n\n"
        }

        // Adjacent sibling list items use single `\n`; all other top-level blocks use `\n\n`
        val prevIsList = prevAttrs.wrappers.lastOrNull() is BlockWrapper.ListItem
        val currIsList = currAttrs.wrappers.lastOrNull() is BlockWrapper.ListItem
        return if (prevIsList && currIsList) "\n" else "\n\n"
    }

    internal fun serializeInlineSpans(
        plainText: String,
        blockStartOffset: Int,
        spans: List<RichSpanRange<MdSpan>>,
    ): String {
        if (plainText.isEmpty() || spans.isEmpty()) return plainText

        data class LocalSpan(
            val start: Int,
            val end: Int,
            val style: MdSpanStyle,
            val priority: Int,
        )

        fun stylePriority(style: MdSpanStyle): Int = when (style) {
            is MdSpanStyle.Link -> 1
            MdSpanStyle.Bold -> 2
            MdSpanStyle.Italic -> 3
            MdSpanStyle.Strikethrough -> 4
            MdSpanStyle.Underline -> 5
            MdSpanStyle.InlineCode -> 6
        }

        fun openTag(style: MdSpanStyle): String = when (style) {
            MdSpanStyle.Bold -> "**"
            MdSpanStyle.Italic -> "*"
            MdSpanStyle.Strikethrough -> "~~"
            MdSpanStyle.Underline -> "<u>"
            MdSpanStyle.InlineCode -> "`"
            is MdSpanStyle.Link -> "["
        }

        fun closeTag(style: MdSpanStyle): String = when (style) {
            MdSpanStyle.Bold -> "**"
            MdSpanStyle.Italic -> "*"
            MdSpanStyle.Strikethrough -> "~~"
            MdSpanStyle.Underline -> "</u>"
            MdSpanStyle.InlineCode -> "`"
            is MdSpanStyle.Link -> if (style.title.isNotEmpty()) {
                "](${style.url} \"${style.title}\")"
            } else {
                "](${style.url})"
            }
        }

        val localSpans = spans.mapNotNull { s ->
            val st = (s.start - blockStartOffset).coerceIn(0, plainText.length)
            val en = (s.end - blockStartOffset).coerceIn(st, plainText.length)
            if (st < en) LocalSpan(st, en, s.payload.style, stylePriority(s.payload.style)) else null
        }
        if (localSpans.isEmpty()) return plainText

        val startsAt = localSpans.groupBy { it.start }
            .mapValues { (_, list) ->
                // Outer spans open first (longer spans first, then lower priority number)
                list.sortedWith(compareByDescending<LocalSpan> { it.end - it.start }.thenBy { it.priority })
            }
        val endsAt = localSpans.groupBy { it.end }
            .mapValues { (_, list) ->
                // Inner spans close first (shorter spans first, then higher priority number)
                list.sortedWith(compareBy<LocalSpan> { it.end - it.start }.thenByDescending { it.priority })
            }

        val sb = StringBuilder(plainText.length + localSpans.size * 4)
        for (i in 0..plainText.length) {
            endsAt[i]?.forEach { span ->
                sb.append(closeTag(span.style))
            }
            startsAt[i]?.forEach { span ->
                sb.append(openTag(span.style))
            }
            if (i < plainText.length) {
                sb.append(plainText[i])
            }
        }
        return sb.toString()
    }
}
