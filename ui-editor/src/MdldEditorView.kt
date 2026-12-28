package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.font.FontFamily
import io.github.ptitjes.lava.core.editor.controller.MdLdEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.navigation.SemanticNavigationTarget
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.ui.contracts.BlockBadgeKind
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.canvas.EditorSelectionHandlesOverlay
import io.github.ptitjes.lava.ui.editor.canvas.RichBlockRow
import io.github.ptitjes.lava.ui.editor.canvas.rememberCaretBlinkAlpha
import io.github.ptitjes.lava.ui.editor.ime.editorTextInput
import io.github.ptitjes.lava.ui.editor.popover.CodeLanguagePickerPopover
import io.github.ptitjes.lava.ui.editor.popover.LinkEditorPopover
import io.github.ptitjes.lava.ui.editor.popover.MdLdCompletionPopup
import io.github.ptitjes.lava.ui.editor.popover.QuadInspectorPopover
import io.github.ptitjes.lava.ui.editor.popover.SlashCommandPopup
import io.github.ptitjes.lava.ui.editor.toolbar.BoldIcon
import io.github.ptitjes.lava.ui.editor.toolbar.ClearFormattingIcon
import io.github.ptitjes.lava.ui.editor.toolbar.CompactEditorToolbarIsland
import io.github.ptitjes.lava.ui.editor.toolbar.EditorActionToolbar
import io.github.ptitjes.lava.ui.editor.toolbar.EditorHighlightPickerButton
import io.github.ptitjes.lava.ui.editor.toolbar.EditorInlineActionBar
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarBlockActions
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarDivider
import io.github.ptitjes.lava.ui.editor.toolbar.EditorToolbarInlineActions
import io.github.ptitjes.lava.ui.editor.toolbar.InlineCodeIcon
import io.github.ptitjes.lava.ui.editor.toolbar.ItalicIcon
import io.github.ptitjes.lava.ui.editor.toolbar.LinkIcon
import io.github.ptitjes.lava.ui.kit.LavaVerticallyScrollableContainer
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.compactChromeScrollTransform
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.shortcutKey
import kotlinx.coroutines.delay

/**
 * Stage 3 MD-LD Linked Data Editor composable (`lava:type:markdown-ld`) backed by
 * [MdLdEditorController].
 */
@Composable
public fun MdLdEditorView(
    controller: MdLdEditorController,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    layoutRegistry: VisibleBlockLayoutRegistry = remember { VisibleBlockLayoutRegistry() },
    showTopToolbar: Boolean = true,
    onNavigateToTarget: ((SemanticNavigationTarget) -> Unit)? = null,
    viewportOverlayContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingToolbarActions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    @Suppress("DEPRECATION") val clipboardManager = LocalClipboardManager.current
    val capabilities = LocalLavaUiCapabilities.current
    val isTouchPlatform = capabilities.isTouchPlatform
    val isCompact = capabilities.isCompact
    val compactChromeState = LocalCompactChromeState.current
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val onRequestFocus: () -> Unit = {
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {}
        if (controller.mode.value == EditorMode.Edit) {
            compactChromeState?.showToolbars(animated = true)
            softwareKeyboardController?.show()
        }
    }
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
    val navBarInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime
    val imeToolbarState = remember { EditorImeToolbarState() }
    val caretVerticalMarginPx = with(density) { spacing.sm.toPx() }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var compactToolbarHeightPx by remember { mutableIntStateOf(0) }
    val areCompactToolbarsVisible = compactChromeState?.areToolbarsVisible ?: true
    val showCompactEditingToolbar =
        isCompact &&
            showTopToolbar &&
            (isEditorFocused || !selection.isCollapsed) &&
            areCompactToolbarsVisible

    layoutRegistry.activeRope = rope
    controller.visualNavigationDelegate = layoutRegistry

    EditorImeDismissFocusEffect(
        enabled = isCompact && isTouchPlatform,
        isEditorFocused = isEditorFocused,
        compactChromeState = compactChromeState,
        imeInsets = imeInsets,
        imeToolbarState = imeToolbarState,
    )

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
    var pulsedSpanId by remember { mutableStateOf<SpanId?>(null) }

    LaunchedEffect(revealRequest) {
        val req = revealRequest ?: return@LaunchedEffect
        onRequestFocus()
        val targetBlock = rope.blockById(req.blockId) ?: return@LaunchedEffect
        pulsedBlockId = req.blockId
        pulsedSpanId = req.spanId
        listState.animateScrollToItem(targetBlock.blockIndex)
        pulseAlpha.snapTo(0f)
        pulseAlpha.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        delay(1200)
        pulseAlpha.animateTo(0f, tween(500, easing = FastOutSlowInEasing))
        pulsedBlockId = null
        pulsedSpanId = null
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
            activeSpansAtCaret.mapNotNull { (it.payload as? MdLdSpan.Formatting)?.style }
        }
    val activeBlock =
        remember(rope, selection.focus.index) {
            rope.blockAt(selection.focus.index.coerceIn(0, rope.length))
        }
    val canIndentActiveBlock =
        remember(rope, activeBlock) {
            val wrappers = activeBlock.attributes.wrappers
            val isListItem = wrappers.lastOrNull() is MdBlockWrapper.ListItem
            val depth = wrappers.lastIndex
            isListItem &&
                activeBlock.blockIndex > 0 &&
                rope
                    .blockByIndex(activeBlock.blockIndex - 1)
                    .attributes
                    .wrappers
                    .getOrNull(depth) is MdBlockWrapper.ListItem
        }
    val canOutdentActiveBlock = activeBlock.attributes.wrappers.isNotEmpty()

    fun dispatchSemanticNavigation(iriOrUrl: String) {
        val target = controller.linkRouter.resolveTarget(rope, iriOrUrl) ?: return
        when (target) {
            is SemanticNavigationTarget.InDocumentEntity -> {
                controller.revealEntity(target.location.iri)
            }
            is SemanticNavigationTarget.InDocumentHeading -> {
                controller.revealHeading(target.blockId)
            }
            else -> {
                onNavigateToTarget?.invoke(target)
            }
        }
    }

    val topToolbarScrollState = rememberScrollState()
    val compactToolbarScrollState = rememberScrollState()

    Column(
        modifier = modifier.fillMaxSize().background(colors.surface).testTag("mdld_editor_view"),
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
                scrollState = topToolbarScrollState,
                formattingActions = {
                    if (!selection.isCollapsed) {
                        EditorToolbarDivider()
                        EditorToolbarInlineActions(
                            activeStyles = activeStyles,
                            onToggleStyle = {
                                controller.toggleStyle(it)
                                onRequestFocus()
                            },
                            onOpenLink = { controller.openLinkPopover() },
                            onClearFormatting = {
                                controller.clearFormatting()
                                onRequestFocus()
                            },
                            onRemoveHighlight = {
                                controller.removeHighlight()
                                onRequestFocus()
                            },
                        )

                        EditorToolbarDivider()
                        EditorToolbarButton(
                            label = "=S",
                            tooltip = "Semantic Subject",
                            fontFamily = FontFamily.Monospace,
                            testTag = "toolbar_semantic_subject",
                            onClick = {
                                controller.annotateSelectionWithSemanticRole(
                                    MdLdSemanticRole.Subject,
                                )
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = "?P",
                            tooltip = "Semantic Predicate",
                            fontFamily = FontFamily.Monospace,
                            testTag = "toolbar_semantic_predicate",
                            onClick = {
                                controller.annotateSelectionWithSemanticRole(
                                    MdLdSemanticRole.Predicate,
                                )
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = ".C",
                            tooltip = "Semantic Class",
                            fontFamily = FontFamily.Monospace,
                            testTag = "toolbar_semantic_class",
                            onClick = {
                                controller.annotateSelectionWithSemanticRole(
                                    MdLdSemanticRole.ClassAnnotation,
                                )
                                onRequestFocus()
                            },
                        )
                    }

                    EditorToolbarBlockActions(
                        blockKind = activeBlock.attributes.kind,
                        wrappers = activeBlock.attributes.wrappers,
                        canIndent = canIndentActiveBlock,
                        canOutdent = canOutdentActiveBlock,
                        showQuickHeadings = true,
                        onToggleHeading = { lvl ->
                            controller.toggleHeading(lvl)
                            onRequestFocus()
                        },
                        onToggleList = { kind ->
                            controller.toggleListItem(kind)
                            onRequestFocus()
                        },
                        onIndent = {
                            controller.indentBlock()
                            onRequestFocus()
                        },
                        onOutdent = {
                            controller.outdentBlock()
                            onRequestFocus()
                        },
                        onToggleQuote = {
                            controller.toggleQuoteWrapper()
                            onRequestFocus()
                        },
                        onSelectCallout = { kind ->
                            controller.wrapInCallout(kind, toggleIfSame = true)
                            onRequestFocus()
                        },
                        onToggleCodeBlock = {
                            if (activeBlock.attributes.kind is MdBlockKind.CodeBlock) {
                                controller.setBlockKind(MdBlockKind.Paragraph)
                            } else {
                                controller.setBlockKind(MdBlockKind.CodeBlock(""))
                            }
                            onRequestFocus()
                        },
                        onToggleHorizontalRule = {
                            if (activeBlock.attributes.kind is MdBlockKind.HorizontalRule) {
                                controller.setBlockKind(MdBlockKind.Paragraph)
                            } else {
                                controller.setBlockKind(MdBlockKind.HorizontalRule)
                            }
                            onRequestFocus()
                        },
                    )
                },
                trailingActions = trailingToolbarActions,
            )
        }

        BoxWithConstraints(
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
                        handleMdLdHardwareKeyEvent(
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
                    .testTag("mdld_editor_viewport"),
        ) {
            val caretAlphaProvider =
                rememberCaretBlinkAlpha(
                    enabled = mode == EditorMode.Edit && selection.isCollapsed,
                    resetKey = selection.focus.index to imeComposition,
                )
            val latestMode by rememberUpdatedState(mode)
            val onToggleTaskChecked: (BlockId) -> Unit =
                remember(controller) { { bId -> controller.toggleTaskChecked(bId) } }
            val onCopyCodeBlock: (String) -> Unit =
                remember(clipboardManager) {
                    { code -> clipboardManager.setText(AnnotatedString(code)) }
                }
            val onClickBlockLdBadge: (BlockId, MdLdPayload) -> Unit =
                remember(controller) {
                    { bId, _ ->
                        controller.openQuadInspectorForBlock(
                            bId,
                            forceReadOnly = latestMode == EditorMode.View,
                        )
                    }
                }

            val editorContentPadding =
                editorContentPadding(
                    isCompact = isCompact,
                    viewportHeight = maxHeight,
                    spacing = spacing,
                )

            LavaVerticallyScrollableContainer(
                scrollState = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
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
                                    // 1. Check if click hits a Semantic Pill
                                    val pillSpanId =
                                        hit.hitSemanticPillSpanId
                                            ?: rope
                                                .spansAt(hit.documentIndex)
                                                .firstOrNull { it.payload is MdLdSpan.Semantic }
                                                ?.spanId
                                    if (pillSpanId != null) {
                                        val semSpan =
                                            rope.spanById(pillSpanId)?.payload as? MdLdSpan.Semantic
                                        val targetIri = semSpan?.payload?.iri.orEmpty()
                                        if (mode == EditorMode.View || isModPressed) {
                                            if (targetIri.isNotEmpty()) {
                                                dispatchSemanticNavigation(targetIri)
                                            } else {
                                                controller.openQuadInspectorForSpan(
                                                    pillSpanId,
                                                    forceReadOnly = true,
                                                )
                                            }
                                            return@editorPointerSelectionInput true
                                        }
                                    }

                                    // 2. Check if click hits a Markdown Link span
                                    val linkUrl =
                                        rope
                                            .spansAt(hit.documentIndex)
                                            .mapNotNull {
                                                ((it.payload as? MdLdSpan.Formatting)?.style
                                                        as? MdSpanStyle.Link)
                                                    ?.url
                                            }
                                            .firstOrNull()
                                    if (
                                        linkUrl != null && (mode == EditorMode.View || isModPressed)
                                    ) {
                                        dispatchSemanticNavigation(linkUrl)
                                        return@editorPointerSelectionInput true
                                    }
                                    false
                                },
                            ),
                ) {
                    items(
                        items = rope.blocks,
                        key = { block: BlockRange<MdLdBlock> -> block.id.toString() },
                    ) { block ->
                        val blockText =
                            remember(rope, block.charRange) { rope.text(block.charRange) }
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
                        val isBlockPulsed =
                            pulsedBlockId == block.id &&
                                pulsedSpanId == null &&
                                pulseAlpha.value > 0.01f
                        val currentBlockKind = block.attributes.kind
                        val onOpenCodeLanguagePicker: (BlockId) -> Unit =
                            remember(controller, currentBlockKind) {
                                { bId ->
                                    val lang =
                                        (currentBlockKind as? MdBlockKind.CodeBlock)
                                            ?.language
                                            .orEmpty()
                                    controller.openOverlay(
                                        ActiveEditorOverlay.CodeLanguagePicker(
                                            blockId = bId,
                                            currentLanguage = lang,
                                        ),
                                    )
                                }
                            }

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
                            onToggleTaskChecked = onToggleTaskChecked,
                            onOpenCodeLanguagePicker = onOpenCodeLanguagePicker,
                            onCopyCodeBlock = onCopyCodeBlock,
                            onClickBlockLdBadge = onClickBlockLdBadge,
                            highlightedSpanId = pulsedSpanId,
                            highlightPulseAlpha = pulseAlpha.value,
                            isBlockPulsed = isBlockPulsed,
                            caretAlphaProvider = caretAlphaProvider,
                        )
                    }

                    item(key = "editor-footer-spacing") {
                        Box(modifier = Modifier.height(spacing.xxl))
                    }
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

            if (isCompact && showTopToolbar && areCompactToolbarsVisible) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isEditorFocused || !selection.isCollapsed,
                    enter = CompactEditorToolbarEnterTransition,
                    exit = CompactEditorToolbarExitTransition,
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .windowInsetsPadding(navBarInsets.exclude(imeInsets))
                            .onSizeChanged { compactToolbarHeightPx = it.height }
                            .compactEditorToolbarImeTransform(
                                imeState = imeToolbarState,
                                imeInsets = imeInsets,
                                navBarInsets = navBarInsets,
                                enabled =
                                    isCompact &&
                                        isTouchPlatform &&
                                        selection.isCollapsed &&
                                        compactChromeState?.isEditorOverlayActive != true,
                                barHeightPx = { compactToolbarHeightPx },
                            )
                            .compactChromeScrollTransform(
                                chromeState = compactChromeState,
                                direction = 1f,
                                barHeightPx = { compactToolbarHeightPx },
                                edgeInsetPx = { navBarInsets.getBottom(density).toFloat() },
                            ),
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
                        scrollState = compactToolbarScrollState,
                        formattingActions = {
                            EditorToolbarDivider()
                            EditorToolbarInlineActions(
                                activeStyles = activeStyles,
                                onToggleStyle = {
                                    controller.toggleStyle(it)
                                    onRequestFocus()
                                },
                                onOpenLink = { controller.openLinkPopover() },
                                onClearFormatting = {
                                    controller.clearFormatting()
                                    onRequestFocus()
                                },
                                showShortcuts = false,
                                onRemoveHighlight = {
                                    controller.removeHighlight()
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarDivider()
                            EditorToolbarButton(
                                label = "=S",
                                tooltip = "Semantic Subject",
                                fontFamily = FontFamily.Monospace,
                                testTag = "toolbar_semantic_subject",
                                onClick = {
                                    controller.annotateSelectionWithSemanticRole(
                                        MdLdSemanticRole.Subject,
                                    )
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                label = "?P",
                                tooltip = "Semantic Predicate",
                                fontFamily = FontFamily.Monospace,
                                testTag = "toolbar_semantic_predicate",
                                onClick = {
                                    controller.annotateSelectionWithSemanticRole(
                                        MdLdSemanticRole.Predicate,
                                    )
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                label = ".C",
                                tooltip = "Semantic Class",
                                fontFamily = FontFamily.Monospace,
                                testTag = "toolbar_semantic_class",
                                onClick = {
                                    controller.annotateSelectionWithSemanticRole(
                                        MdLdSemanticRole.ClassAnnotation,
                                    )
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarBlockActions(
                                blockKind = activeBlock.attributes.kind,
                                wrappers = activeBlock.attributes.wrappers,
                                canIndent = canIndentActiveBlock,
                                canOutdent = canOutdentActiveBlock,
                                showQuickHeadings = false,
                                onToggleHeading = { lvl ->
                                    controller.toggleHeading(lvl)
                                    onRequestFocus()
                                },
                                onToggleList = { kind ->
                                    controller.toggleListItem(kind)
                                    onRequestFocus()
                                },
                                onIndent = {
                                    controller.indentBlock()
                                    onRequestFocus()
                                },
                                onOutdent = {
                                    controller.outdentBlock()
                                    onRequestFocus()
                                },
                                onToggleQuote = {
                                    controller.toggleQuoteWrapper()
                                    onRequestFocus()
                                },
                                onSelectCallout = { kind ->
                                    controller.wrapInCallout(kind, toggleIfSame = true)
                                    onRequestFocus()
                                },
                                onToggleCodeBlock = {
                                    if (activeBlock.attributes.kind is MdBlockKind.CodeBlock) {
                                        controller.setBlockKind(MdBlockKind.Paragraph)
                                    } else {
                                        controller.setBlockKind(MdBlockKind.CodeBlock(""))
                                    }
                                    onRequestFocus()
                                },
                                onToggleHorizontalRule = {
                                    if (activeBlock.attributes.kind is MdBlockKind.HorizontalRule) {
                                        controller.setBlockKind(MdBlockKind.Paragraph)
                                    } else {
                                        controller.setBlockKind(MdBlockKind.HorizontalRule)
                                    }
                                    onRequestFocus()
                                },
                            )
                        },
                    )
                }
            }

            // Render mutually exclusive active overlay
            val vpBounds = layoutRegistry.viewportBoundsInWindow
            when (val overlay = activeOverlay) {
                is ActiveEditorOverlay.InlineActionBar -> {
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
                            controller.cutSelectionMdLd()?.let {
                                clipboardManager.setText(AnnotatedString(it))
                            }
                            onRequestFocus()
                        },
                        onCopy = {
                            controller.copySelectionMdLd()?.let {
                                clipboardManager.setText(AnnotatedString(it))
                            }
                            onRequestFocus()
                        },
                        onPaste = {
                            clipboardManager.getText()?.text?.let { controller.pasteMdLd(it) }
                            onRequestFocus()
                        },
                        onSelectAll = {
                            controller.selectAll()
                            onRequestFocus()
                        },
                        inlineFormattingActions = {
                            if (!isCompact) {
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
                                EditorHighlightPickerButton(
                                    activeHighlightColor =
                                        activeStyles
                                            .filterIsInstance<MdSpanStyle.Highlight>()
                                            .firstOrNull()
                                            ?.color,
                                    onSelectHighlight = { color ->
                                        controller.toggleStyle(MdSpanStyle.Highlight(color))
                                        onRequestFocus()
                                    },
                                    onRemoveHighlight = {
                                        controller.removeHighlight()
                                        onRequestFocus()
                                    },
                                    tooltip = "Highlight",
                                    testTag = "inline_highlight",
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
                                EditorToolbarButton(
                                    label = "=S",
                                    tooltip = "Semantic Subject",
                                    fontFamily = FontFamily.Monospace,
                                    testTag = "inline_semantic_subject",
                                    onClick = {
                                        controller.annotateSelectionWithSemanticRole(
                                            MdLdSemanticRole.Subject,
                                        )
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    label = "?P",
                                    tooltip = "Semantic Predicate",
                                    fontFamily = FontFamily.Monospace,
                                    testTag = "inline_semantic_predicate",
                                    onClick = {
                                        controller.annotateSelectionWithSemanticRole(
                                            MdLdSemanticRole.Predicate,
                                        )
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarButton(
                                    label = ".C",
                                    tooltip = "Semantic Class",
                                    fontFamily = FontFamily.Monospace,
                                    testTag = "inline_semantic_class",
                                    onClick = {
                                        controller.annotateSelectionWithSemanticRole(
                                            MdLdSemanticRole.ClassAnnotation,
                                        )
                                        onRequestFocus()
                                    },
                                )
                                EditorToolbarDivider()
                            }
                        },
                    )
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

                is ActiveEditorOverlay.MdLdCompletion -> {
                    val anchorRect =
                        remember(layoutRegistry.layoutRevision, rope, overlay.state.triggerIndex) {
                            layoutRegistry.cursorRectInWindow(rope, overlay.state.triggerIndex)
                        }
                    if (vpBounds == null || anchorRect != null) {
                        MdLdCompletionPopup(
                            state = overlay.state,
                            anchorRectInWindow = anchorRect,
                            viewportBoundsInWindow = vpBounds,
                            onSelectCandidate = {
                                controller.acceptSelectedCompletionCandidate(it)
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
                                val sId = overlay.state.spanId
                                controller.dismissOverlay()
                                if (sId != null) {
                                    controller.document.edit(coalesce = false) { removeSpan(sId) }
                                }
                                onRequestFocus()
                            },
                            onOpenUrl = { dispatchSemanticNavigation(it) },
                            onDismiss = {
                                controller.dismissOverlay()
                                onRequestFocus()
                            },
                        )
                    }
                }

                is ActiveEditorOverlay.QuadInspector -> {
                    val state = overlay.state
                    val anchorRect =
                        remember(layoutRegistry.layoutRevision, rope, state) {
                            val targetSpanId = state.targetSpanId
                            if (targetSpanId != null) {
                                val sp = rope.spanById(targetSpanId)
                                val blk = rope.blockById(state.targetBlockId)
                                if (sp != null && blk != null) {
                                    val localRange =
                                        (sp.start - blk.charRange.first)..<(sp.end -
                                                blk.charRange.first)
                                    layoutRegistry.spanBoundsInWindow(
                                        state.targetBlockId,
                                        targetSpanId,
                                        localRange,
                                    )
                                } else {
                                    null
                                }
                            } else {
                                layoutRegistry.badgeBoundsInWindow(
                                    state.targetBlockId,
                                    BlockBadgeKind.SemanticLd,
                                )
                            }
                        }
                    if (vpBounds == null || anchorRect != null) {
                        QuadInspectorPopover(
                            state = state,
                            rope = rope,
                            anchorRectInWindow = anchorRect,
                            viewportBoundsInWindow = vpBounds,
                            onApply = {
                                controller.applyQuadInspectorPayload(it)
                                onRequestFocus()
                            },
                            onRemove = {
                                controller.removeQuadInspectorAnnotation()
                                onRequestFocus()
                            },
                            onNavigateToEntity = { iri ->
                                controller.dismissOverlay()
                                dispatchSemanticNavigation(iri)
                            },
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

                ActiveEditorOverlay.None -> {}
            }
        }
    }
}

private fun handleMdLdHardwareKeyEvent(
    event: KeyEvent,
    controller: MdLdEditorController,
    onCopyToClipboard: (String) -> Unit,
    onReadFromClipboard: () -> String?,
): Boolean {
    if (event.type != KeyEventType.KeyDown) {
        return handleEditorHardwareKeyEvent(
            event = event,
            controller = controller,
            onCopyToClipboard = onCopyToClipboard,
            onReadFromClipboard = onReadFromClipboard,
        )
    }

    val isCommand = event.isCtrlPressed || event.isMetaPressed
    val isShift = event.isShiftPressed
    val isAlt = event.isAltPressed

    // MD-LD completion popup navigation
    if (controller.activeOverlay.value is ActiveEditorOverlay.MdLdCompletion) {
        when (event.key) {
            Key.DirectionDown -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.moveCompletionSelection(1)
                return true
            }
            Key.DirectionUp -> {
                flushPendingKeyDownTypedCodePoint(controller)
                controller.moveCompletionSelection(-1)
                return true
            }
            Key.Enter,
            Key.NumPadEnter,
            Key.Tab -> {
                flushPendingKeyDownTypedCodePoint(controller)
                return controller.acceptSelectedCompletionCandidate()
            }
            else -> {}
        }
    }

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
                flushPendingKeyDownTypedCodePoint(controller)
                if (isShift) {
                    controller.toggleStyle(MdSpanStyle.Strikethrough)
                } else {
                    controller.cutSelectionMdLd()?.let(onCopyToClipboard)
                }
                return true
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
                controller.copySelectionMdLd()?.let(onCopyToClipboard)
                return true
            }
            Key.V -> {
                flushPendingKeyDownTypedCodePoint(controller)
                if (isShift) {
                    onReadFromClipboard()?.let { controller.pastePlainText(it) }
                } else {
                    onReadFromClipboard()?.let { controller.pasteMdLd(it) }
                }
                return true
            }
            else -> {}
        }
    }

    return handleEditorHardwareKeyEvent(
        event = event,
        controller = controller,
        onCopyToClipboard = onCopyToClipboard,
        onReadFromClipboard = onReadFromClipboard,
    )
}
