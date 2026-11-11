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
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldPrefixDeclaration
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextCrdt
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextEditor
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.mdld.clearMdldFormatting
import io.github.ptitjes.lava.core.crdt.mdld.indentMdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.outdentMdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.removeSemanticSpan
import io.github.ptitjes.lava.core.crdt.mdld.setBlockLd
import io.github.ptitjes.lava.core.crdt.mdld.setBlockPrefix
import io.github.ptitjes.lava.core.crdt.mdld.setMdldBlockKind
import io.github.ptitjes.lava.core.crdt.mdld.setMdldLink
import io.github.ptitjes.lava.core.crdt.mdld.setSemanticSpan
import io.github.ptitjes.lava.core.crdt.mdld.toggleMdldHeading
import io.github.ptitjes.lava.core.crdt.mdld.toggleMdldListItem
import io.github.ptitjes.lava.core.crdt.mdld.toggleMdldQuoteWrapper
import io.github.ptitjes.lava.core.crdt.mdld.toggleMdldStyle
import io.github.ptitjes.lava.core.crdt.mdld.toggleMdldTaskChecked
import io.github.ptitjes.lava.core.crdt.mdld.updateSemanticSpan
import io.github.ptitjes.lava.core.crdt.mdld.wrapMdldInCallout
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.editor.completion.CompositeMdldCompletionProvider
import io.github.ptitjes.lava.core.editor.completion.MdldCompletionContext
import io.github.ptitjes.lava.core.editor.completion.MdldCompletionProvider
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSlashAction
import io.github.ptitjes.lava.core.editor.model.EditorSlashCommandItem
import io.github.ptitjes.lava.core.editor.model.LinkPopoverState
import io.github.ptitjes.lava.core.editor.model.MdldCompletionCandidate
import io.github.ptitjes.lava.core.editor.model.MdldCompletionKind
import io.github.ptitjes.lava.core.editor.model.MdldCompletionState
import io.github.ptitjes.lava.core.editor.model.MdldQuadInspectorState
import io.github.ptitjes.lava.core.editor.model.SlashCommandState
import io.github.ptitjes.lava.core.editor.navigation.SemanticLinkRouter
import io.github.ptitjes.lava.core.editor.navigation.resolveEntity
import io.github.ptitjes.lava.core.editor.style.BlockStyleProvider
import io.github.ptitjes.lava.core.editor.style.MdldStyleProvider
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import io.github.ptitjes.lava.core.format.markdown.ParsedRichBlock
import io.github.ptitjes.lava.core.format.markdown.TocEntry
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.format.markdown.buildTocTree
import io.github.ptitjes.lava.core.format.markdown.resolveActiveTocEntry
import io.github.ptitjes.lava.core.format.markdown.tocWith
import io.github.ptitjes.lava.core.format.mdld.MDLDAttributeGrammar
import io.github.ptitjes.lava.core.format.mdld.MDLDClassSpec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import io.github.ptitjes.lava.core.format.mdld.MDLDPredicateSpec
import io.github.ptitjes.lava.core.format.mdld.PredicateDirection
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.format.mdld.QuadExtractionTarget
import io.github.ptitjes.lava.core.format.mdld.QuadExtractor
import io.github.ptitjes.lava.core.format.mdld.SubjectDeclarationKind
import io.github.ptitjes.lava.core.format.mdld.extractFirstBlockMdldSource
import io.github.ptitjes.lava.core.format.mdld.insertInitialMdld
import io.github.ptitjes.lava.core.format.mdld.insertSubsequentMdld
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

/** Stage 3 MD-LD Slash Command Catalog extending Stage 2 items with Linked Data commands. */
public object MdldSlashCommandCatalog {
    public val stage3OnlyItems: List<EditorSlashCommandItem> =
        listOf(
            EditorSlashCommandItem(
                id = "subject",
                title = "Semantic Subject",
                description = "Declare a persistent subject entity (=IRI)",
                icon = "=",
                category = "Linked Data",
                keywords = listOf("subject", "entity", "iri", "ld"),
                action = EditorSlashAction.InsertSemanticRole(SemanticRole.Subject, "Subject"),
            ),
            EditorSlashCommandItem(
                id = "predicate",
                title = "Semantic Predicate",
                description = "Annotate carrier with a predicate (?p / p)",
                icon = "?",
                category = "Linked Data",
                keywords = listOf("predicate", "property", "relation", "ld"),
                action = EditorSlashAction.InsertSemanticRole(SemanticRole.Predicate, "Value"),
            ),
            EditorSlashCommandItem(
                id = "class",
                title = "Ontology Class",
                description = "Assign an ontology class (.Class)",
                icon = ".",
                category = "Linked Data",
                keywords = listOf("class", "type", "ontology", "ld"),
                action =
                    EditorSlashAction.InsertSemanticRole(SemanticRole.ClassAnnotation, "Concept"),
            ),
            EditorSlashCommandItem(
                id = "prefix",
                title = "Prefix Declaration",
                description = "Declare a CURIE namespace prefix ([prefix] <IRI>)",
                icon = "@",
                category = "Linked Data",
                keywords = listOf("prefix", "namespace", "curie", "ld"),
                action = EditorSlashAction.InsertPrefixDeclaration,
            ),
        )

    public val allItems: List<EditorSlashCommandItem> =
        stage3OnlyItems + EditorSlashCommandCatalog.stage2Items
}

/**
 * Stage 3 MD-LD Linked Data Editor Controller (`lava:type:markdown-ld`) bound to [MdldRichText].
 *
 * Composes all Stage 1 (`TextEditorController`) and Stage 2 (`MdEditorController`) capabilities
 * with Stage 3 Linked Data features:
 * - Zero-offset `Semantic Pill` styling and strict `ExpandBehavior.None` boundary typing
 * - Two-step live MD-LD auto-transforms (`[carrier] {...}`, `**carrier** {...}`, block `{...}`,
 *   `[prefix] <IRI>`) with single-`Backspace` native `document.undo()` reversion
 * - 3-tier `CompositeMdldCompletionProvider` for `@` entity mentions and `{` attribute completion
 * - Anchored `QuadInspectorPopover` with live `QuadExtractor` preview in `Edit` mode and read-only
 *   view in `View` mode
 * - `SemanticLinkRouter` and `revealEntity(iriOrFragment)`
 */
public class MdldEditorController(
    document: MdldRichText,
    public val docId: String = "active-doc",
    public val completionProvider: MdldCompletionProvider = CompositeMdldCompletionProvider(),
    public val linkRouter: SemanticLinkRouter = SemanticLinkRouter(),
    override val styleProvider: BlockStyleProvider<MdldRichTextRope, RichBlockRange<MdldBlock>> =
        MdldStyleProvider,
    initialMode: EditorMode = EditorMode.Edit,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
    inlineActionBarDebounceMs: Long = 150L,
) :
    BaseEditorController<
        MdldRichTextCrdt,
        MdldRichTextRope,
        MdldRichTextEditor,
        RichBlockRange<MdldBlock>,
    >(
        document = document,
        styleProvider = styleProvider,
        initialMode = initialMode,
        dispatcher = dispatcher,
        scope = scope,
        inlineActionBarDebounceMs = inlineActionBarDebounceMs,
    ) {

    private val _toc: MutableStateFlow<List<TocEntry>> =
        MutableStateFlow(
            document.currentRope.tocWith { it.markdown },
        )
    public val toc: StateFlow<List<TocEntry>> = _toc.asStateFlow()

    private val _tocTree: MutableStateFlow<List<TocNode>> =
        MutableStateFlow(
            buildTocTree(_toc.value),
        )
    public val tocTree: StateFlow<List<TocNode>> = _tocTree.asStateFlow()

    private val _activeTocEntry: MutableStateFlow<TocEntry?> =
        MutableStateFlow(
            resolveActiveTocEntry(_toc.value, 0, document.currentRope.length),
        )
    public val activeTocEntry: StateFlow<TocEntry?> = _activeTocEntry.asStateFlow()

    private val _extractedQuads: MutableStateFlow<List<Quad>> =
        MutableStateFlow(
            QuadExtractor.extractQuads(document.currentRope, docId),
        )
    public val extractedQuads: StateFlow<List<Quad>> = _extractedQuads.asStateFlow()

    private var pendingAutoTransformCaretIndex: Int? = null

    override fun syncWithDocument() {
        super.syncWithDocument()
        refreshTocAndQuads(document.currentRope, _selection.value.focus.index)
    }

    override fun onLocalRopeUpdated(newRope: MdldRichTextRope) {
        refreshTocAndQuads(newRope, _selection.value.focus.index)
    }

    override fun onDocumentRopeUpdated(newRope: MdldRichTextRope) {
        if (newRope !== document.currentRope) return
        val prevRope = _rope.value
        super.onDocumentRopeUpdated(newRope)
        if (_rope.value === newRope && newRope !== prevRope) {
            refreshTocAndQuads(newRope, _selection.value.focus.index)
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
        @Suppress("SENSELESS_COMPARISON")
        if (!isPerformingLocalEdit && _toc != null) {
            val entries = _toc.value
            _activeTocEntry.value =
                resolveActiveTocEntry(
                    entries,
                    newSelection.focus.index,
                    document.currentRope.length,
                )
        }
    }

    @Suppress("SENSELESS_COMPARISON")
    private fun refreshTocAndQuads(rope: MdldRichTextRope, caretIndex: Int) {
        if (_toc == null || _extractedQuads == null) return
        val entries = rope.tocWith { it.markdown }
        _toc.value = entries
        _tocTree.value = buildTocTree(entries)
        _activeTocEntry.value = resolveActiveTocEntry(entries, caretIndex, rope.length)
        _extractedQuads.value = QuadExtractor.extractQuads(rope, docId)
    }

    // =========================================================================
    // Typing + Two-Step Markdown & MD-LD Auto-Transforms + Completion Triggers
    // =========================================================================

    override fun typeText(text: String) {
        if (_mode.value != EditorMode.Edit || text.isEmpty()) return
        pendingAutoTransformCaretIndex = null

        val wasCollapsed = _selection.value.isCollapsed
        val caretBefore = _selection.value.focus.index
        val blockBefore =
            document.currentRope.blockAt(caretBefore.coerceIn(0, document.currentRope.length))

        super.typeText(text)

        val currentRope = document.currentRope
        val caretAfter = _selection.value.focus.index
        val currentBlock = currentRope.blockAt(caretAfter.coerceIn(0, currentRope.length))

        // 1. Update or trigger `/` Slash Command Menu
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

        if (currentBlock.attributes.kind is BlockKind.CodeBlock) {
            return
        }

        // 2. Check for two-step MD-LD and Markdown auto-transforms when a single trigger character
        // is typed
        if (wasCollapsed && text.length == 1 && blockBefore.id == currentBlock.id) {
            val ch = text[0]
            if (ch == '>' && tryApplyPrefixDeclarationAutoTransform(currentBlock, caretAfter)) {
                return
            }
            if (ch == '}' && tryApplyMdldBracesAutoTransform(currentBlock, caretAfter)) {
                return
            }
            if (tryApplyMarkdownBlockPrefixAutoTransform(currentBlock, caretAfter)) {
                return
            }
            if (tryApplyMarkdownInlineDelimiterAutoTransform(currentBlock, caretAfter, ch)) {
                return
            }
        }

        // 3. Update or trigger `@` EntityMention and `{` AttributeToken completion popups
        updateOrTriggerMdldCompletionOnType(
            text,
            wasCollapsed,
            caretBefore,
            caretAfter,
            currentBlock,
        )
    }

    /**
     * Two-step `[prefix] <namespaceIri>` auto-transform when `>` is typed at the end of a prefix
     * declaration line.
     */
    private fun tryApplyPrefixDeclarationAutoTransform(
        block: RichBlockRange<MdldBlock>,
        caretAfter: Int,
    ): Boolean {
        val currentRope = document.currentRope
        val blockStart = block.charRange.first
        val blockEnd = if (block.charRange.isEmpty()) blockStart else block.charRange.last + 1
        if (caretAfter != blockEnd) return false
        val lineText = currentRope.text(blockStart..<caretAfter)
        val match = PREFIX_DECL_TRANSFORM_REGEX.matchEntire(lineText) ?: return false
        val prefix = match.groupValues[1]
        val nsIri = match.groupValues[2]

        dismissOverlay()
        performLocalEdit {
            document.edit(coalesce = false) {
                delete(blockStart..<caretAfter)
                setBlockPrefix(block.id, MdldPrefixDeclaration(prefix, nsIri))
            }
            setCollapsedCaret(blockStart, CaretBias.Right, preferredX = null)
        }
        pendingAutoTransformCaretIndex = blockStart
        return true
    }

    /**
     * Two-step MD-LD `{...}` auto-transform when closing `}` is typed:
     * 1. `[carrier] {...}` -> strips `[` and `] {...}` and attaches `MdldSpan.Semantic(payload)` to
     *    `carrier`
     * 2. Styled/link carrier followed by `{...}` (e.g. `**carrier** {...}`) -> strips ` {...}` and
     *    attaches `MdldSpan.Semantic(payload)` to the existing span range
     * 3. Block-trailing `{...}` (e.g. `# Heading {=ex:subj .Class}`) -> strips ` {...}` and updates
     *    `block.attributes.ld`
     */
    private fun tryApplyMdldBracesAutoTransform(
        block: RichBlockRange<MdldBlock>,
        caretAfter: Int,
    ): Boolean {
        val currentRope = document.currentRope
        val blockStart = block.charRange.first
        val textBeforeCaret = currentRope.text(blockStart..<caretAfter)
        val openBraceInBlock = textBeforeCaret.lastIndexOf('{')
        if (openBraceInBlock < 0) return false

        val braceContent =
            textBeforeCaret.substring(openBraceInBlock + 1, textBeforeCaret.length - 1)
        val payload = MDLDAttributeGrammar.parseAttributes(braceContent) ?: return false

        // Case A: `[carrier] {...}` preceding `{`
        val beforeBraceInBlock = textBeforeCaret.substring(0, openBraceInBlock)
        val trimmedBeforeBrace = beforeBraceInBlock.trimEnd()
        if (trimmedBeforeBrace.endsWith("]")) {
            val closeBracketInBlock = trimmedBeforeBrace.lastIndex
            val openBracketInBlock =
                findMatchingOpenBracketInBlock(trimmedBeforeBrace, closeBracketInBlock)
            if (openBracketInBlock >= 0 && openBracketInBlock + 1 < closeBracketInBlock) {
                val carrierLen = closeBracketInBlock - (openBracketInBlock + 1)
                val openBracketDocIdx = blockStart + openBracketInBlock
                val closeBracketDocIdx = blockStart + closeBracketInBlock
                val newCaret = openBracketDocIdx + carrierLen
                dismissOverlay()
                performLocalEdit {
                    document.edit(coalesce = false) {
                        // Delete `] {...}` first, then `[` so carrier characters keep their
                        // FugueIds!
                        delete(closeBracketDocIdx..<caretAfter)
                        delete(openBracketDocIdx..openBracketDocIdx)
                        val spanStart = openBracketDocIdx
                        val spanEnd = openBracketDocIdx + carrierLen
                        addSpan(
                            range = spanStart..<spanEnd,
                            attributes = MdldSpan.Semantic(payload),
                            expand = ExpandBehavior.None,
                        )
                    }
                    setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
                }
                pendingAutoTransformCaretIndex = newCaret
                return true
            }
        }

        // Case B: Existing formatting/link span immediately preceding ` {...}`
        val trimEndDocIdx = blockStart + trimmedBeforeBrace.length
        val formattingSpanAtEnd =
            currentRope.spansIn(block.charRange).firstOrNull {
                it.payload is MdldSpan.Formatting && it.end == trimEndDocIdx && it.start < it.end
            }
        if (formattingSpanAtEnd != null) {
            dismissOverlay()
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(trimEndDocIdx..<caretAfter)
                    addSpan(
                        range = formattingSpanAtEnd.start..<formattingSpanAtEnd.end,
                        attributes = MdldSpan.Semantic(payload),
                        expand = ExpandBehavior.None,
                    )
                }
                setCollapsedCaret(trimEndDocIdx, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = trimEndDocIdx
            return true
        }

        // Case C: Block-trailing `{...}` at the end of the block (preceded by whitespace or at
        // start of block)
        val blockEndExclusive =
            if (block.charRange.isEmpty()) blockStart else block.charRange.last + 1
        if (
            caretAfter == blockEndExclusive &&
                (beforeBraceInBlock.isEmpty() || beforeBraceInBlock.last().isWhitespace())
        ) {
            val deleteFromDocIdx = blockStart + trimmedBeforeBrace.length
            dismissOverlay()
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(deleteFromDocIdx..<caretAfter)
                    val mergedLd = block.attributes.ld?.piece(payload) ?: payload
                    setBlockLd(block.id, mergedLd)
                }
                setCollapsedCaret(deleteFromDocIdx, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = deleteFromDocIdx
            return true
        }

        return false
    }

    private fun findMatchingOpenBracketInBlock(text: String, closeBracketIdx: Int): Int {
        var depth = 0
        for (i in closeBracketIdx downTo 0) {
            when (text[i]) {
                ']' -> depth++
                '[' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun tryApplyMarkdownBlockPrefixAutoTransform(
        block: RichBlockRange<MdldBlock>,
        caretAfter: Int,
    ): Boolean {
        val currentRope = document.currentRope
        val blockStart = block.charRange.first
        val prefixLen = caretAfter - blockStart
        if (prefixLen <= 0) return false
        val prefixText = currentRope.text(blockStart..<caretAfter)

        val headingMatch = HEADING_PREFIX_REGEX.matchEntire(prefixText)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(blockStart..<caretAfter)
                    setMdldBlockKind(block.id, BlockKind.Heading(level))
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
                    toggleMdldListItem(block.id, BlockListKind.Task, checked = checked)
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
                    toggleMdldListItem(block.id, BlockListKind.Bullet)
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
                    toggleMdldListItem(block.id, BlockListKind.Ordered, ordinal = ord)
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
                    wrapMdldInCallout(block.id, flavor)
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
                    toggleMdldQuoteWrapper(block.id)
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
                    setMdldBlockKind(block.id, BlockKind.CodeBlock(lang))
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
                    setMdldBlockKind(block.id, BlockKind.HorizontalRule)
                    splitBlock(
                        blockStart,
                        MdldBlock(
                            markdown =
                                BlockAttributes.paragraph(wrappers = block.attributes.wrappers),
                        ),
                    )
                }
                setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
            }
            pendingAutoTransformCaretIndex = newCaret
            return true
        }

        return false
    }

    private fun tryApplyMarkdownInlineDelimiterAutoTransform(
        block: RichBlockRange<MdldBlock>,
        caretAfter: Int,
        typedChar: Char,
    ): Boolean {
        if (typedChar !in "*_~`)") return false
        val currentRope = document.currentRope
        val blockStart = block.charRange.first
        val prefixInBlock = currentRope.text(blockStart..<caretAfter)

        if (typedChar == ')') {
            val linkMatch = INLINE_LINK_TRANSFORM_REGEX.find(prefixInBlock)
            if (linkMatch != null && linkMatch.range.last == prefixInBlock.lastIndex) {
                val label = linkMatch.groupValues[1]
                val url = linkMatch.groupValues[2].trim()
                if (label.isNotEmpty() && url.isNotEmpty()) {
                    val matchDocStart = blockStart + linkMatch.range.first
                    val openParenDocIdx = matchDocStart + 1 + label.length
                    val newCaret = matchDocStart + label.length
                    performLocalEdit {
                        document.edit(coalesce = false) {
                            delete(openParenDocIdx..<caretAfter)
                            delete(matchDocStart..matchDocStart)
                            addSpan(
                                range = matchDocStart..<(matchDocStart + label.length),
                                attributes = MdldSpan.Formatting(MdSpan(MdSpanStyle.Link(url))),
                                expand = ExpandBehavior.None,
                            )
                        }
                        setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
                    }
                    pendingAutoTransformCaretIndex = newCaret
                    return true
                }
            }
            return false
        }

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
                                delete(closeDocIdx..<caretAfter)
                                delete(openDocIdx..<(openDocIdx + delim.length))
                                addSpan(
                                    range = openDocIdx..<(openDocIdx + inner.length),
                                    attributes = MdldSpan.Formatting(MdSpan(style)),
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
                                addSpan(
                                    range = openDocIdx..<(openDocIdx + inner.length),
                                    attributes = MdldSpan.Formatting(MdSpan(style)),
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
    // `@` EntityMention and `{` AttributeToken Completion Popup Management
    // =========================================================================

    private fun updateOrTriggerMdldCompletionOnType(
        typedText: String,
        wasCollapsed: Boolean,
        caretBefore: Int,
        caretAfter: Int,
        currentBlock: RichBlockRange<MdldBlock>,
    ) {
        val currentRope = document.currentRope
        val currentOverlay = _activeOverlay.value

        if (currentOverlay is ActiveEditorOverlay.MdldCompletion) {
            val compState = currentOverlay.state
            if (currentBlock.id != compState.blockId || caretAfter <= compState.triggerIndex) {
                dismissOverlay()
                return
            }
            when (compState.kind) {
                MdldCompletionKind.EntityMention -> {
                    val rawAfterAt = currentRope.text((compState.triggerIndex + 1)..<caretAfter)
                    if (rawAfterAt.contains(' ') || rawAfterAt.contains('\n')) {
                        dismissOverlay()
                        return
                    }
                    val candidates =
                        completionProvider.complete(
                            MdldCompletionContext(
                                rope = currentRope,
                                kind = MdldCompletionKind.EntityMention,
                                tokenPrefix = "",
                                query = rawAfterAt,
                            ),
                        )
                    _activeOverlay.value =
                        ActiveEditorOverlay.MdldCompletion(
                            compState.copy(
                                query = rawAfterAt,
                                candidates = candidates,
                                selectedIndex = 0,
                            ),
                        )
                }
                MdldCompletionKind.AttributeToken -> {
                    if (typedText.contains('}') || typedText.contains('\n')) {
                        dismissOverlay()
                        return
                    }
                    // Extract the last whitespace-delimited token inside `{...` up to caretAfter
                    val rawInsideBraces =
                        currentRope.text((compState.triggerIndex + 1)..<caretAfter)
                    val lastSpaceIdx = rawInsideBraces.lastIndexOf(' ')
                    val activeToken =
                        if (lastSpaceIdx >= 0) {
                            rawInsideBraces.substring(lastSpaceIdx + 1)
                        } else {
                            rawInsideBraces
                        }
                    val (tokPrefix, tokQuery) = splitAttributeTokenPrefix(activeToken)
                    val candidates =
                        completionProvider.complete(
                            MdldCompletionContext(
                                rope = currentRope,
                                kind = MdldCompletionKind.AttributeToken,
                                tokenPrefix = tokPrefix,
                                query = tokQuery,
                            ),
                        )
                    _activeOverlay.value =
                        ActiveEditorOverlay.MdldCompletion(
                            compState.copy(
                                tokenPrefix = tokPrefix,
                                query = tokQuery,
                                candidates = candidates,
                                selectedIndex = 0,
                            ),
                        )
                }
            }
            return
        }

        if (!wasCollapsed) return

        // Trigger `@` EntityMention when `@` is typed at start of block or after whitespace
        // (outside `{...}`)
        if (typedText.endsWith("@")) {
            val triggerIndex = caretAfter - 1
            val blockStart = currentBlock.charRange.first
            val prefixInBlock = currentRope.text(blockStart..<triggerIndex)
            val insideUnclosedBraces =
                prefixInBlock.lastIndexOf('{') > prefixInBlock.lastIndexOf('}')
            val atStartOrSpace = triggerIndex == blockStart || prefixInBlock.last().isWhitespace()
            if (!insideUnclosedBraces && atStartOrSpace) {
                val candidates =
                    completionProvider.complete(
                        MdldCompletionContext(
                            rope = currentRope,
                            kind = MdldCompletionKind.EntityMention,
                            tokenPrefix = "",
                            query = "",
                        ),
                    )
                openOverlay(
                    ActiveEditorOverlay.MdldCompletion(
                        MdldCompletionState(
                            kind = MdldCompletionKind.EntityMention,
                            blockId = currentBlock.id,
                            triggerIndex = triggerIndex,
                            tokenPrefix = "",
                            query = "",
                            candidates = candidates,
                            selectedIndex = 0,
                        ),
                    ),
                )
                return
            }
        }

        // Trigger `{` AttributeToken completion when `{` is typed
        if (typedText == "{") {
            val candidates =
                completionProvider.complete(
                    MdldCompletionContext(
                        rope = currentRope,
                        kind = MdldCompletionKind.AttributeToken,
                        tokenPrefix = "",
                        query = "",
                    ),
                )
            openOverlay(
                ActiveEditorOverlay.MdldCompletion(
                    MdldCompletionState(
                        kind = MdldCompletionKind.AttributeToken,
                        blockId = currentBlock.id,
                        triggerIndex = caretBefore,
                        tokenPrefix = "",
                        query = "",
                        candidates = candidates,
                        selectedIndex = 0,
                    ),
                ),
            )
        }
    }

    private fun splitAttributeTokenPrefix(token: String): Pair<String, String> =
        when {
            token.startsWith("-.") -> "-." to token.substring(2)
            token.startsWith("-?") -> "-?" to token.substring(2)
            token.startsWith("-!") -> "-!" to token.substring(2)
            token.startsWith("^^") -> "^^" to token.substring(2)
            token.startsWith("=") -> "=" to token.substring(1)
            token.startsWith("+") -> "+" to token.substring(1)
            token.startsWith(".") -> "." to token.substring(1)
            token.startsWith("?") -> "?" to token.substring(1)
            token.startsWith("!") -> "!" to token.substring(1)
            token.startsWith("@") -> "@" to token.substring(1)
            token.startsWith("-") -> "-" to token.substring(1)
            else -> "" to token
        }

    public fun moveCompletionSelection(delta: Int) {
        val currentOverlay = _activeOverlay.value as? ActiveEditorOverlay.MdldCompletion ?: return
        val state = currentOverlay.state
        if (state.candidates.isEmpty()) return
        val nextIdx = (state.selectedIndex + delta).mod(state.candidates.size)
        _activeOverlay.value =
            ActiveEditorOverlay.MdldCompletion(state.copy(selectedIndex = nextIdx))
    }

    /**
     * Accept the currently selected (or passed) [MdldCompletionCandidate] in
     * [ActiveEditorOverlay.MdldCompletion].
     */
    public fun acceptSelectedCompletionCandidate(
        candidate: MdldCompletionCandidate? = null,
    ): Boolean {
        val currentOverlay =
            _activeOverlay.value as? ActiveEditorOverlay.MdldCompletion ?: return false
        val state = currentOverlay.state
        val chosen = candidate ?: state.selectedCandidate ?: return false
        dismissOverlay()

        val currentRope = document.currentRope
        val caretNow = _selection.value.focus.index.coerceIn(0, currentRope.length)

        when (state.kind) {
            MdldCompletionKind.EntityMention -> {
                val deleteStart = state.triggerIndex.coerceIn(0, caretNow)
                val carrierLabel = chosen.label.ifEmpty { chosen.iriOrCurie }
                val payload =
                    MDLDPayload(
                        iri = chosen.iriOrCurie,
                        subjectKind = SubjectDeclarationKind.SoftObject,
                    )
                performLocalEdit {
                    document.edit(coalesce = false) {
                        if (deleteStart < caretNow) {
                            delete(deleteStart..<caretNow)
                        }
                        insert(deleteStart, carrierLabel)
                        setSemanticSpan(
                            range = deleteStart..<(deleteStart + carrierLabel.length),
                            payload = payload,
                        )
                    }
                    setCollapsedCaret(
                        deleteStart + carrierLabel.length,
                        CaretBias.Right,
                        preferredX = null,
                    )
                }
                return true
            }

            MdldCompletionKind.AttributeToken -> {
                val rawInsideBraces = currentRope.text((state.triggerIndex + 1)..<caretNow)
                val lastSpaceIdx = rawInsideBraces.lastIndexOf(' ')
                val tokenReplaceStart =
                    if (lastSpaceIdx >= 0) {
                        state.triggerIndex + 1 + lastSpaceIdx + 1
                    } else {
                        state.triggerIndex + 1
                    }
                val tokenStr = "${chosen.tokenToInsert} "
                performLocalEdit {
                    document.edit(coalesce = true) {
                        if (tokenReplaceStart < caretNow) {
                            delete(tokenReplaceStart..<caretNow)
                        }
                        insert(tokenReplaceStart, tokenStr)
                    }
                    setCollapsedCaret(
                        tokenReplaceStart + tokenStr.length,
                        CaretBias.Right,
                        preferredX = null,
                    )
                }
                return true
            }
        }
    }

    // =========================================================================
    // Structural Keys (Enter, Mod+Enter, Shift+Enter, Backspace, Tab)
    // =========================================================================

    override fun insertNewline() {
        if (_mode.value != EditorMode.Edit) return
        if (_activeOverlay.value is ActiveEditorOverlay.MdldCompletion) {
            if (acceptSelectedCompletionCandidate()) return
        }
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

        if (kind is BlockKind.CodeBlock) {
            val blockEndExclusive =
                if (block.charRange.isEmpty()) block.charRange.first else block.charRange.last + 1
            val blockText = currentRope.text(block.charRange)
            if (sel.isCollapsed && targetStart == blockEndExclusive && blockText.endsWith("\n")) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        delete((targetStart - 1)..<targetStart)
                        splitBlock(
                            targetStart - 1,
                            MdldBlock(markdown = BlockAttributes.paragraph(wrappers = wrappers)),
                        )
                    }
                    setCollapsedCaret(targetStart, CaretBias.Right, preferredX = null)
                }
            } else {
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

        if (sel.isCollapsed && block.charRange.isEmpty()) {
            if (kind !is BlockKind.Paragraph) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        setMdldBlockKind(block.id, BlockKind.Paragraph)
                    }
                }
                return
            }
            if (wrappers.isNotEmpty()) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        outdentMdldBlock(block.id)
                    }
                }
                return
            }
        }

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
                    newBlockAttributes =
                        MdldBlock(
                            markdown = BlockAttributes(kind = nextKind, wrappers = nextWrappers),
                        ),
                )
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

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
                    splitBlock(
                        blockEndExclusive,
                        MdldBlock(markdown = BlockAttributes.paragraph(wrappers = wrappers)),
                    )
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
                        MdldBlock(
                            markdown =
                                BlockAttributes(kind = BlockKind.Paragraph, wrappers = wrappers),
                        ),
                )
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

    public fun insertSoftLineBreak() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()
        pendingAutoTransformCaretIndex = null
        val sel = _selection.value
        val targetStart = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = true) {
                if (!sel.isCollapsed) delete(sel.range)
                insert(targetStart, "\n")
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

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
            return
        }

        val currentRope = document.currentRope
        val focusIdx = sel.focus.index
        val block = currentRope.blockAt(focusIdx.coerceIn(0, currentRope.length))
        val offsetInBlock = focusIdx - block.charRange.first

        if (offsetInBlock == 0) {
            val attrs = block.attributes
            if (attrs.prefixDeclaration != null) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        setBlockPrefix(block.id, null)
                    }
                }
                return
            }
            if (attrs.kind !is BlockKind.Paragraph) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        setMdldBlockKind(block.id, BlockKind.Paragraph)
                    }
                }
                return
            }
            if (attrs.wrappers.isNotEmpty()) {
                performLocalEdit {
                    document.edit(coalesce = false) {
                        outdentMdldBlock(block.id)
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
    }

    public fun handleTab(isShift: Boolean): Boolean {
        if (_mode.value != EditorMode.Edit) return false
        if (_activeOverlay.value is ActiveEditorOverlay.MdldCompletion) {
            return acceptSelectedCompletionCandidate()
        }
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
                    if (isShift) outdentMdldBlock(block.id) else indentMdldBlock(block.id)
                }
            }
            return true
        }
        return false
    }

    // =========================================================================
    // Stage 2 + Stage 3 Formatting, Block, Semantic Pill, and QuadInspector Actions
    // =========================================================================

    public fun toggleStyle(style: MdSpanStyle) {
        if (_mode.value != EditorMode.Edit) return
        val sel = _selection.value
        if (sel.isCollapsed) return
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleMdldStyle(sel.range, style)
            }
        }
    }

    public fun clearFormatting() {
        if (_mode.value != EditorMode.Edit) return
        val sel = _selection.value
        if (sel.isCollapsed) return
        performLocalEdit {
            document.edit(coalesce = false) {
                clearMdldFormatting(sel.range)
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
                setMdldBlockKind(targetId, kind)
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
                toggleMdldHeading(targetId, level)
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
                toggleMdldQuoteWrapper(targetId)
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
                wrapMdldInCallout(targetId, kind, toggleIfSame)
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
                toggleMdldListItem(targetId, kind)
            }
        }
    }

    public fun toggleTaskChecked(blockId: BlockId) {
        if (_mode.value != EditorMode.Edit) return
        performLocalEdit {
            document.edit(coalesce = false) {
                toggleMdldTaskChecked(blockId)
            }
        }
    }

    /**
     * Annotate the current selection (or insert a placeholder carrier at a collapsed caret) with an
     * [MdldSpan.Semantic] pill of [role] and open the anchored `QuadInspectorPopover`.
     */
    public fun annotateSelectionWithSemanticRole(
        role: SemanticRole,
        defaultIriOrClass: String = "",
    ): SpanId? {
        if (_mode.value != EditorMode.Edit) return null
        val sel = _selection.value
        val defaultPayload =
            when (role) {
                SemanticRole.Subject ->
                    MDLDPayload(
                        iri = defaultIriOrClass.ifEmpty { "#subject" },
                        subjectKind = SubjectDeclarationKind.PersistentSubject,
                    )
                SemanticRole.Predicate ->
                    MDLDPayload(
                        predicates =
                            listOf(
                                MDLDPredicateSpec(
                                    predicate = defaultIriOrClass.ifEmpty { "schema:name" },
                                    direction = PredicateDirection.SubjectToLiteral,
                                ),
                            ),
                    )
                SemanticRole.ClassAnnotation ->
                    MDLDPayload(
                        typeSpecs =
                            setOf(MDLDClassSpec(defaultIriOrClass.ifEmpty { "schema:Thing" })),
                    )
            }

        val spanId = performLocalEdit {
            document.edit(coalesce = false) {
                val targetRange =
                    if (sel.isCollapsed) {
                        val label = "Entity"
                        val idx = sel.focus.index.coerceIn(0, length)
                        insert(idx, label)
                        idx..<(idx + label.length)
                    } else {
                        sel.range
                    }
                setSemanticSpan(targetRange, defaultPayload)
            }
        }
        openQuadInspectorForSpan(spanId)
        return spanId
    }

    /** Open the anchored `QuadInspectorPopover` for an inline semantic pill [spanId]. */
    public fun openQuadInspectorForSpan(
        spanId: SpanId,
        forceReadOnly: Boolean = _mode.value == EditorMode.View,
    ) {
        val currentRope = document.currentRope
        val span = currentRope.spanById(spanId) ?: return
        val sem = span.payload as? MdldSpan.Semantic ?: return
        val block = currentRope.blockAt(span.start.coerceIn(0, currentRope.length))
        val carrierText = currentRope.text(span.start..<span.end)
        val previewQuads =
            QuadExtractor.extractQuadsForTarget(
                rope = currentRope,
                docId = docId,
                target = QuadExtractionTarget.SpanTarget(spanId),
            )
        openOverlay(
            ActiveEditorOverlay.QuadInspector(
                MdldQuadInspectorState(
                    targetBlockId = block.id,
                    targetSpanId = spanId,
                    carrierText = carrierText,
                    payload = sem.payload,
                    previewQuads = previewQuads,
                    docId = docId,
                    readOnly = forceReadOnly || _mode.value == EditorMode.View,
                ),
            ),
        )
    }

    /** Open the anchored `QuadInspectorPopover` for a block-level LD badge on [blockId]. */
    public fun openQuadInspectorForBlock(
        blockId: BlockId,
        forceReadOnly: Boolean = _mode.value == EditorMode.View,
    ) {
        val currentRope = document.currentRope
        val block = currentRope.blockById(blockId) ?: return
        val payload =
            block.attributes.ld
                ?: MDLDPayload(
                    iri = "#section",
                    subjectKind = SubjectDeclarationKind.PersistentSubject,
                )
        val carrierText = currentRope.text(block.charRange)
        val previewQuads =
            QuadExtractor.extractQuadsForTarget(
                rope = currentRope,
                docId = docId,
                target = QuadExtractionTarget.BlockTarget(blockId),
            )
        openOverlay(
            ActiveEditorOverlay.QuadInspector(
                MdldQuadInspectorState(
                    targetBlockId = blockId,
                    targetSpanId = null,
                    carrierText = carrierText,
                    payload = payload,
                    previewQuads = previewQuads,
                    docId = docId,
                    readOnly = forceReadOnly || _mode.value == EditorMode.View,
                ),
            ),
        )
    }

    /** Apply updated [newPayload] from `QuadInspectorPopover` to the target span or block. */
    public fun applyQuadInspectorPayload(newPayload: MDLDPayload) {
        if (_mode.value != EditorMode.Edit) return
        val overlay = _activeOverlay.value as? ActiveEditorOverlay.QuadInspector ?: return
        val state = overlay.state
        dismissOverlay()
        performLocalEdit {
            document.edit(coalesce = false) {
                if (state.targetSpanId != null) {
                    updateSemanticSpan(state.targetSpanId, newPayload)
                } else {
                    setBlockLd(state.targetBlockId, newPayload)
                }
            }
        }
    }

    /**
     * Remove the semantic annotation currently inspected in `QuadInspectorPopover` while keeping
     * the underlying carrier text intact.
     */
    public fun removeQuadInspectorAnnotation() {
        if (_mode.value != EditorMode.Edit) return
        val overlay = _activeOverlay.value as? ActiveEditorOverlay.QuadInspector ?: return
        val state = overlay.state
        dismissOverlay()
        performLocalEdit {
            document.edit(coalesce = false) {
                if (state.targetSpanId != null) {
                    removeSemanticSpan(state.targetSpanId)
                } else {
                    setBlockLd(state.targetBlockId, null)
                }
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
                    (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
                }
            } else {
                currentRope.spansIn(sel.range).firstOrNull {
                    (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
                }
            }
        val linkStyle = (existingLink?.payload as? MdldSpan.Formatting)?.style as? MdSpanStyle.Link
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
                        removeSpan(state.spanId)
                    }
                }
            }
            return
        }
        performLocalEdit {
            document.edit(coalesce = false) {
                if (state.spanId != null && !state.range.isEmpty()) {
                    updateSpan(
                        state.spanId,
                        MdldSpan.Formatting(MdSpan(MdSpanStyle.Link(trimmedUrl, title.trim()))),
                    )
                } else if (state.range.isEmpty()) {
                    val label = carrierText.ifBlank { trimmedUrl }
                    val insertIdx = state.range.first.coerceIn(0, length)
                    insert(insertIdx, label)
                    setMdldLink(insertIdx..<(insertIdx + label.length), trimmedUrl, title.trim())
                } else {
                    setMdldLink(state.range, trimmedUrl, title.trim())
                }
            }
        }
    }

    // =========================================================================
    // Slash Command Menu (Stage 2 + Stage 3 items)
    // =========================================================================

    private fun updateOrTriggerSlashMenuOnType(
        typedText: String,
        wasCollapsed: Boolean,
        caretBefore: Int,
        caretAfter: Int,
        currentBlock: RichBlockRange<MdldBlock>,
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
            val filtered = EditorSlashCommandCatalog.filter(query, MdldSlashCommandCatalog.allItems)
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
                            items = MdldSlashCommandCatalog.allItems,
                            selectedIndex = 0,
                        ),
                    ),
                )
                return true
            }
        }
        return false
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
        var createdSpanId: SpanId? = null

        performLocalEdit {
            document.edit(coalesce = false) {
                if (deleteStart < caretNow) {
                    delete(deleteStart..<caretNow)
                }
                when (val action = targetItem.action) {
                    is EditorSlashAction.SetKind -> setMdldBlockKind(state.blockId, action.kind)
                    is EditorSlashAction.ToggleList ->
                        toggleMdldListItem(state.blockId, action.kind)
                    EditorSlashAction.ToggleQuote -> toggleMdldQuoteWrapper(state.blockId)
                    is EditorSlashAction.WrapCallout ->
                        wrapMdldInCallout(state.blockId, action.kind)
                    EditorSlashAction.InsertHorizontalRule -> {
                        val b = blockById(state.blockId)
                        if (b != null) {
                            setMdldBlockKind(b.id, BlockKind.HorizontalRule)
                            splitBlock(
                                deleteStart,
                                MdldBlock(
                                    markdown =
                                        BlockAttributes.paragraph(wrappers = b.attributes.wrappers),
                                ),
                            )
                        }
                    }
                    is EditorSlashAction.InsertSemanticRole -> {
                        val textToInsert = action.defaultText.ifEmpty { "Entity" }
                        insert(deleteStart, textToInsert)
                        val defaultPayload =
                            when (action.role) {
                                SemanticRole.Subject ->
                                    MDLDPayload(
                                        iri = "#subject",
                                        subjectKind = SubjectDeclarationKind.PersistentSubject,
                                    )
                                SemanticRole.Predicate ->
                                    MDLDPayload(
                                        predicates =
                                            listOf(
                                                MDLDPredicateSpec(
                                                    "schema:name",
                                                    PredicateDirection.SubjectToLiteral,
                                                ),
                                            ),
                                    )
                                SemanticRole.ClassAnnotation ->
                                    MDLDPayload(typeSpecs = setOf(MDLDClassSpec("schema:Thing")))
                            }
                        createdSpanId =
                            setSemanticSpan(
                                deleteStart..<(deleteStart + textToInsert.length),
                                defaultPayload,
                            )
                    }
                    EditorSlashAction.InsertPrefixDeclaration -> {
                        setBlockPrefix(
                            state.blockId,
                            MdldPrefixDeclaration("ex", "http://example.org/"),
                        )
                    }
                }
            }
            setCollapsedCaret(deleteStart, CaretBias.Right, preferredX = null)
        }
        if (createdSpanId != null) {
            openQuadInspectorForSpan(createdSpanId)
        }
        return true
    }

    // =========================================================================
    // Rich MD-LD Clipboard & Entity/Heading Reveal API
    // =========================================================================

    public fun copySelectionMdld(): String? {
        val sel = _selection.value
        if (sel.isCollapsed) return null
        return MDLDCodec.serialize(document.currentRope, sel.range)
    }

    public fun cutSelectionMdld(): String? {
        if (_mode.value != EditorMode.Edit) return null
        val sel = _selection.value
        if (sel.isCollapsed) return null
        val mdld = MDLDCodec.serialize(document.currentRope, sel.range)
        val targetIdx = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = false) {
                delete(sel.range)
            }
            setCollapsedCaret(targetIdx, CaretBias.Right, preferredX = null)
        }
        return mdld
    }

    public fun pasteMdld(mdldText: String): Job {
        if (_mode.value != EditorMode.Edit || mdldText.isEmpty()) {
            return CompletableDeferred(Unit)
        }
        cancelImeComposition()
        val currentSel = _selection.value
        val currentBlock =
            document.currentRope.blockAt(
                currentSel.minIndex.coerceIn(0, document.currentRope.length),
            )
        if (currentBlock.attributes.kind is BlockKind.CodeBlock) {
            pastePlainText(mdldText)
            return CompletableDeferred(Unit)
        }

        document.beginAtomicGroup()

        val firstBlockSource = extractFirstBlockMdldSource(mdldText)
        val initialBlocks = MDLDCodec.parseMdldBlocks(firstBlockSource)
        val firstBlock =
            initialBlocks.firstOrNull()
                ?: ParsedRichBlock(
                    block = MdldBlock.DEFAULT,
                    plainText = firstBlockSource,
                    inlineSpans = emptyList(),
                )
        val hasSubsequent = firstBlockSource.length < mdldText.length || initialBlocks.size > 1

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
                    insertInitialMdld(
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
                            MDLDCodec.parseMdldBlocks(mdldText)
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
                                        insertSubsequentMdld(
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

    public fun revealHeading(blockId: BlockId): Boolean {
        val block = document.currentRope.blockById(blockId) ?: return false
        if (_mode.value == EditorMode.Edit) {
            setCollapsedCaret(block.charRange.first, CaretBias.Right, preferredX = null)
        }
        revealBlock(blockId = blockId)
        return true
    }

    /**
     * Locate [iriOrFragment] in the active [MdldRichTextRope] via `rope.resolveEntity` (or heading
     * `#slug` fallback), scroll the viewport to the target block, and trigger a pulse highlight on
     * the target block or inline semantic pill `SpanId`.
     */
    public fun revealEntity(iriOrFragment: String): Boolean {
        val currentRope = document.currentRope
        val entityLoc = currentRope.resolveEntity(iriOrFragment)
        if (entityLoc != null) {
            if (_mode.value == EditorMode.Edit) {
                setCollapsedCaret(entityLoc.charRange.first, CaretBias.Right, preferredX = null)
            }
            revealBlock(blockId = entityLoc.blockId, spanId = entityLoc.spanId)
            return true
        }

        // Fallback to heading slug if `#slug` matches a TOC entry
        val cleanSlug = iriOrFragment.removePrefix("#").trim()
        val tocEntry =
            _toc.value.firstOrNull {
                it.slug.equals(cleanSlug, ignoreCase = true) ||
                    it.title.equals(cleanSlug, ignoreCase = true)
            }
        if (tocEntry != null) {
            return revealHeading(tocEntry.blockId)
        }
        return false
    }

    private companion object {
        val PREFIX_DECL_TRANSFORM_REGEX = Regex("""^\[([A-Za-z_][A-Za-z0-9_-]*)]\s+<([^>\s]+)>$""")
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
