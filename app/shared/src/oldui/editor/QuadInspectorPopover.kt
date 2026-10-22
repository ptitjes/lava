package io.github.ptitjes.lava.oldui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.editor.QuadInspectorState
import io.github.ptitjes.lava.core.editor.QuadPreview
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Anchored Quad Inspector Popover for examining Linked Data entities, IRIs, and emitted RDF quads.
 */
@Composable
public fun QuadInspectorPopover(
    inspectorState: QuadInspectorState,
    eventSink: (DocumentEditorUiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val (badgeTitle, badgeBg, badgeFg, badgeBorder) = when (inspectorState.style) {
        is SpanStyleType.Subject -> QuadBadgeProps("Subject {=}", colors.pillSubjectBackground, colors.pillSubjectForeground, colors.pillSubjectBorder)
        is SpanStyleType.Predicate -> QuadBadgeProps("Predicate {+}", colors.pillPredicateBackground, colors.pillPredicateForeground, colors.pillPredicateBorder)
        is SpanStyleType.ClassAnnotation -> QuadBadgeProps("Class {.}", colors.pillClassBackground, colors.pillClassForeground, colors.pillClassBorder)
        else -> QuadBadgeProps("Annotation", colors.surfaceContainer, colors.textPrimary, colors.borderDefault)
    }

    Box(
        modifier = modifier
            .width(380.dp)
            .shadow(elevation = 12.dp, shape = RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(horizontal = spacing.md, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(badgeBg)
                            .border(1.dp, badgeBorder, RoundedCornerShape(4.dp))
                            .padding(horizontal = spacing.xs, vertical = 2.dp)
                    ) {
                        Text(
                            text = badgeTitle,
                            style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = badgeFg,
                        )
                    }
                    Text(
                        text = "Linked Data Inspector",
                        style = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        modifier = Modifier.padding(start = spacing.sm),
                    )
                }

                // Close Button
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable { eventSink(DocumentEditorUiEvent.CloseQuadInspector) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "✕",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                }
            }

            // Entity Details
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.md)
            ) {
                // Text carrier
                Row(modifier = Modifier.padding(bottom = spacing.xs)) {
                    Text(
                        text = "Text Carrier: ",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                    Text(
                        text = "\"${inspectorState.textCarrier}\"",
                        style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                    )
                }

                // IRI declaration
                val iriText = when (val style = inspectorState.style) {
                    is SpanStyleType.Subject -> style.iri
                    is SpanStyleType.Predicate -> "${style.iri} [${style.predicate}]"
                    is SpanStyleType.ClassAnnotation -> style.className
                    else -> ""
                }
                if (iriText.isNotEmpty()) {
                    Row(modifier = Modifier.padding(bottom = spacing.sm)) {
                        Text(
                            text = "IRI: ",
                            style = typography.labelSmall,
                            color = colors.textMuted,
                        )
                        Text(
                            text = iriText,
                            style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = colors.accentPrimary,
                        )
                    }
                }

                // Emitted RDF Quads Preview Section
                Text(
                    text = "EMITTED RDF QUADS (${inspectorState.emittedQuads.size})",
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = spacing.xs, bottom = spacing.xs),
                )

                if (inspectorState.emittedQuads.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceContainer, RoundedCornerShape(4.dp))
                            .padding(spacing.sm),
                    ) {
                        Text(
                            text = "0 quads emitted (carrier tombstoned or empty)",
                            style = typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceContainer, RoundedCornerShape(4.dp))
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                            .padding(spacing.xs)
                    ) {
                        for ((qIdx, quad) in inspectorState.emittedQuads.withIndex()) {
                            QuadRow(quad = quad, isLast = qIdx == inspectorState.emittedQuads.size - 1)
                        }
                    }
                }
            }
        }
    }
}

private data class QuadBadgeProps(
    val title: String,
    val bg: androidx.compose.ui.graphics.Color,
    val fg: androidx.compose.ui.graphics.Color,
    val border: androidx.compose.ui.graphics.Color,
)

@Composable
private fun QuadRow(
    quad: QuadPreview,
    isLast: Boolean,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "<s> ${quad.subject}",
                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.pillSubjectForeground,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = " <p> ${quad.predicate}",
                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.pillPredicateForeground,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = " <o> ${quad.obj}",
                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.pillClassForeground,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = " <g> [${quad.graph}]",
                style = typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.textMuted,
            )
        }
    }
}
