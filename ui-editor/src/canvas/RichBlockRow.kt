package io.github.ptitjes.lava.ui.editor.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.editor.layout.IncrementalLayoutCache
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.popover.CodeBlockHeaderBar
import io.github.ptitjes.lava.ui.editor.toolbar.CalloutIcon
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.theme.LavaTypography

/**
 * Renders a single virtualized rich block (`MdBlock` or `MdLdBlock`), wrapping [BlockTextCanvas]
 * with:
 * - Outer `WrapperProjection` chrome (`ListItem` bullets/numbers/checkboxes, continuous
 *   `Blockquote` left accent bars, and `Callout` cards with header banners only on
 *   `opensContainerAt(d) == true`)
 * - `BlockKind` typography (`Heading(1..6)`, `Paragraph`, `CodeBlock(language)` with
 *   [CodeBlockHeaderBar], `HorizontalRule` divider)
 * - Optional Stage 3 `[prefix] <IRI>` declaration pill or block-level `MDLDPayload` gutter badge.
 */
@Composable
internal fun RichBlockRow(
    blockId: BlockId,
    blockIndex: Int,
    charRange: IntRange,
    blockText: String,
    styledRuns: BlockStyledRuns,
    selection: EditorSelection,
    editorMode: EditorMode,
    imeOverlay: BlockImeOverlay?,
    layoutCache: IncrementalLayoutCache<Any, Any>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onToggleTaskChecked: (BlockId) -> Unit,
    onOpenCodeLanguagePicker: (BlockId) -> Unit,
    onCopyCodeBlock: (String) -> Unit,
    onClickBlockLdBadge: ((BlockId, MdLdPayload) -> Unit)? = null,
    highlightedSpanId: SpanId? = null,
    highlightPulseAlpha: Float = 0f,
    isBlockPulsed: Boolean = false,
    caretAlphaProvider: () -> Float = { 1f },
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val proj = styledRuns.wrapperProjection
    val steps = proj?.steps.orEmpty()

    // Check if any step opens a Callout banner
    val openedCalloutStep = steps.firstOrNull {
        it.wrapper is MdBlockWrapper.Callout && it.opensNewContainer
    }
    val activeCalloutStep = steps.lastOrNull { it.wrapper is MdBlockWrapper.Callout }
    val calloutKind = (activeCalloutStep?.wrapper as? MdBlockWrapper.Callout)?.kind
    val calloutAccent = calloutKind?.let { calloutAccentColor(it, colors) }
    val blockquoteSteps = steps.filter { it.wrapper is MdBlockWrapper.Blockquote }
    val isBlockquote = blockquoteSteps.isNotEmpty()
    val isListItem = steps.any { it.wrapper is MdBlockWrapper.ListItem }
    val heading = styledRuns.blockKind as? MdBlockKind.Heading

    val pulseModifier =
        if (isBlockPulsed && highlightPulseAlpha > 0.01f) {
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(spacing.xs))
                .background(colors.accentPrimary.copy(alpha = 0.12f * highlightPulseAlpha))
                .border(
                    1.5.dp,
                    colors.accentPrimary.copy(alpha = 0.45f * highlightPulseAlpha),
                    RoundedCornerShape(spacing.xs),
                )
        } else {
            modifier.fillMaxWidth()
        }

    val containerBgMod =
        if (calloutAccent != null) {
            pulseModifier
                .padding(vertical = spacing.xs + 2.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(calloutAccent.copy(alpha = 0.08f))
                .border(1.dp, calloutAccent.copy(alpha = 0.3f), RoundedCornerShape(6.dp))
                .padding(
                    start = spacing.sm,
                    end = spacing.sm,
                    top = spacing.sm,
                    bottom = spacing.sm,
                )
        } else if (isBlockquote) {
            val quoteColor = colors.accentPrimary.copy(alpha = 0.65f)
            val quotePad = if (isListItem) spacing.xxs else spacing.xs
            pulseModifier.padding(vertical = quotePad).drawBehind {
                for (step in blockquoteSteps) {
                    val barX = (step.depth * 14).dp.toPx() + 2.dp.toPx()
                    drawRoundRect(
                        color = quoteColor,
                        topLeft = Offset(barX, 0f),
                        size = Size(3.dp.toPx(), size.height),
                        cornerRadius = CornerRadius(1.5.dp.toPx()),
                    )
                }
            }
        } else if (heading != null) {
            val topPad =
                if (blockIndex == 0) {
                    spacing.none
                } else {
                    when (heading.level) {
                        1 -> spacing.xxl // 24.dp
                        2 -> spacing.xl // 16.dp
                        3 -> spacing.lg // 12.dp
                        4 -> spacing.md // 8.dp
                        5 -> spacing.sm // 6.dp
                        else -> spacing.xs // 4.dp
                    }
                }
            val bottomPad =
                when (heading.level) {
                    1 -> spacing.lg // 12.dp
                    2 -> spacing.lg // 12.dp
                    3 -> spacing.md // 8.dp
                    else -> spacing.xs // 4.dp
                }
            pulseModifier.padding(top = topPad, bottom = bottomPad)
        } else if (isListItem) {
            pulseModifier.padding(vertical = spacing.xxs)
        } else {
            pulseModifier.padding(vertical = spacing.xs)
        }

    Row(
        modifier = containerBgMod,
        verticalAlignment = Alignment.Top,
    ) {
        // 1. Render wrapper indentation, continuous quote/callout bars, and list markers
        for (step in steps) {
            when (val w = step.wrapper) {
                is MdBlockWrapper.Blockquote -> {
                    Spacer(modifier = Modifier.width(14.dp))
                }
                is MdBlockWrapper.Callout -> {
                    // Callout styling is handled by containerBgMod and callout header banner
                }
                is MdBlockWrapper.ListItem -> {
                    if (step.depth > 0) {
                        Spacer(modifier = Modifier.width((step.depth * 16).dp))
                    }
                    if (step.opensNewContainer) {
                        ListMarkerGutter(
                            blockId = blockId,
                            listWrapper = w,
                            orderedNumber = styledRuns.orderedItemNumber,
                            editorMode = editorMode,
                            onToggleTask = { onToggleTaskChecked(blockId) },
                        )
                    } else {
                        // Continuation block inside the same ListItem WrapperId: indent without
                        // repeating marker!
                        Spacer(modifier = Modifier.width(24.dp))
                    }
                }
            }
        }

        // 2. Inner block column (Callout header if opening, Block LD badge, and Leaf BlockKind)
        Column(modifier = Modifier.weight(1f)) {
            if (openedCalloutStep != null) {
                val cw = openedCalloutStep.wrapper as MdBlockWrapper.Callout
                val cColor = calloutAccentColor(cw.kind, colors)
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(bottom = 2.dp)
                            .testTag("callout_header_${cw.kind.name.lowercase()}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    CalloutIcon(
                        kind = cw.kind,
                        tint = cColor,
                        size = 14.dp,
                    )
                    LavaText(
                        text = cw.kind.name.uppercase(),
                        style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = cColor,
                    )
                }
            }

            // Stage 3 block-level LD badge (`{=IRI .Class}`)
            val blockLd = styledRuns.blockLdPayload
            if (blockLd != null) {
                BlockLdGutterBadge(
                    blockId = blockId,
                    payload = blockLd,
                    layoutRegistry = layoutRegistry,
                    onClick = { onClickBlockLdBadge?.invoke(blockId, blockLd) },
                )
            }

            // Stage 3 `[prefix] <IRI>` prefix declaration block
            val prefixDecl = styledRuns.blockPrefixDeclaration
            if (prefixDecl != null && blockText.isBlank()) {
                PrefixDeclarationCard(
                    prefix = prefixDecl.first,
                    namespaceIri = prefixDecl.second,
                )
            } else {
                when (val kind = styledRuns.blockKind) {
                    is MdBlockKind.HorizontalRule -> {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Box(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .padding(vertical = spacing.md)
                                        .height(1.5.dp)
                                        .background(colors.borderDefault)
                                        .testTag("horizontal_rule_$blockIndex"),
                            )
                            BlockTextCanvas(
                                blockId = blockId,
                                blockIndex = blockIndex,
                                charRange = charRange,
                                blockText = blockText,
                                styledRuns = styledRuns,
                                textStyle = typography.bodyMedium,
                                selection = selection,
                                editorMode = editorMode,
                                imeOverlay = imeOverlay,
                                layoutCache = layoutCache,
                                layoutRegistry = layoutRegistry,
                                highlightedSpanId = highlightedSpanId,
                                highlightPulseAlpha = highlightPulseAlpha,
                                caretAlphaProvider = caretAlphaProvider,
                            )
                        }
                    }
                    is MdBlockKind.CodeBlock -> {
                        Column(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.surfaceContainer)
                                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(6.dp))
                                    .padding(
                                        start = spacing.sm,
                                        end = spacing.sm,
                                        top = spacing.xs,
                                        bottom = spacing.sm,
                                    )
                                    .testTag("code_block_container_$blockIndex"),
                        ) {
                            CodeBlockHeaderBar(
                                blockId = blockId,
                                language = kind.language,
                                mode = editorMode,
                                layoutRegistry = layoutRegistry,
                                onOpenLanguagePicker = { onOpenCodeLanguagePicker(blockId) },
                                onCopyCode = { onCopyCodeBlock(blockText) },
                            )
                            BlockTextCanvas(
                                blockId = blockId,
                                blockIndex = blockIndex,
                                charRange = charRange,
                                blockText = blockText,
                                styledRuns = styledRuns,
                                textStyle = typography.codeMono,
                                selection = selection,
                                editorMode = editorMode,
                                imeOverlay = imeOverlay,
                                layoutCache = layoutCache,
                                layoutRegistry = layoutRegistry,
                                highlightedSpanId = highlightedSpanId,
                                highlightPulseAlpha = highlightPulseAlpha,
                                caretAlphaProvider = caretAlphaProvider,
                            )
                        }
                    }
                    else -> {
                        val blockTextStyle = resolveBlockTextStyle(kind, typography)
                        val placeholder =
                            if (
                                blockIndex == 0 &&
                                    blockText.isEmpty() &&
                                    editorMode == EditorMode.Edit
                            ) {
                                when (kind) {
                                    is MdBlockKind.Heading -> "Heading ${kind.level}"
                                    else -> null
                                }
                            } else {
                                null
                            }
                        BlockTextCanvas(
                            blockId = blockId,
                            blockIndex = blockIndex,
                            charRange = charRange,
                            blockText = blockText,
                            styledRuns = styledRuns,
                            textStyle = blockTextStyle,
                            selection = selection,
                            editorMode = editorMode,
                            imeOverlay = imeOverlay,
                            layoutCache = layoutCache,
                            layoutRegistry = layoutRegistry,
                            placeholderText = placeholder,
                            highlightedSpanId = highlightedSpanId,
                            highlightPulseAlpha = highlightPulseAlpha,
                            caretAlphaProvider = caretAlphaProvider,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListMarkerGutter(
    blockId: BlockId,
    listWrapper: MdBlockWrapper.ListItem,
    orderedNumber: Int?,
    editorMode: EditorMode,
    onToggleTask: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    when (listWrapper.kind) {
        MdListKind.Bullet -> {
            Box(
                modifier = Modifier.width(22.dp).height(20.dp).offset(y = (-2).dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    modifier =
                        Modifier.padding(top = 7.5.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.textSecondary),
                )
            }
        }
        MdListKind.Ordered -> {
            Box(
                modifier = Modifier.width(24.dp).height(20.dp),
                contentAlignment = Alignment.TopEnd,
            ) {
                LavaText(
                    text = "${orderedNumber ?: listWrapper.ordinal ?: 1}.",
                    style =
                        typography.bodyLarge.copy(
                            fontWeight = FontWeight.Medium,
                            color = colors.textSecondary,
                        ),
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        MdListKind.Task -> {
            val isChecked = listWrapper.checked == true
            val clickMod =
                if (editorMode == EditorMode.Edit) {
                    Modifier.clickable(onClick = onToggleTask)
                } else {
                    Modifier
                }
            Box(
                modifier = Modifier.width(24.dp).height(20.dp).offset(y = (-1).dp),
                contentAlignment = Alignment.TopStart,
            ) {
                Box(
                    modifier =
                        clickMod
                            .padding(top = 2.5.dp)
                            .size(14.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (isChecked) colors.accentPrimary else colors.surface)
                            .border(
                                1.5.dp,
                                if (isChecked) colors.accentPrimary else colors.borderDefault,
                                RoundedCornerShape(3.dp),
                            )
                            .testTag("task_checkbox_${blockId.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isChecked) {
                        val checkColor = colors.surface
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val strokeWidth = size.minDimension * 0.14f
                            val path =
                                Path().apply {
                                    moveTo(size.width * 0.24f, size.height * 0.51f)
                                    lineTo(size.width * 0.42f, size.height * 0.69f)
                                    lineTo(size.width * 0.76f, size.height * 0.31f)
                                }
                            drawPath(
                                path = path,
                                color = checkColor,
                                style =
                                    Stroke(
                                        width = strokeWidth,
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockLdGutterBadge(
    blockId: BlockId,
    payload: MdLdPayload,
    layoutRegistry: VisibleBlockLayoutRegistry,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val role = payload.semanticRole
    val (bg, border, fg) =
        when (role) {
            MdLdSemanticRole.Subject ->
                Triple(
                    colors.pillSubjectBackground,
                    colors.pillSubjectBorder,
                    colors.pillSubjectForeground,
                )
            MdLdSemanticRole.Predicate ->
                Triple(
                    colors.pillPredicateBackground,
                    colors.pillPredicateBorder,
                    colors.pillPredicateForeground,
                )
            MdLdSemanticRole.ClassAnnotation ->
                Triple(
                    colors.pillClassBackground,
                    colors.pillClassBorder,
                    colors.pillClassForeground,
                )
        }

    val summary = buildString {
        if (payload.iri.isNotEmpty()) {
            append("=")
            append(payload.iri)
        }
        for (cls in payload.typeSpecs.take(2)) {
            if (isNotEmpty()) append(" ")
            append(".")
            append(cls.classIri)
        }
        for (pred in payload.predicates.take(1)) {
            if (isNotEmpty()) append(" ")
            append(pred.predicate)
        }
    }
        .ifEmpty { "LD" }

    Row(
        modifier =
            Modifier.padding(bottom = 2.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(bg)
                .border(1.dp, border, RoundedCornerShape(4.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.xs, vertical = 1.dp)
                .onGloballyPositioned { coords ->
                    layoutRegistry.updateSemanticBadgeCoordinates(blockId, coords)
                }
                .testTag("block_ld_badge_${blockId.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LavaText(
            text = summary,
            style = typography.codeMono.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium),
            color = fg,
        )
    }
}

@Composable
private fun PrefixDeclarationCard(
    prefix: String,
    namespaceIri: String,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                .padding(horizontal = spacing.sm, vertical = 3.dp)
                .testTag("prefix_decl_$prefix"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LavaText(
            text = "@prefix",
            style = typography.codeMono.copy(fontWeight = FontWeight.Bold),
            color = colors.syntaxAnnotation,
        )
        LavaText(
            text = "[$prefix]",
            style = typography.codeMono.copy(fontWeight = FontWeight.SemiBold),
            color = colors.pillSubjectForeground,
        )
        LavaText(
            text = "<$namespaceIri>",
            style = typography.codeMono,
            color = colors.textSecondary,
        )
    }
}

private fun resolveBlockTextStyle(
    kind: MdBlockKind,
    typography: LavaTypography,
): TextStyle =
    when (kind) {
        is MdBlockKind.Heading ->
            when (kind.level) {
                1 -> typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp)
                2 -> typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp)
                3 -> typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 22.sp)
                4 -> typography.bodyLarge.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp)
                5 -> typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                else -> typography.bodySmall.copy(fontWeight = FontWeight.Bold)
            }

        is MdBlockKind.CodeBlock -> typography.codeMono
        else -> typography.bodyLarge
    }

private fun calloutAccentColor(kind: MdCalloutKind, colors: LavaColors): Color =
    when (kind) {
        MdCalloutKind.Note -> colors.accentPrimary
        MdCalloutKind.Tip -> colors.syncSynced
        MdCalloutKind.Info -> colors.pillSubjectForeground
        MdCalloutKind.Warning -> colors.syncConnecting
        MdCalloutKind.Danger -> colors.error
    }
