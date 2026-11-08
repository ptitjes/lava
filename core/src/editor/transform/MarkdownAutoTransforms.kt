package io.github.ptitjes.lava.core.editor.transform

import io.github.ptitjes.lava.core.editor.model.AutoTransformRecord
import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.EditorBlock
import io.github.ptitjes.lava.core.editor.model.EditorSpan
import io.github.ptitjes.lava.core.editor.model.ListItemType
import io.github.ptitjes.lava.core.editor.model.SpanStyleType

/**
 * Engine for detecting and executing Markdown inline/prefix auto-transformations and performing
 * instantaneous Backspace reversions.
 */
public object MarkdownAutoTransforms {

    public sealed interface PrefixTransformResult {
        public data class Transformed(
            val record: AutoTransformRecord.BlockPrefix,
            val strippedPrefix: String,
            val remainingText: String,
            val newType: BlockType,
        ) : PrefixTransformResult

        public data object NoMatch : PrefixTransformResult
    }

    public sealed interface InlineDelimiterResult {
        public data class Transformed(
            val record: AutoTransformRecord.InlineDelimiter,
            val newDocText: String,
            val newSpan: EditorSpan,
            val newCaretOffset: Int,
            val contentStart: Int,
            val content: String,
        ) : InlineDelimiterResult

        public data object NoMatch : InlineDelimiterResult
    }

    /**
     * Checks whether the typed text or space at [offsetInBlock] within [block] triggers a Markdown
     * block prefix transformation.
     */
    public fun checkBlockPrefixTransform(
        block: EditorBlock,
        offsetInBlock: Int,
        insertedText: String = "",
    ): PrefixTransformResult {
        if (block.type !is BlockType.Paragraph) return PrefixTransformResult.NoMatch

        val text = block.text
        val clampedOffset = offsetInBlock.coerceIn(0, text.length)
        val textBefore = text.substring(0, clampedOffset) + insertedText
        val textAfter = text.substring(clampedOffset)

        // 1. Heading (# to ######)
        val headingRegex = Regex("""^(#{1,6})\s$""")
        val headingMatch = headingRegex.matchEntire(textBefore)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length
            val prefix = headingMatch.value
            return PrefixTransformResult.Transformed(
                record =
                    AutoTransformRecord.BlockPrefix(
                        blockId = block.id,
                        prefix = prefix,
                        previousType = block.type,
                        transformedType = BlockType.Heading(level),
                        offsetInDoc = block.docStartIndex,
                    ),
                strippedPrefix = prefix,
                remainingText = textAfter,
                newType = BlockType.Heading(level),
            )
        }

        // 2. Task list (- [ ] or - [x] or * [ ])
        val taskRegex = Regex("""^([-*+]\s*\[([ xX])\])\s$""")
        val taskMatch = taskRegex.matchEntire(textBefore)
        if (taskMatch != null) {
            val isChecked = taskMatch.groupValues[2].lowercase() == "x"
            val prefix = taskMatch.value
            val newType = BlockType.ListItem(itemType = ListItemType.Task, checked = isChecked)
            return PrefixTransformResult.Transformed(
                record =
                    AutoTransformRecord.BlockPrefix(
                        blockId = block.id,
                        prefix = prefix,
                        previousType = block.type,
                        transformedType = newType,
                        offsetInDoc = block.docStartIndex,
                    ),
                strippedPrefix = prefix,
                remainingText = textAfter,
                newType = newType,
            )
        }

        // 3. Bullet list (- or * or +)
        val bulletRegex = Regex("""^([-*+])\s$""")
        val bulletMatch = bulletRegex.matchEntire(textBefore)
        if (bulletMatch != null) {
            val prefix = bulletMatch.value
            val newType = BlockType.ListItem(itemType = ListItemType.Bullet)
            return PrefixTransformResult.Transformed(
                record =
                    AutoTransformRecord.BlockPrefix(
                        blockId = block.id,
                        prefix = prefix,
                        previousType = block.type,
                        transformedType = newType,
                        offsetInDoc = block.docStartIndex,
                    ),
                strippedPrefix = prefix,
                remainingText = textAfter,
                newType = newType,
            )
        }

        // 4. Ordered list (1. or 2. etc.)
        val orderedRegex = Regex("""^(\d+\.)\s$""")
        val orderedMatch = orderedRegex.matchEntire(textBefore)
        if (orderedMatch != null) {
            val prefix = orderedMatch.value
            val newType = BlockType.ListItem(itemType = ListItemType.Ordered)
            return PrefixTransformResult.Transformed(
                record =
                    AutoTransformRecord.BlockPrefix(
                        blockId = block.id,
                        prefix = prefix,
                        previousType = block.type,
                        transformedType = newType,
                        offsetInDoc = block.docStartIndex,
                    ),
                strippedPrefix = prefix,
                remainingText = textAfter,
                newType = newType,
            )
        }

        // 5. Blockquote (> )
        if (textBefore == "> ") {
            val newType = BlockType.Blockquote
            return PrefixTransformResult.Transformed(
                record =
                    AutoTransformRecord.BlockPrefix(
                        blockId = block.id,
                        prefix = "> ",
                        previousType = block.type,
                        transformedType = newType,
                        offsetInDoc = block.docStartIndex,
                    ),
                strippedPrefix = "> ",
                remainingText = textAfter,
                newType = newType,
            )
        }

        // 6. CodeBlock (```)
        if (textBefore == "```") {
            val newType = BlockType.CodeBlock()
            return PrefixTransformResult.Transformed(
                record =
                    AutoTransformRecord.BlockPrefix(
                        blockId = block.id,
                        prefix = "```",
                        previousType = block.type,
                        transformedType = newType,
                        offsetInDoc = block.docStartIndex,
                    ),
                strippedPrefix = "```",
                remainingText = textAfter,
                newType = newType,
            )
        }

        return PrefixTransformResult.NoMatch
    }

    /**
     * Checks whether an inline delimiter pair (e.g. `**bold**`, `*italic*`, `` `code` ``,
     * `~~strike~~`) has just been closed at [docOffset] in [docText].
     */
    public fun checkInlineDelimiterTransform(
        docText: String,
        docOffset: Int,
    ): InlineDelimiterResult {
        if (docOffset <= 0 || docOffset > docText.length) return InlineDelimiterResult.NoMatch

        val textBefore = docText.substring(0, docOffset)
        val textAfter = docText.substring(docOffset)

        // Delimiter patterns to check in priority order
        val delimiterRules =
            listOf(
                Triple("**", "**", SpanStyleType.Bold),
                Triple("__", "__", SpanStyleType.Bold),
                Triple("~~", "~~", SpanStyleType.Strikethrough),
                Triple("`", "`", SpanStyleType.InlineCode),
                Triple("*", "*", SpanStyleType.Italic),
                Triple("_", "_", SpanStyleType.Italic),
            )

        for ((openDelim, closeDelim, style) in delimiterRules) {
            if (textBefore.endsWith(closeDelim)) {
                val endOfContent = textBefore.length - closeDelim.length
                val searchSub = textBefore.substring(0, endOfContent)
                val startOfOpen = searchSub.lastIndexOf(openDelim)

                if (startOfOpen != -1) {
                    // Check that opening delimiter isn't escaped or preceded by the same delimiter
                    if (openDelim.length == 1) {
                        val beforeOpen = if (startOfOpen > 0) searchSub[startOfOpen - 1] else null
                        if (beforeOpen == openDelim[0])
                            continue // Part of a double delimiter (e.g. **)
                    }

                    val contentStart = startOfOpen + openDelim.length
                    val content = searchSub.substring(contentStart)

                    // Content must not be empty and must not start/end with spaces
                    if (
                        content.isNotEmpty() && !content.startsWith(" ") && !content.endsWith(" ")
                    ) {
                        val spanId = "span-auto-${(100000..999999).random()}"
                        val newDocText = docText.substring(0, startOfOpen) + content + textAfter
                        val spanStart = startOfOpen
                        val spanEnd = startOfOpen + content.length
                        val newCaretOffset = spanEnd

                        val record =
                            AutoTransformRecord.InlineDelimiter(
                                spanId = spanId,
                                prefixDelimiter = openDelim,
                                suffixDelimiter = closeDelim,
                                textStartInDoc = spanStart,
                                textLength = content.length,
                                style = style,
                            )

                        val span =
                            EditorSpan(
                                spanId = spanId,
                                start = spanStart,
                                end = spanEnd,
                                style = style,
                            )

                        return InlineDelimiterResult.Transformed(
                            record = record,
                            newDocText = newDocText,
                            newSpan = span,
                            newCaretOffset = newCaretOffset,
                            contentStart = startOfOpen,
                            content = content,
                        )
                    }
                }
            }
        }

        return InlineDelimiterResult.NoMatch
    }
}
