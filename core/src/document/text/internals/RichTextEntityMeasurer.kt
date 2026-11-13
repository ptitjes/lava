package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.RichTextItem
import io.github.ptitjes.lava.core.document.text.base.SpanAnchorType
import io.github.ptitjes.lava.core.document.util.rope.Measurer

internal object RichTextEntityMeasurer : Measurer<RichTextEntity, RichTextMetric> {
    override fun measure(element: RichTextEntity): RichTextMetric {
        if (element.deleted) {
            return RichTextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
                startSpanIds = emptySet(),
                endSpanIds = emptySet(),
                openedBlockIds = emptySet(),
                maxTag = element.tag,
            )
        }
        return when (val item = element.item) {
            is RichTextItem.Text -> {
                val isNewline = if (item.char == '\n') 1 else 0
                RichTextMetric(
                    entityCount = 1,
                    charCount = 1,
                    newlineCount = isNewline,
                    blockCount = 0,
                    startSpanIds = emptySet(),
                    endSpanIds = emptySet(),
                    openedBlockIds = emptySet(),
                    maxTag = element.tag,
                )
            }
            is RichTextItem.BlockBreak ->
                RichTextMetric(
                    entityCount = 1,
                    charCount = 1,
                    newlineCount = 1,
                    blockCount = 1,
                    startSpanIds = emptySet(),
                    endSpanIds = emptySet(),
                    openedBlockIds = setOf(BlockId(element.id)),
                    maxTag = element.tag,
                )
            is RichTextItem.SpanAnchor ->
                when (item.type) {
                    SpanAnchorType.Start ->
                        RichTextMetric(
                            entityCount = 1,
                            charCount = 0,
                            newlineCount = 0,
                            blockCount = 0,
                            startSpanIds = setOf(item.spanId),
                            endSpanIds = emptySet(),
                            openedBlockIds = emptySet(),
                            maxTag = element.tag,
                        )
                    SpanAnchorType.End ->
                        RichTextMetric(
                            entityCount = 1,
                            charCount = 0,
                            newlineCount = 0,
                            blockCount = 0,
                            startSpanIds = emptySet(),
                            endSpanIds = setOf(item.spanId),
                            openedBlockIds = emptySet(),
                            maxTag = element.tag,
                        )
                }
        }
    }
}
