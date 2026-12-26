package io.github.ptitjes.lava.core.editor.style

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.md.BlockWrapperProjection
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import kotlin.test.assertEquals

val RichTextStyleProvidersTest by testSuite {
    testSuite("MarkdownStyleProvider and MdLdStyleProvider projection parity") {
        test("MarkdownStyleProvider matches full WrapperProjection and ordered list numbering.") {
            val md =
                """
                # Title

                Intro paragraph

                5. Fifth item

                    Continuation inside fifth
                    1. Nested one
                    2. Nested two
                6. Sixth item

                Break paragraph

                1. New list one
                2. New list two

                - Bullet one
                - Bullet two
                """
                    .trimIndent()

            val rope = MarkdownCodec.parse("peer-a", md).currentView
            val allBlocks = rope.blocks
            val fullProjections = WrapperProjection.project(allBlocks.map { it.attributes })

            for (block in allBlocks) {
                val styled = MarkdownStyleProvider.provideStyledRuns(rope, block)
                assertEquals(fullProjections[block.blockIndex], styled.wrapperProjection)
                assertEquals(
                    referenceOrderedItemNumber(fullProjections, block.blockIndex),
                    styled.orderedItemNumber,
                )
            }

            assertEquals(5, orderedNumberForText(rope.blocks, rope::text, "Fifth item") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(null, orderedNumberForText(rope.blocks, rope::text, "Continuation inside fifth") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(1, orderedNumberForText(rope.blocks, rope::text, "Nested one") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(2, orderedNumberForText(rope.blocks, rope::text, "Nested two") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(6, orderedNumberForText(rope.blocks, rope::text, "Sixth item") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(1, orderedNumberForText(rope.blocks, rope::text, "New list one") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(2, orderedNumberForText(rope.blocks, rope::text, "New list two") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
            assertEquals(null, orderedNumberForText(rope.blocks, rope::text, "Bullet one") {
                MarkdownStyleProvider.provideStyledRuns(rope, it).orderedItemNumber
            })
        }

        test("MdLdStyleProvider matches full WrapperProjection and ordered list numbering.") {
            val mdld =
                """
                3. Third
                    1. Child one
                    2. Child two
                4. Fourth

                Separator

                1. Restarted
                """
                    .trimIndent()

            val rope = MDLDCodec.parse("peer-a", mdld).currentView
            val allBlocks = rope.blocks
            val fullProjections = WrapperProjection.project(allBlocks.map { it.attributes })

            for (block in allBlocks) {
                val styled = MdLdStyleProvider.provideStyledRuns(rope, block)
                assertEquals(fullProjections[block.blockIndex], styled.wrapperProjection)
                assertEquals(
                    referenceOrderedItemNumber(fullProjections, block.blockIndex),
                    styled.orderedItemNumber,
                )
            }
        }
    }
}

private fun <B> orderedNumberForText(
    blocks: List<BlockRange<B>>,
    textOf: (IntRange) -> String,
    expectedText: String,
    numberOf: (BlockRange<B>) -> Int?,
): Int? {
    val block = blocks.first { textOf(it.charRange) == expectedText }
    return numberOf(block)
}

private fun referenceOrderedItemNumber(
    projections: List<BlockWrapperProjection>,
    targetBlockIndex: Int,
): Int? {
    val targetProj = projections.getOrNull(targetBlockIndex) ?: return null
    val lastStep = targetProj.steps.lastOrNull() ?: return null
    val listWrapper = lastStep.wrapper as? MdBlockWrapper.ListItem ?: return null
    if (listWrapper.kind != MdListKind.Ordered || !lastStep.opensNewContainer) return null

    val targetDepth = lastStep.depth
    val targetParentIds = targetProj.wrappers.subList(0, targetDepth).map { it.id }

    var count = 0
    for (i in 0..targetBlockIndex) {
        val p = projections[i]
        if (p.wrappers.size <= targetDepth) {
            count = 0
            continue
        }
        val parentIds = p.wrappers.subList(0, targetDepth).map { it.id }
        if (parentIds != targetParentIds) {
            count = 0
            continue
        }
        val step = p.steps[targetDepth]
        val w = step.wrapper as? MdBlockWrapper.ListItem
        if (w == null || w.kind != MdListKind.Ordered) {
            count = 0
            continue
        }
        if (step.opensNewContainer) {
            count = if (count == 0) (w.ordinal ?: 1) else count + 1
        }
    }
    return count.takeIf { it > 0 }
}
