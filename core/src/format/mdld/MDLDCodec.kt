package io.github.ptitjes.lava.core.format.mdld

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockKind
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
import io.github.ptitjes.lava.core.format.markdown.LavaGfmFlavourDescriptor
import io.github.ptitjes.lava.core.format.markdown.LavaGfmMarkerProcessor
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.markdown.MarkdownSerializer
import io.github.ptitjes.lava.core.format.markdown.ParsedRichBlock
import io.github.ptitjes.lava.core.format.markdown.ParsedRichSpan
import io.github.ptitjes.lava.core.format.markdown.UnderlineTagParser
import io.github.ptitjes.lava.core.format.markdown.applyParsedRichBlocksAtStart
import io.github.ptitjes.lava.core.format.markdown.closeDelimiter
import io.github.ptitjes.lava.core.format.markdown.extractFirstBlockMarkdownSource
import io.github.ptitjes.lava.core.format.markdown.insertInitialParsedRichBlock
import io.github.ptitjes.lava.core.format.markdown.insertParsedRichBlocks
import io.github.ptitjes.lava.core.format.markdown.insertSubsequentParsedRichBlocks
import io.github.ptitjes.lava.core.format.markdown.openDelimiter
import io.github.ptitjes.lava.core.format.markdown.priority
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementType
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMConstraints
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.flavours.gfm.StrikeThroughDelimiterParser
import org.intellij.markdown.flavours.gfm.lexer._GFMLexer
import org.intellij.markdown.lexer.GeneratedLexer
import org.intellij.markdown.lexer.MarkdownLexer
import org.intellij.markdown.parser.LookaheadText
import org.intellij.markdown.parser.MarkerProcessor
import org.intellij.markdown.parser.MarkerProcessorFactory
import org.intellij.markdown.parser.ProductionHolder
import org.intellij.markdown.parser.constraints.CommonMarkdownConstraints
import org.intellij.markdown.parser.constraints.MarkdownConstraints
import org.intellij.markdown.parser.markerblocks.MarkerBlock
import org.intellij.markdown.parser.markerblocks.MarkerBlockImpl
import org.intellij.markdown.parser.markerblocks.MarkerBlockProvider
import org.intellij.markdown.parser.sequentialparsers.EmphasisLikeParser
import org.intellij.markdown.parser.sequentialparsers.RangesListBuilder
import org.intellij.markdown.parser.sequentialparsers.SequentialParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParserManager
import org.intellij.markdown.parser.sequentialparsers.TokensCache
import org.intellij.markdown.parser.sequentialparsers.impl.AutolinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.BacktickParser
import org.intellij.markdown.parser.sequentialparsers.impl.EmphStrongDelimiterParser
import org.intellij.markdown.parser.sequentialparsers.impl.ImageParser
import org.intellij.markdown.parser.sequentialparsers.impl.InlineLinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.LinkParserUtil
import us.tractat.kuilt.crdt.ReplicaId

/** Custom `org.jetbrains:markdown` token and element types for Lava's Stage 3 MD-LD flavour. */
internal object MdldTokenTypes {
    val LBRACE: IElementType = MarkdownElementType("{", true)
    val RBRACE: IElementType = MarkdownElementType("}", true)
}

internal object MdldElementTypes {
    val PREFIX_DECLARATION: IElementType = MarkdownElementType("PREFIX_DECLARATION")
    val LD_ATTRIBUTES: IElementType = MarkdownElementType("LD_ATTRIBUTES")
    val LEGACY_CLOSE: IElementType = MarkdownElementType("LEGACY_CLOSE")
    val BRACKET_CARRIER: IElementType = MarkdownElementType("BRACKET_CARRIER")
}

/** Single-line marker block for MD-LD `[prefix] <namespaceIri>` prefix declarations. */
internal class MdldPrefixMarkerBlock(
    myConstraints: MarkdownConstraints,
    marker: ProductionHolder.Marker,
) : MarkerBlockImpl(myConstraints, marker) {
    override fun allowsSubBlocks(): Boolean = false

    override fun isInterestingOffset(pos: LookaheadText.Position): Boolean =
        pos.offsetInCurrentLine == -1

    override fun getDefaultAction(): MarkerBlock.ClosingAction = MarkerBlock.ClosingAction.DONE

    override fun doProcessToken(
        pos: LookaheadText.Position,
        currentConstraints: MarkdownConstraints,
    ): MarkerBlock.ProcessingResult {
        if (pos.offsetInCurrentLine != -1) {
            return MarkerBlock.ProcessingResult.CANCEL
        }
        return MarkerBlock.ProcessingResult.DEFAULT
    }

    override fun calcNextInterestingOffset(pos: LookaheadText.Position): Int =
        pos.nextLineOrEofOffset

    override fun getDefaultNodeType(): IElementType = MdldElementTypes.PREFIX_DECLARATION
}

/**
 * Block provider recognizing `[prefix] <namespaceIri>` lines ahead of paragraph and link reference
 * providers.
 */
internal class MdldPrefixMarkerBlockProvider : MarkerBlockProvider<MarkerProcessor.StateInfo> {
    override fun createMarkerBlocks(
        pos: LookaheadText.Position,
        productionHolder: ProductionHolder,
        stateInfo: MarkerProcessor.StateInfo,
    ): List<MarkerBlock> {
        if (matches(pos, stateInfo.currentConstraints)) {
            return listOf(
                MdldPrefixMarkerBlock(stateInfo.currentConstraints, productionHolder.mark()),
            )
        }
        return emptyList()
    }

    override fun interruptsParagraph(
        pos: LookaheadText.Position,
        constraints: MarkdownConstraints,
    ): Boolean = matches(pos, constraints)

    private fun matches(pos: LookaheadText.Position, constraints: MarkdownConstraints): Boolean {
        if (!MarkerBlockProvider.isStartOfLineWithConstraints(pos, constraints)) return false
        return MDLDCodec.PREFIX_DECL_REGEX.matches(pos.currentLineFromPosition.trim())
    }
}

/**
 * Decorator around [_GFMLexer] splitting `{` and `}` into [MdldTokenTypes.LBRACE] and
 * [MdldTokenTypes.RBRACE] outside backtick tokens so MD-LD `{...}` blocks align on exact token
 * boundaries in [TokensCache].
 */
internal class MdldGeneratedLexer(
    private val delegate: GeneratedLexer = _GFMLexer(),
) : GeneratedLexer {
    private var buffer: CharSequence = ""
    private var currentBaseType: IElementType? = null
    private var currentBaseEnd: Int = 0

    override var tokenStart: Int = 0
        private set

    override var tokenEnd: Int = 0
        private set

    override val state: Int
        get() = delegate.state

    override fun reset(buffer: CharSequence, start: Int, end: Int, initialState: Int) {
        this.buffer = buffer
        currentBaseType = null
        currentBaseEnd = start
        tokenStart = start
        tokenEnd = start
        delegate.reset(buffer, start, end, initialState)
    }

    override fun advance(): IElementType? {
        if (tokenEnd >= currentBaseEnd) {
            val nextType = delegate.advance()
            if (nextType == null) {
                currentBaseType = null
                tokenStart = tokenEnd
                return null
            }
            currentBaseType = nextType
            tokenStart = delegate.tokenStart
            currentBaseEnd = delegate.tokenEnd
            if (
                nextType == MarkdownTokenTypes.BACKTICK ||
                    nextType == MarkdownTokenTypes.ESCAPED_BACKTICKS ||
                    tokenStart >= currentBaseEnd
            ) {
                tokenEnd = currentBaseEnd
                return nextType
            }
        } else {
            tokenStart = tokenEnd
        }

        val ch = buffer[tokenStart]
        if (ch == '{') {
            tokenEnd = tokenStart + 1
            return MdldTokenTypes.LBRACE
        }
        if (ch == '}') {
            tokenEnd = tokenStart + 1
            return MdldTokenTypes.RBRACE
        }
        var k = tokenStart + 1
        while (k < currentBaseEnd && buffer[k] != '{' && buffer[k] != '}') {
            k++
        }
        tokenEnd = k
        return currentBaseType
    }
}

/**
 * Sequential parser recognizing MD-LD `{...}` attribute blocks ([MdldElementTypes.LD_ATTRIBUTES])
 * and legacy `{/}` close markers ([MdldElementTypes.LEGACY_CLOSE]).
 */
internal class MdldAttributesSequentialParser : SequentialParser {
    override fun parse(
        tokens: TokensCache,
        rangesToGlue: List<IntRange>,
    ): SequentialParser.ParsingResult {
        val result = SequentialParser.ParsingResultBuilder()
        val delegateIndices = RangesListBuilder()
        var iterator: TokensCache.Iterator = tokens.RangesListIterator(rangesToGlue)

        while (iterator.type != null) {
            if (iterator.type == MdldTokenTypes.LBRACE) {
                var probe = iterator.advance()
                while (
                    probe.type != null &&
                        probe.type != MarkdownTokenTypes.EOL &&
                        probe.type != MdldTokenTypes.LBRACE &&
                        probe.type != MdldTokenTypes.RBRACE
                ) {
                    probe = probe.advance()
                }
                if (probe.type == MdldTokenTypes.RBRACE) {
                    val braceContent =
                        tokens.originalText.subSequence(iterator.end, probe.start).toString()
                    if (braceContent.trim() == "/") {
                        result.withNode(
                            SequentialParser.Node(
                                iterator.index..probe.index + 1,
                                MdldElementTypes.LEGACY_CLOSE,
                            ),
                        )
                        iterator = probe.advance()
                        continue
                    }
                    if (MDLDAttributeGrammar.parseAttributes(braceContent) != null) {
                        result.withNode(
                            SequentialParser.Node(
                                iterator.index..probe.index + 1,
                                MdldElementTypes.LD_ATTRIBUTES,
                            ),
                        )
                        iterator = probe.advance()
                        continue
                    }
                }
            }
            delegateIndices.put(iterator.index)
            iterator = iterator.advance()
        }

        return result.withFurtherProcessing(delegateIndices.get())
    }
}

/**
 * Sequential parser recognizing `[carrier]` brackets that are immediately followed by a valid
 * `{...}` MD-LD attribute block, delegating the inner carrier range to subsequent inline parsers.
 */
internal class MdldBracketCarrierParser : SequentialParser {
    override fun parse(
        tokens: TokensCache,
        rangesToGlue: List<IntRange>,
    ): SequentialParser.ParsingResult {
        val result = SequentialParser.ParsingResultBuilder()
        val delegateIndices = RangesListBuilder()
        var iterator: TokensCache.Iterator = tokens.RangesListIterator(rangesToGlue)
        val limitOffset =
            (tokens.originalTextRange.last + 1).coerceAtMost(tokens.originalText.length)

        while (iterator.type != null) {
            if (iterator.type == MarkdownTokenTypes.LBRACKET) {
                val linkText = LinkParserUtil.parseLinkText(iterator)
                if (linkText != null) {
                    val rbracketIt = linkText.iteratorPosition
                    if (hasTrailingLdAttributes(tokens.originalText, rbracketIt.end, limitOffset)) {
                        result.withNode(
                            SequentialParser.Node(
                                iterator.index..rbracketIt.index + 1,
                                MdldElementTypes.BRACKET_CARRIER,
                            ),
                        )
                        for (ranges in linkText.rangesToProcessFurther) {
                            result.withFurtherProcessing(ranges)
                        }
                        iterator = rbracketIt.advance()
                        continue
                    }
                }
            }
            delegateIndices.put(iterator.index)
            iterator = iterator.advance()
        }

        return result.withFurtherProcessing(delegateIndices.get())
    }

    private fun hasTrailingLdAttributes(
        text: CharSequence,
        fromOffset: Int,
        limitOffset: Int,
    ): Boolean {
        var k = fromOffset
        while (k < limitOffset && text[k] == ' ') {
            k++
        }
        if (k >= limitOffset || text[k] != '{') return false
        var closeBrace = k + 1
        while (closeBrace < limitOffset && text[closeBrace] != '}' && text[closeBrace] != '\n') {
            closeBrace++
        }
        if (closeBrace >= limitOffset || text[closeBrace] != '}') return false
        val content = text.subSequence(k + 1, closeBrace).toString()
        return MDLDAttributeGrammar.parseAttributes(content) != null
    }
}

/**
 * Marker processor for Lava's Stage 3 MD-LD flavour extending [LavaGfmMarkerProcessor] with
 * [MdldPrefixMarkerBlockProvider].
 */
internal class MdldMarkerProcessor(
    productionHolder: ProductionHolder,
    constraintsBase: CommonMarkdownConstraints,
) : LavaGfmMarkerProcessor(productionHolder, constraintsBase) {

    private val mdldBlockProviders =
        listOf(MdldPrefixMarkerBlockProvider()).plus(super.getMarkerBlockProviders())

    override fun getMarkerBlockProviders(): List<MarkerBlockProvider<StateInfo>> =
        mdldBlockProviders

    object Factory : MarkerProcessorFactory {
        override fun createMarkerProcessor(productionHolder: ProductionHolder): MarkerProcessor<*> =
            MdldMarkerProcessor(productionHolder, GFMConstraints.BASE)
    }
}

/**
 * Stage 3 MD-LD `MarkdownFlavourDescriptor` extending [LavaGfmFlavourDescriptor] with
 * [MdldMarkerProcessor], [MdldGeneratedLexer], [MdldAttributesSequentialParser], and
 * [MdldBracketCarrierParser].
 */
internal class MdldFlavourDescriptor : LavaGfmFlavourDescriptor() {
    override val markerProcessorFactory: MarkerProcessorFactory = MdldMarkerProcessor.Factory

    override fun createInlinesLexer(): MarkdownLexer = MarkdownLexer(MdldGeneratedLexer())

    override val sequentialParserManager: SequentialParserManager =
        object : SequentialParserManager() {
            override fun getParserSequence(): List<SequentialParser> =
                listOf(
                    BacktickParser(),
                    MdldAttributesSequentialParser(),
                    AutolinkParser(listOf(MarkdownTokenTypes.AUTOLINK, GFMTokenTypes.GFM_AUTOLINK)),
                    UnderlineTagParser(),
                    ImageParser(),
                    InlineLinkParser(),
                    MdldBracketCarrierParser(),
                    EmphasisLikeParser(EmphStrongDelimiterParser(), StrikeThroughDelimiterParser()),
                )
        }
}

/**
 * Target of an individual quad extraction preview (either a block's LD annotation or an inline
 * semantic span).
 */
public sealed interface QuadExtractionTarget {
    public data class BlockTarget(public val blockId: BlockId) : QuadExtractionTarget

    public data class SpanTarget(public val spanId: SpanId) : QuadExtractionTarget
}

/**
 * Grammar parser and formatter for MD-LD `{...}` attribute blocks (`=IRI`, `=#fragment`, `+IRI`,
 * `.Class`, `-.Class`, `p`, `?p`, `!p`, `-p`, `-?p`, `-!p`, `^^datatype`, `@lang`, `:label`,
 * `#comment`).
 */
public object MDLDAttributeGrammar {

    /**
     * Parse the interior of an MD-LD `{...}` attribute block (with or without outer braces).
     * Returns `null` if the string does not contain any valid MD-LD tokens.
     */
    public fun parseAttributes(rawBracesContent: String): MDLDPayload? {
        val content = rawBracesContent.trim().removePrefix("{").removeSuffix("}").trim()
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
                token.startsWith("+") &&
                    token.length > 1 &&
                    !token.startsWith("+.") &&
                    !token.startsWith("+?") &&
                    !token.startsWith("+!") -> {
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
                token.startsWith("-") &&
                    token.length > 1 &&
                    isCurieOrPropertyToken(token.substring(1)) -> {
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
                    if (token.startsWith("<") && token.endsWith(">")) {
                        val rawIri = token.removeSurrounding("<", ">")
                        if (predicates.isNotEmpty() && predicates.last().explicitObject.isEmpty()) {
                            val last = predicates.removeLast()
                            predicates.add(
                                last.copy(
                                    explicitObject = rawIri,
                                    direction = PredicateDirection.SubjectToObject,
                                ),
                            )
                            recognizedAny = true
                        } else if (iri.isEmpty()) {
                            iri = rawIri
                            recognizedAny = true
                        }
                    } else {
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
                }
                else -> {
                    // Unrecognized token in braces -> if it's the only token (e.g. `{unknown}`),
                    // reject as plain text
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

    /** Format an [MDLDPayload] into canonical `{...}` MD-LD attribute syntax. */
    public fun formatAttributes(payload: MDLDPayload): String {
        val parts = mutableListOf<String>()
        if (payload.iri.isNotEmpty()) {
            val prefix =
                when (payload.subjectKind) {
                    SubjectDeclarationKind.SoftObject -> "+"
                    SubjectDeclarationKind.PersistentSubject,
                    null -> "="
                }
            parts.add("$prefix${payload.iri}")
        }
        for (pred in payload.predicates) {
            val pol = if (pred.polarity == StatementPolarity.Retract) "-" else ""
            val dir =
                when (pred.direction) {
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
        if (
            colonIdx == -1 &&
                token.isNotEmpty() &&
                token.first().isLetter() &&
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

    private val WELL_KNOWN_BARE_PROPERTIES =
        setOf("label", "comment", "name", "title", "description", "value")
}

/**
 * Stage 3 MD-LD Codec layered over Stage 2's `MarkdownCodec` (`MarkdownParser` +
 * `MarkdownSerializer`).
 *
 * Supports:
 * - `[prefix] <namespaceIri>` prefix declaration blocks
 * - Block-trailing `{...}` Linked Data annotations on headings, paragraphs, list items, and quotes
 * - Inline `[carrier] {...}` semantic pills
 * - Styled/link carriers immediately followed by `{...}` (`**carrier** {...}`, `*carrier* {...}`,
 *   `` `carrier` {...}``, `[label](url) {...}`)
 * - Legacy `{=IRI}carrier{/}` compatibility
 */
internal typealias ParsedMdldInlineSpan = ParsedRichSpan<MdldSpan>

internal typealias ParsedMdldBlock = ParsedRichBlock<MdldBlock, MdldSpan>

public object MDLDCodec {

    private val flavour = MdldFlavourDescriptor()

    public fun parse(replicaId: ReplicaId, mdldText: String): MdldRichText {
        val doc = mdldRichText(replicaId)
        val parsedBlocks = parseMdldBlocks(mdldText)
        if (parsedBlocks.isEmpty()) return doc

        doc.edit(coalesce = false) {
            applyParsedRichBlocksAtStart(parsedBlocks)
        }
        return doc
    }

    public fun parse(replicaId: String, mdldText: String): MdldRichText =
        parse(ReplicaId(replicaId), mdldText)

    public fun serialize(
        rope: MdldRichTextRope,
        range: IntRange = 0..<rope.length,
    ): String =
        MarkdownSerializer.serializeRichTextRope(
            rope = rope,
            range = range,
            markdownAttributes = { it.markdown },
            serializeInlines = ::serializeMdldInlineSpans,
            serializeCustomBlock = { attrs, blockPlainText ->
                val prefixDecl = attrs.prefixDeclaration
                if (prefixDecl != null && blockPlainText.isBlank()) {
                    "[${prefixDecl.prefix}] <${prefixDecl.namespaceIri}>"
                } else {
                    null
                }
            },
            blockTrailingSuffix = { attrs ->
                attrs.ld?.let { " ${MDLDAttributeGrammar.formatAttributes(it)}" }.orEmpty()
            },
            customSeparator = { prev, curr ->
                if (prev.prefixDeclaration != null && curr.prefixDeclaration != null) "\n" else null
            },
        )

    internal fun parseMdldBlocks(mdldText: String): List<ParsedMdldBlock> =
        MarkdownCodec.parseRichBlocks(
            text = mdldText,
            flavour = flavour,
            buildLeafBlock = { kind, wrappers, plainText ->
                ParsedRichBlock(
                    block = MdldBlock(markdown = BlockAttributes(kind = kind, wrappers = wrappers)),
                    plainText = plainText,
                    inlineSpans = emptyList(),
                )
            },
            buildCodeFenceBlock = { rawInfo, codeText, wrappers ->
                val (cleanLang, codeLd) = extractCodeFenceInfoLd(rawInfo)
                ParsedRichBlock(
                    block =
                        MdldBlock(
                            markdown =
                                BlockAttributes(
                                    kind = BlockKind.CodeBlock(cleanLang),
                                    wrappers = wrappers,
                                ),
                            ldRegister = LWWRegister(codeLd),
                        ),
                    plainText = codeText,
                    inlineSpans = emptyList(),
                )
            },
            buildInlineBlock = { kind, wrappers, trimmedChildren, sourceText ->
                val (blockLd, plain, spans) =
                    extractMdldBlockAndInlines(
                        children = trimmedChildren,
                        sourceText = sourceText,
                        isHeading = kind is BlockKind.Heading,
                    )
                ParsedRichBlock(
                    block =
                        MdldBlock(
                            markdown = BlockAttributes(kind = kind, wrappers = wrappers),
                            ldRegister = LWWRegister(blockLd),
                        ),
                    plainText = plain,
                    inlineSpans = spans,
                )
            },
            onCustomBlockNode = { node, wrappers, sourceText ->
                if (node.type == MdldElementTypes.PREFIX_DECLARATION) {
                    val lineText = node.getTextInNode(sourceText).toString().trim()
                    val prefixMatch = PREFIX_DECL_REGEX.matchEntire(lineText)
                    if (prefixMatch != null) {
                        val prefix = prefixMatch.groupValues[1]
                        val nsIri = prefixMatch.groupValues[2]
                        ParsedRichBlock(
                            block =
                                MdldBlock(
                                    markdown =
                                        BlockAttributes(
                                            kind = BlockKind.Paragraph,
                                            wrappers = wrappers,
                                        ),
                                    prefixRegister =
                                        LWWRegister(MdldPrefixDeclaration(prefix, nsIri)),
                                ),
                            plainText = "",
                            inlineSpans = emptyList(),
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }
            },
        )

    private fun extractCodeFenceInfoLd(rawInfo: String): Pair<String, MDLDPayload?> {
        val trimmed = rawInfo.trim()
        if (!trimmed.endsWith("}")) return trimmed to null
        val openBrace = trimmed.lastIndexOf('{')
        if (openBrace < 0) return trimmed to null
        val braceContent = trimmed.substring(openBrace + 1, trimmed.length - 1)
        val payload = MDLDAttributeGrammar.parseAttributes(braceContent) ?: return trimmed to null
        return trimmed.substring(0, openBrace).trim() to payload
    }

    private val CARRIER_NODE_TYPES: Set<IElementType> =
        MarkdownCodec.INLINE_FORMATTING_NODE_TYPES + MdldElementTypes.BRACKET_CARRIER

    private fun extractMdldBlockAndInlines(
        children: List<ASTNode>,
        sourceText: String,
        isHeading: Boolean,
    ): Triple<MDLDPayload?, String, List<ParsedMdldInlineSpan>> {
        if (children.isEmpty()) return Triple(null, "", emptyList())

        var startIdx = 0
        var endIdxExclusive = children.size
        var trailingLd: MDLDPayload? = null
        var leadingLd: MDLDPayload? = null

        // 1. Check for block-trailing LD_ATTRIBUTES node
        if (children[endIdxExclusive - 1].type == MdldElementTypes.LD_ATTRIBUTES) {
            var prevNonWs = endIdxExclusive - 2
            while (prevNonWs >= 0 && children[prevNonWs].type == MarkdownTokenTypes.WHITE_SPACE) {
                prevNonWs--
            }
            if (prevNonWs >= 0) {
                val prevNode = children[prevNonWs]
                val attachedToCarrier = prevNode.type in CARRIER_NODE_TYPES
                val precededByWsOrHeading = isHeading || prevNonWs < endIdxExclusive - 2
                if (!attachedToCarrier && precededByWsOrHeading) {
                    val payload =
                        MDLDAttributeGrammar.parseAttributes(
                            children[endIdxExclusive - 1].getTextInNode(sourceText).toString(),
                        )
                    if (payload != null) {
                        trailingLd = payload
                        endIdxExclusive = prevNonWs + 1
                    }
                }
            }
        }

        // 2. Check for block-leading LD_ATTRIBUTES node (when followed by prose and not closed by
        // `{/}`)
        if (
            startIdx < endIdxExclusive && children[startIdx].type == MdldElementTypes.LD_ATTRIBUTES
        ) {
            val hasLegacyClose =
                (startIdx + 1 until endIdxExclusive).any {
                    children[it].type == MdldElementTypes.LEGACY_CLOSE
                }
            var nextNonWs = startIdx + 1
            while (
                nextNonWs < endIdxExclusive &&
                    children[nextNonWs].type == MarkdownTokenTypes.WHITE_SPACE
            ) {
                nextNonWs++
            }
            val hasSubsequentProse =
                (nextNonWs until endIdxExclusive).any {
                    children[it].type != MdldElementTypes.LD_ATTRIBUTES &&
                        children[it].type != MarkdownTokenTypes.WHITE_SPACE
                }
            if (!hasLegacyClose && hasSubsequentProse) {
                val payload =
                    MDLDAttributeGrammar.parseAttributes(
                        children[startIdx].getTextInNode(sourceText).toString(),
                    )
                if (payload != null) {
                    leadingLd = payload
                    startIdx = nextNonWs
                }
            }
        }

        val effectiveBlockLd =
            listOfNotNull(trailingLd, leadingLd).reduceOrNull { a, b -> a.piece(b) }
        val activeNodes =
            if (startIdx < endIdxExclusive) {
                children.subList(startIdx, endIdxExclusive)
            } else {
                emptyList()
            }
        val (plain, spans) = extractMdldInlineNodes(activeNodes, sourceText)
        return Triple(effectiveBlockLd, plain, spans)
    }

    private fun mdldSpanOf(span: MdldSpan): Pair<MdldSpan, ExpandBehavior> =
        span to span.expandBehavior

    private fun extractMdldInlineNodes(
        children: List<ASTNode>,
        sourceText: String,
    ): Pair<String, List<ParsedMdldInlineSpan>> {
        val sb = StringBuilder()
        val spans = mutableListOf<ParsedMdldInlineSpan>()
        var atLineStart = false

        fun addSpanRange(start: Int, end: Int, mdldSpan: MdldSpan) {
            if (start < end) {
                val (attr, expand) = mdldSpanOf(mdldSpan)
                spans.add(ParsedRichSpan(start, end, attr, expand))
            }
        }

        fun consumeAttachedLd(nodes: List<ASTNode>, fromIndex: Int): Pair<MDLDPayload, Int>? {
            if (fromIndex < nodes.size && nodes[fromIndex].type == MdldElementTypes.LD_ATTRIBUTES) {
                val payload =
                    MDLDAttributeGrammar.parseAttributes(
                        nodes[fromIndex].getTextInNode(sourceText).toString(),
                    )
                if (payload != null) return payload to (fromIndex + 1)
            }
            if (
                fromIndex + 1 < nodes.size &&
                    nodes[fromIndex].type == MarkdownTokenTypes.WHITE_SPACE &&
                    nodes[fromIndex + 1].type == MdldElementTypes.LD_ATTRIBUTES
            ) {
                val payload =
                    MDLDAttributeGrammar.parseAttributes(
                        nodes[fromIndex + 1].getTextInNode(sourceText).toString(),
                    )
                if (payload != null) return payload to (fromIndex + 2)
            }
            return null
        }

        fun walk(nodes: List<ASTNode>) {
            var i = 0
            while (i < nodes.size) {
                val child = nodes[i]
                when (child.type) {
                    MarkdownTokenTypes.EOL,
                    MarkdownTokenTypes.HARD_LINE_BREAK -> {
                        sb.append('\n')
                        atLineStart = true
                        i++
                    }

                    MarkdownTokenTypes.BLOCK_QUOTE -> {
                        atLineStart = true
                        i++
                    }

                    MarkdownTokenTypes.WHITE_SPACE -> {
                        if (!atLineStart) {
                            sb.append(child.getTextInNode(sourceText))
                        }
                        i++
                    }

                    MdldElementTypes.BRACKET_CARRIER -> {
                        atLineStart = false
                        val inner =
                            if (child.children.size >= 2) {
                                child.children.subList(1, child.children.size - 1)
                            } else {
                                emptyList()
                            }
                        val start = sb.length
                        walk(inner)
                        val end = sb.length
                        val attached = consumeAttachedLd(nodes, i + 1)
                        if (attached != null) {
                            addSpanRange(start, end, MdldSpan.Semantic(attached.first))
                            i = attached.second
                        } else {
                            i++
                        }
                    }

                    in MarkdownCodec.INLINE_FORMATTING_NODE_TYPES -> {
                        atLineStart = false
                        val start = sb.length
                        val style =
                            MarkdownCodec.extractFormattingNodeStyle(
                                child = child,
                                sourceText = sourceText,
                                appendPlain = { sb.append(it) },
                                walkInner = ::walk,
                            )
                        val end = sb.length
                        addSpanRange(start, end, MdldSpan.Formatting(MdSpan(style)))
                        val attached = consumeAttachedLd(nodes, i + 1)
                        if (attached != null) {
                            addSpanRange(start, end, MdldSpan.Semantic(attached.first))
                            i = attached.second
                        } else {
                            i++
                        }
                    }

                    MdldElementTypes.LD_ATTRIBUTES -> {
                        atLineStart = false
                        val payload =
                            MDLDAttributeGrammar.parseAttributes(
                                child.getTextInNode(sourceText).toString(),
                            )
                        if (payload != null) {
                            val closeIdx =
                                (i + 1 until nodes.size).firstOrNull {
                                    nodes[it].type == MdldElementTypes.LEGACY_CLOSE
                                }
                            if (closeIdx != null && closeIdx > i + 1) {
                                val start = sb.length
                                walk(nodes.subList(i + 1, closeIdx))
                                val end = sb.length
                                addSpanRange(start, end, MdldSpan.Semantic(payload))
                                i = closeIdx + 1
                            } else {
                                val carrier =
                                    payload.iri.ifEmpty {
                                        payload.label.ifEmpty {
                                            payload.comment.ifEmpty {
                                                payload.typeSpecs.firstOrNull()?.classIri.orEmpty()
                                            }
                                        }
                                    }
                                val start = sb.length
                                sb.append(carrier)
                                val end = sb.length
                                addSpanRange(start, end, MdldSpan.Semantic(payload))
                                i = if (closeIdx != null) closeIdx + 1 else i + 1
                            }
                        } else {
                            sb.append(child.getTextInNode(sourceText))
                            i++
                        }
                    }

                    MdldElementTypes.LEGACY_CLOSE -> {
                        i++
                    }

                    else -> {
                        atLineStart = false
                        if (child.children.isEmpty()) {
                            sb.append(child.getTextInNode(sourceText))
                        } else {
                            walk(child.children)
                        }
                        i++
                    }
                }
            }
        }

        walk(children)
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

        val fmtSpans = mutableListOf<LocalFmt>()
        val semSpans = mutableListOf<LocalSem>()

        for (s in spans) {
            val st = (s.start - blockStartOffset).coerceIn(0, plainText.length)
            val en = (s.end - blockStartOffset).coerceIn(st, plainText.length)
            if (st >= en) continue
            when (val p = s.payload) {
                is MdldSpan.Formatting -> fmtSpans.add(LocalFmt(st, en, p.style, p.style.priority))
                is MdldSpan.Semantic -> semSpans.add(LocalSem(st, en, p.payload))
            }
        }

        // Partition semantic spans: those sharing exact (start, end) with a formatting span vs
        // standalone `[carrier] {...}`
        val fmtRanges = fmtSpans.map { it.start to it.end }.toSet()
        val standaloneSem = semSpans.filter { (it.start to it.end) !in fmtRanges }
        val attachedSemByEnd =
            semSpans.filter { (it.start to it.end) in fmtRanges }.groupBy { it.end }

        val fmtStartsAt =
            fmtSpans
                .groupBy { it.start }
                .mapValues { (_, list) ->
                    list.sortedWith(
                        compareByDescending<LocalFmt> { it.end - it.start }.thenBy { it.priority },
                    )
                }
        val fmtEndsAt =
            fmtSpans
                .groupBy { it.end }
                .mapValues { (_, list) ->
                    list.sortedWith(
                        compareBy<LocalFmt> { it.end - it.start }.thenByDescending { it.priority },
                    )
                }

        val semStartsAt = standaloneSem.groupBy { it.start }
        val semEndsAt = standaloneSem.groupBy { it.end }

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
                    sb.append(fmt.style.closeDelimiter())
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
                sb.append(fmt.style.openDelimiter())
            }
            if (i < plainText.length) {
                sb.append(plainText[i])
            }
        }
        return sb.toString()
    }

    internal val PREFIX_DECL_REGEX = Regex("""^\[([A-Za-z_][A-Za-z0-9_-]*)]\s+<([^>]+)>\s*$""")
}

/** Insert structured MD-LD content at [index] in this [MdldRichTextEditor]. */
public fun MdldRichTextEditor.insertMdld(index: Int, mdldText: String) {
    val parsedBlocks = MDLDCodec.parseMdldBlocks(mdldText)
    insertMdld(index = index, parsedBlocks = parsedBlocks)
}

/** Insert pre-parsed MD-LD content at [index] in this [MdldRichTextEditor]. */
internal fun MdldRichTextEditor.insertMdld(
    index: Int,
    parsedBlocks: List<ParsedMdldBlock>,
) {
    insertParsedRichBlocks(
        index = index,
        parsedBlocks = parsedBlocks,
        isEmptyDefaultBlock = {
            it.kind == BlockKind.Paragraph &&
                it.wrappers.isEmpty() &&
                it.ld == null &&
                it.prefixDeclaration == null
        },
        mergeFirstBlockWhenNonEmpty = { existing, incoming ->
            if (incoming.ld == null && incoming.prefixDeclaration == null) {
                null
            } else {
                var updatedAttrs = existing
                val newLd = incoming.ld
                if (newLd != null) {
                    val currentLd = updatedAttrs.ld
                    val mergedLd = if (currentLd == null) newLd else currentLd.piece(newLd)
                    updatedAttrs = updatedAttrs.withLd(mergedLd)
                }
                val newPrefix = incoming.prefixDeclaration
                if (newPrefix != null) {
                    updatedAttrs = updatedAttrs.withPrefix(newPrefix)
                }
                updatedAttrs
            }
        },
    )
}

/**
 * Extract the substring representing the initial block(s) from [text] for fast synchronous parsing.
 */
internal fun extractFirstBlockMdldSource(text: String): String {
    val trimmed = text.trimStart()
    if (trimmed.isEmpty()) return text
    if (trimmed.startsWith("[") && text.indexOf('\n') != -1) {
        val firstLine = text.substring(0, text.indexOf('\n'))
        if (MDLDCodec.PREFIX_DECL_REGEX.matches(firstLine.trim())) {
            return firstLine
        }
    }
    return extractFirstBlockMarkdownSource(text)
}

/** Insert the initial pre-parsed MD-LD block and return the updated insertion cursor. */
internal fun MdldRichTextEditor.insertInitialMdld(
    index: Int,
    firstBlock: ParsedMdldBlock,
    hasSubsequentBlocks: Boolean,
): Int {
    return insertInitialParsedRichBlock<MdldBlock, MdldSpan>(
        index = index,
        firstBlock = firstBlock,
        isEmptyDefaultBlock = {
            it.kind == BlockKind.Paragraph &&
                it.wrappers.isEmpty() &&
                it.ld == null &&
                it.prefixDeclaration == null
        },
        hasSubsequentBlocks = hasSubsequentBlocks,
        mergeFirstBlockWhenNonEmpty = { existing: MdldBlock, incoming: MdldBlock ->
            if (incoming.ld == null && incoming.prefixDeclaration == null) {
                null
            } else {
                var updatedAttrs = existing
                val newLd = incoming.ld
                if (newLd != null) {
                    val currentLd = updatedAttrs.ld
                    val mergedLd = if (currentLd == null) newLd else currentLd.piece(newLd)
                    updatedAttrs = updatedAttrs.withLd(mergedLd)
                }
                val newPrefix = incoming.prefixDeclaration
                if (newPrefix != null) {
                    updatedAttrs = updatedAttrs.withPrefix(newPrefix)
                }
                updatedAttrs
            }
        },
    )
}

/**
 * Insert subsequent pre-parsed MD-LD blocks starting at [startIndex] and return the updated cursor.
 */
internal fun MdldRichTextEditor.insertSubsequentMdld(
    startIndex: Int,
    subsequentBlocks: List<ParsedMdldBlock>,
): Int {
    return insertSubsequentParsedRichBlocks<MdldBlock, MdldSpan>(
        startIndex = startIndex,
        subsequentBlocks = subsequentBlocks,
    )
}

/**
 * Document-order RDF Quad Extractor operating directly on [MdldRichTextRope].
 *
 * Resolves `[prefix] <namespaceIri>` CURIE declarations, tracks scoped `PersistentSubject` context
 * (`=IRI` and `=#fragment`), distinguishes `SoftObject` (`+IRI`) carriers, emits directional
 * `SubjectToLiteral`, `SubjectToObject`, and `ObjectToSubject` quads, applies
 * `StatementPolarity.Retract` (`-`) removals, and skips empty carriers.
 */
public object QuadExtractor {

    public const val RDF_TYPE: String = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
    public const val RDFS_LABEL: String = "http://www.w3.org/2000/01/rdf-schema#label"
    public const val RDFS_COMMENT: String = "http://www.w3.org/2000/01/rdf-schema#comment"

    public val BUILT_IN_PREFIXES: Map<String, String> =
        mapOf(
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
            // Don't expand full schemes like http:// or https:// or lava: or tag: unless prefix is
            // in prefixes map
            val ns = prefixes[prefix]
            if (ns != null) {
                return "$ns$local"
            }
        }
        return trimmed
    }

    /** Extract all RDF [Quad]s from [rope] in document order. */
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
            val declaredIri =
                if (payload.iri.isNotEmpty()) {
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
            // If SoftObject (`+IRI`), classes attach to the soft object resource without changing
            // currentSubject;
            // otherwise they attach to `currentSubject`.
            val typeTargetSubject =
                if (isSoftObject && declaredIri.isNotEmpty()) declaredIri else currentSubject
            val objectResourceIri =
                when {
                    isSoftObject && declaredIri.isNotEmpty() -> declaredIri
                    !linkTargetUrl.isNullOrEmpty() ->
                        expandCurieOrIri(linkTargetUrl, prefixes, currentSubjectBase)
                    declaredIri.isNotEmpty() -> declaredIri
                    else -> carrierText
                }

            // 2. Emit rdf:type quads for typeSpecs
            for (typeSpec in payload.typeSpecs) {
                val expandedClass =
                    expandCurieOrIri(typeSpec.classIri, prefixes, currentSubjectBase)
                if (expandedClass.isEmpty()) continue
                val quad =
                    Quad(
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
                val expandedPred =
                    expandCurieOrIri(predSpec.predicate, prefixes, currentSubjectBase)
                if (expandedPred.isEmpty()) continue
                val quad =
                    when (predSpec.direction) {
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
                            val targetObj =
                                if (predSpec.explicitObject.isNotEmpty()) {
                                    expandCurieOrIri(
                                        predSpec.explicitObject,
                                        prefixes,
                                        currentSubjectBase,
                                    )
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
                            val sourceObj =
                                if (predSpec.explicitObject.isNotEmpty()) {
                                    expandCurieOrIri(
                                        predSpec.explicitObject,
                                        prefixes,
                                        currentSubjectBase,
                                    )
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
                val q =
                    Quad(
                        subject = typeTargetSubject,
                        predicate = RDFS_LABEL,
                        obj = payload.label,
                        graph = docId,
                    )
                if (q !in retracted) asserted.add(q)
            } else if (
                !isSoftObject &&
                    declaredIri.isNotEmpty() &&
                    carrierText.isNotEmpty() &&
                    payload.predicates.isEmpty()
            ) {
                // Default rdfs:label from carrier text when a subject declaration has non-empty
                // carrier text and no explicit predicates
                val q =
                    Quad(
                        subject = typeTargetSubject,
                        predicate = RDFS_LABEL,
                        obj = carrierText,
                        graph = docId,
                    )
                if (q !in retracted) asserted.add(q)
            }
            if (payload.comment.isNotEmpty()) {
                val q =
                    Quad(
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
                val semanticSpans =
                    blockSpans
                        .filter { it.payload is MdldSpan.Semantic && it.start in block.charRange }
                        .sortedWith(
                            compareBy<RichSpanRange<MdldSpan>> { it.start }.thenBy { it.end },
                        )

                for (semSpan in semanticSpans) {
                    val semPayload = (semSpan.payload as MdldSpan.Semantic).payload
                    val carrierText = rope.text(semSpan.start..<semSpan.end).trim()
                    if (carrierText.isEmpty()) continue
                    val matchingLink = blockSpans.firstOrNull {
                        it.start == semSpan.start &&
                            it.end == semSpan.end &&
                            (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
                    }
                    val linkUrl =
                        ((matchingLink?.payload as? MdldSpan.Formatting)?.style
                                as? MdSpanStyle.Link)
                            ?.url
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
                if (
                    blockCarrier.isNotEmpty() &&
                        blockLd.iri.isNotEmpty() &&
                        blockLd.subjectKind != SubjectDeclarationKind.SoftObject
                ) {
                    currentSubject = expandCurieOrIri(blockLd.iri, prefixes, currentSubjectBase)
                    currentSubjectBase = currentSubject.substringBefore('#')
                }
                if (target is QuadExtractionTarget.BlockTarget && target.blockId == block.id) {
                    return computeSingleTargetQuads(
                        blockLd,
                        blockCarrier,
                        null,
                        prefixes,
                        currentSubject,
                        currentSubjectBase,
                        docId,
                    )
                }
            }

            if (!block.charRange.isEmpty()) {
                val blockSpans = rope.spansIn(block.charRange)
                val semanticSpans =
                    blockSpans
                        .filter { it.payload is MdldSpan.Semantic && it.start in block.charRange }
                        .sortedWith(
                            compareBy<RichSpanRange<MdldSpan>> { it.start }.thenBy { it.end },
                        )
                for (semSpan in semanticSpans) {
                    val semPayload = (semSpan.payload as MdldSpan.Semantic).payload
                    val carrierText = rope.text(semSpan.start..<semSpan.end).trim()
                    if (
                        carrierText.isNotEmpty() &&
                            semPayload.iri.isNotEmpty() &&
                            semPayload.subjectKind != SubjectDeclarationKind.SoftObject
                    ) {
                        currentSubject =
                            expandCurieOrIri(semPayload.iri, prefixes, currentSubjectBase)
                        currentSubjectBase = currentSubject.substringBefore('#')
                    }
                    if (
                        target is QuadExtractionTarget.SpanTarget && target.spanId == semSpan.spanId
                    ) {
                        val matchingLink = blockSpans.firstOrNull {
                            it.start == semSpan.start &&
                                it.end == semSpan.end &&
                                (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
                        }
                        val linkUrl =
                            ((matchingLink?.payload as? MdldSpan.Formatting)?.style
                                    as? MdSpanStyle.Link)
                                ?.url
                        return computeSingleTargetQuads(
                            semPayload,
                            carrierText,
                            linkUrl,
                            prefixes,
                            currentSubject,
                            currentSubjectBase,
                            docId,
                        )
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
        val declaredIri =
            if (payload.iri.isNotEmpty()) {
                expandCurieOrIri(payload.iri, prefixes, activeSubjectBase)
            } else {
                ""
            }
        val isSoftObject = payload.subjectKind == SubjectDeclarationKind.SoftObject
        val effectiveSubject =
            if (declaredIri.isNotEmpty() && !isSoftObject) declaredIri else activeSubject
        val typeTargetSubject =
            if (isSoftObject && declaredIri.isNotEmpty()) declaredIri else effectiveSubject
        val objectResourceIri =
            when {
                isSoftObject && declaredIri.isNotEmpty() -> declaredIri
                !linkTargetUrl.isNullOrEmpty() ->
                    expandCurieOrIri(linkTargetUrl, prefixes, activeSubjectBase)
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
                        quads.add(
                            Quad(
                                effectiveSubject,
                                pred,
                                predSpec.explicitObject.ifEmpty { carrierText },
                                docId,
                            ),
                        )
                    PredicateDirection.SubjectToObject ->
                        quads.add(
                            Quad(
                                effectiveSubject,
                                pred,
                                if (predSpec.explicitObject.isNotEmpty())
                                    expandCurieOrIri(
                                        predSpec.explicitObject,
                                        prefixes,
                                        activeSubjectBase,
                                    )
                                else objectResourceIri,
                                docId,
                            ),
                        )
                    PredicateDirection.ObjectToSubject ->
                        quads.add(
                            Quad(
                                if (predSpec.explicitObject.isNotEmpty())
                                    expandCurieOrIri(
                                        predSpec.explicitObject,
                                        prefixes,
                                        activeSubjectBase,
                                    )
                                else objectResourceIri,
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
