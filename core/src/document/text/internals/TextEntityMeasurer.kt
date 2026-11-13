package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.util.rope.Measurer

internal object TextEntityMeasurer : Measurer<TextEntity, TextMetric> {
    override fun measure(element: TextEntity): TextMetric {
        if (element.deleted) {
            return TextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
                openedBlockIds = emptySet(),
                maxTag = element.tag,
            )
        }
        val isNewline = if (element.char == '\n') 1 else 0
        val openedBlocks = if (isNewline == 1) setOf(BlockId(element.id)) else emptySet()
        return TextMetric(
            entityCount = 1,
            charCount = 1,
            newlineCount = isNewline,
            blockCount = isNewline,
            openedBlockIds = openedBlocks,
            maxTag = element.tag,
        )
    }
}
