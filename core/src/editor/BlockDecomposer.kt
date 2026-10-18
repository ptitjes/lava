package io.github.ptitjes.lava.core.editor

/**
 * Parser and reconstructor that decomposes rich-text document sequences into
 * independent block composables (Paragraph, Heading, ListItem, CodeBlock, Blockquote,
 * Callout, Table) and projects global formatting/semantic spans onto local block offsets.
 */
public object BlockDecomposer {

    /**
     * Decomposes [rawText] and optional [spans] into a list of [EditorBlock]s.
     */
    public fun decompose(
        rawText: String,
        spans: List<EditorSpan> = emptyList(),
    ): List<EditorBlock> {
        if (rawText.isEmpty()) {
            return listOf(
                EditorBlock(
                    id = "block-0",
                    type = BlockType.Paragraph,
                    text = "",
                    spans = emptyList(),
                    revision = 1L,
                    docStartIndex = 0,
                    docLength = 0,
                    entityStartIndex = 0,
                )
            )
        }

        val lines = rawText.split("\n")
        val blocks = mutableListOf<EditorBlock>()
        var lineIndex = 0
        var currentDocOffset = 0
        var blockCounter = 0

        while (lineIndex < lines.size) {
            val line = lines[lineIndex]
            val trimmed = line.trimStart()

            // 1. Code Block (```lang ... ```)
            if (trimmed.startsWith("```")) {
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                val startDocOffset = currentDocOffset
                var codeDocLength = line.length

                lineIndex++
                currentDocOffset += line.length + 1 // +1 for \n

                while (lineIndex < lines.size) {
                    val codeLine = lines[lineIndex]
                    if (codeLine.trimStart().startsWith("```")) {
                        codeDocLength += 1 + codeLine.length
                        lineIndex++
                        currentDocOffset += codeLine.length + 1
                        break
                    } else {
                        codeLines.add(codeLine)
                        codeDocLength += 1 + codeLine.length
                        lineIndex++
                        currentDocOffset += codeLine.length + 1
                    }
                }

                val codeText = codeLines.joinToString("\n")
                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + codeDocLength)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.CodeBlock(language = lang),
                        text = codeText,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = codeDocLength,
                        entityStartIndex = startDocOffset,
                    )
                )
                continue
            }

            // 2. Table (| Header 1 | Header 2 | ...)
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                val tableLines = mutableListOf<String>()
                val startDocOffset = currentDocOffset
                var tableDocLength = 0

                while (lineIndex < lines.size && lines[lineIndex].trim().startsWith("|") && lines[lineIndex].trim().endsWith("|")) {
                    val tLine = lines[lineIndex]
                    tableLines.add(tLine)
                    tableDocLength += tLine.length + if (lineIndex < lines.size - 1) 1 else 0
                    lineIndex++
                    currentDocOffset += tLine.length + 1
                }

                val parsedTable = parseMarkdownTable(tableLines)
                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + tableDocLength)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = parsedTable,
                        text = tableLines.joinToString("\n"),
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = tableDocLength,
                        entityStartIndex = startDocOffset,
                    )
                )
                continue
            }

            // 3. Callout (> [!NOTE], > [!TIP], > [!INFO], > [!WARNING], > [!DANGER])
            val calloutMatch = Regex("""^>\s*\[!(NOTE|TIP|INFO|WARNING|DANGER)\]""", RegexOption.IGNORE_CASE).find(trimmed)
            if (calloutMatch != null) {
                val flavorStr = calloutMatch.groupValues[1].uppercase()
                val flavor = when (flavorStr) {
                    "TIP" -> CalloutFlavor.Tip
                    "INFO" -> CalloutFlavor.Info
                    "WARNING" -> CalloutFlavor.Warning
                    "DANGER" -> CalloutFlavor.Danger
                    else -> CalloutFlavor.Note
                }

                val calloutLines = mutableListOf<String>()
                val startDocOffset = currentDocOffset
                var calloutDocLength = line.length

                lineIndex++
                currentDocOffset += line.length + 1

                while (lineIndex < lines.size && lines[lineIndex].trimStart().startsWith(">")) {
                    val cLine = lines[lineIndex]
                    val content = cLine.trimStart().removePrefix(">").trimStart()
                    calloutLines.add(content)
                    calloutDocLength += 1 + cLine.length
                    lineIndex++
                    currentDocOffset += cLine.length + 1
                }

                val calloutText = calloutLines.joinToString("\n")
                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + calloutDocLength)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.Callout(flavor = flavor),
                        text = calloutText,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = calloutDocLength,
                        entityStartIndex = startDocOffset,
                    )
                )
                continue
            }

            // 4. Blockquote (> Text)
            if (trimmed.startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                val startDocOffset = currentDocOffset
                var quoteDocLength = 0

                val calloutHeaderRegex = Regex("""^>\s*\[!(NOTE|TIP|INFO|WARNING|DANGER)\]""", RegexOption.IGNORE_CASE)
                while (lineIndex < lines.size && lines[lineIndex].trimStart().startsWith(">") && !calloutHeaderRegex.containsMatchIn(lines[lineIndex].trimStart())) {
                    val qLine = lines[lineIndex]
                    val content = qLine.trimStart().removePrefix(">").trimStart()
                    quoteLines.add(content)
                    quoteDocLength += qLine.length + if (lineIndex < lines.size - 1) 1 else 0
                    lineIndex++
                    currentDocOffset += qLine.length + 1
                }

                val quoteText = quoteLines.joinToString("\n")
                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + quoteDocLength)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.Blockquote,
                        text = quoteText,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = quoteDocLength,
                        entityStartIndex = startDocOffset,
                    )
                )
                continue
            }

            // 5. Heading (# Level 1..6)
            val headingMatch = Regex("""^(#{1,6})\s+(.*)$""").find(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2]
                val startDocOffset = currentDocOffset
                val docLen = line.length

                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + docLen)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.Heading(level = level),
                        text = content,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = docLen,
                        entityStartIndex = startDocOffset,
                    )
                )
                lineIndex++
                currentDocOffset += line.length + 1
                continue
            }

            // 6. Task List Item (- [ ] or - [x])
            val taskMatch = Regex("""^[-*+]\s+\[([ xX])\]\s+(.*)$""").find(trimmed)
            if (taskMatch != null) {
                val isChecked = taskMatch.groupValues[1].lowercase() == "x"
                val content = taskMatch.groupValues[2]
                val startDocOffset = currentDocOffset
                val docLen = line.length

                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + docLen)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.ListItem(itemType = ListItemType.Task, checked = isChecked),
                        text = content,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = docLen,
                        entityStartIndex = startDocOffset,
                    )
                )
                lineIndex++
                currentDocOffset += line.length + 1
                continue
            }

            // 7. Bullet List Item (- or * or +)
            val bulletMatch = Regex("""^[-*+]\s+(.*)$""").find(trimmed)
            if (bulletMatch != null) {
                val content = bulletMatch.groupValues[1]
                val startDocOffset = currentDocOffset
                val docLen = line.length

                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + docLen)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.ListItem(itemType = ListItemType.Bullet),
                        text = content,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = docLen,
                        entityStartIndex = startDocOffset,
                    )
                )
                lineIndex++
                currentDocOffset += line.length + 1
                continue
            }

            // 8. Ordered List Item (1. 2. etc.)
            val orderedMatch = Regex("""^(\d+)\.\s+(.*)$""").find(trimmed)
            if (orderedMatch != null) {
                val num = orderedMatch.groupValues[1].toIntOrNull() ?: 1
                val content = orderedMatch.groupValues[2]
                val startDocOffset = currentDocOffset
                val docLen = line.length

                val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + docLen)

                blocks.add(
                    EditorBlock(
                        id = "block-${blockCounter++}",
                        type = BlockType.ListItem(itemType = ListItemType.Ordered),
                        text = content,
                        spans = blockSpans,
                        revision = 1L,
                        docStartIndex = startDocOffset,
                        docLength = docLen,
                        entityStartIndex = startDocOffset,
                    )
                )
                lineIndex++
                currentDocOffset += line.length + 1
                continue
            }

            // 9. Standard Paragraph (single or multi-line until next block structure)
            val paraLines = mutableListOf<String>()
            val startDocOffset = currentDocOffset
            var paraDocLength = 0

            paraLines.add(line)
            paraDocLength += line.length
            lineIndex++
            currentDocOffset += line.length + 1

            val paraText = paraLines.joinToString("\n")
            val blockSpans = extractSpansForRange(spans, startDocOffset, startDocOffset + paraDocLength)

            blocks.add(
                EditorBlock(
                    id = "block-${blockCounter++}",
                    type = BlockType.Paragraph,
                    text = paraText,
                    spans = blockSpans,
                    revision = 1L,
                    docStartIndex = startDocOffset,
                    docLength = paraDocLength,
                    entityStartIndex = startDocOffset,
                )
            )
        }

        return blocks
    }

    private fun extractSpansForRange(
        spans: List<EditorSpan>,
        rangeStart: Int,
        rangeEnd: Int,
    ): List<EditorSpan> {
        return spans.filter { span ->
            span.start < rangeEnd && span.end > rangeStart
        }.map { span ->
            val localStart = (span.start - rangeStart).coerceAtLeast(0)
            val localEnd = (span.end - rangeStart).coerceAtLeast(0)
            span.copy(start = localStart, end = localEnd)
        }
    }

    private fun parseMarkdownTable(lines: List<String>): BlockType.Table {
        if (lines.isEmpty()) return BlockType.Table()

        fun parseCells(line: String): List<String> {
            return line.trim()
                .removePrefix("|")
                .removeSuffix("|")
                .split("|")
                .map { it.trim() }
        }

        val headers = parseCells(lines[0])
        val rows = mutableListOf<List<String>>()

        // Skip separator row (e.g., |---|---|)
        val dataLines = if (lines.size > 1 && lines[1].contains("---")) {
            lines.drop(2)
        } else {
            lines.drop(1)
        }

        for (dLine in dataLines) {
            rows.add(parseCells(dLine))
        }

        return BlockType.Table(headers = headers, rows = rows)
    }

    /**
     * Reconstructs the raw text of the document from a list of blocks.
     */
    public fun reconstructText(blocks: List<EditorBlock>): String {
        return blocks.joinToString("\n") { block ->
            when (val type = block.type) {
                is BlockType.Paragraph -> block.text
                is BlockType.Heading -> "${"#".repeat(type.level)} ${block.text}"
                is BlockType.ListItem -> when (type.itemType) {
                    ListItemType.Bullet -> "- ${block.text}"
                    ListItemType.Ordered -> "1. ${block.text}"
                    ListItemType.Task -> if (type.checked == true) "- [x] ${block.text}" else "- [ ] ${block.text}"
                }
                is BlockType.CodeBlock -> "```${type.language}\n${block.text}\n```"
                is BlockType.Blockquote -> block.text.lines().joinToString("\n") { "> $it" }
                is BlockType.Callout -> "> [!${type.flavor.name.uppercase()}]\n" + block.text.lines().joinToString("\n") { "> $it" }
                is BlockType.Table -> {
                    val headerLine = "| " + type.headers.joinToString(" | ") + " |"
                    val sepLine = "| " + type.headers.joinToString(" | ") { "---" } + " |"
                    val rowLines = type.rows.map { "| " + it.joinToString(" | ") + " |" }
                    (listOf(headerLine, sepLine) + rowLines).joinToString("\n")
                }
            }
        }
    }
}
