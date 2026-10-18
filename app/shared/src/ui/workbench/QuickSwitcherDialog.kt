package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.CommandPaletteCatalog
import io.github.ptitjes.lava.core.circuit.CommandPaletteItem
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.core.repository.SearchResultItemState
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun QuickSwitcherDialog(
    state: WorkbenchUiState,
    searchRepository: SearchRepository? = null,
    modifier: Modifier = Modifier,
) {
    if (!state.isQuickSwitcherOpen) return

    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    var searchQuery by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableStateOf(0) }
    var searchResults by remember { mutableStateOf<List<SearchResultItemState>>(emptyList()) }

    val isCommandMode = searchQuery.startsWith(">")
    val commandItems = remember(searchQuery) {
        if (isCommandMode) CommandPaletteCatalog.filter(searchQuery) else emptyList()
    }

    LaunchedEffect(searchQuery, searchRepository) {
        selectedIndex = 0
        if (!isCommandMode && searchRepository != null) {
            searchResults = searchRepository.search(searchQuery)
        } else {
            searchResults = emptyList()
        }
    }

    val totalItems = if (isCommandMode) commandItems.size else if (searchResults.isNotEmpty()) searchResults.size else 3

    // Scrim overlay
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher) }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> {
                        if (totalItems > 0) {
                            selectedIndex = (selectedIndex + 1).coerceAtMost(totalItems - 1)
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        if (totalItems > 0) {
                            selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                        }
                        true
                    }
                    Key.Enter -> {
                        if (isCommandMode && commandItems.isNotEmpty()) {
                            val cmd = commandItems.getOrNull(selectedIndex)
                            if (cmd != null) {
                                executeCommandItem(cmd.id, state)
                            }
                        } else if (searchResults.isNotEmpty()) {
                            val res = searchResults.getOrNull(selectedIndex)
                            if (res != null) {
                                state.eventSink(WorkbenchUiEvent.SelectDocument(res.rootId, res.docId))
                                state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                            }
                        }
                        true
                    }
                    Key.Escape -> {
                        state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = modifier
                .padding(top = 64.dp)
                .width(560.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceElevated)
                .clickable(enabled = false) {} // Prevent click-through
                .padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            // Search input field
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceContainer)
                    .padding(horizontal = spacing.md, vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                SearchIcon(tint = colors.accentPrimary, size = 18.dp)
                TextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Search documents, actions, or type '>' for commands…",
                            style = typography.bodyMedium,
                            color = colors.textMuted,
                        )
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = colors.accentPrimary,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                    ),
                    textStyle = typography.bodyMedium,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            // Results / Suggestions list
            if (isCommandMode) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    itemsIndexed(commandItems) { index, item ->
                        QuickSwitcherItem(
                            title = item.title,
                            subtitle = item.category,
                            shortcut = item.shortcut ?: "",
                            isSelected = index == selectedIndex,
                            onClick = {
                                executeCommandItem(item.id, state)
                            }
                        )
                    }
                }
            } else if (searchResults.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    itemsIndexed(searchResults) { index, item ->
                        val highlightedSnippet = remember(item.snippet) {
                            buildHighlightedAnnotatedString(
                                text = item.snippet,
                                highlightBackground = colors.highlightBackground,
                            )
                        }
                        QuickSwitcherItem(
                            title = item.title,
                            subtitleAnnotated = highlightedSnippet,
                            shortcut = if (item.isPinned) "Pinned" else item.path.ifEmpty { item.rootId },
                            isSelected = index == selectedIndex,
                            onClick = {
                                state.eventSink(WorkbenchUiEvent.SelectDocument(item.rootId, item.docId))
                                state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                            }
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    QuickSwitcherItem(
                        title = "Toggle Primary Sidebar",
                        subtitle = "Command",
                        shortcut = "⌘B",
                        isSelected = selectedIndex == 0,
                        onClick = {
                            state.eventSink(WorkbenchUiEvent.ToggleSidebar)
                            state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                        }
                    )
                    QuickSwitcherItem(
                        title = "Toggle Secondary Inspector",
                        subtitle = "Command",
                        shortcut = "⌘⌥B",
                        isSelected = selectedIndex == 1,
                        onClick = {
                            state.eventSink(WorkbenchUiEvent.ToggleInspector)
                            state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                        }
                    )
                    state.activeDocId?.let { docId ->
                        QuickSwitcherItem(
                            title = docId,
                            subtitle = "Active Document (${state.activeRootId ?: "Workspace"})",
                            shortcut = "Current",
                            isSelected = selectedIndex == 2,
                            onClick = {
                                state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun executeCommandItem(commandId: String, state: WorkbenchUiState) {
    when (commandId) {
        "workbench:toggle-sidebar" -> state.eventSink(WorkbenchUiEvent.ToggleSidebar)
        "workbench:toggle-inspector" -> state.eventSink(WorkbenchUiEvent.ToggleInspector)
        else -> {}
    }
    state.eventSink(WorkbenchUiEvent.DismissQuickSwitcher)
}

public fun buildHighlightedAnnotatedString(
    text: String,
    highlightBackground: Color,
): AnnotatedString {
    val builder = AnnotatedString.Builder()
    val pattern = Regex("""\[HIGHLIGHT\](.*?)\[/HIGHLIGHT\]|<mark>(.*?)</mark>""")
    var currentIndex = 0
    for (match in pattern.findAll(text)) {
        if (match.range.first > currentIndex) {
            builder.append(text.substring(currentIndex, match.range.first))
        }
        val matched = match.groupValues[1].ifEmpty { match.groupValues[2] }
        builder.pushStyle(
            SpanStyle(
                background = highlightBackground,
                fontWeight = FontWeight.SemiBold,
            )
        )
        builder.append(matched)
        builder.pop()
        currentIndex = match.range.last + 1
    }
    if (currentIndex < text.length) {
        builder.append(text.substring(currentIndex))
    }
    return builder.toAnnotatedString()
}

@Composable
private fun QuickSwitcherItem(
    title: String,
    subtitle: String = "",
    subtitleAnnotated: AnnotatedString? = null,
    shortcut: String = "",
    isSelected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val bgColor = if (isSelected) colors.surfaceContainer else Color.Transparent

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = title,
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
            if (subtitleAnnotated != null) {
                Text(
                    text = subtitleAnnotated,
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            } else if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }
        if (shortcut.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(colors.surfaceContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = shortcut,
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
