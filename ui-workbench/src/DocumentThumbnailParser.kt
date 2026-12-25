package io.github.ptitjes.lava.ui.workbench

import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.base.ParsedRichSpan
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.md.WrapperStepProjection
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTypography

internal fun prepareThumbnailDocument(
    previewText: String,
    docTypeId: String?,
    colors: LavaColors,
    typography: LavaTypography,
    existingParsed: ParsedThumbnailDocument? = null,
): PreparedThumbnailDocument {
    val parsed =
        if (
            existingParsed != null &&
                existingParsed.matches(previewText = previewText, docTypeId = docTypeId)
        ) {
            existingParsed
        } else {
            ParsedThumbnailDocument(
                sourceText = previewText,
                sourceHash = previewText.hashCode(),
                docTypeId = docTypeId,
                blocks = parseThumbnailBlocks(previewText = previewText, docTypeId = docTypeId),
            )
        }

    val preparedBlocks =
        if (parsed.blocks.isEmpty()) {
            emptyList()
        } else {
            parsed.blocks.map { block ->
                PreparedThumbnailBlock(block = block, colors = colors, typography = typography)
            }
        }

    return PreparedThumbnailDocument(
        parsed = parsed,
        colors = colors,
        typography = typography,
        blocks = preparedBlocks,
    )
}

internal fun parseThumbnailBlocks(
    previewText: String,
    docTypeId: String?,
): List<ThumbnailBlock> {
    val sliced = sliceThumbnailPrefix(previewText)
    return when (docTypeId) {
        DocTypeIds.TEXT -> parseTextThumbnailBlocks(sliced)
        DocTypeIds.MARKDOWN_LD ->
            projectThumbnailBlocks(
                parsed = MDLDCodec.parseMdLdBlocks(sliced),
                mdBlockOf = { it.block.markdown },
                plainTextOf = { it.plainText },
                spansOf = { entry -> entry.inlineSpans.map(::toMdLdThumbnailSpan) },
            )
        else ->
            projectThumbnailBlocks(
                parsed = MarkdownCodec.parseBlocks(sliced),
                mdBlockOf = { it.block },
                plainTextOf = { it.plainText },
                spansOf = { entry ->
                    entry.inlineSpans.map { span ->
                        ThumbnailInlineSpan(
                            start = span.start,
                            end = span.end,
                            style = span.attributes.style,
                        )
                    }
                },
            )
    }
}

internal fun sliceThumbnailPrefix(previewText: String): String {
    if (previewText.length <= MAX_THUMBNAIL_PARSE_CHARS) return previewText
    val blankLineIndex = previewText.indexOf("\n\n", startIndex = MAX_THUMBNAIL_PARSE_CHARS)
    if (
        blankLineIndex >= 0 &&
            blankLineIndex <= MAX_THUMBNAIL_PARSE_CHARS + THUMBNAIL_PARAGRAPH_LOOKAHEAD_CHARS
    ) {
        return previewText.substring(0, blankLineIndex)
    }
    val newlineIndex = previewText.indexOf('\n', startIndex = MAX_THUMBNAIL_PARSE_CHARS)
    return if (newlineIndex >= 0) previewText.substring(0, newlineIndex) else previewText
}

private fun parseTextThumbnailBlocks(previewText: String): List<ThumbnailBlock> =
    listOf(
        ThumbnailBlock(
            kind = MdBlockKind.Paragraph,
            plainText = previewText,
            inlineSpans = emptyList(),
            openedCallout = null,
            activeCallout = null,
            blockquoteDepths = emptyList(),
            gutters = emptyList(),
            isQuoteOnly = false,
            hasWrappers = false,
        ),
    )

private inline fun <T> projectThumbnailBlocks(
    parsed: List<T>,
    mdBlockOf: (T) -> MdBlock,
    plainTextOf: (T) -> String,
    spansOf: (T) -> List<ThumbnailInlineSpan>,
): List<ThumbnailBlock> {
    if (parsed.isEmpty()) return emptyList()
    val result = ArrayList<ThumbnailBlock>(parsed.size)
    var previousWrappers: List<MdBlockWrapper>? = null
    for (index in parsed.indices) {
        val entry = parsed[index]
        val mdBlock = mdBlockOf(entry)
        val projection =
            WrapperProjection.projectBlock(
                blockIndex = index,
                attributes = mdBlock,
                previousWrappers = previousWrappers,
            )
        previousWrappers = mdBlock.wrappers
        val rawSpans = spansOf(entry)
        val spans = if (rawSpans.isEmpty()) emptyList() else sortThumbnailSpansIfNeeded(rawSpans)
        result.add(
            createThumbnailBlock(
                kind = mdBlock.kind,
                plainText = plainTextOf(entry),
                inlineSpans = spans,
                steps = projection.steps,
            ),
        )
    }
    return result
}

private fun toMdLdThumbnailSpan(span: ParsedRichSpan<MdLdSpan>): ThumbnailInlineSpan =
    when (val attr = span.attributes) {
        is MdLdSpan.Formatting ->
            ThumbnailInlineSpan(start = span.start, end = span.end, style = attr.style)
        is MdLdSpan.Semantic ->
            ThumbnailInlineSpan(
                start = span.start,
                end = span.end,
                semanticRole = attr.payload.semanticRole,
            )
    }

private fun sortThumbnailSpansIfNeeded(
    spans: List<ThumbnailInlineSpan>,
): List<ThumbnailInlineSpan> {
    if (spans.size <= 1) return spans
    var seenNonHighlightAfterHighlight = false
    var seenHighlight = false
    for (span in spans) {
        if (span.style is MdSpanStyle.Highlight) {
            seenHighlight = true
        } else if (seenHighlight) {
            seenNonHighlightAfterHighlight = true
            break
        }
    }
    return if (seenNonHighlightAfterHighlight) {
        spans.sortedBy { span -> if (span.style is MdSpanStyle.Highlight) 1 else 0 }
    } else {
        spans
    }
}

private fun createThumbnailBlock(
    kind: MdBlockKind,
    plainText: String,
    inlineSpans: List<ThumbnailInlineSpan>,
    steps: List<WrapperStepProjection>,
): ThumbnailBlock {
    if (steps.isEmpty()) {
        return ThumbnailBlock(
            kind = kind,
            plainText = plainText,
            inlineSpans = inlineSpans,
            openedCallout = null,
            activeCallout = null,
            blockquoteDepths = emptyList(),
            gutters = emptyList(),
            isQuoteOnly = false,
            hasWrappers = false,
        )
    }

    val wrapperInfo = extractThumbnailWrapperInfo(steps)
    return ThumbnailBlock(
        kind = kind,
        plainText = plainText,
        inlineSpans = inlineSpans,
        openedCallout = wrapperInfo.openedCallout,
        activeCallout = wrapperInfo.activeCallout,
        blockquoteDepths = wrapperInfo.blockquoteDepths,
        gutters = wrapperInfo.gutters,
        isQuoteOnly =
            wrapperInfo.blockquoteDepths.isNotEmpty() && wrapperInfo.activeCallout == null,
        hasWrappers = true,
    )
}

private class ThumbnailWrapperInfo(
    val openedCallout: MdCalloutKind?,
    val activeCallout: MdCalloutKind?,
    val blockquoteDepths: List<Int>,
    val gutters: List<ThumbnailGutter>,
)

private fun extractThumbnailWrapperInfo(steps: List<WrapperStepProjection>): ThumbnailWrapperInfo {
    var openedCallout: MdCalloutKind? = null
    var activeCallout: MdCalloutKind? = null
    val blockquoteDepths = ArrayList<Int>()
    val gutters = ArrayList<ThumbnailGutter>(steps.size)

    for (step in steps) {
        when (val wrapper = step.wrapper) {
            is MdBlockWrapper.Callout -> {
                if (openedCallout == null && step.opensNewContainer) {
                    openedCallout = wrapper.kind
                }
                activeCallout = wrapper.kind
            }
            is MdBlockWrapper.Blockquote -> {
                blockquoteDepths.add(step.depth)
                gutters.add(ThumbnailGutter.BlockquoteSpacer)
            }
            is MdBlockWrapper.ListItem -> appendListItemGutters(gutters, wrapper, step)
        }
    }

    return ThumbnailWrapperInfo(
        openedCallout = openedCallout,
        activeCallout = activeCallout,
        blockquoteDepths = blockquoteDepths.ifEmpty { emptyList() },
        gutters = gutters.ifEmpty { emptyList() },
    )
}

private fun appendListItemGutters(
    gutters: MutableList<ThumbnailGutter>,
    wrapper: MdBlockWrapper.ListItem,
    step: WrapperStepProjection,
) {
    if (step.depth > 0) {
        gutters.add(ThumbnailGutter.ListIndentSpacer(step.depth))
    }
    if (!step.opensNewContainer) {
        gutters.add(ThumbnailGutter.ListContinuationSpacer)
        return
    }
    gutters.add(
        when (wrapper.kind) {
            MdListKind.Bullet -> ThumbnailGutter.BulletMarker
            MdListKind.Ordered -> ThumbnailGutter.OrderedMarker(wrapper.ordinal ?: 1)
            MdListKind.Task -> ThumbnailGutter.TaskMarker(wrapper.checked == true)
        },
    )
}
