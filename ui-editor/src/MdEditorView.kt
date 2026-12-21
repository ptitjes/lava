package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.ui.contracts.BlockBadgeKind
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.canvas.EditorSelectionHandlesOverlay
import io.github.ptitjes.lava.ui.editor.canvas.RichBlockRow
import io.github.ptitjes.lava.ui.editor.canvas.rememberCaretBlinkAlpha
import io.github.ptitjes.lava.ui.editor.ime.editorTextInput
import io.github.ptitjes.lava.ui.editor.popover.CodeLanguagePickerPopover
import io.github.ptitjes.lava.ui.editor.popover.LinkEditorPopover
import io.github.ptitjes.lava.ui.editor.popover.SlashCommandPopup
import io.github.ptitjes.lava.ui.editor.toolbar.BoldIcon
import io.github.ptitjes.lava.ui.editor.toolbar.BulletListIcon
import io.github.ptitjes.lava.ui.editor.toolbar.CalloutIcon
import io.github.ptitjes.lava.ui.editor.toolbar.ClearFormattingIcon
import io.github.ptitjes.lava.ui.editor.toolbar.CodeBlockIcon
import io.github.ptitjes.lava.ui.editor.toolbar.CompactEditorToolbarIsland
import io.github.ptitjes.lava.ui.editor.toolbar.EditorActionToolbar
import io.github.ptitjes.lava.ui.editor.toolbar.EditorInlineActionBar
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarDivider
import io.github.ptitjes.lava.ui.editor.toolbar.HeadingIcon
import io.github.ptitjes.lava.ui.editor.toolbar.InlineCodeIcon
import io.github.ptitjes.lava.ui.editor.toolbar.ItalicIcon
import io.github.ptitjes.lava.ui.editor.toolbar.LinkIcon
import io.github.ptitjes.lava.ui.editor.toolbar.OrderedListIcon
import io.github.ptitjes.lava.ui.editor.toolbar.QuoteIcon
import io.github.ptitjes.lava.ui.editor.toolbar.StrikethroughIcon
import io.github.ptitjes.lava.ui.editor.toolbar.TaskListIcon
import io.github.ptitjes.lava.ui.editor.toolbar.UnderlineIcon
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.shortcutKey
import kotlinx.coroutines.delay

/**
 * Stage 2 Rich Text Markdown Editor composable (`lava:type:markdown`) backed by
 * [MdEditorController].
 */
@Composable
public fun MdEditorView(
    controller: MdEditorController,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    layoutRegistry: VisibleBlockLayoutRegistry = remember { VisibleBlockLayoutRegistry() },
    showTopToolbar: Boolean = true,
    onNavigateToUrl: ((String) -> Unit)? = null,
    viewportOverlayContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingToolbarActions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    @Suppress("DEPRECATION") val clipboardManager = LocalClipboardManager.current
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val onRequestFocus: () -> Unit = {
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {}
        if (controller.mode.value == EditorMode.Edit) {
            softwareKeyboardController?.show()
        }
    }

    val capabilities = LocalLavaUiCapabilities.current
    val isTouchPlatform = capabilities.isTouchPlatform
    val isCompact = capabilities.isCompact
    val compactChromeState = LocalCompactChromeState.current
    var isEditorFocused by remember { mutableStateOf(false) }

    LaunchedEffect(controller, isTouchPlatform) {
        if (!isTouchPlatform) {
            onRequestFocus()
        }
    }

    DisposableEffect(compactChromeState) {
        onDispose {
            compactChromeState?.isEditorFocused = false
            compactChromeState?.hasSelection = false
        }
    }

    val rope by controller.rope.collectAsState()
    val mode by controller.mode.collectAsState()
    val selection by controller.selection.collectAsState()
    LaunchedEffect(compactChromeState, selection.isCollapsed) {
        compactChromeState?.hasSelection = !selection.isCollapsed
    }
    val imeComposition by controller.imeComposition.collectAsState()
    val activeOverlay by controller.activeOverlay.collectAsState()
    val revealRequest by controller.revealRequest.collectAsState()
    val canUndo by controller.canUndo.collectAsState()
    val canRedo by controller.canRedo.collectAsState()
    val caretFollowTrigger by controller.caretFollowTrigger.collectAsState()

    val density = LocalDensity.current
    val caretVerticalMarginPx = with(density) { spacing.sm.toPx() }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var compactToolbarHeightPx by remember { mutableIntStateOf(0) }
    val showCompactEditingToolbar =
        isCompact &&
            showTopToolbar &&
            (isEditorFocused || !selection.isCollapsed) &&
            (compactChromeState?.areToolbarsVisible ?: true)

    layoutRegistry.activeRope = rope
    controller.visualNavigationDelegate = layoutRegistry

    EditorCaretFollowEffect(
        controller = controller,
        listState = listState,
        layoutRegistry = layoutRegistry,
        mode = mode,
        isEditorFocused = isEditorFocused,
        caretFollowTrigger = caretFollowTrigger,
        viewportHeightPx = viewportHeightPx,
        bottomInsetPx = if (showCompactEditingToolbar) compactToolbarHeightPx.toFloat() else 0f,
        verticalMarginPx = caretVerticalMarginPx,
    )

    val pulseAlpha = remember { Animatable(0f) }
    var pulsedBlockId by remember { mutableStateOf<BlockId?>(null) }

    LaunchedEffect(revealRequest) {
        val req = revealRequest ?: return@LaunchedEffect
        onRequestFocus()
        val targetBlock = rope.blockById(req.blockId) ?: return@LaunchedEffect
        pulsedBlockId = req.blockId
        listState.animateScrollToItem(targetBlock.blockIndex)
        pulseAlpha.snapTo(0f)
        pulseAlpha.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        delay(1200)
        pulseAlpha.animateTo(0f, tween(500, easing = FastOutSlowInEasing))
        pulsedBlockId = null
        controller.clearRevealRequest()
    }

    val activeSpansAtCaret =
        remember(rope, selection) {
            if (selection.isCollapsed) {
                rope.spansAt(selection.focus.index.coerceIn(0, rope.length))
            } else {
                rope.spansIn(selection.range)
            }
        }
    val activeStyles =
        remember(activeSpansAtCaret) {
            activeSpansAtCaret.map { it.payload.style }
        }
    val activeBlock =
        remember(rope, selection.focus.index) {
            rope.blockAt(selection.focus.index.coerceIn(0, rope.length))
        }

    Column(
        modifier = modifier.fillMaxSize().background(colors.surface).testTag("md_editor_view"),
    ) {
        if (showTopToolbar && !isCompact) {
            EditorActionToolbar(
                mode = mode,
                canUndo = canUndo,
                canRedo = canRedo,
                onUndo = {
                    controller.undo()
                    onRequestFocus()
                },
                onRedo = {
                    controller.redo()
                    onRequestFocus()
                },
                onModeChange = {
                    controller.setMode(it)
                    onRequestFocus()
                },
                formattingActions = {
                    if (!selection.isCollapsed) {
                        EditorToolbarDivider()
                        EditorToolbarButton(
                            icon = { BoldIcon() },
                            tooltip = "Bold (Ctrl+B / Cmd+B)",
                            isActive = MdSpanStyle.Bold in activeStyles,
                            testTag = "toolbar_bold",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Bold)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { ItalicIcon() },
                            tooltip = "Italic (Ctrl+I / Cmd+I)",
                            isActive = MdSpanStyle.Italic in activeStyles,
                            testTag = "toolbar_italic",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Italic)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { UnderlineIcon() },
                            tooltip = "Underline (Ctrl+U / Cmd+U)",
                            isActive = MdSpanStyle.Underline in activeStyles,
                            testTag = "toolbar_underline",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Underline)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { StrikethroughIcon() },
                            tooltip = "Strikethrough (Ctrl+Shift+X / Cmd+Shift+X)",
                            isActive = MdSpanStyle.Strikethrough in activeStyles,
                            testTag = "toolbar_strikethrough",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Strikethrough)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { InlineCodeIcon() },
                            tooltip = "Inline Code (Ctrl+` / Cmd+`)",
                            isActive = MdSpanStyle.InlineCode in activeStyles,
                            testTag = "toolbar_inline_code",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.InlineCode)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { LinkIcon() },
                            tooltip = "Add or Edit Link (Ctrl+K / Cmd+K)",
                            isActive = activeStyles.any { it is MdSpanStyle.Link },
                            testTag = "toolbar_link",
                            onClick = { controller.openLinkPopover() },
                        )
                        EditorToolbarButton(
                            icon = { ClearFormattingIcon() },
                            tooltip = "Clear Formatting",
                            testTag = "toolbar_clear",
                            onClick = {
                                controller.clearFormatting()
                                onRequestFocus()
                            },
                        )
                    }

                    val isCodeBlock = activeBlock.attributes.kind is MdBlockKind.CodeBlock
                    if (!isCodeBlock) {
                        EditorToolbarDivider()
                        for (lvl in 1..3) {
                            EditorToolbarButton(
                                icon = { HeadingIcon(level = lvl) },
                                tooltip = "Heading $lvl (Ctrl+Alt+$lvl / Cmd+Alt+$lvl)",
                                isActive = activeBlock.attributes.kind == MdBlockKind.Heading(lvl),
                                testTag = "toolbar_h$lvl",
                                onClick = {
                                    controller.toggleHeading(lvl)
                                    onRequestFocus()
                                },
                            )
                        }
                        EditorToolbarButton(
                            icon = { BulletListIcon() },
                            tooltip = "Bulleted List",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is MdBlockWrapper.ListItem && it.kind == MdListKind.Bullet
                                },
                            testTag = "toolbar_bullet_list",
                            onClick = {
                                controller.toggleListItem(MdListKind.Bullet)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { OrderedListIcon() },
                            tooltip = "Numbered List",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is MdBlockWrapper.ListItem && it.kind == MdListKind.Ordered
                                },
                            testTag = "toolbar_ordered_list",
                            onClick = {
                                controller.toggleListItem(MdListKind.Ordered)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { TaskListIcon() },
                            tooltip = "Task List",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is MdBlockWrapper.ListItem && it.kind == MdListKind.Task
                                },
                            testTag = "toolbar_task_list",
                            onClick = {
                                controller.toggleListItem(MdListKind.Task)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { QuoteIcon() },
                            tooltip = "Blockquote",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is MdBlockWrapper.Blockquote
                                },
                            testTag = "toolbar_quote",
                            onClick = {
                                controller.toggleQuoteWrapper()
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { CalloutIcon() },
                            tooltip = "Callout Note",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is MdBlockWrapper.Callout
                                },
                            testTag = "toolbar_callout",
                            onClick = {
                                controller.wrapInCallout(MdCalloutKind.Note, toggleIfSame = true)
                                onRequestFocus()
                            },
                        )
                    }

                    if (isCodeBlock) {
                        EditorToolbarDivider()
                    }
                    EditorToolbarButton(
                        icon = { CodeBlockIcon() },
                        tooltip = "Code Block",
                        isActive = isCodeBlock,
                        testTag = "toolbar_code_block",
                        onClick = {
                            if (isCodeBlock) {
                                controller.setBlockKind(MdBlockKind.Paragraph)
                            } else {
                                controller.setBlockKind(MdBlockKind.CodeBlock(""))
                            }
                            onRequestFocus()
                        },
                    )
                },
                trailingActions = trailingToolbarActions,
            )
        }

        Box(
            modifier =
                Modifier.weight(1f)
                    .fillMaxWidth()
                    .imePadding()
                    .editorTextInput(controller = controller, enabled = mode == EditorMode.Edit)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        isEditorFocused = focusState.isFocused
                        compactChromeState?.isEditorFocused = focusState.isFocused
                    }
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        handleMdHardwareKeyEvent(
                            event = event,
                            controller = controller,
                            onCopyToClipboard = { clipboardManager.setText(AnnotatedString(it)) },
                            onReadFromClipboard = { clipboardManager.getText()?.text },
                        )
                    }
                    .onGloballyPositioned { coords ->
                        layoutRegistry.viewportCoordinates = coords
                        viewportHeightPx = coords.size.height
                    }
                    .testTag("md_editor_viewport"),
        ) {
            val caretAlpha = rememberCaretBlinkAlpha(enabled = mode == EditorMode.Edit)

            val statusBarTopPadding =
                WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val editorContentPadding =
                if (isCompact) {
                    PaddingValues(
                        start = spacing.md,
                        end = spacing.md,
                        top = statusBarTopPadding + 72.dp,
                        bottom = 96.dp,
                    )
                } else {
                    PaddingValues(horizontal = spacing.xl, vertical = spacing.lg)
                }

            LazyColumn(
                state = listState,
                contentPadding = editorContentPadding,
                modifier =
                    Modifier.fillMaxSize()
                        .editorPointerSelectionInput(
                            controller = controller,
                            layoutRegistry = layoutRegistry,
                            listState = listState,
                            onRequestFocus = onRequestFocus,
                            onCustomClick = { hit, isModPressed ->
                                // Check if click hits a Link span
                                val linksAtHit =
                                    rope.spansAt(hit.documentIndex).mapNotNull {
                                        (it.payload.style as? MdSpanStyle.Link)?.url
                                    }
                                val hitUrl = linksAtHit.firstOrNull()
                                if (hitUrl != null && (mode == EditorMode.View || isModPressed)) {
                                    onNavigateToUrl?.invoke(hitUrl)
                                    true
                                } else {
                                    false
                                }
                            },
                        ),
            ) {
                items(
                    items = rope.blocks,
                    key = { block: BlockRange<MdBlock> -> block.id.toString() },
                ) { block ->
                    val blockText = rope.text(block.charRange)
                    val styledRuns =
                        remember(rope, block) {
                            controller.styleProvider.provideStyledRuns(rope, block)
                        }
                    val blockIme =
                        if (imeComposition?.blockId == block.id) {
                            BlockImeOverlay(
                                offsetInBlock = imeComposition!!.offsetInBlock,
                                composingText = imeComposition!!.composingText,
                                compositionSelection = imeComposition!!.compositionSelection,
                            )
                        } else {
                            null
                        }
                    val isPulsed = pulsedBlockId == block.id && pulseAlpha.value > 0.01f

                    RichBlockRow(
                        blockId = block.id,
                        blockIndex = block.blockIndex,
                        charRange = block.charRange,
                        blockText = blockText,
                        styledRuns = styledRuns,
                        selection = selection,
                        editorMode = mode,
                        imeOverlay = blockIme,
                        layoutCache = controller.layoutCache,
                        layoutRegistry = layoutRegistry,
                        onToggleTaskChecked = { controller.toggleTaskChecked(it) },
                        onOpenCodeLanguagePicker = { bId ->
                            val lang =
                                (block.attributes.kind as? MdBlockKind.CodeBlock)
                                    ?.language
                                    .orEmpty()
                            controller.openOverlay(
                                ActiveEditorOverlay.CodeLanguagePicker(
                                    blockId = bId,
                                    currentLanguage = lang,
                                ),
                            )
                        },
                        onCopyCodeBlock = { code ->
                            clipboardManager.setText(AnnotatedString(code))
                        },
                        highlightPulseAlpha = if (isPulsed) pulseAlpha.value else 0f,
                        isBlockPulsed = isPulsed,
                        caretAlpha = caretAlpha,
                    )
                }

                item(key = "editor-footer-spacing") {
                    Box(modifier = Modifier.height(spacing.xxl))
                }
            }

            if (viewportOverlayContent != null) {
                viewportOverlayContent()
            }

            if (
                isTouchPlatform &&
                    (!selection.isCollapsed || (mode == EditorMode.Edit && isEditorFocused))
            ) {
                EditorSelectionHandlesOverlay(
                    controller = controller,
                    rope = rope,
                    selection = selection,
                    layoutRegistry = layoutRegistry,
                )
            }

            if (isCompact && showTopToolbar) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = showCompactEditingToolbar,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .onSizeChanged { compactToolbarHeightPx = it.height },
                ) {
                    CompactEditorToolbarIsland(
                        mode = mode,
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onUndo = {
                            controller.undo()
                            onRequestFocus()
                        },
                        onRedo = {
                            controller.redo()
                            onRequestFocus()
                        },
                        onModeChange = {
                            controller.setMode(it)
                            onRequestFocus()
                        },
                        formattingActions = {
                            EditorToolbarDivider()
                            EditorToolbarButton(
                                icon = { BoldIcon() },
                                tooltip = "Bold",
                                isActive = MdSpanStyle.Bold in activeStyles,
                                testTag = "toolbar_bold",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.Bold)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { ItalicIcon() },
                                tooltip = "Italic",
                                isActive = MdSpanStyle.Italic in activeStyles,
                                testTag = "toolbar_italic",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.Italic)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { UnderlineIcon() },
                                tooltip = "Underline",
                                isActive = MdSpanStyle.Underline in activeStyles,
                                testTag = "toolbar_underline",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.Underline)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { StrikethroughIcon() },
                                tooltip = "Strikethrough",
                                isActive = MdSpanStyle.Strikethrough in activeStyles,
                                testTag = "toolbar_strikethrough",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.Strikethrough)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { InlineCodeIcon() },
                                tooltip = "Inline Code",
                                isActive = MdSpanStyle.InlineCode in activeStyles,
                                testTag = "toolbar_inline_code",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.InlineCode)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { HeadingIcon(level = 1) },
                                tooltip = "Heading 1",
                                isActive = activeBlock.attributes.kind == MdBlockKind.Heading(1),
                                testTag = "toolbar_h1",
                                onClick = {
                                    controller.toggleHeading(1)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { BulletListIcon() },
                                tooltip = "Bulleted List",
                                isActive =
                                    activeBlock.attributes.wrappers.any {
                                        it is MdBlockWrapper.ListItem &&
                                            it.kind == MdListKind.Bullet
                                    },
                                testTag = "toolbar_bullet_list",
                                onClick = {
                                    controller.toggleListItem(MdListKind.Bullet)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { TaskListIcon() },
                                tooltip = "Task List",
                                isActive =
                                    activeBlock.attributes.wrappers.any {
                                        it is MdBlockWrapper.ListItem && it.kind == MdListKind.Task
                                    },
                                testTag = "toolbar_task_list",
                                onClick = {
                                    controller.toggleListItem(MdListKind.Task)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { QuoteIcon() },
                                tooltip = "Blockquote",
                                isActive =
                                    activeBlock.attributes.wrappers.any {
                                        it is MdBlockWrapper.Blockquote
                                    },
                                testTag = "toolbar_quote",
                                onClick = {
                                    controller.toggleQuoteWrapper()
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                icon = { CodeBlockIcon() },
                                tooltip = "Code Block",
                                isActive = activeBlock.attributes.kind is MdBlockKind.CodeBlock,
                                testTag = "toolbar_code_block",
                                onClick = {
                                    if (activeBlock.attributes.kind is MdBlockKind.CodeBlock) {
                                        controller.setBlockKind(MdBlockKind.Paragraph)
                                    } else {
                                        controller.setBlockKind(MdBlockKind.CodeBlock(""))
                                    }
                                    onRequestFocus()
                                },
                            )
                        },
                        trailingActions = trailingToolbarActions,
                    )
                }
            }

            // Render mutually exclusive active overlay
            val vpBounds = layoutRegistry.viewportBoundsInWindow
            when (val overlay = activeOverlay) {
                is ActiveEditorOverlay.InlineActionBar -> {
                    if (!isCompact) {
                        val selBounds =
                            remember(layoutRegistry.layoutRevision, rope, overlay.selectionRange) {
                                layoutRegistry.selectionAnchorBoundsInWindow(
                                    rope,
                                    overlay.selectionRange,
                                )
                            }
                        EditorInlineActionBar(
                            mode = mode,
                            selection = selection,
                            documentLength = rope.length,
                            selectionBoundsInWindow = selBounds,
                            viewportBoundsInWindow = vpBounds,
                            onCut = {
                                controller.cutSelectionMarkdown()?.let {
                                    clipboardManager.setText(AnnotatedString(it))
                                }
                                onRequestFocus()
                            },
                            onCopy = {
                                controller.copySelectionMarkdown()?.let {
                                    clipboardManager.setText(AnnotatedString(it))
                                }
                                onRequestFocus()
                            },
                            onPaste = {
                                clipboardManager.getText()?.text?.let {
                                    controller.pasteMarkdown(it)
                                }
                                onRequestFocus()
                            },
                            onSelectAll = {
                                controller.selectAll()
                                onRequestFocus()
                            },
                            inlineFormattingActions = {
                                EditorToolbarButton(
                                    icon = { BoldIcon() },
                                    tooltip = "Bold (Ctrl+B / Cmd+B)",
                                    isActive = MdSpanStyle.Bold in activeStyles,
                                    testTag = "inline_bold",
                                    onClick = {
                                        controller.toggleStyle(MdSpanStyle.Bold)
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    icon = { ItalicIcon() },
                                    tooltip = "Italic (Ctrl+I / Cmd+I)",
                                    isActive = MdSpanStyle.Italic in activeStyles,
                                    testTag = "inline_italic",
                                    onClick = {
                                        controller.toggleStyle(MdSpanStyle.Italic)
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    icon = { UnderlineIcon() },
                                    tooltip = "Underline (Ctrl+U / Cmd+U)",
                                    isActive = MdSpanStyle.Underline in activeStyles,
                                    testTag = "inline_underline",
                                    onClick = {
                                        controller.toggleStyle(MdSpanStyle.Underline)
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    icon = { StrikethroughIcon() },
                                    tooltip = "Strikethrough (Ctrl+Shift+X / Cmd+Shift+X)",
                                    isActive = MdSpanStyle.Strikethrough in activeStyles,
                                    testTag = "inline_strikethrough",
                                    onClick = {
                                        controller.toggleStyle(MdSpanStyle.Strikethrough)
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    icon = { InlineCodeIcon() },
                                    tooltip = "Inline Code (Ctrl+` / Cmd+`)",
                                    isActive = MdSpanStyle.InlineCode in activeStyles,
                                    testTag = "inline_code",
                                    onClick = {
                                        controller.toggleStyle(MdSpanStyle.InlineCode)
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    icon = { LinkIcon() },
                                    tooltip = "Add or Edit Link (Ctrl+K / Cmd+K)",
                                    isActive = activeStyles.any { it is MdSpanStyle.Link },
                                    testTag = "inline_link",
                                    onClick = { controller.openLinkPopover() },
                                )
                                EditorToolbarButton(
                                    icon = { ClearFormattingIcon() },
                                    tooltip = "Clear Formatting",
                                    testTag = "inline_clear",
                                    onClick = {
                                        controller.clearFormatting()
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarDivider()
                            },
                        )
                    }
                }

                is ActiveEditorOverlay.SlashCommandMenu -> {
                    val anchorRect =
                        remember(layoutRegistry.layoutRevision, rope, overlay.state.triggerIndex) {
                            layoutRegistry.cursorRectInWindow(rope, overlay.state.triggerIndex)
                        }
                    if (vpBounds == null || anchorRect != null) {
                        SlashCommandPopup(
                            state = overlay.state,
                            anchorRectInWindow = anchorRect,
                            viewportBoundsInWindow = vpBounds,
                            onSelectItem = {
                                controller.executeSelectedSlashCommand(it)
                                onRequestFocus()
                            },
                            onDismiss = {
                                controller.dismissOverlay()
                                onRequestFocus()
                            },
                        )
                    }
                }

                is ActiveEditorOverlay.LinkPopover -> {
                    val anchorRect =
                        remember(layoutRegistry.layoutRevision, rope, overlay.state.range) {
                            layoutRegistry
                                .selectionAnchorBoundsInWindow(rope, overlay.state.range)
                                ?.bottomLineRect
                                ?: layoutRegistry.cursorRectInWindow(
                                    rope,
                                    overlay.state.range.first,
                                )
                        }
                    if (vpBounds == null || anchorRect != null) {
                        LinkEditorPopover(
                            state = overlay.state,
                            anchorRectInWindow = anchorRect,
                            viewportBoundsInWindow = vpBounds,
                            onApply = { url, title, carrier ->
                                controller.applyLinkPopover(url, title, carrier)
                                onRequestFocus()
                            },
                            onRemove = {
                                controller.removeActiveLink()
                                onRequestFocus()
                            },
                            onOpenUrl = onNavigateToUrl,
                            onDismiss = {
                                controller.dismissOverlay()
                                onRequestFocus()
                            },
                        )
                    }
                }

                is ActiveEditorOverlay.CodeLanguagePicker -> {
                    val anchorRect =
                        remember(layoutRegistry.layoutRevision, overlay.blockId) {
                            layoutRegistry.badgeBoundsInWindow(
                                overlay.blockId,
                                BlockBadgeKind.CodeLanguage,
                            )
                        }
                    if (vpBounds == null || anchorRect != null) {
                        CodeLanguagePickerPopover(
                            blockId = overlay.blockId,
                            currentLanguage = overlay.currentLanguage,
                            initialQuery = overlay.query,
                            anchorRectInWindow = anchorRect,
                            viewportBoundsInWindow = vpBounds,
                            onSelectLanguage = { lang ->
                                controller.setCodeBlockLanguage(overlay.blockId, lang)
                                onRequestFocus()
                            },
                            onDismiss = {
                                controller.dismissOverlay()
                                onRequestFocus()
                            },
                        )
                    }
                }

                else -> {}
            }
        }
    }
}

private fun handleMdHardwareKeyEvent(
    event: KeyEvent,
    controller: MdEditorController,
    onCopyToClipboard: (String) -> Unit,
    onReadFromClipboard: () -> String?,
): Boolean {
    if (event.type != KeyEventType.KeyDown) {
        return handleEditorHardwareKeyEvent(
            event = event,
            controller = controller,
            onCopyToClipboard = { controller.copySelectionMarkdown()?.let(onCopyToClipboard) },
            onReadFromClipboard = onReadFromClipboard,
        )
    }

    val isCommand = event.isCtrlPressed || event.isMetaPressed
    val isShift = event.isShiftPressed
    val isAlt = event.isAltPressed

    // Slash menu arrow navigation
    if (controller.activeOverlay.value is ActiveEditorOverlay.SlashCommandMenu) {
        when (event.key) {
            Key.DirectionDown -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.moveSlashSelection(1)
                return true
            }
            Key.DirectionUp -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.moveSlashSelection(-1)
                return true
            }
            Key.Enter,
            Key.NumPadEnter,
            Key.Tab -> {
                flushPendingKeyDownTypedCodePoint(controller)
                return controller.executeSelectedSlashCommand()
            }
            else -> {}
        }
    }

    // Enter variants: Mod+Enter vs Shift+Enter vs Enter
    if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
        flushPendingKeyDownTypedCodePoint(controller)
        when {
            isCommand -> {
                controller.insertContinuationBlock()
                return true
            }
            isShift -> {
                controller.insertSoftLineBreak()
                return true
            }
            else -> {
                controller.insertNewline()
                return true
            }
        }
    }

    if (event.key == Key.Tab) {
        flushPendingKeyDownTypedCodePoint(controller)
        if (controller.handleTab(isShift)) return true
    }

    // Stage 2 formatting shortcuts
    if (isCommand && !isAlt) {
        when (event.shortcutKey()) {
            Key.B -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.toggleStyle(MdSpanStyle.Bold)
                return true
            }
            Key.I -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.toggleStyle(MdSpanStyle.Italic)
                return true
            }
            Key.U -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.toggleStyle(MdSpanStyle.Underline)
                return true
            }
            Key.X -> {
                if (isShift) {
                    flushPendingKeyDownTypedCodePoint(controller)
                    controller.toggleStyle(MdSpanStyle.Strikethrough)
                    return true
                }
            }
            Key.E -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.toggleStyle(MdSpanStyle.InlineCode)
                return true
            }
            Key.K -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.openLinkPopover()
                return true
            }
            Key.Backslash -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.clearFormatting()
                return true
            }
            Key.C -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.copySelectionMarkdown()?.let(onCopyToClipboard)
                return true
            }
            Key.V -> {
                flushPendingKeyDownTypedCodePoint(controller)
                if (isShift) {
                    onReadFromClipboard()?.let { controller.pastePlainText(it) }
                } else {
                    onReadFromClipboard()?.let { controller.pasteMarkdown(it) }
                }
                return true
            }
            else -> {}
        }
    }

    return handleEditorHardwareKeyEvent(
        event = event,
        controller = controller,
        onCopyToClipboard = { controller.copySelectionMarkdown()?.let(onCopyToClipboard) },
        onReadFromClipboard = onReadFromClipboard,
    )
}

/**
 * Preview demonstrating Stage 2 Markdown CRDT (`MdCrdt`) formatting using an absurd kitchen
 * appliance manual.
 */
@Composable
@Suppress("LongMethod")
public fun MdEditorPreview(
    modifier: Modifier = Modifier,
    initialFirstVisibleItemIndex: Int = 0,
) {
    val sampleMarkdown =
        """
        # Hyper-Quantum Bagel Defabricator 9000™

        The **Hyper-Quantum Bagel Defabricator 9000™** is an *interdimensional* countertop appliance designed to toast, slice, and <u>sub-atomically reassemble</u> your breakfast across parallel realities. Say goodbye to ~~uneven browning and cold butter~~ forever with zero-point thermodynamic resonance.

        For warranty inquiries and temporal displacement insurance, visit our [Customer Support Portal](https://quantum-kitchen.dev/support "Galactic Consumer Protection").

        ---

        ## Technical Specifications

        The Defabricator operates on a dual-core `tachyon-induction` grid with continuous wave-function collapse.

        ```json
        {
          "model": "HQBD-9000-XT",
          "power_output": "1.21 Gigawatts",
          "plasma_containment": "Nominal",
          "multiverse_sync_mhz": 432.88
        }
        ```

        ## Operating Instructions

        1. Place a standard multi-grain or everything bagel into the primary containment hopper.
        2. Select your desired target quantum state:
           - Superposed Toasting (both crispy and doughy until observed)
           - Retro-Causal Warmth (toasted five minutes before insertion)
        3. Engage the gravitational clutch and wait for the auditory chime.

        ### Pre-Toast Safety Checklist

        - [x] Antimatter crumb tray securely locked
        - [x] Cream cheese phase-inverter calibrated
        - [ ] Pets and small time travelers safely relocated outside the 5-meter event horizon
        - [ ] Temporal flux capacitor properly grounded

        > [!WARNING]
        > Do not operate in reverse-entropy mode while toasting frozen pastries. Past incidents resulted in warm wheat dough returning to harvest year 1994.

        > [!TIP]
        > Smear butter across the event horizon before initiating tachyon pulse for atomic-level spreadability.

        > [!NOTE]
        > Schmear viscosity may vary across dimensional timelines.

        > "A triumph of domestic physics, though my kitchen now smells faintly of ozone and blueberry."
        > — *Cosmic Cuisine Review*
        """
            .trimIndent()

    val controller = remember {
        val document = MarkdownCodec.parse("preview-peer", sampleMarkdown)
        MdEditorController(document = document)
    }
    val listState =
        rememberLazyListState(initialFirstVisibleItemIndex = initialFirstVisibleItemIndex)

    LavaTheme {
        MdEditorView(
            controller = controller,
            listState = listState,
            modifier = modifier.fillMaxSize(),
        )
    }
}
