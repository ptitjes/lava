package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.EditorBlock
import io.github.ptitjes.lava.core.editor.model.EditorShortcut
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CloseQuadInspector
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CloseSlashMenu
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.DeleteText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ExecuteSelectedSlashItem
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.HandleShortcut
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.MoveSlashSelection
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleIncognito
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Top-level Circuit UI composable for collaborative rich-text document editing.
 */
@CircuitInject(DocumentEditorScreen::class, AppScope::class)
@Inject
@Composable
public fun DocumentEditorUi(
    state: DocumentEditorScreen.State,
    modifier: Modifier = Modifier,
) {
    DocumentEditorView(
        state = state,
        modifier = modifier,
    )
}

/**
 * Virtualized block-segmented rich-text editor rendering document blocks in a [LazyColumn].
 *
 * Each block composable is rendered independently with stable keys, ensuring incremental
 * layout invalidation and steady 60fps scrolling and editing performance.
 */
@Composable
public fun DocumentEditorView(
    state: DocumentEditorScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val listState = rememberLazyListState()

    // Follow Mode / Jump scroll lock with animated highlight pulse (300ms fade-in, 1200ms hold, 500ms fade-out)
    val pulseAlpha = remember(state.focusPulseTimestamp) {
        androidx.compose.animation.core.Animatable(0f)
    }

    var dragStartPos by remember { mutableStateOf<Offset?>(null) }
    var dragStartCaretOffset by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(state.jumpTargetBlockId, state.focusPulseTimestamp) {
        val targetId = state.jumpTargetBlockId
        if (targetId != null) {
            val blockIndex = state.blocks.indexOfFirst { it.id == targetId }
            if (blockIndex >= 0) {
                val itemIndex = if (state.title.isNotEmpty()) blockIndex + 1 else blockIndex
                listState.animateScrollToItem(itemIndex)
                pulseAlpha.snapTo(0f)
                pulseAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                )
                kotlinx.coroutines.delay(1200)
                pulseAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = androidx.compose.animation.core.tween(500, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    if (state.slashMenu != null) {
                        when (event.key) {
                            Key.DirectionUp -> {
                                state.eventSink(MoveSlashSelection(-1))
                                return@onPreviewKeyEvent true
                            }
                            Key.DirectionDown -> {
                                state.eventSink(MoveSlashSelection(1))
                                return@onPreviewKeyEvent true
                            }
                            Key.Enter -> {
                                state.eventSink(ExecuteSelectedSlashItem)
                                return@onPreviewKeyEvent true
                            }
                            Key.Escape -> {
                                state.eventSink(CloseSlashMenu)
                                return@onPreviewKeyEvent true
                            }
                        }
                    }

                    if (state.quadInspector != null && event.key == Key.Escape) {
                        state.eventSink(CloseQuadInspector)
                        return@onPreviewKeyEvent true
                    }

                    if ((event.key == Key.Backspace || event.key == Key.Delete) && state.hasSelection) {
                        val sel = state.selectionRange!!
                        state.eventSink(DeleteText(offset = sel.first, length = sel.last - sel.first))
                        return@onPreviewKeyEvent true
                    }

                    val isCommand = event.isCtrlPressed || event.isMetaPressed
                    if (isCommand) {
                        when (event.key) {
                            Key.A -> {
                                if (state.text.isNotEmpty()) {
                                    state.eventSink(UpdateCaret(offset = state.text.length, selectionStart = 0, selectionEnd = state.text.length))
                                    true
                                } else false
                            }
                            Key.B -> {
                                state.eventSink(HandleShortcut(EditorShortcut.ToggleBold))
                                true
                            }
                            Key.I -> {
                                state.eventSink(HandleShortcut(EditorShortcut.ToggleItalic))
                                true
                            }
                            Key.U -> {
                                state.eventSink(HandleShortcut(EditorShortcut.ToggleUnderline))
                                true
                            }
                            Key.X -> {
                                if (event.isShiftPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.ToggleStrikethrough))
                                    true
                                } else false
                            }
                            Key.E -> {
                                state.eventSink(HandleShortcut(EditorShortcut.ToggleInlineCode))
                                true
                            }
                            Key.K -> {
                                state.eventSink(HandleShortcut(EditorShortcut.InsertLink))
                                true
                            }
                            Key.One -> {
                                if (event.isAltPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.Heading1))
                                    true
                                } else false
                            }
                            Key.Two -> {
                                if (event.isAltPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.Heading2))
                                    true
                                } else false
                            }
                            Key.Three -> {
                                if (event.isAltPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.Heading3))
                                    true
                                } else false
                            }
                            Key.Four -> {
                                if (event.isAltPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.Heading4))
                                    true
                                } else false
                            }
                            Key.Five -> {
                                if (event.isAltPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.Heading5))
                                    true
                                } else false
                            }
                            Key.Six -> {
                                if (event.isAltPressed) {
                                    state.eventSink(HandleShortcut(EditorShortcut.Heading6))
                                    true
                                } else false
                            }
                            else -> false
                        }
                    } else false
                } else false
            }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = spacing.xl, vertical = spacing.lg)
                .pointerInput(state.blocks) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    dragStartPos = event.changes.firstOrNull()?.position
                                    dragStartCaretOffset = state.caretUnicodeIndex
                                }
                                PointerEventType.Move -> {
                                    val start = dragStartPos
                                    val change = event.changes.firstOrNull()
                                    if (start != null && change != null && event.buttons.isPrimaryPressed) {
                                        val currentPos = change.position
                                        if (kotlin.math.abs(currentPos.y - start.y) > 8f) {
                                            val visibleItems = listState.layoutInfo.visibleItemsInfo
                                            val startItem = visibleItems.firstOrNull { start.y.toInt() in it.offset..(it.offset + it.size) }
                                            val currentItem = visibleItems.firstOrNull { currentPos.y.toInt() in it.offset..(it.offset + it.size) }
                                                ?: if (currentPos.y < (visibleItems.firstOrNull()?.offset ?: 0)) visibleItems.firstOrNull()
                                                else visibleItems.lastOrNull()

                                            if (startItem != null && currentItem != null && startItem.key != currentItem.key) {
                                                val startBlock = state.blocks.firstOrNull { it.id == startItem.key }
                                                val currentBlock = state.blocks.firstOrNull { it.id == currentItem.key }
                                                if (startBlock != null && currentBlock != null) {
                                                    val initialCaret = dragStartCaretOffset ?: state.caretUnicodeIndex
                                                    val startBlockRange = startBlock.docStartIndex..(startBlock.docStartIndex + startBlock.docLength)
                                                    val startDocOffset = if (initialCaret in startBlockRange) {
                                                        initialCaret
                                                    } else {
                                                        if (currentPos.y > start.y) {
                                                            startBlock.docStartIndex
                                                        } else {
                                                            startBlock.docStartIndex + startBlock.docLength
                                                        }
                                                    }
                                                    val currentDocOffset = if (currentPos.y > start.y) {
                                                        currentBlock.docStartIndex + currentBlock.docLength
                                                    } else {
                                                        currentBlock.docStartIndex
                                                    }
                                                    val selStart = minOf(startDocOffset, currentDocOffset)
                                                    val selEnd = maxOf(startDocOffset, currentDocOffset)
                                                    state.eventSink(UpdateCaret(offset = currentDocOffset, selectionStart = selStart, selectionEnd = selEnd))
                                                }
                                            }
                                        }
                                    }
                                }
                                PointerEventType.Release -> {
                                    dragStartPos = null
                                    dragStartCaretOffset = null
                                }
                            }
                        }
                    }
                },
        ) {
            // Editable Document Title Header
            item(key = "header-title") {
                var titleText by remember(state.title) { mutableStateOf(state.title) }
                BasicTextField(
                    value = titleText,
                    onValueChange = {
                        titleText = it
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = spacing.md)
                        .testTag("document_title_input")
                        .onKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown && (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)) {
                                val trimmed = titleText.trim()
                                if (trimmed.isNotBlank() && trimmed != state.title) {
                                    state.eventSink(RenameDocument(trimmed))
                                }
                                true
                            } else {
                                false
                            }
                        }
                        .onFocusChanged { focusState ->
                            if (!focusState.isFocused) {
                                val trimmed = titleText.trim()
                                if (trimmed.isNotBlank() && trimmed != state.title) {
                                    state.eventSink(RenameDocument(trimmed))
                                }
                            }
                        },
                    textStyle = typography.titleLarge.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    singleLine = true,
                )
            }

            // Virtualized Blocks
            items(
                items = state.blocks,
                key = { block -> block.id },
            ) { block ->
                val isJumpTarget = state.jumpTargetBlockId == block.id
                val pulse = if (isJumpTarget) pulseAlpha.value else 0f
                val gutterCollaborators = if (state.presenceDensity == PresenceDensity.SubtleGutter) {
                    state.collaborators.filter { it.activeBlockId == block.id }
                } else emptyList()

                val blockModifier = if (isJumpTarget && pulse > 0.01f) {
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(spacing.xs))
                        .background(colors.accentPrimary.copy(alpha = 0.12f * pulse))
                        .border(1.5.dp, colors.accentPrimary.copy(alpha = 0.45f * pulse), RoundedCornerShape(spacing.xs))
                        .padding(vertical = spacing.xs)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = spacing.xs)
                }

                Row(
                    modifier = blockModifier,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.presenceDensity == PresenceDensity.SubtleGutter) {
                        Box(
                            modifier = Modifier
                                .width(12.dp)
                                .padding(end = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val primaryCollaborator = gutterCollaborators.firstOrNull()
                            if (primaryCollaborator != null) {
                                GutterPresenceDot(colorSlot = primaryCollaborator.colorSlot)
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        RenderBlock(
                            block = block,
                            state = state,
                        )
                    }
                }
            }

            // Bottom Spacing
            item(key = "footer-spacing") {
                Box(modifier = Modifier.height(spacing.xxl))
            }
        }

        // Floating Formatting Toolbar (appears near non-empty selections)
        FloatingFormattingToolbar(
            state = state,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = spacing.md),
        )

        // Decoupled Presence Overlay Canvas Layer (Carets, Selections & Badges)
        if (state.presenceDensity == PresenceDensity.FullAwareness && state.remoteCarets.isNotEmpty()) {
            PresenceOverlay(
                carets = state.remoteCarets,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Document Toolbar: Header Roster & Presence Density Controls
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(spacing.md),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresenceDensityToolbar(
                currentDensity = state.presenceDensity,
                isIncognito = state.isIncognito,
                onDensityChange = { state.eventSink(SetPresenceDensity(it)) },
                onIncognitoToggle = { state.eventSink(ToggleIncognito(it)) },
            )

            if (state.collaborators.isNotEmpty()) {
                CollaboratorHeaderRoster(
                    collaborators = state.collaborators,
                    isPopoverOpen = state.isRosterPopoverOpen,
                    eventSink = state.eventSink,
                )
            }
        }

        // Scrollbar Awareness Markers along right edge
        if (state.scrollbarMarkers.isNotEmpty()) {
            ScrollbarAwarenessTrack(
                markers = state.scrollbarMarkers,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp),
                onMarkerClick = { blockId ->
                    state.eventSink(JumpToCollaborator(blockId))
                },
            )
        }

        // Slash Command Menu Overlay
        val slashMenu = state.slashMenu
        if (slashMenu != null) {
            SlashCommandMenuView(
                menuState = slashMenu,
                eventSink = state.eventSink,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(spacing.lg),
            )
        }

        // Linked Data Quad Inspector Popover Overlay
        val quadInspector = state.quadInspector
        if (quadInspector != null) {
            QuadInspectorPopover(
                inspectorState = quadInspector,
                eventSink = state.eventSink,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = spacing.xxl, end = spacing.lg),
            )
        }
    }
}

@Composable
public fun GutterPresenceDot(
    colorSlot: Int,
    modifier: Modifier = Modifier,
) {
    val isDark = LavaTheme.colors.isDark
    val color = CollaboratorThemeColors.colorForSlot(colorSlot, isDark)
    Box(
        modifier = modifier
            .size(6.dp)
            .background(color, CircleShape),
    )
}

@Composable
private fun RenderBlock(
    block: EditorBlock,
    state: DocumentEditorScreen.State,
) {
    val ime = if (state.imeComposition?.blockId == block.id) state.imeComposition else null
    val isActive = state.activeBlockId == block.id
    val selectionRange = state.selectionRange

    when (val type = block.type) {
        is BlockType.Paragraph -> {
            ParagraphBlockView(
                block = block,
                imeComposition = ime,
                selectionRange = selectionRange,
                isActiveBlock = isActive,
                eventSink = state.eventSink,
                allBlocks = state.blocks,
                caretUnicodeIndex = state.caretUnicodeIndex,
            )
        }
        is BlockType.Heading -> {
            HeadingBlockView(
                block = block,
                level = type.level,
                imeComposition = ime,
                selectionRange = selectionRange,
                isActiveBlock = isActive,
                eventSink = state.eventSink,
                allBlocks = state.blocks,
                caretUnicodeIndex = state.caretUnicodeIndex,
            )
        }
        is BlockType.ListItem -> {
            ListItemBlockView(
                block = block,
                itemType = type.itemType,
                checked = type.checked,
                eventSink = state.eventSink,
                imeComposition = ime,
                selectionRange = selectionRange,
                isActiveBlock = isActive,
                allBlocks = state.blocks,
                caretUnicodeIndex = state.caretUnicodeIndex,
            )
        }
        is BlockType.CodeBlock -> {
            CodeBlockView(
                block = block,
                language = type.language,
                imeComposition = ime,
                selectionRange = selectionRange,
                isActiveBlock = isActive,
                eventSink = state.eventSink,
                allBlocks = state.blocks,
                caretUnicodeIndex = state.caretUnicodeIndex,
            )
        }
        is BlockType.Blockquote -> {
            BlockquoteBlockView(
                block = block,
                imeComposition = ime,
                selectionRange = selectionRange,
                isActiveBlock = isActive,
                eventSink = state.eventSink,
                allBlocks = state.blocks,
                caretUnicodeIndex = state.caretUnicodeIndex,
            )
        }
        is BlockType.Callout -> {
            CalloutBlockView(
                block = block,
                flavor = type.flavor,
                imeComposition = ime,
                selectionRange = selectionRange,
                isActiveBlock = isActive,
                eventSink = state.eventSink,
                allBlocks = state.blocks,
                caretUnicodeIndex = state.caretUnicodeIndex,
            )
        }
        is BlockType.Table -> {
            TableBlockView(table = type)
        }
    }
}
