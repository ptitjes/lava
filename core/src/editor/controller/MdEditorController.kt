package io.github.ptitjes.lava.core.editor.controller

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.CaretBias
import io.github.ptitjes.lava.core.crdt.RichBlockRange
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextCrdt
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextEditor
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.clearFormatting
import io.github.ptitjes.lava.core.crdt.markdown.indentBlock
import io.github.ptitjes.lava.core.crdt.markdown.outdentBlock
import io.github.ptitjes.lava.core.crdt.markdown.removeLink
import io.github.ptitjes.lava.core.crdt.markdown.setBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.setLink
import io.github.ptitjes.lava.core.crdt.markdown.toggleHeading
import io.github.ptitjes.lava.core.crdt.markdown.toggleListItem
import io.github.ptitjes.lava.core.crdt.markdown.toggleQuoteWrapper
import io.github.ptitjes.lava.core.crdt.markdown.toggleStyle
import io.github.ptitjes.lava.core.crdt.markdown.toggleTaskChecked
import io.github.ptitjes.lava.core.crdt.markdown.updateLink
import io.github.ptitjes.lava.core.crdt.markdown.wrapInCallout
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSlashAction
import io.github.ptitjes.lava.core.editor.model.EditorSlashCommandItem
import io.github.ptitjes.lava.core.editor.model.LinkPopoverState
import io.github.ptitjes.lava.core.editor.model.SlashCommandState
import io.github.ptitjes.lava.core.editor.style.BlockStyleProvider
import io.github.ptitjes.lava.core.editor.style.MarkdownStyleProvider
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.markdown.ParsedRichBlock
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.format.markdown.activeTocEntryAt
import io.github.ptitjes.lava.core.format.markdown.extractFirstBlockMarkdownSource
import io.github.ptitjes.lava.core.format.markdown.insertInitialMarkdown
import io.github.ptitjes.lava.core.format.markdown.insertSubsequentMarkdown
import io.github.ptitjes.lava.core.format.markdown.toc
import io.github.ptitjes.lava.core.format.markdown.tocTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** Built-in Stage 2 `/` slash command catalog items. */
public object EditorSlashCommandCatalog {
    public val stage2Items: List<EditorSlashCommandItem> =
        listOf(
            EditorSlashCommandItem(
                "h1",
                "Heading 1",
                "Large section heading",
                "H1",
                "Headings",
                listOf("h1", "heading1", "title"),
                EditorSlashAction.SetKind(BlockKind.Heading(1)),
            ),
            EditorSlashCommandItem(
                "h2",
                "Heading 2",
                "Medium section heading",
                "H2",
                "Headings",
                listOf("h2", "heading2", "subtitle"),
                EditorSlashAction.SetKind(BlockKind.Heading(2)),
            ),
            EditorSlashCommandItem(
                "h3",
                "Heading 3",
                "Small section heading",
                "H3",
                "Headings",
                listOf("h3", "heading3"),
                EditorSlashAction.SetKind(BlockKind.Heading(3)),
            ),
            EditorSlashCommandItem(
                "h4",
                "Heading 4",
                "Sub-section heading",
                "H4",
                "Headings",
                listOf("h4", "heading4"),
                EditorSlashAction.SetKind(BlockKind.Heading(4)),
            ),
            EditorSlashCommandItem(
                "h5",
                "Heading 5",
                "Minor heading",
                "H5",
                "Headings",
                listOf("h5", "heading5"),
                EditorSlashAction.SetKind(BlockKind.Heading(5)),
            ),
            EditorSlashCommandItem(
                "h6",
                "Heading 6",
                "Paragraph-level heading",
                "H6",
                "Headings",
                listOf("h6", "heading6"),
                EditorSlashAction.SetKind(BlockKind.Heading(6)),
            ),
            EditorSlashCommandItem(
                "paragraph",
                "Paragraph",
                "Plain text paragraph",
                "¶",
                "Basic Blocks",
                listOf("p", "text", "paragraph"),
                EditorSlashAction.SetKind(BlockKind.Paragraph),
            ),
            EditorSlashCommandItem(
                "bullet",
                "Bullet List",
                "Unordered bulleted list",
                "•",
                "Lists",
                listOf("ul", "bullet", "list"),
                EditorSlashAction.ToggleList(BlockListKind.Bullet),
            ),
            EditorSlashCommandItem(
                "ordered",
                "Ordered List",
                "Numbered list item",
                "1.",
                "Lists",
                listOf("ol", "ordered", "numbered"),
                EditorSlashAction.ToggleList(BlockListKind.Ordered),
            ),
            EditorSlashCommandItem(
                "task",
                "Task List",
                "Interactive checklist item",
                "☑",
                "Lists",
                listOf("todo", "task", "checkbox"),
                EditorSlashAction.ToggleList(BlockListKind.Task),
            ),
            EditorSlashCommandItem(
                "quote",
                "Blockquote",
                "Indented quotation block",
                "❝",
                "Containers",
                listOf("quote", "blockquote"),
                EditorSlashAction.ToggleQuote,
            ),
            EditorSlashCommandItem(
                "callout-note",
                "Callout (Note)",
                "Informational callout box",
                "ℹ",
                "Callouts",
                listOf("note", "callout"),
                EditorSlashAction.WrapCallout(BlockCalloutKind.Note),
            ),
            EditorSlashCommandItem(
                "callout-tip",
                "Callout (Tip)",
                "Helpful tip callout box",
                "💡",
                "Callouts",
                listOf("tip", "callout"),
                EditorSlashAction.WrapCallout(BlockCalloutKind.Tip),
            ),
            EditorSlashCommandItem(
                "callout-info",
                "Callout (Info)",
                "Context info callout box",
                "ℹ",
                "Callouts",
                listOf("info", "callout"),
                EditorSlashAction.WrapCallout(BlockCalloutKind.Info),
            ),
            EditorSlashCommandItem(
                "callout-warning",
                "Callout (Warning)",
                "Warning alert callout box",
                "⚠",
                "Callouts",
                listOf("warning", "warn", "callout"),
                EditorSlashAction.WrapCallout(BlockCalloutKind.Warning),
            ),
            EditorSlashCommandItem(
                "callout-danger",
                "Callout (Danger)",
                "Danger alert callout box",
                "⛔",
                "Callouts",
                listOf("danger", "error", "callout"),
                EditorSlashAction.WrapCallout(BlockCalloutKind.Danger),
            ),
            EditorSlashCommandItem(
                "code",
                "Code Block",
                "Fenced syntax-highlighted code block",
                "</>",
                "Advanced",
                listOf("code", "fence"),
                EditorSlashAction.SetKind(BlockKind.CodeBlock("")),
            ),
            EditorSlashCommandItem(
                "divider",
                "Horizontal Rule",
                "Thematic section divider",
                "—",
                "Advanced",
                listOf("hr", "divider", "rule"),
                EditorSlashAction.InsertHorizontalRule,
            ),
        )

    public fun filter(
        query: String,
        catalog: List<EditorSlashCommandItem> = stage2Items,
    ): List<EditorSlashCommandItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return catalog
        return catalog.filter { item ->
            item.id.lowercase().contains(q) ||
                item.title.lowercase().contains(q) ||
                item.description.lowercase().contains(q) ||
                item.category.lowercase().contains(q) ||
                item.keywords.any { it.lowercase().contains(q) }
        }
    }
}

public typealias RichTextEditorController = MdEditorController

/**
 * Stage 2 Rich Text Markdown Editor Controller (`lava:type:markdown`) bound to [MdRichText].
 *
 * Implements:
 * - Structural key transitions (`Enter`, `Mod+Enter`, `Shift+Enter`, `Backspace` at column 0,
 *   `Tab`/`Shift+Tab`)
 * - Two-step live Markdown prefix and inline delimiter auto-transforms with single-`Backspace`
 *   native `document.undo()` reversion
 * - Coalesced inline style/link/block/wrapper actions
 * - `/` Slash command menu, `LinkEditorPopover`, `CodeLanguagePickerPopover`
 * - `MarkdownCodec` rich copy/cut/paste
 * - Reactive Table of Contents (`toc`, `tocTree`, `activeTocEntry`) and `revealHeading(blockId)`
 */
public class MdEditorController(
    document: MdRichText,
    override val styleProvider: BlockStyleProvider<MdRichTextRope, RichBlockRange<MdBlock>> =
        MarkdownStyleProvider,
    initialMode: EditorMode = EditorMode.Edit,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
    inlineActionBarDebounceMs: Long = 150L,
) :
    BaseEditorController<MdRichTextCrdt, MdRichTextRope, MdRichTextEditor, RichBlockRange<MdBlock>>(
        document = document,
        styleProvider = styleProvider,
        initialMode = initialMode,
        dispatcher = dispatcher,
        scope = scope,
        inlineActionBarDebounceMs = inlineActionBarDebounceMs,
    ) {

    private val _toc: MutableStateFlow<List<TocEntry>> =
        MutableStateFlow(document.currentRope.toc())
    public val toc: StateFlow<List<TocEntry>> = _toc.asStateFlow()

    private val _tocTree: MutableStateFlow<List<TocNode>> =
        MutableStateFlow(document.currentRope.tocTree())
    public val tocTree: StateFlow<List<TocNode>> = _tocTree.asStateFlow()

    private val _activeTocEntry: MutableStateFlow<TocEntry?> =
        MutableStateFlow(
            document.currentRope.activeTocEntryAt(0),
        )
    public val activeTocEntry: StateFlow<TocEntry?> = _activeTocEntry.asStateFlow()

    /**
     * Tracks whether the most recent edit was a two-step auto-transform (`edit(coalesce = false)`)
     * at the given caret index so an immediate `Backspace` invokes `document.undo()` to restore the
     * literal trigger syntax.
     */
    private var pendingAutoTransformCaretIndex: Int? = null

    override fun syncWithDocument() {
        super.syncWithDocument()
        refreshTocState(document.currentRope, _selection.value.focus.index)
    }

    override fun onLocalRopeUpdated(newRope: MdRichTextRope) {
        refreshTocState(newRope, _selection.value.focus.index)
    }

    override fun onDocumentRopeUpdated(newRope: MdRichTextRope) {
        if (newRope !== document.currentRope) return
        val prevRope = _rope.value
        super.onDocumentRopeUpdated(newRope)
        if (_rope.value === newRope && newRope !== prevRope) {
            refreshTocState(newRope, _selection.value.focus.index)
        }
    }

    override fun updateSelectionInternal(
        newSelection: io.github.ptitjes.lava.core.editor.model.EditorSelection,
        triggerInlineBarSettle: Boolean,
    ) {
        if (newSelection.focus.index != pendingAutoTransformCaretIndex) {
            pendingAutoTransformCaretIndex = null
        }
        super.updateSelectionInternal(newSelection, triggerInlineBarSettle)
        if (!isPerformingLocalEdit) {
            refreshTocState(document.currentRope, newSelection.focus.index)
        }
    }

    @Suppress("SENSELESS_COMPARISON")
    private fun refreshTocState(rope: MdRichTextRope, caretIndex: Int) {
        if (_toc == null) return
        _toc.value = rope.toc()
        _tocTree.value = rope.tocTree()
        _activeTocEntry.value = rope.activeTocEntryAt(caretIndex)
    }

    // =========================================================================
    // Typing + Two-Step Live Auto-Transforms + Slash Menu Query Updates
    // =========================================================================

    override fun typeText(text: String) {
        if (_mode.value != EditorMode.Edit || text.isEmpty()) return
        pendingAutoTransformCaretIndex = null

        val wasCollapsed = _selection.value.isCollapsed
        val caretBefore = _selection.value.focus.index
        val blockBefore =
            document.currentRope.blockAt(caretBefore.coerceIn(0, document.currentRope.length))

        // Check if typing outside an InlineCode or Link span boundary (`ExpandBehavior.None`
        // invariant)
        super.typeText(text)

        val currentRope = document.currentRope
        val caretAfter = _selection.value.focus.index
        val currentBlock = currentRope.blockAt(caretAfter.coerceIn(0, currentRope.length))

        // 1. Handle `/` Slash Command Menu trigger & query filtering
        if (
            updateOrTriggerSlashMenuOnType(
                text,
                wasCollapsed,
                caretBefore,
                caretAfter,
                currentBlock,
            )
        ) {
            return
        }

        // 2. Skip Markdown auto-transforms inside CodeBlock
        if (currentBlock.attributes.kind is BlockKind.CodeBlock) {
            return
        }

        // 3. Check for two-step block-start prefix auto-transform when typing space or
        // fence/divider trigger
        if (wasCollapsed && text.length == 1 && blockBefore.id == currentBlock.id) {
            if (tryApplyBlockPrefixAutoTransform(currentBlock, caretAfter)) {
                return
            }
            if (tryApplyInlineDelimiterAutoTransform(currentBlock, caretAfter, text[0])) {
                return
            }
        }
    }

    /**
     * Step 2 of the two-step block prefix auto-transform (`edit(coalesce = false)`). Because Step 1
     * already inserted the trigger character into the preceding coalesced typing `UndoGroup`,
     * executing `edit(coalesce = false)` creates a separate `UndoGroup` that immediate `Backspace`
     * reverts via `document.undo()`.
     */
    private fun tryApplyBlockPrefixAutoTransform(
        block: RichBlockRange<MdBlock>,
        caretAfter: Int,
    ): Boolean {
        val currentRope = document.currentRope
        val blockStart = block.charRange.first
        val prefixLen = caretAfter - blockStart
        if (prefixLen <= 0) return false
        val prefixText = currentRope.text(blockStart..<caretAfter)

        // Match against supported block-start prefixes:
        // - `# `..`###### ` -> Heading(1..6)
        // - `- [ ] ` / `- [x] ` / `- [X] ` -> ListItem(Task)
        // - `- ` / `* ` / `+ ` -> ListItem(Bullet)
        // - `1. ` / `N. ` -> ListItem(Ordered)
        // - `> [!NOTE] ` / `> [!TIP] ` / `> [!INFO] ` / `> [!WARNING] ` / `> [!DANGER] ` -> Callout
        // - `> ` -> Blockquote
        // - `---` / `***` / `___` (at end of empty block) -> HorizontalRule + new Paragraph
        // - ````lang ` or ```` ` -> CodeBlock(lang)
        val headingMatch = HEADING_PREFIX_REGEX.matchEntire(prefixText)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    updateBlock(block.id, block.attributes.withKind(BlockKind.Heading(level)))
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        val taskMatch = TASK_PREFIX_REGEX.matchEntire(prefixText)
        if (taskMatch != null) {
            val checked = taskMatch.groupValues[2].equals("x", ignoreCase = true)
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    toggleListItem(block.id, BlockListKind.Task, checked = checked)
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        val bulletMatch = BULLET_PREFIX_REGEX.matchEntire(prefixText)
        if (bulletMatch != null) {
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    toggleListItem(block.id, BlockListKind.Bullet)
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        val orderedMatch = ORDERED_PREFIX_REGEX.matchEntire(prefixText)
        if (orderedMatch != null) {
            val ord = orderedMatch.groupValues[1].toIntOrNull() ?: 1
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    toggleListItem(block.id, BlockListKind.Ordered, ordinal = ord)
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        val calloutMatch = CALLOUT_PREFIX_REGEX.matchEntire(prefixText)
        if (calloutMatch != null) {
            val flavor =
                when (calloutMatch.groupValues[1].uppercase()) {
                    "TIP" -> BlockCalloutKind.Tip
                    "INFO" -> BlockCalloutKind.Info
                    "WARNING" -> BlockCalloutKind.Warning
                    "DANGER" -> BlockCalloutKind.Danger
                    else -> BlockCalloutKind.Note
                }
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    wrapInCallout(block.id, flavor)
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        if (prefixText == "> ") {
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    toggleQuoteWrapper(block.id)
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        val fenceMatch = CODE_FENCE_PREFIX_REGEX.matchEntire(prefixText)
        if (fenceMatch != null) {
            val lang = fenceMatch.groupValues[1].trim()
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    updateBlock(block.id, block.attributes.withKind(BlockKind.CodeBlock(lang)))
                }
                setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = blockStart
            return true
        }

        if (
            (prefixText == "--- " || prefixText == "*** " || prefixText == "___ ") &&
                caretAfter ==
                    (if (block.charRange.isEmpty()) blockStart else block.charRange.last + 1)
        ) {
            val newCaret = blockStart + 1
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    updateBlock(block.id, block.attributes.withKind(BlockKind.HorizontalRule))
                    splitBlock(
                        blockStart,
                        BlockAttributes.paragraph(wrappers = block.attributes.wrappers),
                    )
                }
                setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = newCaret
            return true
        }

        return false
    }

    /**
     * Step 2 of the two-step inline delimiter auto-transform (`**bold**`, `__bold__`, `*italic*`,
     * `_italic_`, `~~strike~~`, `` `code` ``, `[label](url)`).
     */
    private fun tryApplyInlineDelimiterAutoTransform(
        block: RichBlockRange<MdBlock>,
        caretAfter: Int,
        typedChar: Char,
    ): Boolean {
        if (typedChar !in "*_~`)") return false
        val currentRope = document.currentRope
        val blockStart = block.charRange.first
        val prefixInBlock = currentRope.text(blockStart..<caretAfter)

        // 1. Check `[label](url)` when typedChar == ')'
        if (typedChar == ')') {
            val linkMatch = INLINE_LINK_TRANSFORM_REGEX.find(prefixInBlock)
            if (linkMatch != null && linkMatch.range.last == prefixInBlock.lastIndex) {
                val label = linkMatch.groupValues[1]
                val url = linkMatch.groupValues[2].trim()
                if (label.isNotEmpty() && url.isNotEmpty()) {
                    val matchDocStart = blockStart + linkMatch.range.first
                    val openParenDocIdx = matchDocStart + 1 + label.length // index of ']'
                    val newCaret = matchDocStart + label.length
                    performLocalEdit {
                        document.edit(coalesce = false) {
                            // Delete `](url)` first, then leading `[` so inner label characters
                            // keep their FugueIds!
                            delete(openParenDocIdx..<caretAfter)
                            delete(matchDocStart..matchDocStart)
                            val spanStart = matchDocStart
                            val spanEnd = matchDocStart + label.length
                            addSpan(
                                range = spanStart..<spanEnd,
                                attributes = MdSpan(MdSpanStyle.Link(url)),
                                expand = MdSpanStyle.Link(url).defaultExpandBehavior,
                            )
                        }
                        // Anchor with CaretBias.Right outside the ExpandBehavior.None link span
                        setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
                    }
                    pendingAutoTransformCaretIndex = newCaret
                    return true
                }
            }
            return false
        }

        // 2. Check double delimiters: `**text**`, `__text__`, `~~text~~`
        for ((delim, style) in DOUBLE_DELIMITERS) {
            if (
                typedChar == delim[0] &&
                    prefixInBlock.endsWith(delim) &&
                    prefixInBlock.length > delim.length * 2
            ) {
                val searchEnd = prefixInBlock.length - delim.length
                val openInBlock = prefixInBlock.lastIndexOf(delim, startIndex = searchEnd - 1)
                if (openInBlock >= 0 && openInBlock + delim.length < searchEnd) {
                    val inner = prefixInBlock.substring(openInBlock + delim.length, searchEnd)
                    if (inner.isNotBlank() && !inner.startsWith(" ") && !inner.endsWith(" ")) {
                        val openDocIdx = blockStart + openInBlock
                        val closeDocIdx = blockStart + searchEnd
                        val newCaret = openDocIdx + inner.length
                        performLocalEdit {
                            document.edit(coalesce = false) {
                                // Delete closing delimiter, then opening delimiter
                                delete(closeDocIdx..<caretAfter)
                                delete(openDocIdx..<(openDocIdx + delim.length))
                                val spanStart = openDocIdx
                                val spanEnd = openDocIdx + inner.length
                                addSpan(
                                    range = spanStart..<spanEnd,
                                    attributes = MdSpan(style),
                                    expand = style.defaultExpandBehavior,
                                )
                            }
                            setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
                        }
                        pendingAutoTransformCaretIndex = newCaret
                        return true
                    }
                }
            }
        }

        // 3. Check single delimiters: `` `code` ``, `*italic*`, `_italic_`
        for ((delimChar, style) in SINGLE_DELIMITERS) {
            if (
                typedChar == delimChar &&
                    prefixInBlock.endsWith(delimChar) &&
                    !prefixInBlock.endsWith("$delimChar$delimChar")
            ) {
                val searchEnd = prefixInBlock.length - 1
                var openInBlock = searchEnd - 1
                var foundOpen = -1
                while (openInBlock >= 0) {
                    if (prefixInBlock[openInBlock] == delimChar) {
                        val prevSame =
                            openInBlock > 0 && prefixInBlock[openInBlock - 1] == delimChar
                        val nextSame =
                            openInBlock + 1 < searchEnd &&
                                prefixInBlock[openInBlock + 1] == delimChar
                        if (!prevSame && !nextSame) {
                            foundOpen = openInBlock
                            break
                        }
                    }
                    openInBlock--
                }
                if (foundOpen >= 0 && foundOpen + 1 < searchEnd) {
                    val inner = prefixInBlock.substring(foundOpen + 1, searchEnd)
                    if (
                        inner.isNotEmpty() &&
                            (delimChar == '`' || (!inner.startsWith(" ") && !inner.endsWith(" ")))
                    ) {
                        val openDocIdx = blockStart + foundOpen
                        val closeDocIdx = blockStart + searchEnd
                        val newCaret = openDocIdx + inner.length
                        performLocalEdit {
                            document.edit(coalesce = false) {
                                delete(closeDocIdx..<caretAfter)
                                delete(openDocIdx..openDocIdx)
                                val spanStart = openDocIdx
                                val spanEnd = openDocIdx + inner.length
                                addSpan(
                                    range = spanStart..<spanEnd,
                                    attributes = MdSpan(style),
                                    expand = style.defaultExpandBehavior,
                                )
                            }
                            setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
                        }
                        pendingAutoTransformCaretIndex = newCaret
                        return true
                    }
                }
            }
        }

        return false
    }

    // =========================================================================
    // Stage 2 Structural Key Transitions (Enter, Mod+Enter, Shift+Enter, Backspace, Tab)
    // =========================================================================

    /**
     * Stage 2 `Enter` key transition:
     * - If `/` slash menu is open, executes the selected command.
     * - Inside `CodeBlock`: inserts a bare `\n` soft line break, or if the caret is at the end of a
     *   `CodeBlock` that already ends with `\n` (double-`Enter` on trailing blank line), deletes
     *   the trailing `\n` and splits into a new `Paragraph` block below.
     * - On an empty block with wrappers (`wrappers.isNotEmpty()`): unwraps one inner wrapper level
     *   (or resets non-`Paragraph` `BlockKind` to `Paragraph` when unwrapped).
     * - On `Heading(level)` at end of block: splits into a new `Paragraph` block preserving
     *   wrappers.
     * - On a block whose innermost wrapper is `ListItem`: splits into a sibling `ListItem` with a
     *   fresh `WrapperId` (`checked = false` for `Task`) and rebinds trailing contiguous
     *   continuation blocks.
     * - On `Blockquote` / `Callout`: splits into a new `Paragraph` continuing the same `WrapperId`
     *   stack.
     */
    override fun insertNewline() {
        if (_mode.value != EditorMode.Edit) return
        if (_activeOverlay.value is ActiveEditorOverlay.SlashCommandMenu) {
            executeSelectedSlashCommand()
            return
        }
        cancelImeComposition()
        pendingAutoTransformCaretIndex = null

        val sel = _selection.value
        val currentRope = document.currentRope
        val targetStart = sel.minIndex
        val block = currentRope.blockAt(targetStart.coerceIn(0, currentRope.length))
        val attrs = block.attributes
        val kind = attrs.kind
        val wrappers = attrs.wrappers

        // 1. Inside CodeBlock
        if (kind is BlockKind.CodeBlock) {
            val blockEndExclusive =
                if (block.charRange.isEmpty()) block.charRange.first else block.charRange.last + 1
            val blockText = currentRope.text(block.charRange)
            if (sel.isCollapsed && targetStart == blockEndExclusive && blockText.endsWith("\n")) {
                // Exit CodeBlock on double Enter at end of code block
                performLocalEdit {
                    document.edit(coalesce = false) {
                        delete((targetStart - 1)..<targetStart)
                        splitBlock(targetStart - 1, BlockAttributes.paragraph(wrappers = wrappers))
                    }
                    setCollapsedCaret(targetStart, CaretBias.Right, preferredX = null)
                }
            } else {
                // Insert bare '\n' inside CodeBlock
                performLocalEdit {
                    document.edit(coalesce = true) {
                        if (!sel.isCollapsed) delete(sel.range)
                        insert(targetStart, "\n")
                    }
                    setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
                }
            }
            return
        }

        // 2. Empty wrapped or styled block -> unwrap one level or reset kind to Paragraph
        if (sel.isCollapsed && block.charRange.isEmpty()) {
            if (kind !is BlockKind.Paragraph) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        updateBlock(block.id, attrs.withKind(BlockKind.Paragraph))
                    }
                }
                return
            }
            if (wrappers.isNotEmpty()) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        outdentBlock(block.id)
                    }
                }
                return
            }
        }

        // 3. Standard RichText block split
        val blockEndExclusive =
            if (block.charRange.isEmpty()) block.charRange.first else block.charRange.last + 1
        val nextKind =
            when {
                kind is BlockKind.Heading && targetStart >= blockEndExclusive -> BlockKind.Paragraph
                kind is BlockKind.HorizontalRule -> BlockKind.Paragraph
                else -> kind
            }
        val nextWrappers =
            if (wrappers.lastOrNull() is BlockWrapper.ListItem) {
                val lastList = wrappers.last() as BlockWrapper.ListItem
                val siblingList =
                    BlockWrapper.ListItem(
                        id = WrapperId.random(),
                        kind = lastList.kind,
                        checked = if (lastList.kind == BlockListKind.Task) false else null,
                        ordinal = null,
                    )
                wrappers.dropLast(1) + siblingList
            } else {
                wrappers
            }

        performLocalEdit {
            document.edit(coalesce = false) {
                if (!sel.isCollapsed) {
                    delete(sel.range)
                }
                splitBlock(
                    index = targetStart,
                    newBlockAttributes = BlockAttributes(kind = nextKind, wrappers = nextWrappers),
                )
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

    /**
     * `Mod+Enter` (`Cmd/Ctrl+Enter`):
     * - Inside `CodeBlock`: exits the `CodeBlock` into a new `Paragraph` block below.
     * - Inside any wrapped block (`ListItem`, `Blockquote`, `Callout`): splits into a continuation
     *   `Paragraph` preserving the exact same `WrapperId` stack (`continuesContainerAt(d) ==
     *   true`).
     */
    public fun insertContinuationBlock() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()
        pendingAutoTransformCaretIndex = null

        val sel = _selection.value
        val currentRope = document.currentRope
        val targetStart = sel.minIndex
        val block = currentRope.blockAt(targetStart.coerceIn(0, currentRope.length))
        val wrappers = block.attributes.wrappers

        if (block.attributes.kind is BlockKind.CodeBlock) {
            val blockEndExclusive =
                if (block.charRange.isEmpty()) block.charRange.first else block.charRange.last + 1
            performLocalEdit {
                document.edit(coalesce = false) {
                    splitBlock(blockEndExclusive, BlockAttributes.paragraph(wrappers = wrappers))
                }
                setCollapsedCaret(blockEndExclusive + 1, CaretBias.Right, preferredX = null)
            }
            return
        }

        performLocalEdit {
            document.edit(coalesce = false) {
                if (!sel.isCollapsed) {
                    delete(sel.range)
                }
                splitBlock(
                    index = targetStart,
                    newBlockAttributes =
                        BlockAttributes(kind = BlockKind.Paragraph, wrappers = wrappers),
                )
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

    /**
     * `Shift+Enter`: inserts a bare `\n` soft line break inside the current block without inserting
     * a `BlockMarker`.
     */
    public fun insertSoftLineBreak() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()
        pendingAutoTransformCaretIndex = null

        val sel = _selection.value
        val targetStart = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = true) {
                if (!sel.isCollapsed) {
                    delete(sel.range)
                }
                insert(targetStart, "\n")
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

    /**
     * Stage 2 `Backspace` key transition:
     * 1. If the most recent action was a two-step auto-transform at the current caret index,
     *    reverts ONLY the auto-transform via `document.undo()`, restoring the literal syntax.
     * 2. If selection is non-empty, deletes selection.
     * 3. At `offsetInBlock == 0`:
     *     - If `block.attributes.kind != Paragraph`, resets `kind` to `Paragraph`.
     *     - Else if `block.attributes.wrappers.isNotEmpty()`, unwraps the innermost wrapper
     *       (`outdentBlock`).
     *     - Else if `blockIndex > 0`, joins with the preceding block (`joinBlock(block.id)`).
     */
    override fun deleteBackward() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()

        val sel = _selection.value
        if (
            sel.isCollapsed &&
                pendingAutoTransformCaretIndex != null &&
                sel.focus.index == pendingAutoTransformCaretIndex
        ) {
            pendingAutoTransformCaretIndex = null
            var undone = false
            performLocalEdit {
                undone = document.undo()
                if (undone) {
                    val restoredRope = document.currentRope
                    // Place caret at end of restored syntax in the active block
                    val restoredBlock =
                        restoredRope.blockAt(sel.focus.index.coerceIn(0, restoredRope.length))
                    val restoredEnd =
                        if (restoredBlock.charRange.isEmpty()) restoredBlock.charRange.first
                        else restoredBlock.charRange.last + 1
                    setCollapsedCaret(restoredEnd, CaretBias.Right, preferredX = null)
                }
            }
            if (undone) return
        }
        pendingAutoTransformCaretIndex = null

        if (!sel.isCollapsed) {
            super.deleteBackward()
            syncSlashMenuAfterBackspace()
            return
        }

        val currentRope = document.currentRope
        val focusIdx = sel.focus.index
        val block = currentRope.blockAt(focusIdx.coerceIn(0, currentRope.length))
        val offsetInBlock = focusIdx - block.charRange.first

        if (offsetInBlock == 0) {
            val attrs = block.attributes
            if (attrs.kind !is BlockKind.Paragraph) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        updateBlock(block.id, attrs.withKind(BlockKind.Paragraph))
                    }
                }
                return
            }
            if (attrs.wrappers.isNotEmpty()) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        outdentBlock(block.id)
                    }
                }
                return
            }
            if (block.blockIndex > 0) {
                val targetCaret = (focusIdx - 1).coerceAtLeast(0)
                performLocalEdit {
                    document.edit(coalesce = false) {
                        joinBlock(block.id)
                    }
                    setCollapsedCaret(targetCaret, CaretBias.Right, preferredX = null)
                }
                return
            }
            return
        }

        super.deleteBackward()
        syncSlashMenuAfterBackspace()
    }

    /**
     * `Tab` / `Shift+Tab`:
     * - Inside `CodeBlock`: inserts 4 spaces (`Tab`) or removes up to 4 leading spaces
     *   (`Shift+Tab`).
     * - Inside `ListItem`: indents (`Tab`) or outdents (`Shift+Tab`) the list item.
     */
    public fun handleTab(isShift: Boolean): Boolean {
        if (_mode.value != EditorMode.Edit) return false
        val currentRope = document.currentRope
        val focusIdx = _selection.value.focus.index.coerceIn(0, currentRope.length)
        val block = currentRope.blockAt(focusIdx)

        if (block.attributes.kind is BlockKind.CodeBlock) {
            if (!isShift) {
                typeText("    ")
            } else {
                val pos = currentRope.indexToPosition(focusIdx)
                val lr = currentRope.lineRange(pos.line)
                val lineText = currentRope.text(lr)
                val leadingSpaces = lineText.takeWhile { it == ' ' }.length.coerceAtMost(4)
                if (leadingSpaces > 0) {
                    performLocalEdit {
                        document.edit(coalesce = false) {
                            delete(lr.first..<(lr.first + leadingSpaces))
                        }
                        setCollapsedCaret((focusIdx - leadingSpaces).coerceAtLeast(lr.first))
                    }
                }
            }
            return true
        }

        if (block.attributes.wrappers.lastOrNull() is BlockWrapper.ListItem) {
            performLocalEdit {
                document.edit(coalesce = false) {
                    if (isShift) outdentBlock(block.id) else indentBlock(block.id)
                }
            }
            return true
        }
        return false
    }

    // =========================================================================
    // Stage 2 Coalesced Formatting, Block, Wrapper, Link, and Slash Actions
    // =========================================================================

    public fun toggleStyle(style: MdSpanStyle) {
        if (_mode.value != EditorMode.Edit) return
        val sel = _selection.value
        if (sel.isCollapsed) return
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleStyle(sel.range, style)
            }
        }
    }

    public fun clearFormatting() {
        if (_mode.value != EditorMode.Edit) return
        val sel = _selection.value
        if (sel.isCollapsed) return
        performLocalEdit {
            document.edit(coalesce = false) {
                clearFormatting(sel.range)
            }
        }
    }

    public fun setBlockKind(kind: BlockKind, blockId: BlockId? = null) {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentRope
        val targetId =
            blockId
                ?: currentRope
                    .blockAt(_selection.value.focus.index.coerceIn(0, currentRope.length))
                    .id
        performLocalEdit {
            document.edit(coalesce = false) {
                setBlockKind(targetId, kind)
            }
        }
    }

    public fun setCodeBlockLanguage(blockId: BlockId, language: String) {
        if (_mode.value != EditorMode.Edit) return
        setBlockKind(BlockKind.CodeBlock(language.trim()), blockId)
        if (_activeOverlay.value is ActiveEditorOverlay.CodeLanguagePicker) {
            dismissOverlay()
        }
    }

    public fun toggleHeading(level: Int, blockId: BlockId? = null) {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentRope
        val targetId =
            blockId
                ?: currentRope
                    .blockAt(_selection.value.focus.index.coerceIn(0, currentRope.length))
                    .id
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleHeading(targetId, level)
            }
        }
    }

    public fun toggleQuoteWrapper(blockId: BlockId? = null) {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentRope
        val targetId =
            blockId
                ?: currentRope
                    .blockAt(_selection.value.focus.index.coerceIn(0, currentRope.length))
                    .id
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleQuoteWrapper(targetId)
            }
        }
    }

    public fun wrapInCallout(
        kind: BlockCalloutKind,
        blockId: BlockId? = null,
        toggleIfSame: Boolean = false,
    ) {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentRope
        val targetId =
            blockId
                ?: currentRope
                    .blockAt(_selection.value.focus.index.coerceIn(0, currentRope.length))
                    .id
        performLocalEdit {
            document.edit(coalesce = false) {
                wrapInCallout(targetId, kind, toggleIfSame)
            }
        }
    }

    public fun toggleListItem(kind: BlockListKind, blockId: BlockId? = null) {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentRope
        val targetId =
            blockId
                ?: currentRope
                    .blockAt(_selection.value.focus.index.coerceIn(0, currentRope.length))
                    .id
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleListItem(targetId, kind)
            }
        }
    }

    public fun toggleTaskChecked(blockId: BlockId) {
        // Strictly read-only in EditorMode.View
        if (_mode.value != EditorMode.Edit) return
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleTaskChecked(blockId)
            }
        }
    }

    public fun openLinkPopover() {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentRope
        val sel = _selection.value
        val existingLink =
            if (sel.isCollapsed) {
                currentRope.spansAt(sel.focus.index).firstOrNull {
                    it.payload.style is MdSpanStyle.Link
                }
            } else {
                currentRope.spansIn(sel.range).firstOrNull { it.payload.style is MdSpanStyle.Link }
            }
        val linkStyle = existingLink?.payload?.style as? MdSpanStyle.Link
        val range = existingLink?.let { it.start..<it.end } ?: sel.range
        val carrierText = if (range.isEmpty()) "" else currentRope.text(range)
        openOverlay(
            ActiveEditorOverlay.LinkPopover(
                LinkPopoverState(
                    range = range,
                    spanId = existingLink?.spanId,
                    carrierText = carrierText,
                    url = linkStyle?.url.orEmpty(),
                    title = linkStyle?.title.orEmpty(),
                ),
            ),
        )
    }

    public fun applyLinkPopover(url: String, title: String = "", carrierText: String = "") {
        if (_mode.value != EditorMode.Edit) return
        val overlay = _activeOverlay.value as? ActiveEditorOverlay.LinkPopover ?: return
        val state = overlay.state
        val trimmedUrl = url.trim()
        dismissOverlay()
        if (trimmedUrl.isEmpty()) {
            if (state.spanId != null) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        removeLink(state.spanId)
                    }
                }
            }
            return
        }

        performLocalEdit {
            document.edit(coalesce = false) {
                if (state.spanId != null && state.range.isEmpty() == false) {
                    updateLink(state.spanId, trimmedUrl, title.trim())
                } else if (state.range.isEmpty()) {
                    val label = carrierText.ifBlank { trimmedUrl }
                    val insertIdx = state.range.first.coerceIn(0, length)
                    insert(insertIdx, label)
                    setLink(insertIdx..<(insertIdx + label.length), trimmedUrl, title.trim())
                } else {
                    setLink(state.range, trimmedUrl, title.trim())
                }
            }
        }
    }

    public fun removeActiveLink() {
        if (_mode.value != EditorMode.Edit) return
        val overlay = _activeOverlay.value as? ActiveEditorOverlay.LinkPopover
        if (overlay?.state?.spanId != null) {
            val spanId = overlay.state.spanId
            dismissOverlay()
            performLocalEdit {
                document.edit(coalesce = false) {
                    removeLink(spanId)
                }
            }
        } else {
            val sel = _selection.value
            dismissOverlay()
            performLocalEdit {
                document.edit(coalesce = false) {
                    removeLink(sel.range)
                }
            }
        }
    }

    // =========================================================================
    // Slash Command Menu Management
    // =========================================================================

    private fun updateOrTriggerSlashMenuOnType(
        typedText: String,
        wasCollapsed: Boolean,
        caretBefore: Int,
        caretAfter: Int,
        currentBlock: RichBlockRange<MdBlock>,
    ): Boolean {
        val currentOverlay = _activeOverlay.value
        if (currentOverlay is ActiveEditorOverlay.SlashCommandMenu) {
            val slashState = currentOverlay.state
            if (
                currentBlock.id != slashState.blockId ||
                    caretAfter <= slashState.triggerIndex ||
                    typedText.contains(" ") ||
                    typedText.contains("\n")
            ) {
                dismissOverlay()
                return false
            }
            val query = document.currentRope.text((slashState.triggerIndex + 1)..<caretAfter)
            val filtered = EditorSlashCommandCatalog.filter(query)
            if (filtered.isEmpty()) {
                dismissOverlay()
            } else {
                _activeOverlay.value =
                    ActiveEditorOverlay.SlashCommandMenu(
                        slashState.copy(query = query, items = filtered, selectedIndex = 0),
                    )
            }
            return true
        }

        if (
            wasCollapsed && typedText == "/" && currentBlock.attributes.kind !is BlockKind.CodeBlock
        ) {
            val blockStart = currentBlock.charRange.first
            val atStartOrAfterSpace =
                caretBefore == blockStart ||
                    (caretBefore > blockStart &&
                        document.currentRope[caretBefore - 1].isWhitespace())
            if (atStartOrAfterSpace) {
                openOverlay(
                    ActiveEditorOverlay.SlashCommandMenu(
                        SlashCommandState(
                            blockId = currentBlock.id,
                            triggerIndex = caretBefore,
                            query = "",
                            items = EditorSlashCommandCatalog.stage2Items,
                            selectedIndex = 0,
                        ),
                    ),
                )
                return true
            }
        }
        return false
    }

    private fun syncSlashMenuAfterBackspace() {
        val currentOverlay = _activeOverlay.value as? ActiveEditorOverlay.SlashCommandMenu ?: return
        val slashState = currentOverlay.state
        val caretNow = _selection.value.focus.index
        if (caretNow <= slashState.triggerIndex) {
            dismissOverlay()
            return
        }
        val query = document.currentRope.text((slashState.triggerIndex + 1)..<caretNow)
        val filtered = EditorSlashCommandCatalog.filter(query)
        _activeOverlay.value =
            ActiveEditorOverlay.SlashCommandMenu(
                slashState.copy(query = query, items = filtered, selectedIndex = 0),
            )
    }

    public fun moveSlashSelection(delta: Int) {
        val currentOverlay = _activeOverlay.value as? ActiveEditorOverlay.SlashCommandMenu ?: return
        val state = currentOverlay.state
        if (state.items.isEmpty()) return
        val nextIdx = (state.selectedIndex + delta).mod(state.items.size)
        _activeOverlay.value =
            ActiveEditorOverlay.SlashCommandMenu(state.copy(selectedIndex = nextIdx))
    }

    public fun executeSelectedSlashCommand(item: EditorSlashCommandItem? = null): Boolean {
        val currentOverlay =
            _activeOverlay.value as? ActiveEditorOverlay.SlashCommandMenu ?: return false
        val state = currentOverlay.state
        val targetItem = item ?: state.selectedItem ?: return false
        dismissOverlay()

        val caretNow = _selection.value.focus.index.coerceIn(0, document.currentRope.length)
        val deleteStart = state.triggerIndex.coerceIn(0, caretNow)
        val finalCaret =
            if (targetItem.action is EditorSlashAction.InsertHorizontalRule) deleteStart + 1
            else deleteStart
        performLocalEdit {
            document.edit(coalesce = false) {
                if (deleteStart < caretNow) {
                    delete(deleteStart..<caretNow)
                }
                when (val action = targetItem.action) {
                    is EditorSlashAction.SetKind -> setBlockKind(state.blockId, action.kind)
                    is EditorSlashAction.ToggleList -> toggleListItem(state.blockId, action.kind)
                    EditorSlashAction.ToggleQuote -> toggleQuoteWrapper(state.blockId)
                    is EditorSlashAction.WrapCallout -> wrapInCallout(state.blockId, action.kind)
                    EditorSlashAction.InsertHorizontalRule -> {
                        val b = blockById(state.blockId)
                        if (b != null) {
                            updateBlock(b.id, b.attributes.withKind(BlockKind.HorizontalRule))
                            splitBlock(
                                deleteStart,
                                BlockAttributes.paragraph(wrappers = b.attributes.wrappers),
                            )
                        }
                    }
                    else -> {}
                }
            }
            setCollapsedCaret(finalCaret, CaretBias.Right, preferredX = null)
        }
        return true
    }

    // =========================================================================
    // Rich Markdown Clipboard (Copy, Cut, Paste) & TOC Reveal API
    // =========================================================================

    public fun copySelectionMarkdown(): String? {
        val sel = _selection.value
        if (sel.isCollapsed) return null
        return MarkdownCodec.serialize(document.currentRope, sel.range)
    }

    public fun cutSelectionMarkdown(): String? {
        if (_mode.value != EditorMode.Edit) return null
        val sel = _selection.value
        if (sel.isCollapsed) return null
        val md = MarkdownCodec.serialize(document.currentRope, sel.range)
        val targetIdx = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = false) {
                delete(sel.range)
            }
            setCollapsedCaret(targetIdx, CaretBias.Right, preferredX = null)
        }
        return md
    }

    public fun pasteMarkdown(markdownText: String): Job {
        if (_mode.value != EditorMode.Edit || markdownText.isEmpty()) {
            return CompletableDeferred(Unit)
        }
        cancelImeComposition()
        val currentSel = _selection.value
        val currentBlock =
            document.currentRope.blockAt(
                currentSel.minIndex.coerceIn(0, document.currentRope.length),
            )
        if (currentBlock.attributes.kind is BlockKind.CodeBlock) {
            pastePlainText(markdownText)
            return CompletableDeferred(Unit)
        }

        document.beginAtomicGroup()

        val firstBlockSource = extractFirstBlockMarkdownSource(markdownText)
        val initialBlocks = MarkdownCodec.parseBlocks(firstBlockSource)
        val firstBlock =
            initialBlocks.firstOrNull()
                ?: ParsedRichBlock(
                    block = BlockAttributes.DEFAULT,
                    plainText = firstBlockSource,
                    inlineSpans = emptyList(),
                )
        val hasSubsequent = firstBlockSource.length < markdownText.length || initialBlocks.size > 1

        var nextInsertIndex = 0
        performLocalEdit {
            val sel = _selection.value
            val targetStart = sel.minIndex
            val isSelectionNonCollapsed = !sel.isCollapsed
            val lengthBefore =
                document.currentRope.length -
                    (if (isSelectionNonCollapsed) (sel.maxIndex - sel.minIndex) else 0)
            document.edit(coalesce = false) {
                if (isSelectionNonCollapsed) {
                    delete(sel.range)
                }
                nextInsertIndex =
                    insertInitialMarkdown(
                        index = targetStart,
                        firstBlock = firstBlock,
                        hasSubsequentBlocks = hasSubsequent,
                    )
            }
            val addedLen = (document.currentRope.length - lengthBefore).coerceAtLeast(0)
            setCollapsedCaret(targetStart + addedLen, CaretBias.Right, preferredX = null)
        }

        return scope.launch {
            try {
                if (hasSubsequent) {
                    val allBlocks =
                        withContext(dispatcher) {
                            MarkdownCodec.parseBlocks(markdownText)
                        }
                    if (allBlocks.size > 1) {
                        val remainingBlocks = allBlocks.subList(1, allBlocks.size)
                        val batchSize = 16
                        for (batch in remainingBlocks.chunked(batchSize)) {
                            yield()
                            performLocalEdit {
                                val curLengthBefore = document.currentRope.length
                                document.edit(coalesce = false) {
                                    nextInsertIndex =
                                        insertSubsequentMarkdown(
                                            startIndex = nextInsertIndex,
                                            subsequentBlocks = batch,
                                        )
                                }
                                val chunkAddedLen =
                                    (document.currentRope.length - curLengthBefore).coerceAtLeast(0)
                                setCollapsedCaret(
                                    _selection.value.focus.index + chunkAddedLen,
                                    CaretBias.Right,
                                    preferredX = null,
                                )
                            }
                        }
                    }
                }
            } finally {
                document.endAtomicGroup()
                syncWithDocument()
            }
        }
    }

    /**
     * Scroll the viewport to the heading block [blockId], briefly highlight it, and place the caret
     * at the start of the heading in `Edit` mode.
     */
    public fun revealHeading(blockId: BlockId) {
        val block = document.currentRope.blockById(blockId) ?: return
        if (_mode.value == EditorMode.Edit) {
            setCollapsedCaret(block.charRange.first, CaretBias.Right, preferredX = null)
        }
        revealBlock(blockId = blockId)
    }

    private companion object {
        val HEADING_PREFIX_REGEX = Regex("""^(#{1,6})\s$""")
        val TASK_PREFIX_REGEX = Regex("""^([-*+])\s\[([ xX])]\s$""")
        val BULLET_PREFIX_REGEX = Regex("""^([-*+])\s$""")
        val ORDERED_PREFIX_REGEX = Regex("""^(\d+)\.\s$""")
        val CALLOUT_PREFIX_REGEX =
            Regex("""^>\s\[!(NOTE|TIP|INFO|WARNING|DANGER)]\s$""", RegexOption.IGNORE_CASE)
        val CODE_FENCE_PREFIX_REGEX = Regex("""^```([A-Za-z0-9_-]*)\s$""")
        val INLINE_LINK_TRANSFORM_REGEX = Regex("""\[([^\[\]]+)]\(([^()\s]+)\)$""")

        val DOUBLE_DELIMITERS: List<Pair<String, MdSpanStyle>> =
            listOf(
                "**" to MdSpanStyle.Bold,
                "__" to MdSpanStyle.Bold,
                "~~" to MdSpanStyle.Strikethrough,
            )

        val SINGLE_DELIMITERS: List<Pair<Char, MdSpanStyle>> =
            listOf(
                '`' to MdSpanStyle.InlineCode,
                '*' to MdSpanStyle.Italic,
                '_' to MdSpanStyle.Italic,
            )
    }
}
