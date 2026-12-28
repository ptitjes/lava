package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.editor.controller.BaseEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.canvas.BlockTextCanvas
import io.github.ptitjes.lava.ui.editor.canvas.EditorSelectionHandlesOverlay
import io.github.ptitjes.lava.ui.editor.canvas.rememberCaretBlinkAlpha
import io.github.ptitjes.lava.ui.editor.ime.editorTextInput
import io.github.ptitjes.lava.ui.editor.toolbar.CompactEditorToolbarIsland
import io.github.ptitjes.lava.ui.editor.toolbar.EditorActionToolbar
import io.github.ptitjes.lava.ui.editor.toolbar.EditorInlineActionBar
import io.github.ptitjes.lava.ui.kit.LavaVerticallyScrollableContainer
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.compactChromeScrollTransform
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.shortcutKey
import kotlin.time.Clock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Stage 1 Pure Text Editor composable (`lava:type:text`) backed by [TextEditorController].
 *
 * Mounts a single outer focus target, hardware key handler, pointer multi-click & drag selection
 * handler, and `EditorTextInputModifierNode` wrapping a `BlockId`-keyed `LazyColumn` of lightweight
 * [BlockTextCanvas] items.
 */
@Composable
public fun TextEditorView(
    controller: TextEditorController,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    layoutRegistry: VisibleBlockLayoutRegistry = remember { VisibleBlockLayoutRegistry() },
    showTopToolbar: Boolean = true,
    viewportOverlayContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingToolbarActions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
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

    // Reveal / pulse highlight animation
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

    val topToolbarScrollState = rememberScrollState()
    val compactToolbarScrollState = rememberScrollState()

    Column(
        modifier = modifier.fillMaxSize().background(colors.surface).testTag("text_editor_view"),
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
                        handleEditorHardwareKeyEvent(
                            event = event,
                            controller = controller,
                            onCopyToClipboard = { text ->
                                clipboardManager.setText(AnnotatedString(text))
                            },
                            onReadFromClipboard = {
                                clipboardManager.getText()?.text
                            },
                        )
                    }
                    .onGloballyPositioned { coords ->
                        layoutRegistry.viewportCoordinates = coords
                        viewportHeightPx = coords.size.height
                    }
                    .testTag("text_editor_viewport"),
        ) {
            val caretAlphaProvider =
                rememberCaretBlinkAlpha(
                    enabled = mode == EditorMode.Edit && selection.isCollapsed,
                    resetKey = selection.focus.index to imeComposition,
                )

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
                            ),
                ) {
                    items(
                        items = rope.blocks,
                        key = { block: BlockRange<Unit> -> block.id.toString() },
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
                        val isPulsed = pulsedBlockId == block.id && pulseAlpha.value > 0.01f
                        val pulseMod =
                            if (isPulsed) {
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(spacing.xs))
                                    .background(
                                        colors.accentPrimary.copy(alpha = 0.12f * pulseAlpha.value),
                                    )
                                    .border(
                                        1.5.dp,
                                        colors.accentPrimary.copy(alpha = 0.45f * pulseAlpha.value),
                                        RoundedCornerShape(spacing.xs),
                                    )
                                    .padding(vertical = 2.dp)
                            } else {
                                Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            }

                        BlockTextCanvas(
                            blockId = block.id,
                            blockIndex = block.blockIndex,
                            charRange = block.charRange,
                            blockText = blockText,
                            styledRuns = styledRuns,
                            textStyle = typography.bodyLarge,
                            selection = selection,
                            editorMode = mode,
                            imeOverlay = blockIme,
                            layoutCache = controller.layoutCache,
                            layoutRegistry = layoutRegistry,
                            modifier = pulseMod,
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
                    )
                }
            }

            // Render active overlay (in Stage 1, InlineActionBar)
            when (val overlay = activeOverlay) {
                is ActiveEditorOverlay.InlineActionBar -> {
                    val selBounds =
                        remember(layoutRegistry.layoutRevision, rope, overlay.selectionRange) {
                            layoutRegistry.selectionAnchorBoundsInWindow(
                                rope,
                                overlay.selectionRange,
                            )
                        }
                    val vpBounds = layoutRegistry.viewportBoundsInWindow
                    EditorInlineActionBar(
                        mode = mode,
                        selection = selection,
                        documentLength = rope.length,
                        selectionBoundsInWindow = selBounds,
                        viewportBoundsInWindow = vpBounds,
                        onCut = {
                            controller.cutSelection()?.let {
                                clipboardManager.setText(AnnotatedString(it))
                            }
                            onRequestFocus()
                        },
                        onCopy = {
                            controller.copySelection()?.let {
                                clipboardManager.setText(AnnotatedString(it))
                            }
                            onRequestFocus()
                        },
                        onPaste = {
                            clipboardManager.getText()?.text?.let {
                                controller.pastePlainText(it)
                            }
                            onRequestFocus()
                        },
                        onSelectAll = {
                            controller.selectAll()
                            onRequestFocus()
                        },
                    )
                }
                else -> {}
            }
        }
    }
}

private fun printableCodePointToString(codePoint: Int): String? {
    if (codePoint < 32 || codePoint == 127 || codePoint == 0xFFFE || codePoint == 0xFFFF) {
        return null
    }
    if (codePoint in 0xD800..0xDFFF || codePoint in 0xF700..0xF8FF) {
        return null
    }
    if (codePoint <= 0xFFFF) {
        val ch = codePoint.toChar()
        if (ch.isISOControl() || ch.category == CharCategory.UNASSIGNED) {
            return null
        }
        return ch.toString()
    }
    if (codePoint <= 0x10FFFF) {
        val offset = codePoint - 0x10000
        val high = ((offset ushr 10) + 0xD800).toChar()
        val low = ((offset and 0x3FF) + 0xDC00).toChar()
        return charArrayOf(high, low).concatToString()
    }
    return null
}

internal fun flushPendingKeyDownTypedCodePoint(controller: BaseEditorController<*, *, *, *>) {
    controller.takePendingKeyDownTypedCodePoint()?.let { pendingCodePoint ->
        printableCodePointToString(pendingCodePoint)?.let(controller::typeText)
    }
}

private fun isModifierOnlyKey(key: Key): Boolean =
    when (key) {
        Key.ShiftLeft,
        Key.ShiftRight,
        Key.CtrlLeft,
        Key.CtrlRight,
        Key.AltLeft,
        Key.AltRight,
        Key.MetaLeft,
        Key.MetaRight,
        Key.CapsLock,
        Key.ScrollLock,
        Key.NumLock -> true
        else -> false
    }

/** Shared hardware keyboard handler for Stage 1, Stage 2, and Stage 3 editor viewports. */
internal fun handleEditorHardwareKeyEvent(
    event: KeyEvent,
    controller: BaseEditorController<*, *, *, *>,
    onCopyToClipboard: (String) -> Unit,
    onReadFromClipboard: () -> String?,
    onCustomShortcut: ((KeyEvent) -> Boolean)? = null,
): Boolean {
    if (event.type == KeyEventType.KeyUp) {
        controller.takePendingKeyDownTypedCodePointForKey(event.key.keyCode)?.let { pending ->
            printableCodePointToString(pending)?.let(controller::typeText)
        }
        return false
    }

    val isCtrl = event.isCtrlPressed
    val isMeta = event.isMetaPressed
    val isCommand = isCtrl || isMeta
    val isShift = event.isShiftPressed
    val isAlt = event.isAltPressed

    // Desktop backends (e.g., Nucleus Tao on Linux/macOS and AWT KEY_TYPED) deliver committed
    // character input as KeyEventType.Unknown with a populated utf16CodePoint. Supersede any
    // buffered KeyDown codePoint so shifted/layout-mapped keys insert only the committed text.
    if (event.type == KeyEventType.Unknown) {
        controller.clearPendingKeyDownTypedCodePoint()
        if (!isCommand) {
            val codePoint = event.utf16CodePoint
            val text = printableCodePointToString(codePoint)
            if (text != null) {
                controller.typeText(text)
                return true
            }
        }
        return false
    }

    if (event.type != KeyEventType.KeyDown) return false

    // Ignore modifier-only key presses without flushing any buffered KeyDown codePoint.
    if (isModifierOnlyKey(event.key)) return false

    flushPendingKeyDownTypedCodePoint(controller)

    if (onCustomShortcut != null && onCustomShortcut(event)) {
        return true
    }

    if (event.key == Key.Escape) {
        if (controller.activeOverlay.value !is ActiveEditorOverlay.None) {
            controller.dismissOverlay()
            return true
        }
        if (!controller.selection.value.isCollapsed) {
            controller.setCollapsedCaret(controller.selection.value.focus.index)
            return true
        }
        return false
    }

    // Command shortcuts (Mod+A, Mod+C, Mod+X, Mod+V, Mod+Z, Mod+Shift+Z, Mod+Y)
    if (isCommand && !isAlt) {
        when (event.shortcutKey()) {
            Key.A -> {
                controller.selectAll()
                return true
            }
            Key.C -> {
                controller.copySelection()?.let(onCopyToClipboard)
                return true
            }
            Key.X -> {
                if (!isShift) {
                    controller.cutSelection()?.let(onCopyToClipboard)
                    return true
                }
            }
            Key.V -> {
                onReadFromClipboard()?.let { controller.pastePlainText(it) }
                return true
            }
            Key.Z -> {
                if (isShift) {
                    controller.redo()
                } else {
                    controller.undo()
                }
                return true
            }
            Key.Y -> {
                controller.redo()
                return true
            }
            else -> {}
        }
    }

    // Navigation keys
    when (event.key) {
        Key.DirectionLeft -> {
            when {
                isMeta -> controller.moveLineStart(extendSelection = isShift)
                isCtrl || isAlt -> controller.moveByWord(direction = -1, extendSelection = isShift)
                else -> controller.moveHorizontal(delta = -1, extendSelection = isShift)
            }
            return true
        }
        Key.DirectionRight -> {
            when {
                isMeta -> controller.moveLineEnd(extendSelection = isShift)
                isCtrl || isAlt -> controller.moveByWord(direction = 1, extendSelection = isShift)
                else -> controller.moveHorizontal(delta = 1, extendSelection = isShift)
            }
            return true
        }
        Key.DirectionUp -> {
            controller.moveVertical(direction = -1, extendSelection = isShift)
            return true
        }
        Key.DirectionDown -> {
            controller.moveVertical(direction = 1, extendSelection = isShift)
            return true
        }
        Key.MoveHome -> {
            controller.moveLineStart(extendSelection = isShift)
            return true
        }
        Key.MoveEnd -> {
            controller.moveLineEnd(extendSelection = isShift)
            return true
        }
        Key.Enter,
        Key.NumPadEnter -> {
            controller.insertNewline()
            return true
        }
        Key.Backspace -> {
            if (isAlt || isCommand) {
                controller.deleteWordBackward()
            } else {
                controller.deleteBackward()
            }
            return true
        }
        Key.Delete -> {
            if (isAlt || isCommand) {
                controller.deleteWordForward()
            } else {
                controller.deleteForward()
            }
            return true
        }
        else -> {}
    }

    // Printable character typing when no Ctrl/Meta modifier is held.
    // Buffer until KEY_TYPED (KeyEventType.Unknown) supersedes it with the committed
    // layout/shift-resolved character, or the matching KeyUp commits it when KEY_TYPED is absent.
    if (!isCommand) {
        val codePoint = event.utf16CodePoint
        if (printableCodePointToString(codePoint) != null) {
            controller.recordKeyDownTypedCodePoint(event.key.keyCode, codePoint)
            return true
        }
    }

    return false
}

/**
 * Pointer gesture modifier handling single-click caret placement, double-click word selection,
 * triple-click block selection, `Shift+Click` selection extension, secondary-click inline action
 * bar activation, and cross-block drag selection with `32.dp` edge auto-scroll.
 */
@Composable
internal fun Modifier.editorPointerSelectionInput(
    controller: BaseEditorController<*, *, *, *>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    listState: LazyListState,
    onRequestFocus: () -> Unit,
    onCustomClick:
        ((hit: VisibleBlockLayoutRegistry.PointerHitResult, isModPressed: Boolean) -> Boolean)? =
        null,
): Modifier {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val edgeThresholdPx = with(density) { 32.dp.toPx() }
    var lastClickTimestampMs by remember { mutableLongStateOf(0L) }
    var lastClickOffset by remember { mutableStateOf(Offset.Zero) }
    var clickCount by remember { mutableIntStateOf(0) }

    return this.pointerHoverIcon(PointerIcon.Text).pointerInput(controller, layoutRegistry) {
        val touchSlop = viewConfiguration.touchSlop
        val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
        awaitPointerEventScope {
            var dragAnchorIndex: Int? = null
            var dragInitialWordRange: IntRange? = null
            var isDragging = false
            var longPressJob: Job? = null
            var longPressStartPos: Offset? = null
            var pendingTouchTapPos: Offset? = null
            var pendingTouchTapHitIndex: Int? = null

            fun cancelLongPress() {
                longPressJob?.cancel()
                longPressJob = null
                longPressStartPos = null
            }

            fun cancelPendingTouchTap() {
                pendingTouchTapPos = null
                pendingTouchTapHitIndex = null
            }

            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull() ?: continue

                    when (event.type) {
                        PointerEventType.Press -> {
                            cancelLongPress()
                            cancelPendingTouchTap()
                            val isTouch = change.type == PointerType.Touch
                            if (!isTouch) {
                                onRequestFocus()
                            }
                            val pos = change.position
                            val hit = layoutRegistry.hitTestInViewport(pos) ?: continue

                            if (event.buttons.isSecondaryPressed) {
                                if (controller.selection.value.isCollapsed) {
                                    controller.setCollapsedCaret(hit.documentIndex)
                                }
                                controller.showInlineActionBar()
                                continue
                            }

                            if (!isTouch && !event.buttons.isPrimaryPressed) {
                                continue
                            }

                            val isModPressed =
                                event.keyboardModifiers.isCtrlPressed ||
                                    event.keyboardModifiers.isMetaPressed
                            if (onCustomClick != null && onCustomClick(hit, isModPressed)) {
                                dragAnchorIndex = null
                                dragInitialWordRange = null
                                isDragging = false
                                continue
                            }

                            val nowMs = Clock.System.now().toEpochMilliseconds()
                            val dist = (pos - lastClickOffset).getDistance()
                            val maxClickDist = if (isTouch) touchSlop else 16f
                            if (nowMs - lastClickTimestampMs <= 400L && dist <= maxClickDist) {
                                clickCount = (clickCount % 3) + 1
                            } else {
                                clickCount = 1
                            }
                            lastClickTimestampMs = nowMs
                            lastClickOffset = pos

                            val isShift = event.keyboardModifiers.isShiftPressed
                            when {
                                isShift -> {
                                    if (isTouch) onRequestFocus()
                                    val existingAnchor = controller.selection.value.anchor.index
                                    controller.setSelection(existingAnchor, hit.documentIndex)
                                    dragAnchorIndex = existingAnchor
                                    dragInitialWordRange = null
                                    isDragging = true
                                }
                                clickCount == 2 -> {
                                    if (isTouch) onRequestFocus()
                                    val wordRange = controller.resolveWordRangeAt(hit.documentIndex)
                                    val wordStart = wordRange.first
                                    val wordEnd = wordRange.last + 1
                                    controller.setSelection(
                                        anchorIndex = wordStart,
                                        focusIndex = wordEnd,
                                        triggerInlineBarSettle = true,
                                    )
                                    dragAnchorIndex = wordStart
                                    dragInitialWordRange = wordStart until wordEnd
                                    isDragging = true
                                }
                                clickCount == 3 -> {
                                    if (isTouch) onRequestFocus()
                                    controller.selectBlockAt(hit.documentIndex)
                                    dragAnchorIndex = controller.selection.value.anchor.index
                                    dragInitialWordRange = null
                                    isDragging = false
                                }
                                isTouch -> {
                                    // Defer caret placement and focus/keyboard activation until
                                    // Release so scrolling the LazyColumn does not focus the
                                    // editor.
                                    pendingTouchTapPos = pos
                                    pendingTouchTapHitIndex = hit.documentIndex
                                    dragAnchorIndex = null
                                    dragInitialWordRange = null
                                    isDragging = false
                                    longPressStartPos = pos
                                    val pressHitIndex = hit.documentIndex
                                    longPressJob = scope.launch {
                                        delay(longPressTimeoutMs)
                                        longPressJob = null
                                        longPressStartPos = null
                                        cancelPendingTouchTap()
                                        hapticFeedback.performHapticFeedback(
                                            HapticFeedbackType.LongPress,
                                        )
                                        val currentRope = controller.rope.value
                                        val wordRange = controller.resolveWordRangeAt(pressHitIndex)
                                        val hasSelectableWord =
                                            !wordRange.isEmpty() &&
                                                wordRange.first < currentRope.length &&
                                                !currentRope[wordRange.first].isWhitespace()
                                        if (hasSelectableWord) {
                                            val wordStart = wordRange.first
                                            val wordEnd = wordRange.last + 1
                                            controller.setSelection(
                                                anchorIndex = wordStart,
                                                focusIndex = wordEnd,
                                                triggerInlineBarSettle = false,
                                            )
                                            controller.showInlineActionBar()
                                            dragAnchorIndex = wordStart
                                            dragInitialWordRange = wordStart until wordEnd
                                            isDragging = true
                                        } else {
                                            controller.setCollapsedCaret(pressHitIndex)
                                            controller.showInlineActionBar()
                                        }
                                    }
                                }
                                else -> {
                                    controller.setCollapsedCaret(hit.documentIndex)
                                    dragAnchorIndex = hit.documentIndex
                                    dragInitialWordRange = null
                                    isDragging = true
                                }
                            }
                        }

                        PointerEventType.Move -> {
                            val startPos = longPressStartPos
                            if (startPos != null) {
                                if (
                                    change.isConsumed ||
                                        (change.position - startPos).getDistance() > touchSlop
                                ) {
                                    cancelLongPress()
                                }
                            }
                            val tapPos = pendingTouchTapPos
                            if (tapPos != null) {
                                if (
                                    change.isConsumed ||
                                        (change.position - tapPos).getDistance() > touchSlop
                                ) {
                                    cancelPendingTouchTap()
                                }
                            }

                            val isTouch = change.type == PointerType.Touch
                            val isActiveDrag =
                                isDragging &&
                                    if (isTouch) change.pressed else event.buttons.isPrimaryPressed
                            if (isActiveDrag) {
                                if (isTouch) {
                                    change.consume()
                                }
                                val pos = change.position
                                val hit = layoutRegistry.hitTestInViewport(pos)
                                if (hit != null) {
                                    val initialWord = dragInitialWordRange
                                    if (initialWord != null) {
                                        val currentWord =
                                            controller.resolveWordRangeAt(hit.documentIndex)
                                        val currentWordStart = currentWord.first
                                        val currentWordEnd = currentWord.last + 1
                                        if (hit.documentIndex < initialWord.first) {
                                            controller.setSelection(
                                                anchorIndex = initialWord.last + 1,
                                                focusIndex = currentWordStart,
                                                triggerInlineBarSettle = false,
                                            )
                                        } else {
                                            controller.setSelection(
                                                anchorIndex = initialWord.first,
                                                focusIndex = currentWordEnd,
                                                triggerInlineBarSettle = false,
                                            )
                                        }
                                    } else {
                                        val anchorIdx = dragAnchorIndex ?: continue
                                        controller.setSelection(
                                            anchorIndex = anchorIdx,
                                            focusIndex = hit.documentIndex,
                                            triggerInlineBarSettle = false,
                                        )
                                    }
                                }

                                // Auto-scroll when pointer is within 32.dp of top or bottom edge of
                                // viewport
                                val vpHeight = size.height.toFloat()
                                if (vpHeight > 0f) {
                                    when {
                                        pos.y < edgeThresholdPx && listState.canScrollBackward -> {
                                            scope.launch {
                                                val firstIdx =
                                                    (listState.firstVisibleItemIndex - 1)
                                                        .coerceAtLeast(0)
                                                listState.scrollToItem(firstIdx)
                                            }
                                        }
                                        pos.y > vpHeight - edgeThresholdPx &&
                                            listState.canScrollForward -> {
                                            scope.launch {
                                                listState.scrollToItem(
                                                    listState.firstVisibleItemIndex + 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        PointerEventType.Release -> {
                            cancelLongPress()
                            val tapHitIndex = pendingTouchTapHitIndex
                            cancelPendingTouchTap()
                            if (tapHitIndex != null && !change.isConsumed) {
                                onRequestFocus()
                                controller.setCollapsedCaret(tapHitIndex)
                            }
                            if (isDragging) {
                                isDragging = false
                                dragAnchorIndex = null
                                dragInitialWordRange = null
                                if (!controller.selection.value.isCollapsed) {
                                    controller.setSelection(
                                        anchorIndex = controller.selection.value.anchor.index,
                                        focusIndex = controller.selection.value.focus.index,
                                        triggerInlineBarSettle = true,
                                    )
                                }
                            }
                        }
                    }
                }
            } finally {
                cancelLongPress()
            }
        }
    }
}
