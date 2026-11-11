package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.RichBlockRange
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.navigation.SemanticNavigationTarget
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import io.github.ptitjes.lava.ui.screens.editor.canvas.RichBlockRow
import io.github.ptitjes.lava.ui.screens.editor.canvas.rememberCaretBlinkAlpha
import io.github.ptitjes.lava.ui.screens.editor.ime.editorTextInput
import io.github.ptitjes.lava.ui.screens.editor.layout.BlockBadgeKind
import io.github.ptitjes.lava.ui.screens.editor.layout.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.screens.editor.popover.CodeLanguagePickerPopover
import io.github.ptitjes.lava.ui.screens.editor.popover.LinkEditorPopover
import io.github.ptitjes.lava.ui.screens.editor.popover.MdldCompletionPopup
import io.github.ptitjes.lava.ui.screens.editor.popover.QuadInspectorPopover
import io.github.ptitjes.lava.ui.screens.editor.popover.SlashCommandPopup
import io.github.ptitjes.lava.ui.screens.editor.toolbar.BulletListIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.CalloutIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.ClearFormattingIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.CodeBlockIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorActionToolbar
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorInlineActionBar
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorToolbarButton
import io.github.ptitjes.lava.ui.screens.editor.toolbar.EditorToolbarDivider
import io.github.ptitjes.lava.ui.screens.editor.toolbar.LinkIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.OrderedListIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.QuoteIcon
import io.github.ptitjes.lava.ui.screens.editor.toolbar.TaskListIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Stage 3 MD-LD Linked Data Editor composable (`lava:type:markdown-ld`) backed by
 * [MdldEditorController].
 */
@Composable
public fun MdldEditorView(
    controller: MdldEditorController,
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
    val focusRequester = remember { FocusRequester() }
    val onRequestFocus: () -> Unit = {
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {}
    }

    LaunchedEffect(controller) {
        onRequestFocus()
    }

    val rope by controller.rope.collectAsState()
    val mode by controller.mode.collectAsState()
    val selection by controller.selection.collectAsState()
    val imeComposition by controller.imeComposition.collectAsState()
    val activeOverlay by controller.activeOverlay.collectAsState()
    val revealRequest by controller.revealRequest.collectAsState()
    val canUndo by controller.canUndo.collectAsState()
    val canRedo by controller.canRedo.collectAsState()
    val caretFollowTrigger by controller.caretFollowTrigger.collectAsState()

    layoutRegistry.activeRope = rope
    controller.visualNavigationDelegate = layoutRegistry

    LaunchedEffect(caretFollowTrigger) {
        if (caretFollowTrigger == 0L || mode != EditorMode.Edit) return@LaunchedEffect
        val caretIndex = selection.focus.index
        val targetBlock = rope.blockAt(caretIndex.coerceIn(0, rope.length))
        val initialDelta = layoutRegistry.computeCaretScrollDelta(rope, caretIndex)
        if (initialDelta == null) {
            listState.scrollToItem(targetBlock.blockIndex)
            withTimeoutOrNull(500) {
                snapshotFlow { layoutRegistry[targetBlock.id] }.filterNotNull().first()
            }
            val fineDelta = layoutRegistry.computeCaretScrollDelta(rope, caretIndex)
            if (fineDelta != null && fineDelta != 0f) {
                listState.scrollBy(fineDelta)
            }
        } else if (initialDelta != 0f) {
            listState.scrollBy(initialDelta)
        }
    }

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
            activeSpansAtCaret.mapNotNull { (it.payload as? MdldSpan.Formatting)?.style }
        }
    val activeBlock =
        remember(rope, selection.focus.index) {
            rope.blockAt(selection.focus.index.coerceIn(0, rope.length))
        }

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

    Column(
        modifier = modifier.fillMaxSize().background(colors.surface).testTag("mdld_editor_view"),
    ) {
        if (showTopToolbar) {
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
                            label = "B",
                            tooltip = "Bold (Ctrl+B / Cmd+B)",
                            isActive = MdSpanStyle.Bold in activeStyles,
                            fontWeight = FontWeight.Bold,
                            testTag = "toolbar_bold",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Bold)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = "I",
                            tooltip = "Italic (Ctrl+I / Cmd+I)",
                            isActive = MdSpanStyle.Italic in activeStyles,
                            fontStyle = FontStyle.Italic,
                            testTag = "toolbar_italic",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Italic)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = "U",
                            tooltip = "Underline (Ctrl+U / Cmd+U)",
                            isActive = MdSpanStyle.Underline in activeStyles,
                            textDecoration = TextDecoration.Underline,
                            testTag = "toolbar_underline",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Underline)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = "S",
                            tooltip = "Strikethrough (Ctrl+Shift+X / Cmd+Shift+X)",
                            isActive = MdSpanStyle.Strikethrough in activeStyles,
                            textDecoration = TextDecoration.LineThrough,
                            testTag = "toolbar_strikethrough",
                            onClick = {
                                controller.toggleStyle(MdSpanStyle.Strikethrough)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = "C",
                            tooltip = "Inline Code (Ctrl+` / Cmd+`)",
                            isActive = MdSpanStyle.InlineCode in activeStyles,
                            fontFamily = FontFamily.Monospace,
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

                        EditorToolbarDivider()
                        EditorToolbarButton(
                            label = "=S",
                            tooltip = "Semantic Subject",
                            fontFamily = FontFamily.Monospace,
                            testTag = "toolbar_semantic_subject",
                            onClick = {
                                controller.annotateSelectionWithSemanticRole(SemanticRole.Subject)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            label = "?P",
                            tooltip = "Semantic Predicate",
                            fontFamily = FontFamily.Monospace,
                            testTag = "toolbar_semantic_predicate",
                            onClick = {
                                controller.annotateSelectionWithSemanticRole(SemanticRole.Predicate)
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
                                    SemanticRole.ClassAnnotation,
                                )
                                onRequestFocus()
                            },
                        )
                    }

                    val isCodeBlock = activeBlock.attributes.kind is BlockKind.CodeBlock
                    if (!isCodeBlock) {
                        EditorToolbarDivider()
                        for (lvl in 1..3) {
                            EditorToolbarButton(
                                label = "H$lvl",
                                tooltip = "Heading $lvl (Ctrl+Alt+$lvl / Cmd+Alt+$lvl)",
                                isActive = activeBlock.attributes.kind == BlockKind.Heading(lvl),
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
                                    it is BlockWrapper.ListItem && it.kind == BlockListKind.Bullet
                                },
                            testTag = "toolbar_bullet_list",
                            onClick = {
                                controller.toggleListItem(BlockListKind.Bullet)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { OrderedListIcon() },
                            tooltip = "Numbered List",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is BlockWrapper.ListItem && it.kind == BlockListKind.Ordered
                                },
                            testTag = "toolbar_ordered_list",
                            onClick = {
                                controller.toggleListItem(BlockListKind.Ordered)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { TaskListIcon() },
                            tooltip = "Task List",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is BlockWrapper.ListItem && it.kind == BlockListKind.Task
                                },
                            testTag = "toolbar_task_list",
                            onClick = {
                                controller.toggleListItem(BlockListKind.Task)
                                onRequestFocus()
                            },
                        )
                        EditorToolbarButton(
                            icon = { QuoteIcon() },
                            tooltip = "Blockquote",
                            isActive =
                                activeBlock.attributes.wrappers.any {
                                    it is BlockWrapper.Blockquote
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
                                    it is BlockWrapper.Callout
                                },
                            testTag = "toolbar_callout",
                            onClick = {
                                controller.wrapInCallout(BlockCalloutKind.Note, toggleIfSame = true)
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
                                controller.setBlockKind(BlockKind.Paragraph)
                            } else {
                                controller.setBlockKind(BlockKind.CodeBlock(""))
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
                    .focusRequester(focusRequester)
                    .focusable()
                    .editorTextInput(controller = controller, enabled = mode == EditorMode.Edit)
                    .onPreviewKeyEvent { event ->
                        handleMdldHardwareKeyEvent(
                            event = event,
                            controller = controller,
                            onCopyToClipboard = { clipboardManager.setText(AnnotatedString(it)) },
                            onReadFromClipboard = { clipboardManager.getText()?.text },
                        )
                    }
                    .editorPointerSelectionInput(
                        controller = controller,
                        layoutRegistry = layoutRegistry,
                        listState = listState,
                        onRequestFocus = {
                            try {
                                focusRequester.requestFocus()
                            } catch (_: Exception) {}
                        },
                        onCustomClick = { hit, isModPressed ->
                            // 1. Check if click hits a Semantic Pill
                            val pillSpanId =
                                hit.hitSemanticPillSpanId
                                    ?: rope
                                        .spansAt(hit.documentIndex)
                                        .firstOrNull { it.payload is MdldSpan.Semantic }
                                        ?.spanId
                            if (pillSpanId != null) {
                                val semSpan =
                                    rope.spanById(pillSpanId)?.payload as? MdldSpan.Semantic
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
                                        ((it.payload as? MdldSpan.Formatting)?.style
                                                as? MdSpanStyle.Link)
                                            ?.url
                                    }
                                    .firstOrNull()
                            if (linkUrl != null && (mode == EditorMode.View || isModPressed)) {
                                dispatchSemanticNavigation(linkUrl)
                                return@editorPointerSelectionInput true
                            }
                            false
                        },
                    )
                    .onGloballyPositioned { coords ->
                        layoutRegistry.viewportCoordinates = coords
                    }
                    .testTag("mdld_editor_viewport"),
        ) {
            val caretAlpha = rememberCaretBlinkAlpha(enabled = mode == EditorMode.Edit)

            LazyColumn(
                state = listState,
                modifier =
                    Modifier.fillMaxSize().padding(horizontal = spacing.xl, vertical = spacing.lg),
            ) {
                items(
                    items = rope.blocks,
                    key = { block: RichBlockRange<MdldBlock> -> block.id },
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
                    val isBlockPulsed =
                        pulsedBlockId == block.id &&
                            pulsedSpanId == null &&
                            pulseAlpha.value > 0.01f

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
                                (block.attributes.kind as? BlockKind.CodeBlock)?.language.orEmpty()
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
                        onClickBlockLdBadge = { bId, _ ->
                            controller.openQuadInspectorForBlock(
                                bId,
                                forceReadOnly = mode == EditorMode.View,
                            )
                        },
                        highlightedSpanId = pulsedSpanId,
                        highlightPulseAlpha = pulseAlpha.value,
                        isBlockPulsed = isBlockPulsed,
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
                            controller.cutSelectionMdld()?.let {
                                clipboardManager.setText(AnnotatedString(it))
                            }
                            onRequestFocus()
                        },
                        onCopy = {
                            controller.copySelectionMdld()?.let {
                                clipboardManager.setText(AnnotatedString(it))
                            }
                            onRequestFocus()
                        },
                        onPaste = {
                            clipboardManager.getText()?.text?.let { controller.pasteMdld(it) }
                            onRequestFocus()
                        },
                        onSelectAll = {
                            controller.selectAll()
                            onRequestFocus()
                        },
                        inlineFormattingActions = {
                            EditorToolbarButton(
                                label = "B",
                                tooltip = "Bold (Ctrl+B / Cmd+B)",
                                isActive = MdSpanStyle.Bold in activeStyles,
                                fontWeight = FontWeight.Bold,
                                testTag = "inline_bold",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.Bold)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                label = "I",
                                tooltip = "Italic (Ctrl+I / Cmd+I)",
                                isActive = MdSpanStyle.Italic in activeStyles,
                                fontStyle = FontStyle.Italic,
                                testTag = "inline_italic",
                                onClick = {
                                    controller.toggleStyle(MdSpanStyle.Italic)
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarButton(
                                label = "C",
                                tooltip = "Inline Code (Ctrl+` / Cmd+`)",
                                isActive = MdSpanStyle.InlineCode in activeStyles,
                                fontFamily = FontFamily.Monospace,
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
                                        SemanticRole.Subject,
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
                                        SemanticRole.Predicate,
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
                                        SemanticRole.ClassAnnotation,
                                    )
                                    onRequestFocus()
                                },
                            )
                            EditorToolbarDivider()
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

                is ActiveEditorOverlay.MdldCompletion -> {
                    val anchorRect =
                        remember(layoutRegistry.layoutRevision, rope, overlay.state.triggerIndex) {
                            layoutRegistry.cursorRectInWindow(rope, overlay.state.triggerIndex)
                        }
                    if (vpBounds == null || anchorRect != null) {
                        MdldCompletionPopup(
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

private fun handleMdldHardwareKeyEvent(
    event: KeyEvent,
    controller: MdldEditorController,
    onCopyToClipboard: (String) -> Unit,
    onReadFromClipboard: () -> String?,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false

    val isCommand = event.isCtrlPressed || event.isMetaPressed
    val isShift = event.isShiftPressed
    val isAlt = event.isAltPressed

    // MD-LD completion popup navigation
    if (controller.activeOverlay.value is ActiveEditorOverlay.MdldCompletion) {
        when (event.key) {
            Key.DirectionDown -> {
                controller.moveCompletionSelection(1)
                return true
            }
            Key.DirectionUp -> {
                controller.moveCompletionSelection(-1)
                return true
            }
            Key.Enter,
            Key.NumPadEnter,
            Key.Tab -> {
                return controller.acceptSelectedCompletionCandidate()
            }
            else -> {}
        }
    }

    // Slash menu arrow navigation
    if (controller.activeOverlay.value is ActiveEditorOverlay.SlashCommandMenu) {
        when (event.key) {
            Key.DirectionDown -> {
                controller.moveSlashSelection(1)
                return true
            }
            Key.DirectionUp -> {
                controller.moveSlashSelection(-1)
                return true
            }
            Key.Enter,
            Key.NumPadEnter,
            Key.Tab -> {
                return controller.executeSelectedSlashCommand()
            }
            else -> {}
        }
    }

    if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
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
        if (controller.handleTab(isShift)) return true
    }

    if (isCommand && !isAlt) {
        when (event.key) {
            Key.B -> {
                controller.toggleStyle(MdSpanStyle.Bold)
                return true
            }
            Key.I -> {
                controller.toggleStyle(MdSpanStyle.Italic)
                return true
            }
            Key.U -> {
                controller.toggleStyle(MdSpanStyle.Underline)
                return true
            }
            Key.X -> {
                if (isShift) {
                    controller.toggleStyle(MdSpanStyle.Strikethrough)
                    return true
                }
            }
            Key.E -> {
                controller.toggleStyle(MdSpanStyle.InlineCode)
                return true
            }
            Key.K -> {
                controller.openLinkPopover()
                return true
            }
            Key.Backslash -> {
                controller.clearFormatting()
                return true
            }
            Key.C -> {
                controller.copySelectionMdld()?.let(onCopyToClipboard)
                return true
            }
            Key.V -> {
                if (isShift) {
                    onReadFromClipboard()?.let { controller.pastePlainText(it) }
                } else {
                    onReadFromClipboard()?.let { controller.pasteMdld(it) }
                }
                return true
            }
            else -> {}
        }
    }

    return handleEditorHardwareKeyEvent(
        event = event,
        controller = controller,
        onCopyToClipboard = { controller.copySelectionMdld()?.let(onCopyToClipboard) },
        onReadFromClipboard = onReadFromClipboard,
    )
}
