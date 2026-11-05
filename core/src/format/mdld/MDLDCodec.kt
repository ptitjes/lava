package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldPrefixDeclaration
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextEditor
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.mdld.mdldRichText
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.markdown.MarkdownParser
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Target of an individual quad extraction preview (either a block's LD annotation or an inline semantic span).
 */
public sealed interface QuadExtractionTarget {
    public data class BlockTarget(public val blockId: BlockId) : QuadExtractionTarget
    public data class SpanTarget(public val spanId: SpanId) : QuadExtractionTarget
}

/**
 * Grammar parser and formatter for MD-LD `{...}` attribute blocks (`=IRI`, `=#fragment`, `+IRI`,
 * `.Class`, `-.Class`, `p`, `?p`, `!p`, `-p`, `-?p`, `-!p`, `^^datatype`, `@lang`, `:label`, `#comment`).
 */
public object MDLDAttributeGrammar {

    /**
     * Parse the interior of an MD-LD `{...}` attribute block (with or without outer braces).
     * Returns `null` if the string does not contain any valid MD-LD tokens.
     */
    public fun parseAttributes(rawBracesContent: String): MDLDPayload? {
        val content = rawBracesContent.trim()
            .removePrefix("{")
            .removeSuffix("}")
            .trim()
        if (content.isEmpty() || content == "/") return null

        // Legacy `{:label}` or `{#comment}` whole-brace forms
        if (content.startsWith(":") && !content.contains(" ")) {
            val lbl = content.substring(1).trim()
            return if (lbl.isNotEmpty()) MDLDPayload(label = lbl) else null
        }
        if (content.startsWith("#") && !content.startsWith("#=") && !content.contains(" ")) {
            val cmt = content.substring(1).trim()
            return if (cmt.isNotEmpty()) MDLDPayload(comment = cmt) else null
        }

        val tokens = tokenizeWhitespacePreservingQuotes(content)
        if (tokens.isEmpty()) return null

        var iri = ""
        var subjectKind: SubjectDeclarationKind? = null
        val predicates = mutableListOf<MDLDPredicateSpec>()
        val typeSpecs = LinkedHashSet<MDLDClassSpec>()
        var datatype = ""
        var lang = ""
        var label = ""
        var comment = ""
        var recognizedAny = false

        for (rawToken in tokens) {
            val token = rawToken.trim()
            if (token.isEmpty()) continue
            when {
                token.startsWith("=") && token.length > 1 -> {
                    iri = token.substring(1).trim().removeSurrounding("<", ">")
                    subjectKind = SubjectDeclarationKind.PersistentSubject
                    recognizedAny = true
                }
                token.startsWith("+") && token.length > 1 && !token.startsWith("+.") && !token.startsWith("+?") && !token.startsWith("+!") -> {
                    iri = token.substring(1).trim().removeSurrounding("<", ">")
                    if (subjectKind == null) {
                        subjectKind = SubjectDeclarationKind.SoftObject
                    }
                    recognizedAny = true
                }
                token.startsWith("-.") && token.length > 2 -> {
                    val cls = token.substring(2).trim().removeSurrounding("<", ">")
                    if (cls.isNotEmpty()) {
                        typeSpecs.add(MDLDClassSpec(cls, StatementPolarity.Retract))
                        recognizedAny = true
                    }
                }
                token.startsWith(".") && token.length > 1 -> {
                    val cls = token.substring(1).trim().removeSurrounding("<", ">")
                    if (cls.isNotEmpty()) {
                        typeSpecs.add(MDLDClassSpec(cls, StatementPolarity.Assert))
                        recognizedAny = true
                    }
                }
                token.startsWith("-?") && token.length > 2 -> {
                    val pred = token.substring(2).trim().removeSurrounding("<", ">")
                    if (pred.isNotEmpty()) {
                        predicates.add(
                            MDLDPredicateSpec(
                                predicate = pred,
                                direction = PredicateDirection.SubjectToObject,
                                polarity = StatementPolarity.Retract,
                            ),
                        )
                        recognizedAny = true
                    }
                }
                token.startsWith("?") && token.length > 1 -> {
                    val pred = token.substring(1).trim().removeSurrounding("<", ">")
                    if (pred.isNotEmpty()) {
                        predicates.add(
                            MDLDPredicateSpec(
                                predicate = pred,
                                direction = PredicateDirection.SubjectToObject,
                                polarity = StatementPolarity.Assert,
                            ),
                        )
                        recognizedAny = true
                    }
                }
                token.startsWith("-!") && token.length > 2 -> {
                    val pred = token.substring(2).trim().removeSurrounding("<", ">")
                    if (pred.isNotEmpty()) {
                        predicates.add(
                            MDLDPredicateSpec(
                                predicate = pred,
                                direction = PredicateDirection.ObjectToSubject,
                                polarity = StatementPolarity.Retract,
                            ),
                        )
                        recognizedAny = true
                    }
                }
                token.startsWith("!") && token.length > 1 -> {
                    val pred = token.substring(1).trim().removeSurrounding("<", ">")
                    if (pred.isNotEmpty()) {
                        predicates.add(
                            MDLDPredicateSpec(
                                predicate = pred,
                                direction = PredicateDirection.ObjectToSubject,
                                polarity = StatementPolarity.Assert,
                            ),
                        )
                        recognizedAny = true
                    }
                }
                token.startsWith("^^") && token.length > 2 -> {
                    datatype = token.substring(2).trim().removeSurrounding("<", ">")
                    recognizedAny = true
                }
                token.startsWith("@") && token.length > 1 -> {
                    lang = token.substring(1).trim()
                    recognizedAny = true
                }
                token.startsWith(":") && token.length > 1 -> {
                    label = token.substring(1).trim().removeSurrounding("\"")
                    recognizedAny = true
                }
                token.startsWith("#") && token.length > 1 -> {
                    comment = token.substring(1).trim().removeSurrounding("\"")
                    recognizedAny = true
                }
                token.startsWith("-") && token.length > 1 && isCurieOrPropertyToken(token.substring(1)) -> {
                    val pred = token.substring(1).trim().removeSurrounding("<", ">")
                    predicates.add(
                        MDLDPredicateSpec(
                            predicate = pred,
                            direction = PredicateDirection.SubjectToLiteral,
                            polarity = StatementPolarity.Retract,
                        ),
                    )
                    recognizedAny = true
                }
                isCurieOrPropertyToken(token) -> {
                    val pred = token.removeSurrounding("<", ">")
                    predicates.add(
                        MDLDPredicateSpec(
                            predicate = pred,
                            direction = PredicateDirection.SubjectToLiteral,
                            polarity = StatementPolarity.Assert,
                        ),
                    )
                    recognizedAny = true
                }
                else -> {
                    // Unrecognized token in braces -> if it's the only token (e.g. `{unknown}`), reject as plain text
                }
            }
        }

        if (!recognizedAny) return null
        return MDLDPayload(
            iri = iri,
            subjectKind = subjectKind,
            predicates = predicates,
            typeSpecs = typeSpecs,
            datatype = datatype,
            lang = lang,
            label = label,
            comment = comment,
        )
    }

    /**
     * Format an [MDLDPayload] into canonical `{...}` MD-LD attribute syntax.
     */
    public fun formatAttributes(payload: MDLDPayload): String {
        val parts = mutableListOf<String>()
        if (payload.iri.isNotEmpty()) {
            val prefix = when (payload.subjectKind) {
                SubjectDeclarationKind.SoftObject -> "+"
                SubjectDeclarationKind.PersistentSubject, null -> "="
            }
            parts.add("$prefix${payload.iri}")
        }
        for (pred in payload.predicates) {
            val pol = if (pred.polarity == StatementPolarity.Retract) "-" else ""
            val dir = when (pred.direction) {
                PredicateDirection.SubjectToLiteral -> ""
                PredicateDirection.SubjectToObject -> "?"
                PredicateDirection.ObjectToSubject -> "!"
            }
            parts.add("$pol$dir${pred.predicate}")
        }
        for (cls in payload.typeSpecs) {
            val pol = if (cls.polarity == StatementPolarity.Retract) "-." else "."
            parts.add("$pol${cls.classIri}")
        }
        if (payload.datatype.isNotEmpty()) {
            parts.add("^^${payload.datatype}")
        }
        if (payload.lang.isNotEmpty()) {
            parts.add("@${payload.lang}")
        }
        if (payload.label.isNotEmpty()) {
            val escaped = if (' ' in payload.label) "\"${payload.label}\"" else payload.label
            parts.add(":$escaped")
        }
        if (payload.comment.isNotEmpty()) {
            val escaped = if (' ' in payload.comment) "\"${payload.comment}\"" else payload.comment
            parts.add("#$escaped")
        }
        return if (parts.isEmpty()) "{}" else "{${parts.joinToString(" ")}}"
    }

    private fun isCurieOrPropertyToken(token: String): Boolean {
        if (token.startsWith("<") && token.endsWith(">") && token.length > 2) return true
        val colonIdx = token.indexOf(':')
        if (colonIdx > 0 && colonIdx < token.length - 1) {
            val prefix = token.substring(0, colonIdx)
            val local = token.substring(colonIdx + 1)
            return prefix.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
                local.all { !it.isWhitespace() && it != '{' && it != '}' }
        }
        if (colonIdx == -1 && token.isNotEmpty() && token.first().isLetter() &&
            token.all { it.isLetterOrDigit() || it == '_' || it == '-' }
        ) {
            return true
        }
        return token in WELL_KNOWN_BARE_PROPERTIES
    }

    private fun tokenizeWhitespacePreservingQuotes(input: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in input) {
            when {
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) {
            result.add(current.toString())
        }
        return result
    }

    private val WELL_KNOWN_BARE_PROPERTIES = setOf("label", "comment", "name", "title", "description", "value")
}

/**
 * Stage 3 MD-LD Codec layered over Stage 2's `MarkdownCodec` (`MarkdownParser` + `MarkdownSerializer`).
 *
 * Supports:
 * - `[prefix] <namespaceIri>` prefix declaration blocks
 * - Block-trailing `{...}` Linked Data annotations on headings, paragraphs, list items, and quotes
 * - Inline `[carrier] {...}` semantic pills
 * - Styled/link carriers immediately followed by `{...}` (`**carrier** {...}`, `*carrier* {...}`, `` `carrier` {...}``, `[label](url) {...}`)
 * - Legacy `{=IRI}carrier{/}` compatibility
 */
public object MDLDCodec {

    internal data class ParsedMdldInlineSpan(
        val start: Int,
        val end: Int,
        val span: MdldSpan,
    )

    internal data class ParsedMdldBlock(
        val block: MdldBlock,
        val plainText: String,
        val inlineSpans: List<ParsedMdldInlineSpan>,
    )

    public fun parse(replicaId: ReplicaId, mdldText: String): MdldRichText {
        val doc = mdldRichText(replicaId)
        val parsedBlocks = parseMdldBlocks(mdldText)
        if (parsedBlocks.isEmpty()) return doc

        doc.edit(coalesce = false) {
            for ((idx, b) in parsedBlocks.withIndex()) {
                if (idx == 0) {
                    updateBlock(BlockId.HEAD, b.block)
                } else {
                    splitBlock(length, b.block)
                }
                val blockStart = length
                if (b.plainText.isNotEmpty()) {
                    insert(blockStart, b.plainText)
                }
                for (sp in b.inlineSpans) {
                    val s = (blockStart + sp.start).coerceIn(blockStart, length)
                    val e = (blockStart + sp.end).coerceIn(s, length)
                    if (s < e) {
                        addSpan(
                            range = s..<e,
                            attributes = sp.span,
                            expand = sp.span.expandBehavior,
                        )
                    }
                }
            }
        }
        return doc
    }

    public fun parse(replicaId: String, mdldText: String): MdldRichText =
        parse(ReplicaId(replicaId), mdldText)

    public fun serialize(
        rope: MdldRichTextRope,
        range: IntRange = 0..<rope.length,
    ): String {
        val allBlocks = rope.blocks
        if (allBlocks.isEmpty()) return ""
        val projections = WrapperProjection.project(allBlocks.map { it.attributes.markdown })

        val targetBlocks = if (range.first <= 0 && range.last >= rope.length - 1) {
            allBlocks
        } else {
            allBlocks.filter { b ->
                if (b.charRange.isEmpty()) {
                    b.charRange.first in range.first..(range.last + 1)
                } else {
                    b.charRange.last >= range.first && b.charRange.first <= range.last
                }
            }
        }
        if (targetBlocks.isEmpty()) return ""

        val orderedCounters = HashMap<Pair<Int, List<WrapperId>>, Int>()
        val outputBlocks = ArrayList<String>(targetBlocks.size)

        for (block in targetBlocks) {
            val prefixDecl = block.attributes.prefixDeclaration
            if (prefixDecl != null && rope.text(block.charRange).isBlank()) {
                outputBlocks.add("[${prefixDecl.prefix}] <${prefixDecl.namespaceIri}>")
                continue
            }

            val proj = projections[block.blockIndex]
            val clipStart = if (block.charRange.isEmpty()) block.charRange.first else maxOf(block.charRange.first, range.first)
            val clipEndExclusive = if (block.charRange.isEmpty()) block.charRange.first else minOf(block.charRange.last + 1, range.last + 1)
            val blockPlainText = if (clipStart < clipEndExclusive) rope.text(clipStart..<clipEndExclusive) else ""
            val blockSpans = if (clipStart < clipEndExclusive) {
                rope.spansIn(clipStart..<clipEndExclusive)
            } else {
                emptyList()
            }

            val formattedInline = serializeMdldInlineSpans(
                plainText = blockPlainText,
                blockStartOffset = clipStart,
                spans = blockSpans,
            )

            val firstLinePrefix = StringBuilder()
            val continuationLinePrefix = StringBuilder()
            var calloutHeaderLinePrefix: String? = null

            for (step in proj.steps) {
                val depth = step.depth
                when (val w = step.wrapper) {
                    is BlockWrapper.ListItem -> {
                        if (step.opensNewContainer) {
                            val marker = when (w.kind) {
                                BlockListKind.Bullet -> "- "
                                BlockListKind.Ordered -> {
                                    val parentIds = proj.wrappers.subList(0, depth).map { it.id }
                                    val key = depth to parentIds
                                    val nextNum = (orderedCounters[key] ?: ((w.ordinal ?: 1) - 1)) + 1
                                    orderedCounters[key] = nextNum
                                    "$nextNum. "
                                }
                                BlockListKind.Task -> if (w.checked == true) "- [x] " else "- [ ] "
                            }
                            firstLinePrefix.append(marker)
                            continuationLinePrefix.append(" ".repeat(marker.length))
                        } else {
                            val indent = if (w.kind == BlockListKind.Ordered) "   " else "  "
                            firstLinePrefix.append(indent)
                            continuationLinePrefix.append(indent)
                        }
                    }
                    is BlockWrapper.Blockquote -> {
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                    is BlockWrapper.Callout -> {
                        if (step.opensNewContainer) {
                            calloutHeaderLinePrefix = "$firstLinePrefix> [!${w.kind.name.uppercase()}]"
                        }
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                }
            }

            val activeDepths = proj.steps.filter { it.wrapper is BlockWrapper.ListItem }.map { it.depth }.toSet()
            orderedCounters.keys.removeAll { (d, _) -> d !in activeDepths }

            val blockLdSuffix = block.attributes.ld?.let { " ${MDLDAttributeGrammar.formatAttributes(it)}" }.orEmpty()
            val blockLines = mutableListOf<String>()
            if (calloutHeaderLinePrefix != null) {
                blockLines.add(calloutHeaderLinePrefix)
            }

            when (val kind = block.attributes.kind) {
                is BlockKind.Heading -> {
                    val hashes = "#".repeat(kind.level)
                    val pre = if (calloutHeaderLinePrefix != null) continuationLinePrefix else firstLinePrefix
                    blockLines.add("$pre$hashes $formattedInline$blockLdSuffix")
                }
                is BlockKind.HorizontalRule -> {
                    val pre = if (calloutHeaderLinePrefix != null) continuationLinePrefix else firstLinePrefix
                    blockLines.add("${pre}---")
                }
                is BlockKind.CodeBlock -> {
                    val firstPre = if (calloutHeaderLinePrefix != null) continuationLinePrefix else firstLinePrefix
                    blockLines.add("$firstPre```${kind.language}$blockLdSuffix")
                    for (codeLine in blockPlainText.split('\n')) {
                        blockLines.add("$continuationLinePrefix$codeLine")
                    }
                    blockLines.add("$continuationLinePrefix```")
                }
                else -> {
                    val lines = formattedInline.split('\n')
                    for ((lineIdx, lineStr) in lines.withIndex()) {
                        val pre = if (lineIdx == 0 && calloutHeaderLinePrefix == null) firstLinePrefix else continuationLinePrefix
                        val suffix = if (lineIdx == lines.lastIndex) blockLdSuffix else ""
                        blockLines.add("$pre$lineStr$suffix")
                    }
                }
            }

            outputBlocks.add(blockLines.joinToString("\n"))
        }

        val sb = StringBuilder()
        for (i in outputBlocks.indices) {
            if (i > 0) {
                val prevBlock = targetBlocks[i - 1]
                val currBlock = targetBlocks[i]
                val currProj = projections[currBlock.blockIndex]
                val prevIsPrefix = prevBlock.attributes.prefixDeclaration != null
                val currIsPrefix = currBlock.attributes.prefixDeclaration != null
                val separator = when {
                    prevIsPrefix && currIsPrefix -> "\n"
                    currProj.steps.any {
                        (it.wrapper is BlockWrapper.Blockquote || it.wrapper is BlockWrapper.Callout) && it.continuesPreceding
                    } -> {
                        val q = currProj.steps.count { it.wrapper is BlockWrapper.Blockquote || it.wrapper is BlockWrapper.Callout }
                        "\n${">".repeat(q)}\n"
                    }
                    currProj.steps.any { it.wrapper is BlockWrapper.ListItem && it.continuesPreceding } -> "\n\n"
                    prevBlock.attributes.wrappers.lastOrNull() is BlockWrapper.ListItem &&
                        currBlock.attributes.wrappers.lastOrNull() is BlockWrapper.ListItem -> "\n"
                    else -> "\n\n"
                }
                sb.append(separator)
            }
            sb.append(outputBlocks[i])
        }
        return sb.toString()
    }

    internal fun parseMdldBlocks(mdldText: String): List<ParsedMdldBlock> {
        val normalized = mdldText.replace("\r\n", "\n").replace('\r', '\n')
        if (normalized.isEmpty()) return emptyList()

        // First split out leading or standalone `[prefix] <IRI>` declaration lines as dedicated blocks
        // while delegating block structure to MarkdownParser.parseBlocks on raw segments.
        val rawLines = normalized.split('\n')
        val result = mutableListOf<ParsedMdldBlock>()
        val mdBuffer = mutableListOf<String>()

        fun flushMdBuffer() {
            if (mdBuffer.isEmpty()) return
            val chunk = mdBuffer.joinToString("\n")
            mdBuffer.clear()
            if (chunk.isBlank()) return
            // Use MarkdownParser.parseBlocks by pre-protecting inline MD-LD patterns, or re-parsing inline text of each block:
            // Wait: MarkdownParser.parseBlocks already calls parseInlineSpans on headings/paragraphs.
            // If we pass raw lines to a block splitter or extract block-trailing `{...}` and inline `[carrier] {...}` before/during inline parsing:
            val rawMdBlocks = parseRawMarkdownBlocksPreservingInlineSyntax(chunk)
            for (rawBlock in rawMdBlocks) {
                if (rawBlock.kind is BlockKind.CodeBlock || rawBlock.kind is BlockKind.HorizontalRule) {
                    result.add(
                        ParsedMdldBlock(
                            block = MdldBlock(
                                markdown = BlockAttributes(kind = rawBlock.kind, wrappers = rawBlock.wrappers),
                                ldRegister = LWWRegister(rawBlock.blockLd),
                            ),
                            plainText = rawBlock.rawText,
                            inlineSpans = emptyList(),
                        ),
                    )
                } else {
                    val (strippedLineText, extractedBlockLd) = extractBlockTrailingLdIfApplicable(
                        rawText = rawBlock.rawText,
                        isHeading = rawBlock.kind is BlockKind.Heading,
                    )
                    val (strippedLeadingText, leadingBlockLd) = extractBlockLeadingLdIfApplicable(strippedLineText)
                    val effectiveBlockLd = listOfNotNull(rawBlock.blockLd, extractedBlockLd, leadingBlockLd)
                        .reduceOrNull { a, b -> a.piece(b) }
                    val (plain, spans) = parseMdldInlineSpans(strippedLeadingText)
                    result.add(
                        ParsedMdldBlock(
                            block = MdldBlock(
                                markdown = BlockAttributes(kind = rawBlock.kind, wrappers = rawBlock.wrappers),
                                ldRegister = LWWRegister(effectiveBlockLd),
                            ),
                            plainText = plain,
                            inlineSpans = spans,
                        ),
                    )
                }
            }
        }

        for (line in rawLines) {
            val prefixMatch = PREFIX_DECL_REGEX.matchEntire(line.trim())
            if (prefixMatch != null) {
                flushMdBuffer()
                val prefix = prefixMatch.groupValues[1]
                val nsIri = prefixMatch.groupValues[2]
                result.add(
                    ParsedMdldBlock(
                        block = MdldBlock(
                            markdown = BlockAttributes.DEFAULT,
                            prefixRegister = LWWRegister(MdldPrefixDeclaration(prefix, nsIri)),
                        ),
                        plainText = "",
                        inlineSpans = emptyList(),
                    ),
                )
            } else {
                mdBuffer.add(line)
            }
        }
        flushMdBuffer()
        return result
    }

    private data class RawMdBlock(
        val kind: BlockKind,
        val wrappers: List<BlockWrapper>,
        val rawText: String,
        val blockLd: MDLDPayload? = null,
    )

    /**
     * Parse block-level Markdown structure (headings, lists, quotes, callouts, code blocks, HRs, paragraphs)
     * while preserving raw inline text for [parseMdldInlineSpans].
     */
    private fun parseRawMarkdownBlocksPreservingInlineSyntax(markdown: String): List<RawMdBlock> {
        // Protect inline formatting characters by temporarily escaping or using MarkdownParser's block structure
        // Let's check: MarkdownParser.parseBlocks only calls parseInlineSpans at the end of Heading and Paragraph!
        // Even simpler: we can expose a flag `parseInlines: Boolean = true` on `MarkdownParser.parseBlocks`!
        val blocks = MarkdownParser.parseBlocks(markdown, parseInlines = false)
        return blocks.map { b ->
            if (b.kind is BlockKind.CodeBlock) {
                val (cleanLang, codeLd) = extractBlockTrailingLdIfApplicable(b.kind.language, isHeading = true)
                RawMdBlock(
                    kind = BlockKind.CodeBlock(cleanLang.trim()),
                    wrappers = b.wrappers,
                    rawText = b.plainText,
                    blockLd = codeLd,
                )
            } else {
                RawMdBlock(
                    kind = b.kind,
                    wrappers = b.wrappers,
                    rawText = b.plainText,
                )
            }
        }
    }

    /**
     * Extract a trailing `{...}` block-level annotation if it is not attached to a `[carrier] {...}`
     * or `**styled** {...}` inline carrier at the end of the line.
     */
    private fun extractBlockTrailingLdIfApplicable(
        rawText: String,
        isHeading: Boolean,
    ): Pair<String, MDLDPayload?> {
        val trimmed = rawText.trimEnd()
        if (!trimmed.endsWith("}")) return rawText to null
        val openBrace = trimmed.lastIndexOf('{')
        if (openBrace < 0) return rawText to null

        // Check what precedes `{`
        val beforeBrace = trimmed.substring(0, openBrace)
        val beforeTrimmed = beforeBrace.trimEnd()
        // If `beforeTrimmed` ends with `]`, `)`, `*`, `_`, `~`, `` ` ``, or `</u>`, then `{...}` is attached to an inline carrier
        // UNLESS `isHeading` is true and `beforeTrimmed` does NOT end with `]` / `)` / `*` / `_` / `` ` ``
        val attachedToInlineCarrier = beforeTrimmed.endsWith("]") ||
            beforeTrimmed.endsWith(")") ||
            beforeTrimmed.endsWith("*") ||
            beforeTrimmed.endsWith("_") ||
            beforeTrimmed.endsWith("~") ||
            beforeTrimmed.endsWith("`") ||
            beforeTrimmed.endsWith("</u>")

        if (attachedToInlineCarrier) {
            return rawText to null
        }

        // For non-headings (paragraphs/lists), only treat trailing `{...}` as block-level LD if it is preceded by whitespace
        // and not immediately attached to `[carrier]`
        if (!isHeading && beforeBrace.isNotEmpty() && !beforeBrace.last().isWhitespace()) {
            return rawText to null
        }

        val braceContent = trimmed.substring(openBrace + 1, trimmed.length - 1)
        val payload = MDLDAttributeGrammar.parseAttributes(braceContent) ?: return rawText to null
        return beforeTrimmed to payload
    }

    /**
     * Extract a leading `{=IRI ...}` subject/class declaration at the start of a heading or paragraph
     * when not closed by a legacy `{/}` tag (e.g. `# {=http://example.org/Concept} Heading`).
     */
    private fun extractBlockLeadingLdIfApplicable(rawText: String): Pair<String, MDLDPayload?> {
        val trimmed = rawText.trimStart()
        if (!trimmed.startsWith("{")) return rawText to null
        val closeBrace = trimmed.indexOf('}')
        if (closeBrace <= 1) return rawText to null
        val afterClose = trimmed.substring(closeBrace + 1)
        // If there is a matching `{/}`, let legacy inline `{...}carrier{/}` handle it
        if (afterClose.contains("{/}")) return rawText to null
        val braceContent = trimmed.substring(1, closeBrace)
        val payload = MDLDAttributeGrammar.parseAttributes(braceContent) ?: return rawText to null
        return afterClose.trimStart() to payload
    }

    /**
     * Parse inline Markdown + MD-LD spans:
     * - `[carrier] {...}`
     * - `[label](url "title") {...}` or `[label](url "title")`
     * - `**bold** {...}` or `**bold**`
     * - `*italic* {...}` or `*italic*`
     * - `~~strike~~ {...}` or `~~strike~~`
     * - `<u>underline</u> {...}` or `<u>underline</u>`
     * - `` `code` {...}`` or `` `code` ``
     * - Legacy `{=IRI}carrier{/}` or standalone `{=IRI}`
     */
    internal fun parseMdldInlineSpans(rawText: String): Pair<String, List<ParsedMdldInlineSpan>> {
        val sb = StringBuilder(rawText.length)
        val spans = mutableListOf<ParsedMdldInlineSpan>()

        fun consumeTrailingBraces(segment: String, fromIndex: Int): Pair<MDLDPayload, Int>? {
            var k = fromIndex
            while (k < segment.length && segment[k] == ' ') k++
            if (k < segment.length && segment[k] == '{') {
                val closeBrace = segment.indexOf('}', k + 1)
                if (closeBrace > k + 1) {
                    val braceContent = segment.substring(k + 1, closeBrace)
                    val payload = MDLDAttributeGrammar.parseAttributes(braceContent)
                    if (payload != null) {
                        return payload to (closeBrace + 1)
                    }
                }
            }
            return null
        }

        fun parseSegment(segment: String) {
            var i = 0
            while (i < segment.length) {
                // 1. Legacy `{...}carrier{/}` or standalone `{=IRI}`
                if (segment[i] == '{') {
                    val closeBrace = segment.indexOf('}', i + 1)
                    if (closeBrace > i + 1) {
                        val content = segment.substring(i + 1, closeBrace)
                        if (content == "/") {
                            i = closeBrace + 1
                            continue
                        }
                        val payload = MDLDAttributeGrammar.parseAttributes(content)
                        if (payload != null) {
                            val closeTag = segment.indexOf("{/}", closeBrace + 1)
                            val carrier = if (closeTag >= closeBrace + 1) {
                                segment.substring(closeBrace + 1, closeTag)
                            } else {
                                payload.iri.ifEmpty {
                                    payload.label.ifEmpty {
                                        payload.comment.ifEmpty {
                                            payload.classes.firstOrNull().orEmpty()
                                        }
                                    }
                                }
                            }
                            val start = sb.length
                            sb.append(carrier)
                            val end = sb.length
                            if (start < end) {
                                spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(payload)))
                            }
                            i = if (closeTag >= 0) closeTag + 3 else closeBrace + 1
                            continue
                        }
                    }
                }

                // 2. `[carrier] {...}` or `[label](url) {...}`
                if (segment[i] == '[') {
                    val closeBracket = findMatchingBracket(segment, i)
                    if (closeBracket > i) {
                        val innerRaw = segment.substring(i + 1, closeBracket)
                        // Check if followed by `(url)`
                        if (closeBracket + 1 < segment.length && segment[closeBracket + 1] == '(') {
                            val closeParen = segment.indexOf(')', closeBracket + 2)
                            if (closeParen > closeBracket + 1) {
                                val urlAndTitle = segment.substring(closeBracket + 2, closeParen).trim()
                                val (url, title) = parseLinkTarget(urlAndTitle)
                                val start = sb.length
                                parseSegment(innerRaw)
                                val end = sb.length
                                if (start < end) {
                                    spans.add(
                                        ParsedMdldInlineSpan(
                                            start,
                                            end,
                                            MdldSpan.Formatting(MdSpan(MdSpanStyle.Link(url, title))),
                                        ),
                                    )
                                }
                                val trailingLd = consumeTrailingBraces(segment, closeParen + 1)
                                if (trailingLd != null && start < end) {
                                    spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                                    i = trailingLd.second
                                } else {
                                    i = closeParen + 1
                                }
                                continue
                            }
                        }
                        // Check if followed by `{...}` -> `[carrier] {...}`
                        val trailingLd = consumeTrailingBraces(segment, closeBracket + 1)
                        if (trailingLd != null) {
                            val start = sb.length
                            parseSegment(innerRaw)
                            val end = sb.length
                            if (start < end) {
                                spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                            }
                            i = trailingLd.second
                            continue
                        }
                    }
                }

                // 3. Inline code: `code` or `code` {...}
                if (segment[i] == '`') {
                    val closeIdx = segment.indexOf('`', i + 1)
                    if (closeIdx > i + 1) {
                        val codeContent = segment.substring(i + 1, closeIdx)
                        val start = sb.length
                        sb.append(codeContent)
                        val end = sb.length
                        spans.add(
                            ParsedMdldInlineSpan(
                                start,
                                end,
                                MdldSpan.Formatting(MdSpan(MdSpanStyle.InlineCode)),
                            ),
                        )
                        val trailingLd = consumeTrailingBraces(segment, closeIdx + 1)
                        if (trailingLd != null && start < end) {
                            spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                            i = trailingLd.second
                        } else {
                            i = closeIdx + 1
                        }
                        continue
                    }
                }

                // 4. Bold: **...** or __...__ (optionally followed by `{...}`)
                if (segment.startsWith("**", i) || segment.startsWith("__", i)) {
                    val delim = segment.substring(i, i + 2)
                    val closeIdx = segment.indexOf(delim, i + 2)
                    if (closeIdx > i + 2) {
                        val inner = segment.substring(i + 2, closeIdx)
                        val start = sb.length
                        parseSegment(inner)
                        val end = sb.length
                        if (start < end) {
                            spans.add(
                                ParsedMdldInlineSpan(
                                    start,
                                    end,
                                    MdldSpan.Formatting(MdSpan(MdSpanStyle.Bold)),
                                ),
                            )
                        }
                        val trailingLd = consumeTrailingBraces(segment, closeIdx + 2)
                        if (trailingLd != null && start < end) {
                            spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                            i = trailingLd.second
                        } else {
                            i = closeIdx + 2
                        }
                        continue
                    }
                }

                // 5. Strikethrough: ~~...~~ (optionally followed by `{...}`)
                if (segment.startsWith("~~", i)) {
                    val closeIdx = segment.indexOf("~~", i + 2)
                    if (closeIdx > i + 2) {
                        val inner = segment.substring(i + 2, closeIdx)
                        val start = sb.length
                        parseSegment(inner)
                        val end = sb.length
                        if (start < end) {
                            spans.add(
                                ParsedMdldInlineSpan(
                                    start,
                                    end,
                                    MdldSpan.Formatting(MdSpan(MdSpanStyle.Strikethrough)),
                                ),
                            )
                        }
                        val trailingLd = consumeTrailingBraces(segment, closeIdx + 2)
                        if (trailingLd != null && start < end) {
                            spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                            i = trailingLd.second
                        } else {
                            i = closeIdx + 2
                        }
                        continue
                    }
                }

                // 6. Underline: <u>...</u> (optionally followed by `{...}`)
                if (segment.startsWith("<u>", i)) {
                    val closeIdx = segment.indexOf("</u>", i + 3)
                    if (closeIdx > i + 3) {
                        val inner = segment.substring(i + 3, closeIdx)
                        val start = sb.length
                        parseSegment(inner)
                        val end = sb.length
                        if (start < end) {
                            spans.add(
                                ParsedMdldInlineSpan(
                                    start,
                                    end,
                                    MdldSpan.Formatting(MdSpan(MdSpanStyle.Underline)),
                                ),
                            )
                        }
                        val trailingLd = consumeTrailingBraces(segment, closeIdx + 4)
                        if (trailingLd != null && start < end) {
                            spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                            i = trailingLd.second
                        } else {
                            i = closeIdx + 4
                        }
                        continue
                    }
                }

                // 7. Italic: *...* or _..._ (optionally followed by `{...}`)
                if ((segment[i] == '*' || segment[i] == '_') &&
                    !segment.startsWith(segment[i].toString().repeat(2), i)
                ) {
                    val ch = segment[i]
                    val closeIdx = findSingleDelimiterClose(segment, i + 1, ch)
                    if (closeIdx > i + 1) {
                        val inner = segment.substring(i + 1, closeIdx)
                        if (!inner.startsWith(" ") && !inner.endsWith(" ")) {
                            val start = sb.length
                            parseSegment(inner)
                            val end = sb.length
                            if (start < end) {
                                spans.add(
                                    ParsedMdldInlineSpan(
                                        start,
                                        end,
                                        MdldSpan.Formatting(MdSpan(MdSpanStyle.Italic)),
                                    ),
                                )
                            }
                            val trailingLd = consumeTrailingBraces(segment, closeIdx + 1)
                            if (trailingLd != null && start < end) {
                                spans.add(ParsedMdldInlineSpan(start, end, MdldSpan.Semantic(trailingLd.first)))
                                i = trailingLd.second
                            } else {
                                i = closeIdx + 1
                            }
                            continue
                        }
                    }
                }

                sb.append(segment[i])
                i++
            }
        }

        parseSegment(rawText)
        return sb.toString() to spans
    }

    internal fun serializeMdldInlineSpans(
        plainText: String,
        blockStartOffset: Int,
        spans: List<RichSpanRange<MdldSpan>>,
    ): String {
        if (plainText.isEmpty() || spans.isEmpty()) return plainText

        data class LocalFmt(val start: Int, val end: Int, val style: MdSpanStyle, val priority: Int)
        data class LocalSem(val start: Int, val end: Int, val payload: MDLDPayload)

        fun stylePriority(style: MdSpanStyle): Int = when (style) {
            is MdSpanStyle.Link -> 1
            MdSpanStyle.Bold -> 2
            MdSpanStyle.Italic -> 3
            MdSpanStyle.Strikethrough -> 4
            MdSpanStyle.Underline -> 5
            MdSpanStyle.InlineCode -> 6
        }

        val fmtSpans = mutableListOf<LocalFmt>()
        val semSpans = mutableListOf<LocalSem>()

        for (s in spans) {
            val st = (s.start - blockStartOffset).coerceIn(0, plainText.length)
            val en = (s.end - blockStartOffset).coerceIn(st, plainText.length)
            if (st >= en) continue
            when (val p = s.payload) {
                is MdldSpan.Formatting -> fmtSpans.add(LocalFmt(st, en, p.style, stylePriority(p.style)))
                is MdldSpan.Semantic -> semSpans.add(LocalSem(st, en, p.payload))
            }
        }

        // Partition semantic spans: those sharing exact (start, end) with a formatting span vs standalone `[carrier] {...}`
        val fmtRanges = fmtSpans.map { it.start to it.end }.toSet()
        val standaloneSem = semSpans.filter { (it.start to it.end) !in fmtRanges }
        val attachedSemByEnd = semSpans.filter { (it.start to it.end) in fmtRanges }.groupBy { it.end }

        val fmtStartsAt = fmtSpans.groupBy { it.start }
            .mapValues { (_, list) -> list.sortedWith(compareByDescending<LocalFmt> { it.end - it.start }.thenBy { it.priority }) }
        val fmtEndsAt = fmtSpans.groupBy { it.end }
            .mapValues { (_, list) -> list.sortedWith(compareBy<LocalFmt> { it.end - it.start }.thenByDescending { it.priority }) }

        val semStartsAt = standaloneSem.groupBy { it.start }
        val semEndsAt = standaloneSem.groupBy { it.end }

        fun openFmt(style: MdSpanStyle): String = when (style) {
            MdSpanStyle.Bold -> "**"
            MdSpanStyle.Italic -> "*"
            MdSpanStyle.Strikethrough -> "~~"
            MdSpanStyle.Underline -> "<u>"
            MdSpanStyle.InlineCode -> "`"
            is MdSpanStyle.Link -> "["
        }

        fun closeFmt(style: MdSpanStyle): String = when (style) {
            MdSpanStyle.Bold -> "**"
            MdSpanStyle.Italic -> "*"
            MdSpanStyle.Strikethrough -> "~~"
            MdSpanStyle.Underline -> "</u>"
            MdSpanStyle.InlineCode -> "`"
            is MdSpanStyle.Link -> if (style.title.isNotEmpty()) {
                "](${style.url} \"${style.title}\")"
            } else {
                "](${style.url})"
            }
        }

        val sb = StringBuilder(plainText.length + spans.size * 8)
        for (i in 0..plainText.length) {
            // Close standalone semantic spans `[carrier] {...}`
            semEndsAt[i]?.forEach { sem ->
                sb.append("] ${MDLDAttributeGrammar.formatAttributes(sem.payload)}")
            }
            // Close formatting spans, then append any attached semantic `{...}`
            val endingFmts = fmtEndsAt[i]
            if (endingFmts != null) {
                for (fmt in endingFmts) {
                    sb.append(closeFmt(fmt.style))
                }
                attachedSemByEnd[i]?.forEach { sem ->
                    sb.append(" ${MDLDAttributeGrammar.formatAttributes(sem.payload)}")
                }
            }
            // Open standalone semantic spans `[`
            semStartsAt[i]?.forEach { _ ->
                sb.append("[")
            }
            // Open formatting spans
            fmtStartsAt[i]?.forEach { fmt ->
                sb.append(openFmt(fmt.style))
            }
            if (i < plainText.length) {
                sb.append(plainText[i])
            }
        }
        return sb.toString()
    }

    private fun findMatchingBracket(text: String, openIdx: Int): Int {
        var depth = 0
        for (i in openIdx until text.length) {
            when (text[i]) {
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun findSingleDelimiterClose(text: String, startIdx: Int, delim: Char): Int {
        var i = startIdx
        while (i < text.length) {
            if (text[i] == '\n') return -1
            if (text[i] == delim) {
                val nextIsSame = i + 1 < text.length && text[i + 1] == delim
                val prevIsSame = i > startIdx && text[i - 1] == delim
                if (!nextIsSame && !prevIsSame) return i
            }
            i++
        }
        return -1
    }

    private fun parseLinkTarget(raw: String): Pair<String, String> {
        val quoteStart = raw.indexOf('"')
        return if (quoteStart > 0 && raw.endsWith('"') && raw.lastIndexOf('"') > quoteStart) {
            val url = raw.substring(0, quoteStart).trim()
            val title = raw.substring(quoteStart + 1, raw.length - 1)
            url to title
        } else {
            raw to ""
        }
    }

    private val PREFIX_DECL_REGEX = Regex("""^\[([A-Za-z_][A-Za-z0-9_-]*)]\s+<([^>]+)>\s*$""")
}

/**
 * Insert structured MD-LD content at [index] in this [MdldRichTextEditor].
 */
public fun MdldRichTextEditor.insertMdld(index: Int, mdldText: String) {
    val parsedBlocks = MDLDCodec.parseMdldBlocks(mdldText)
    if (parsedBlocks.isEmpty()) return

    var cursor = index.coerceIn(0, length)
    val startBlock = blockAt(cursor)
    val startBlockWasEmptyParagraph = startBlock.charRange.isEmpty() &&
        startBlock.attributes.kind == BlockKind.Paragraph &&
        startBlock.attributes.wrappers.isEmpty() &&
        startBlock.attributes.ld == null &&
        startBlock.attributes.prefixDeclaration == null

    for ((idx, pBlock) in parsedBlocks.withIndex()) {
        if (idx == 0) {
            if (startBlockWasEmptyParagraph || (parsedBlocks.size > 1 && cursor == startBlock.charRange.first)) {
                updateBlock(startBlock.id, pBlock.block)
            } else if (pBlock.block.ld != null || pBlock.block.prefixDeclaration != null) {
                var updatedAttrs = startBlock.attributes
                val newLd = pBlock.block.ld
                if (newLd != null) {
                    val currentLd = updatedAttrs.ld
                    val mergedLd = if (currentLd == null) newLd else currentLd.piece(newLd)
                    updatedAttrs = updatedAttrs.withLd(mergedLd)
                }
                val newPrefix = pBlock.block.prefixDeclaration
                if (newPrefix != null) {
                    updatedAttrs = updatedAttrs.withPrefix(newPrefix)
                }
                updateBlock(startBlock.id, updatedAttrs)
            }
        } else {
            splitBlock(cursor, pBlock.block)
            cursor += 1
        }
        val blockInsertStart = cursor
        if (pBlock.plainText.isNotEmpty()) {
            insert(blockInsertStart, pBlock.plainText)
            cursor += pBlock.plainText.length
        }
        for (sp in pBlock.inlineSpans) {
            val s = (blockInsertStart + sp.start).coerceIn(blockInsertStart, cursor)
            val e = (blockInsertStart + sp.end).coerceIn(s, cursor)
            if (s < e) {
                addSpan(
                    range = s..<e,
                    attributes = sp.span,
                    expand = sp.span.expandBehavior,
                )
            }
        }
    }
}

/**
 * Document-order RDF Quad Extractor operating directly on [MdldRichTextRope].
 *
 * Resolves `[prefix] <namespaceIri>` CURIE declarations, tracks scoped `PersistentSubject`
 * context (`=IRI` and `=#fragment`), distinguishes `SoftObject` (`+IRI`) carriers, emits
 * directional `SubjectToLiteral`, `SubjectToObject`, and `ObjectToSubject` quads, applies
 * `StatementPolarity.Retract` (`-`) removals, and skips empty carriers.
 */
public object QuadExtractor {

    public const val RDF_TYPE: String = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
    public const val RDFS_LABEL: String = "http://www.w3.org/2000/01/rdf-schema#label"
    public const val RDFS_COMMENT: String = "http://www.w3.org/2000/01/rdf-schema#comment"

    public val BUILT_IN_PREFIXES: Map<String, String> = mapOf(
        "rdf" to "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
        "rdfs" to "http://www.w3.org/2000/01/rdf-schema#",
        "xsd" to "http://www.w3.org/2001/XMLSchema#",
        "schema" to "http://schema.org/",
        "skos" to "http://www.w3.org/2004/02/skos/core#",
        "foaf" to "http://xmlns.com/foaf/0.1/",
        "dcterms" to "http://purl.org/dc/terms/",
        "prov" to "http://www.w3.org/ns/prov#",
    )

    public fun collectActivePrefixes(rope: MdldRichTextRope): Map<String, String> {
        val prefixes = LinkedHashMap<String, String>(BUILT_IN_PREFIXES)
        for (block in rope.blocks) {
            val decl = block.attributes.prefixDeclaration
            if (decl != null && decl.prefix.isNotEmpty() && decl.namespaceIri.isNotEmpty()) {
                prefixes[decl.prefix] = decl.namespaceIri
            }
        }
        return prefixes
    }

    public fun expandCurieOrIri(
        token: String,
        prefixes: Map<String, String>,
        currentSubjectBase: String,
    ): String {
        val trimmed = token.trim().removeSurrounding("<", ">")
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("#")) {
            return "$currentSubjectBase$trimmed"
        }
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx > 0) {
            val prefix = trimmed.substring(0, colonIdx)
            val local = trimmed.substring(colonIdx + 1)
            // Don't expand full schemes like http:// or https:// or lava: or tag: unless prefix is in prefixes map
            val ns = prefixes[prefix]
            if (ns != null) {
                return "$ns$local"
            }
        }
        return trimmed
    }

    /**
     * Extract all RDF [Quad]s from [rope] in document order.
     */
    public fun extractQuads(rope: MdldRichTextRope, docId: String): List<Quad> {
        val prefixes = collectActivePrefixes(rope)
        var currentSubject = "lava:doc:$docId"
        var currentSubjectBase = currentSubject

        val asserted = LinkedHashSet<Quad>()
        val retracted = LinkedHashSet<Quad>()

        fun processPayload(
            payload: MDLDPayload,
            carrierText: String,
            linkTargetUrl: String?,
            isBlockLevel: Boolean,
        ) {
            if (carrierText.isEmpty() && !isBlockLevel) return

            // 1. Update or determine statement subject / soft object
            val declaredIri = if (payload.iri.isNotEmpty()) {
                expandCurieOrIri(payload.iri, prefixes, currentSubjectBase)
            } else {
                ""
            }

            val isSoftObject = payload.subjectKind == SubjectDeclarationKind.SoftObject
            if (declaredIri.isNotEmpty() && !isSoftObject) {
                currentSubject = declaredIri
                currentSubjectBase = currentSubject.substringBefore('#')
            }

            // Entity for `.Class`, `label`, `comment`:
            // If SoftObject (`+IRI`), classes attach to the soft object resource without changing currentSubject;
            // otherwise they attach to `currentSubject`.
            val typeTargetSubject = if (isSoftObject && declaredIri.isNotEmpty()) declaredIri else currentSubject
            val objectResourceIri = when {
                isSoftObject && declaredIri.isNotEmpty() -> declaredIri
                !linkTargetUrl.isNullOrEmpty() -> expandCurieOrIri(linkTargetUrl, prefixes, currentSubjectBase)
                declaredIri.isNotEmpty() -> declaredIri
                else -> carrierText
            }

            // 2. Emit rdf:type quads for typeSpecs
            for (typeSpec in payload.typeSpecs) {
                val expandedClass = expandCurieOrIri(typeSpec.classIri, prefixes, currentSubjectBase)
                if (expandedClass.isEmpty()) continue
                val quad = Quad(
                    subject = typeTargetSubject,
                    predicate = RDF_TYPE,
                    obj = expandedClass,
                    graph = docId,
                )
                if (typeSpec.polarity == StatementPolarity.Retract) {
                    retracted.add(quad)
                    asserted.remove(quad)
                } else if (quad !in retracted) {
                    asserted.add(quad)
                }
            }

            // 3. Emit predicate quads
            for (predSpec in payload.predicates) {
                val expandedPred = expandCurieOrIri(predSpec.predicate, prefixes, currentSubjectBase)
                if (expandedPred.isEmpty()) continue
                val quad = when (predSpec.direction) {
                    PredicateDirection.SubjectToLiteral -> {
                        val litObj = predSpec.explicitObject.ifEmpty { carrierText }
                        if (litObj.isEmpty()) continue
                        Quad(
                            subject = currentSubject,
                            predicate = expandedPred,
                            obj = litObj,
                            graph = docId,
                        )
                    }
                    PredicateDirection.SubjectToObject -> {
                        val targetObj = if (predSpec.explicitObject.isNotEmpty()) {
                            expandCurieOrIri(predSpec.explicitObject, prefixes, currentSubjectBase)
                        } else {
                            objectResourceIri
                        }
                        if (targetObj.isEmpty()) continue
                        Quad(
                            subject = currentSubject,
                            predicate = expandedPred,
                            obj = targetObj,
                            graph = docId,
                        )
                    }
                    PredicateDirection.ObjectToSubject -> {
                        val sourceObj = if (predSpec.explicitObject.isNotEmpty()) {
                            expandCurieOrIri(predSpec.explicitObject, prefixes, currentSubjectBase)
                        } else {
                            objectResourceIri
                        }
                        if (sourceObj.isEmpty()) continue
                        Quad(
                            subject = sourceObj,
                            predicate = expandedPred,
                            obj = currentSubject,
                            graph = docId,
                        )
                    }
                }
                if (predSpec.polarity == StatementPolarity.Retract) {
                    retracted.add(quad)
                    asserted.remove(quad)
                } else if (quad !in retracted) {
                    asserted.add(quad)
                }
            }

            // 4. Emit label & comment quads if present
            if (payload.label.isNotEmpty()) {
                val q = Quad(
                    subject = typeTargetSubject,
                    predicate = RDFS_LABEL,
                    obj = payload.label,
                    graph = docId,
                )
                if (q !in retracted) asserted.add(q)
            } else if (!isSoftObject && declaredIri.isNotEmpty() && carrierText.isNotEmpty() && payload.predicates.isEmpty()) {
                // Default rdfs:label from carrier text when a subject declaration has non-empty carrier text and no explicit predicates
                val q = Quad(
                    subject = typeTargetSubject,
                    predicate = RDFS_LABEL,
                    obj = carrierText,
                    graph = docId,
                )
                if (q !in retracted) asserted.add(q)
            }
            if (payload.comment.isNotEmpty()) {
                val q = Quad(
                    subject = typeTargetSubject,
                    predicate = RDFS_COMMENT,
                    obj = payload.comment,
                    graph = docId,
                )
                if (q !in retracted) asserted.add(q)
            }
        }

        for (block in rope.blocks) {
            val blockLd = block.attributes.ld
            if (blockLd != null) {
                val blockCarrier = rope.text(block.charRange).trim()
                processPayload(blockLd, blockCarrier, linkTargetUrl = null, isBlockLevel = true)
            }

            if (!block.charRange.isEmpty()) {
                val blockSpans = rope.spansIn(block.charRange)
                val semanticSpans = blockSpans
                    .filter { it.payload is MdldSpan.Semantic && it.start in block.charRange }
                    .sortedWith(compareBy<RichSpanRange<MdldSpan>> { it.start }.thenBy { it.end })

                for (semSpan in semanticSpans) {
                    val semPayload = (semSpan.payload as MdldSpan.Semantic).payload
                    val carrierText = rope.text(semSpan.start..<semSpan.end).trim()
                    if (carrierText.isEmpty()) continue
                    val matchingLink = blockSpans.firstOrNull {
                        it.start == semSpan.start &&
                            it.end == semSpan.end &&
                            (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
                    }
                    val linkUrl = ((matchingLink?.payload as? MdldSpan.Formatting)?.style as? MdSpanStyle.Link)?.url
                    processPayload(semPayload, carrierText, linkUrl, isBlockLevel = false)
                }
            }
        }

        return (asserted - retracted).toList()
    }

    /**
     * Preview the RDF [Quad]s emitted specifically by [target] (used by `QuadInspectorPopover`).
     */
    public fun extractQuadsForTarget(
        rope: MdldRichTextRope,
        docId: String,
        target: QuadExtractionTarget,
    ): List<Quad> {
        val prefixes = collectActivePrefixes(rope)
        var currentSubject = "lava:doc:$docId"
        var currentSubjectBase = currentSubject

        for (block in rope.blocks) {
            val blockLd = block.attributes.ld
            if (blockLd != null) {
                val blockCarrier = rope.text(block.charRange).trim()
                if (blockCarrier.isNotEmpty() && blockLd.iri.isNotEmpty() && blockLd.subjectKind != SubjectDeclarationKind.SoftObject) {
                    currentSubject = expandCurieOrIri(blockLd.iri, prefixes, currentSubjectBase)
                    currentSubjectBase = currentSubject.substringBefore('#')
                }
                if (target is QuadExtractionTarget.BlockTarget && target.blockId == block.id) {
                    return computeSingleTargetQuads(blockLd, blockCarrier, null, prefixes, currentSubject, currentSubjectBase, docId)
                }
            }

            if (!block.charRange.isEmpty()) {
                val blockSpans = rope.spansIn(block.charRange)
                val semanticSpans = blockSpans
                    .filter { it.payload is MdldSpan.Semantic && it.start in block.charRange }
                    .sortedWith(compareBy<RichSpanRange<MdldSpan>> { it.start }.thenBy { it.end })
                for (semSpan in semanticSpans) {
                    val semPayload = (semSpan.payload as MdldSpan.Semantic).payload
                    val carrierText = rope.text(semSpan.start..<semSpan.end).trim()
                    if (carrierText.isNotEmpty() && semPayload.iri.isNotEmpty() && semPayload.subjectKind != SubjectDeclarationKind.SoftObject) {
                        currentSubject = expandCurieOrIri(semPayload.iri, prefixes, currentSubjectBase)
                        currentSubjectBase = currentSubject.substringBefore('#')
                    }
                    if (target is QuadExtractionTarget.SpanTarget && target.spanId == semSpan.spanId) {
                        val matchingLink = blockSpans.firstOrNull {
                            it.start == semSpan.start &&
                                it.end == semSpan.end &&
                                (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
                        }
                        val linkUrl = ((matchingLink?.payload as? MdldSpan.Formatting)?.style as? MdSpanStyle.Link)?.url
                        return computeSingleTargetQuads(semPayload, carrierText, linkUrl, prefixes, currentSubject, currentSubjectBase, docId)
                    }
                }
            }
        }
        return emptyList()
    }

    private fun computeSingleTargetQuads(
        payload: MDLDPayload,
        carrierText: String,
        linkTargetUrl: String?,
        prefixes: Map<String, String>,
        activeSubject: String,
        activeSubjectBase: String,
        docId: String,
    ): List<Quad> {
        if (carrierText.isEmpty()) return emptyList()
        val declaredIri = if (payload.iri.isNotEmpty()) {
            expandCurieOrIri(payload.iri, prefixes, activeSubjectBase)
        } else {
            ""
        }
        val isSoftObject = payload.subjectKind == SubjectDeclarationKind.SoftObject
        val effectiveSubject = if (declaredIri.isNotEmpty() && !isSoftObject) declaredIri else activeSubject
        val typeTargetSubject = if (isSoftObject && declaredIri.isNotEmpty()) declaredIri else effectiveSubject
        val objectResourceIri = when {
            isSoftObject && declaredIri.isNotEmpty() -> declaredIri
            !linkTargetUrl.isNullOrEmpty() -> expandCurieOrIri(linkTargetUrl, prefixes, activeSubjectBase)
            declaredIri.isNotEmpty() -> declaredIri
            else -> carrierText
        }

        val quads = mutableListOf<Quad>()
        for (typeSpec in payload.typeSpecs) {
            if (typeSpec.polarity == StatementPolarity.Assert) {
                val cls = expandCurieOrIri(typeSpec.classIri, prefixes, activeSubjectBase)
                if (cls.isNotEmpty()) {
                    quads.add(Quad(typeTargetSubject, RDF_TYPE, cls, docId))
                }
            }
        }
        for (predSpec in payload.predicates) {
            if (predSpec.polarity == StatementPolarity.Assert) {
                val pred = expandCurieOrIri(predSpec.predicate, prefixes, activeSubjectBase)
                if (pred.isEmpty()) continue
                when (predSpec.direction) {
                    PredicateDirection.SubjectToLiteral ->
                        quads.add(Quad(effectiveSubject, pred, predSpec.explicitObject.ifEmpty { carrierText }, docId))
                    PredicateDirection.SubjectToObject ->
                        quads.add(
                            Quad(
                                effectiveSubject,
                                pred,
                                if (predSpec.explicitObject.isNotEmpty()) expandCurieOrIri(predSpec.explicitObject, prefixes, activeSubjectBase) else objectResourceIri,
                                docId,
                            ),
                        )
                    PredicateDirection.ObjectToSubject ->
                        quads.add(
                            Quad(
                                if (predSpec.explicitObject.isNotEmpty()) expandCurieOrIri(predSpec.explicitObject, prefixes, activeSubjectBase) else objectResourceIri,
                                pred,
                                effectiveSubject,
                                docId,
                            ),
                        )
                }
            }
        }
        if (payload.label.isNotEmpty()) {
            quads.add(Quad(typeTargetSubject, RDFS_LABEL, payload.label, docId))
        }
        if (payload.comment.isNotEmpty()) {
            quads.add(Quad(typeTargetSubject, RDFS_COMMENT, payload.comment, docId))
        }
        return quads
    }
}
