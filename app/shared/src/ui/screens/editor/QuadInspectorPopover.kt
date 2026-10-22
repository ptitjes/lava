package io.github.ptitjes.lava.ui.screens.editor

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.editor.QuadInspectorState
import io.github.ptitjes.lava.core.editor.QuadPreview
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.*
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Anchored Quad Inspector Popover for examining Linked Data entities, IRIs, and emitted RDF quads.
 */
@Composable
public fun QuadInspectorPopover(
    inspectorState: QuadInspectorState,
    eventSink: (DocumentEditorScreen.Event) -> Unit,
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
            .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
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
                            .padding(horizontal = spacing.xs, vertical = 2.dp),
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
                        .clickable { eventSink(CloseQuadInspector) },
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
                    .padding(spacing.md),
            ) {
                // Text Carrier
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = spacing.xs)) {
                    Text(
                        text = "Carrier:",
                        style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMuted,
                        modifier = Modifier.width(70.dp),
                    )
                    Text(
                        text = "\"${inspectorState.textCarrier}\"",
                        style = typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.textPrimary,
                    )
                }

                // Active IRI
                val entityIri = when (val style = inspectorState.style) {
                    is SpanStyleType.Subject -> style.iri.ifEmpty { "lava:entity/${inspectorState.spanId}" }
                    is SpanStyleType.Predicate -> style.iri.ifEmpty { "lava:entity/${inspectorState.spanId}" }
                    is SpanStyleType.ClassAnnotation -> "lava:entity/${inspectorState.spanId}"
                    is SpanStyleType.Link -> style.url
                    else -> "lava:span/${inspectorState.spanId}"
                }

                Row(modifier = Modifier.fillMaxWidth().padding(bottom = spacing.sm)) {
                    Text(
                        text = "IRI:",
                        style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textMuted,
                        modifier = Modifier.width(70.dp),
                    )
                    Text(
                        text = entityIri,
                        style = typography.codeMono.copy(fontSize = 11.sp),
                        color = colors.accentPrimary,
                    )
                }

                // Emitted Quads Section
                Text(
                    text = "Emitted RDF Quads (${inspectorState.emittedQuads.size})",
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = spacing.xs, bottom = spacing.xs),
                )

                if (inspectorState.emittedQuads.isEmpty()) {
                    Text(
                        text = "No quads currently emitted by this annotation.",
                        style = typography.bodySmall,
                        color = colors.textMuted,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceContainer)
                            .padding(spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (quad in inspectorState.emittedQuads) {
                            QuadRow(quad = quad)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuadRow(
    quad: QuadPreview,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(2.dp))
            .background(colors.surfaceElevated)
            .padding(4.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "S: ",
                style = typography.codeMono.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                color = colors.pillSubjectForeground,
            )
            Text(
                text = quad.subject,
                style = typography.codeMono.copy(fontSize = 10.sp),
                color = colors.textPrimary,
            )
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "P: ",
                style = typography.codeMono.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                color = colors.pillPredicateForeground,
            )
            Text(
                text = quad.predicate,
                style = typography.codeMono.copy(fontSize = 10.sp),
                color = colors.textPrimary,
            )
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "O: ",
                style = typography.codeMono.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                color = colors.accentPrimary,
            )
            Text(
                text = quad.obj,
                style = typography.codeMono.copy(fontSize = 10.sp),
                color = colors.textPrimary,
            )
        }
    }
}

private data class QuadBadgeProps(
    val title: String,
    val bg: Color,
    val fg: Color,
    val border: Color,
)
