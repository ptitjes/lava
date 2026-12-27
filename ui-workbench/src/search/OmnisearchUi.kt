package io.github.ptitjes.lava.ui.workbench.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.tree.SearchResultItemState
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.rememberSyncedTextFieldState

private fun buildHighlightedAnnotatedString(
    text: String,
    highlightColor: Color,
): AnnotatedString {
    val (openTag, closeTag) =
        when {
            text.contains("[HIGHLIGHT]") -> "[HIGHLIGHT]" to "[/HIGHLIGHT]"
            text.contains("<mark>") -> "<mark>" to "</mark>"
            else -> null to null
        }
    if (openTag == null || closeTag == null) {
        return AnnotatedString(text)
    }
    return buildAnnotatedString {
        var currentIndex = 0
        while (currentIndex < text.length) {
            val openIndex = text.indexOf(openTag, currentIndex)
            if (openIndex == -1) {
                append(text.substring(currentIndex))
                break
            }
            append(text.substring(currentIndex, openIndex))
            val contentStart = openIndex + openTag.length
            val closeIndex = text.indexOf(closeTag, contentStart)
            if (closeIndex == -1) {
                append(text.substring(openIndex))
                break
            }
            withStyle(SpanStyle(background = highlightColor, fontWeight = FontWeight.SemiBold)) {
                append(text.substring(contentStart, closeIndex))
            }
            currentIndex = closeIndex + closeTag.length
        }
    }
}

@CircuitInject(OmnisearchScreen::class, AppScope::class)
@Composable
public fun OmnisearchUi(
    state: OmnisearchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    LaunchedEffect(state.selectedIndex) {
        if (state.selectedIndex >= 0) {
            listState.animateScrollToItem(state.selectedIndex)
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isCompact = maxWidth < 600.dp || LavaTheme.capabilities.isCompact
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .then(
                        if (isCompact) {
                            Modifier.background(colors.surface).padding(spacing.sm)
                        } else {
                            Modifier.background(Color.Black.copy(alpha = 0.55f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { state.eventSink(OmnisearchScreen.Event.Dismiss) },
                                )
                                .padding(top = 80.dp)
                        },
                    ),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier.widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceElevated)
                        .then(
                            if (isCompact) Modifier
                            else
                                Modifier.border(
                                    1.dp,
                                    colors.borderDefault,
                                    RoundedCornerShape(12.dp),
                                ),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { /* Intercept click to avoid dismissing modal */ },
                        )
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionDown -> {
                                        state.eventSink(OmnisearchScreen.Event.MoveSelection(1))
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        state.eventSink(OmnisearchScreen.Event.MoveSelection(-1))
                                        true
                                    }
                                    Key.Enter -> {
                                        state.eventSink(OmnisearchScreen.Event.ExecuteSelected)
                                        true
                                    }
                                    Key.Escape -> {
                                        state.eventSink(OmnisearchScreen.Event.Dismiss)
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .padding(spacing.md),
            ) {
                // Search Input Header
                val queryState =
                    rememberSyncedTextFieldState(state.query) { text ->
                        state.eventSink(OmnisearchScreen.Event.UpdateQuery(text))
                    }

                LavaTextField(
                    state = queryState,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    placeholder = {
                        LavaText(
                            text = "Search documents, actions, or type '>' for commands…",
                            style = typography.bodyMedium.copy(color = colors.textMuted),
                        )
                    },
                    leadingIcon = {
                        if (state.mode is OmnisearchMode.CommandPalette) {
                            LavaText(
                                text = ">",
                                style =
                                    typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = colors.accentPrimary,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                modifier = Modifier.padding(end = spacing.xs),
                            )
                        } else {
                            SearchIcon(
                                tint = colors.textSecondary,
                                size = 18.dp,
                            )
                        }
                    },
                    trailingIcon =
                        if (state.query.isNotEmpty()) {
                            {
                                Box(
                                    modifier =
                                        Modifier.clip(RoundedCornerShape(4.dp))
                                            .clickable {
                                                state.eventSink(OmnisearchScreen.Event.ClearQuery)
                                            }
                                            .semantics { contentDescription = "Clear search query" }
                                            .padding(4.dp),
                                ) {
                                    CloseIcon(tint = colors.textSecondary, size = 14.dp)
                                }
                            }
                        } else {
                            null
                        },
                    singleLine = true,
                )

                Spacer(modifier = Modifier.height(spacing.sm))

                // Content List
                when (val mode = state.mode) {
                    is OmnisearchMode.CommandPalette -> {
                        if (mode.commands.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = spacing.xl),
                                contentAlignment = Alignment.Center,
                            ) {
                                LavaText(
                                    text = "No matching commands found",
                                    style = typography.bodySmall.copy(color = colors.textMuted),
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                itemsIndexed(mode.commands, key = { _, item -> item.id }) {
                                    index,
                                    item ->
                                    val isSelected = index == state.selectedIndex
                                    CommandItemRow(
                                        item = item,
                                        isSelected = isSelected,
                                        onClick = {
                                            state.eventSink(
                                                OmnisearchScreen.Event.ExecuteCommand(item.id),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                    is OmnisearchMode.DocumentSearch -> {
                        if (mode.results.isEmpty() && state.query.isNotEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = spacing.xl),
                                contentAlignment = Alignment.Center,
                            ) {
                                LavaText(
                                    text = "No documents found",
                                    style = typography.bodySmall.copy(color = colors.textMuted),
                                )
                            }
                        } else if (mode.results.isEmpty() && state.query.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = spacing.xl),
                                contentAlignment = Alignment.Center,
                            ) {
                                LavaText(
                                    text = "Type to search workspace documents…",
                                    style = typography.bodySmall.copy(color = colors.textMuted),
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                itemsIndexed(
                                    mode.results,
                                    key = { _, item -> "${item.rootId.value}/${item.docId.value}" },
                                ) { index, item ->
                                    val isSelected = index == state.selectedIndex
                                    SearchResultItemRow(
                                        item = item,
                                        isSelected = isSelected,
                                        onClick = {
                                            state.eventSink(
                                                OmnisearchScreen.Event.SelectResult(
                                                    item.docId.value,
                                                    item.rootId.value,
                                                ),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Footer Tips
                Spacer(modifier = Modifier.height(spacing.sm))
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = colors.borderDefault,
                                shape = RoundedCornerShape(6.dp),
                            )
                            .background(colors.surfaceContainer)
                            .padding(horizontal = spacing.md, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                        LavaText(
                            text = "↑↓ Navigate",
                            style =
                                typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    color = colors.textMuted,
                                ),
                        )
                        LavaText(
                            text = "↵ Open",
                            style =
                                typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    color = colors.textMuted,
                                ),
                        )
                        LavaText(
                            text = "esc Dismiss",
                            style =
                                typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    color = colors.textMuted,
                                ),
                        )
                    }

                    LavaText(
                        text =
                            if (state.mode is OmnisearchMode.CommandPalette) "Commands"
                            else "Documents",
                        style =
                            typography.bodySmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accentPrimary,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultItemRow(
    item: SearchResultItemState,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) colors.accentSelected else colors.surfaceElevated)
                .border(
                    1.dp,
                    if (isSelected) colors.accentPrimary else Color.Transparent,
                    RoundedCornerShape(6.dp),
                )
                .clickable { onClick() }
                .padding(horizontal = spacing.md, vertical = spacing.sm),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    text = buildHighlightedAnnotatedString(item.title, colors.highlightBackground),
                    style =
                        typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                Spacer(modifier = Modifier.width(spacing.sm))

                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    LavaText(
                        text = item.path,
                        style =
                            typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = colors.textSecondary,
                            ),
                    )
                }
            }

            if (item.snippet.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                BasicText(
                    text =
                        buildHighlightedAnnotatedString(item.snippet, colors.highlightBackground),
                    style = typography.bodySmall.copy(color = colors.textSecondary),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CommandItemRow(
    item: CommandPaletteItem,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) colors.accentSelected else colors.surfaceElevated)
                .border(
                    1.dp,
                    if (isSelected) colors.accentPrimary else Color.Transparent,
                    RoundedCornerShape(6.dp),
                )
                .clickable { onClick() }
                .padding(horizontal = spacing.md, vertical = spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    LavaText(
                        text = item.category,
                        style =
                            typography.bodySmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accentPrimary,
                            ),
                    )
                }

                Spacer(modifier = Modifier.width(spacing.sm))

                LavaText(
                    text = item.title,
                    style =
                        typography.bodyMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) colors.accentPrimary else colors.textPrimary,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            item.shortcut?.let { shortcut ->
                Spacer(modifier = Modifier.width(spacing.sm))
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    LavaText(
                        text = shortcut,
                        style =
                            typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = colors.textSecondary,
                            ),
                    )
                }
            }
        }
    }
}
