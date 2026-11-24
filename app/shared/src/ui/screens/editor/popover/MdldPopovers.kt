package io.github.ptitjes.lava.ui.screens.editor.popover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.ptitjes.lava.core.document.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.document.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateDirection
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateSpec
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSubjectDeclarationKind
import io.github.ptitjes.lava.core.editor.model.MdLdCompletionCandidate
import io.github.ptitjes.lava.core.editor.model.MdLdCompletionKind
import io.github.ptitjes.lava.core.editor.model.MdLdCompletionState
import io.github.ptitjes.lava.core.editor.model.MdLdQuadInspectorState
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.screens.editor.layout.OverlayPreferredPlacement
import io.github.ptitjes.lava.ui.screens.editor.layout.toIntRect
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Caret-anchored `@` EntityMention and `{` AttributeToken autocomplete popup positioned via
 * [EditorOverlayPositionProvider] (`OverlayPreferredPlacement.BelowStart`).
 */
@Composable
public fun MdLdCompletionPopup(
    state: MdLdCompletionState,
    anchorRectInWindow: Rect?,
    viewportBoundsInWindow: Rect?,
    onSelectCandidate: (MdLdCompletionCandidate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current

    val headerTitle =
        when (state.kind) {
            MdLdCompletionKind.EntityMention -> "Mention Entity (@${state.query})"
            MdLdCompletionKind.AttributeToken ->
                "Linked Data Attribute ({${state.tokenPrefix}${state.query})"
        }

    val content: @Composable () -> Unit = {
        Column(
            modifier =
                modifier
                    .width(300.dp)
                    .heightIn(max = 260.dp)
                    .shadow(elevation = 8.dp, shape = RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(vertical = spacing.xs)
                    .verticalScroll(rememberScrollState())
                    .testTag("mdld_completion_popup"),
        ) {
            LavaText(
                text = headerTitle,
                style =
                    typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = spacing.md, vertical = 2.dp),
            )

            if (state.candidates.isEmpty()) {
                LavaText(
                    text = "No matching entities or ontology terms",
                    style = typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs),
                )
            } else {
                for ((idx, cand) in state.candidates.withIndex()) {
                    val isSelected = idx == state.selectedIndex
                    val (badgeBg, badgeBorder, badgeFg) =
                        when (cand.role) {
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

                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .background(
                                    if (isSelected) colors.accentSelected
                                    else colors.surfaceElevated,
                                )
                                .clickable { onSelectCandidate(cand) }
                                .padding(horizontal = spacing.md, vertical = spacing.xs)
                                .testTag("mdld_candidate_${cand.iriOrCurie}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Box(
                            modifier =
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(badgeBg)
                                    .border(1.dp, badgeBorder, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            LavaText(
                                text = cand.tokenToInsert,
                                style =
                                    typography.codeMono.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                color = badgeFg,
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            LavaText(
                                text = cand.label,
                                style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = colors.textPrimary,
                            )
                            if (cand.description.isNotEmpty()) {
                                LavaText(
                                    text = cand.description,
                                    style = typography.labelSmall.copy(fontSize = 10.sp),
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (anchorRectInWindow != null && viewportBoundsInWindow != null) {
        val gapPx = with(density) { 4.dp.roundToPx() }
        val marginPx = with(density) { 8.dp.roundToPx() }
        val provider =
            EditorOverlayPositionProvider(
                anchorRectInWindow = anchorRectInWindow.toIntRect(),
                viewportBoundsInWindow = viewportBoundsInWindow.toIntRect(),
                preferredPlacement = OverlayPreferredPlacement.BelowStart,
                verticalGapPx = gapPx,
                horizontalMarginPx = marginPx,
            )
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = false),
        ) {
            content()
        }
    } else {
        content()
    }
}

/**
 * Anchored `QuadInspectorPopover` for inspecting or editing an `MdLdSpan.Semantic` pill or
 * `MdLdBlock.ld` badge via [EditorOverlayPositionProvider]
 * (`OverlayPreferredPlacement.BelowCenter`).
 *
 * - In `EditorMode.Edit` (`state.readOnly == false`): allows editing the IRI/CURIE, subject kind
 *   (`=IRI` vs `+IRI`), classes (`.Class`), directional predicates (`p`, `?p`, `!p`), label, and
 *   comment, showing a live `QuadExtractor` preview of emitted RDF quads.
 * - In `EditorMode.View` (`state.readOnly == true`): displays a read-only semantic summary card
 *   with expanded IRIs, emitted quads, and a **Navigate to Entity** button.
 */
@Composable
public fun QuadInspectorPopover(
    state: MdLdQuadInspectorState,
    rope: MdLdRichTextRope,
    anchorRectInWindow: Rect?,
    viewportBoundsInWindow: Rect?,
    onApply: (MdLdPayload) -> Unit,
    onRemove: () -> Unit,
    onNavigateToEntity: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current

    val iriState = remember(state) { TextFieldState(state.payload.iri) }
    val iri = iriState.text.toString()
    var isSoftObject by
        remember(state) {
            mutableStateOf(state.payload.subjectKind == MdLdSubjectDeclarationKind.SoftObject)
        }
    val classesInputState =
        remember(state) {
            TextFieldState(state.payload.typeSpecs.joinToString(", ") { it.classIri })
        }
    val classesInput = classesInputState.text.toString()
    val predicatesInputState =
        remember(state) {
            TextFieldState(
                state.payload.predicates.joinToString(", ") { p ->
                    val dirPrefix =
                        when (p.direction) {
                            MdLdPredicateDirection.SubjectToLiteral -> ""
                            MdLdPredicateDirection.SubjectToObject -> "?"
                            MdLdPredicateDirection.ObjectToSubject -> "!"
                        }
                    "$dirPrefix${p.predicate}"
                },
            )
        }
    val predicatesInput = predicatesInputState.text.toString()
    var labelInput by remember(state) { mutableStateOf(state.payload.label) }

    val draftPayload =
        remember(iri, isSoftObject, classesInput, predicatesInput, labelInput, state.payload) {
            val parsedClasses =
                classesInput
                    .split(',')
                    .map { it.trim().removePrefix(".") }
                    .filter { it.isNotEmpty() }
                    .map { MdLdClassSpec(it) }
                    .toSet()

            val parsedPreds =
                predicatesInput
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { raw ->
                        when {
                            raw.startsWith("?") ->
                                MdLdPredicateSpec(
                                    raw.substring(1).trim(),
                                    MdLdPredicateDirection.SubjectToObject,
                                )
                            raw.startsWith("!") ->
                                MdLdPredicateSpec(
                                    raw.substring(1).trim(),
                                    MdLdPredicateDirection.ObjectToSubject,
                                )
                            else -> MdLdPredicateSpec(raw, MdLdPredicateDirection.SubjectToLiteral)
                        }
                    }

            state.payload.copy(
                iri = iri.trim(),
                subjectKind =
                    when {
                        iri.isBlank() -> null
                        isSoftObject -> MdLdSubjectDeclarationKind.SoftObject
                        else -> MdLdSubjectDeclarationKind.PersistentSubject
                    },
                typeSpecs = parsedClasses,
                predicates = parsedPreds,
                label = labelInput.trim(),
            )
        }

    val liveQuads: List<Quad> =
        remember(draftPayload, rope, state) {
            if (state.readOnly) {
                state.previewQuads
            } else {
                val prefixes = QuadExtractor.collectActivePrefixes(rope)
                val base = "lava:doc:${state.docId}"
                val subj =
                    if (draftPayload.iri.isNotEmpty()) {
                        QuadExtractor.expandCurieOrIri(draftPayload.iri, prefixes, base)
                    } else {
                        base
                    }
                val list = mutableListOf<Quad>()
                for (c in draftPayload.typeSpecs) {
                    list.add(
                        Quad(
                            subject = subj,
                            predicate = QuadExtractor.RDF_TYPE,
                            obj = QuadExtractor.expandCurieOrIri(c.classIri, prefixes, base),
                            graph = state.docId,
                        ),
                    )
                }
                for (p in draftPayload.predicates) {
                    val expP = QuadExtractor.expandCurieOrIri(p.predicate, prefixes, base)
                    list.add(
                        Quad(
                            subject = subj,
                            predicate = expP,
                            obj = state.carrierText.ifEmpty { subj },
                            graph = state.docId,
                        ),
                    )
                }
                list
            }
        }

    val content: @Composable () -> Unit = {
        Column(
            modifier =
                modifier
                    .width(340.dp)
                    .shadow(elevation = 8.dp, shape = RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(spacing.md)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Escape -> {
                                    onDismiss()
                                    true
                                }
                                Key.Enter,
                                Key.NumPadEnter -> {
                                    if (!state.readOnly) {
                                        onApply(draftPayload)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("quad_inspector_popover"),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaText(
                    text =
                        if (state.readOnly) "Semantic Annotation" else "Edit Semantic Annotation",
                    style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                LavaText(
                    text = "\"${state.carrierText.take(24)}\"",
                    style = typography.codeMono,
                    color = colors.textSecondary,
                )
            }

            if (state.readOnly) {
                if (state.payload.iri.isNotEmpty()) {
                    LavaText(
                        text = "IRI: ${state.payload.iri}",
                        style = typography.codeMono,
                        color = colors.pillSubjectForeground,
                    )
                }
                if (state.payload.classes.isNotEmpty()) {
                    LavaText(
                        text = "Types: ${state.payload.classes.joinToString(", ")}",
                        style = typography.codeMono,
                        color = colors.pillClassForeground,
                    )
                }
            } else {
                // Editable IRI + SubjectKind toggle
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LavaText(
                            "Entity IRI / CURIE",
                            style = typography.labelSmall,
                            color = colors.textSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            EditorToolbarButton(
                                label = "=Subject",
                                tooltip = "Canonical Subject",
                                isActive = !isSoftObject,
                                testTag = "inspector_kind_subject",
                                onClick = { isSoftObject = false },
                            )
                            EditorToolbarButton(
                                label = "+Object",
                                tooltip = "Soft Object Reference",
                                isActive = isSoftObject,
                                testTag = "inspector_kind_object",
                                onClick = { isSoftObject = true },
                            )
                        }
                    }
                    BasicTextField(
                        state = iriState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = typography.codeMono.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accentPrimary),
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                                .padding(horizontal = spacing.sm, vertical = spacing.xs)
                                .testTag("inspector_iri_input"),
                    )
                }

                // Editable Classes
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    LavaText(
                        "Classes (.Class, comma-separated)",
                        style = typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    BasicTextField(
                        state = classesInputState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = typography.codeMono.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accentPrimary),
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                                .padding(horizontal = spacing.sm, vertical = spacing.xs)
                                .testTag("inspector_classes_input"),
                    )
                }

                // Editable Predicates
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    LavaText(
                        "Predicates (p, ?p, !p)",
                        style = typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    BasicTextField(
                        state = predicatesInputState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = typography.codeMono.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accentPrimary),
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surface)
                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                                .padding(horizontal = spacing.sm, vertical = spacing.xs)
                                .testTag("inspector_predicates_input"),
                    )
                }
            }

            // Live Emitted Quads Preview
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                        .padding(spacing.xs)
                        .testTag("inspector_quads_preview"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                LavaText(
                    text = "Emitted Quads (${liveQuads.size})",
                    style =
                        typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    color = colors.textMuted,
                )
                if (liveQuads.isEmpty()) {
                    LavaText(
                        text = "No quads emitted",
                        style = typography.bodySmall,
                        color = colors.textMuted,
                    )
                } else {
                    for (q in liveQuads.take(4)) {
                        val subj = q.subject.substringAfterLast('/').substringAfterLast('#')
                        val pred = q.predicate.substringAfterLast('/').substringAfterLast('#')
                        val obj = q.obj.take(24)
                        LavaText(
                            text = "$subj → $pred → $obj",
                            style = typography.codeMono.copy(fontSize = 10.sp),
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            // Footer Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!state.readOnly) {
                    EditorToolbarButton(
                        label = "Remove",
                        tooltip = "Remove Annotation",
                        testTag = "inspector_remove_button",
                        onClick = onRemove,
                    )
                }
                if (draftPayload.iri.isNotEmpty() && onNavigateToEntity != null) {
                    EditorToolbarButton(
                        label = "Navigate",
                        tooltip = "Navigate to Entity",
                        testTag = "inspector_navigate_button",
                        onClick = { onNavigateToEntity(draftPayload.iri) },
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                EditorToolbarButton(
                    label = if (state.readOnly) "Close" else "Cancel",
                    tooltip = if (state.readOnly) "Close" else "Cancel",
                    testTag = "inspector_cancel_button",
                    onClick = onDismiss,
                )
                if (!state.readOnly) {
                    EditorToolbarButton(
                        label = "Apply",
                        tooltip = "Apply Annotation Changes",
                        isActive = true,
                        testTag = "inspector_apply_button",
                        onClick = { onApply(draftPayload) },
                    )
                }
            }
        }
    }

    if (anchorRectInWindow != null && viewportBoundsInWindow != null) {
        val gapPx = with(density) { 4.dp.roundToPx() }
        val marginPx = with(density) { 8.dp.roundToPx() }
        val provider =
            EditorOverlayPositionProvider(
                anchorRectInWindow = anchorRectInWindow.toIntRect(),
                viewportBoundsInWindow = viewportBoundsInWindow.toIntRect(),
                preferredPlacement = OverlayPreferredPlacement.BelowCenter,
                verticalGapPx = gapPx,
                horizontalMarginPx = marginPx,
            )
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true),
        ) {
            content()
        }
    } else {
        content()
    }
}
