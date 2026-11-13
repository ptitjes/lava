package io.github.ptitjes.lava.core.editor.syntax

import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.document.text.base.BlockRange
import io.github.ptitjes.lava.core.editor.style.BlockStyleProvider
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns

/** Pure Kotlin Multiplatform tokenizer contract for a single syntax language family. */
public interface SyntaxTokenizer {
    public val descriptor: SyntaxLanguageDescriptor

    public fun tokenize(text: String): List<SyntaxTokenRange>
}

/** Stage 1 [BlockStyleProvider] applying [CodeSyntaxHighlighter] per line block in a [TextRope]. */
public class SyntaxHighlightingTextStyleProvider(
    public val languageTag: String,
) : BlockStyleProvider<TextRope<Unit>, BlockRange<Unit>> {
    override fun provideStyledRuns(rope: TextRope<Unit>, block: BlockRange<Unit>): BlockStyledRuns {
        if (block.charRange.isEmpty()) return BlockStyledRuns.EMPTY
        val text = rope.text(block.charRange)
        val tokens = CodeSyntaxHighlighter.tokenize(text, languageTag)
        return if (tokens.isEmpty()) BlockStyledRuns.EMPTY
        else BlockStyledRuns(syntaxTokens = tokens)
    }
}

/**
 * Headless pure-Kotlin Multiplatform syntax highlighter registry supporting 10 built-in language
 * families and their canonical aliases:
 * 1. `kotlin` (`kt`, `kts`)
 * 2. `json` (`jsonld`, `json-ld`, `jsonl`)
 * 3. `turtle` (`ttl`, `trig`, `nt`, `nquads`, `sparql`, `rq`)
 * 4. `markdown` (`md`, `mdld`, `markdown-ld`)
 * 5. `sql` (`sqlite`, `postgresql`)
 * 6. `bash` (`sh`, `zsh`, `shell`, `console`)
 * 7. `yaml` (`yml`, `toml`)
 * 8. `html` (`xml`, `svg`, `xhtml`)
 * 9. `javascript` (`js`, `ts`, `jsx`, `tsx`, `typescript`)
 * 10. `python` (`py`)
 */
public object CodeSyntaxHighlighter {

    private val tokenizers: List<SyntaxTokenizer> =
        listOf(
            CStyleLanguageTokenizer(
                descriptor =
                    SyntaxLanguageDescriptor(
                        id = "kotlin",
                        displayName = "Kotlin",
                        aliases = setOf("kt", "kts"),
                    ),
                keywords =
                    setOf(
                        "package",
                        "import",
                        "class",
                        "interface",
                        "object",
                        "fun",
                        "val",
                        "var",
                        "if",
                        "else",
                        "when",
                        "for",
                        "while",
                        "do",
                        "return",
                        "break",
                        "continue",
                        "public",
                        "private",
                        "protected",
                        "internal",
                        "open",
                        "abstract",
                        "sealed",
                        "data",
                        "value",
                        "enum",
                        "companion",
                        "override",
                        "suspend",
                        "inline",
                        "reified",
                        "in",
                        "out",
                        "is",
                        "as",
                        "by",
                        "where",
                        "init",
                        "constructor",
                        "typealias",
                        "try",
                        "catch",
                        "finally",
                        "throw",
                    ),
                booleansAndNulls = setOf("true", "false", "null"),
                supportsHashComments = false,
                supportsAnnotations = true,
            ),
            JsonTokenizer,
            TurtleSparqlTokenizer,
            MarkdownMdLdTokenizer,
            SqlTokenizer,
            BashTokenizer,
            YamlTomlTokenizer,
            HtmlXmlTokenizer,
            CStyleLanguageTokenizer(
                descriptor =
                    SyntaxLanguageDescriptor(
                        id = "javascript",
                        displayName = "JavaScript / TypeScript",
                        aliases = setOf("js", "ts", "jsx", "tsx", "typescript"),
                    ),
                keywords =
                    setOf(
                        "import",
                        "export",
                        "from",
                        "const",
                        "let",
                        "var",
                        "function",
                        "class",
                        "interface",
                        "type",
                        "enum",
                        "if",
                        "else",
                        "switch",
                        "case",
                        "default",
                        "for",
                        "while",
                        "do",
                        "return",
                        "break",
                        "continue",
                        "async",
                        "await",
                        "new",
                        "typeof",
                        "instanceof",
                        "in",
                        "of",
                        "try",
                        "catch",
                        "finally",
                        "throw",
                        "public",
                        "private",
                        "protected",
                        "readonly",
                        "extends",
                        "implements",
                    ),
                booleansAndNulls = setOf("true", "false", "null", "undefined"),
                supportsHashComments = false,
                supportsAnnotations = true,
            ),
            CStyleLanguageTokenizer(
                descriptor =
                    SyntaxLanguageDescriptor(
                        id = "python",
                        displayName = "Python",
                        aliases = setOf("py"),
                    ),
                keywords =
                    setOf(
                        "def",
                        "class",
                        "if",
                        "elif",
                        "else",
                        "for",
                        "while",
                        "return",
                        "yield",
                        "import",
                        "from",
                        "as",
                        "pass",
                        "break",
                        "continue",
                        "try",
                        "except",
                        "finally",
                        "raise",
                        "with",
                        "lambda",
                        "and",
                        "or",
                        "not",
                        "in",
                        "is",
                        "async",
                        "await",
                        "global",
                        "nonlocal",
                        "del",
                        "assert",
                    ),
                booleansAndNulls = setOf("True", "False", "None"),
                supportsHashComments = true,
                supportsAnnotations = true,
            ),
        )

    public val supportedLanguages: List<SyntaxLanguageDescriptor> = tokenizers.map { it.descriptor }

    private val tokenizerByTag: Map<String, SyntaxTokenizer> = buildMap {
        for (t in tokenizers) {
            put(t.descriptor.id.lowercase(), t)
            put(t.descriptor.displayName.lowercase(), t)
            for (alias in t.descriptor.aliases) {
                put(alias.lowercase(), t)
            }
        }
    }

    public fun resolveLanguage(languageTag: String): SyntaxLanguageDescriptor? {
        val clean = languageTag.trim().lowercase()
        if (clean.isEmpty()) return null
        return tokenizerByTag[clean]?.descriptor
    }

    public fun normalizeLanguageTag(languageTag: String): String {
        val clean = languageTag.trim()
        if (clean.isEmpty()) return ""
        return resolveLanguage(clean)?.id ?: clean
    }

    public fun displayNameFor(languageTag: String): String {
        val clean = languageTag.trim()
        if (clean.isEmpty()) return "Plain Text"
        return resolveLanguage(clean)?.displayName ?: clean
    }

    public fun tokenize(text: String, languageTag: String): List<SyntaxTokenRange> {
        if (text.isEmpty() || languageTag.isBlank()) return emptyList()
        val tokenizer = tokenizerByTag[languageTag.trim().lowercase()] ?: return emptyList()
        return tokenizer.tokenize(text)
    }

    // =========================================================================
    // Language Tokenizer Implementations
    // =========================================================================

    private class CStyleLanguageTokenizer(
        override val descriptor: SyntaxLanguageDescriptor,
        private val keywords: Set<String>,
        private val booleansAndNulls: Set<String>,
        private val supportsHashComments: Boolean,
        private val supportsAnnotations: Boolean,
    ) : SyntaxTokenizer {
        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                // 1. Block comments /* ... */
                if (!supportsHashComments && ch == '/' && i + 1 < len && text[i + 1] == '*') {
                    val endIdx = text.indexOf("*/", i + 2)
                    val close = if (endIdx >= 0) endIdx + 2 else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.Comment))
                    i = close
                    continue
                }
                // 2. Line comments // ... or # ...
                if (
                    (!supportsHashComments && ch == '/' && i + 1 < len && text[i + 1] == '/') ||
                        (supportsHashComments && ch == '#')
                ) {
                    val nl = text.indexOf('\n', i)
                    val close = if (nl >= 0) nl else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.Comment))
                    i = close
                    continue
                }
                // 3. Triple-quoted strings """ ... """ or ''' ... '''
                if (text.startsWith("\"\"\"", i) || text.startsWith("'''", i)) {
                    val delim = text.substring(i, i + 3)
                    val endIdx = text.indexOf(delim, i + 3)
                    val close = if (endIdx >= 0) endIdx + 3 else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.StringLiteral))
                    i = close
                    continue
                }
                // 4. Quoted strings "..." or '...' or `...`
                if (ch == '"' || ch == '\'' || ch == '`') {
                    val close = scanQuotedLiteral(text, i, ch)
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.StringLiteral))
                    i = close
                    continue
                }
                // 5. Annotations / decorators @Identifier
                if (
                    supportsAnnotations &&
                        ch == '@' &&
                        i + 1 < len &&
                        (text[i + 1].isLetter() || text[i + 1] == '_')
                ) {
                    var end = i + 1
                    while (
                        end < len &&
                            (text[end].isLetterOrDigit() || text[end] == '_' || text[end] == '.')
                    ) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.AnnotationOrDirective))
                    i = end
                    continue
                }
                // 6. Numbers
                if (ch.isDigit()) {
                    var end = i + 1
                    while (
                        end < len &&
                            (text[end].isLetterOrDigit() || text[end] == '.' || text[end] == '_')
                    ) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.NumberLiteral))
                    i = end
                    continue
                }
                // 7. Identifiers / Keywords / Types / Functions
                if (ch.isLetter() || ch == '_') {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    val word = text.substring(i, end)
                    val category =
                        when {
                            word in booleansAndNulls -> SyntaxTokenCategory.BooleanOrNull
                            word in keywords -> SyntaxTokenCategory.Keyword
                            word[0].isUpperCase() -> SyntaxTokenCategory.TypeIdentifier
                            end < len && text[end] == '(' -> SyntaxTokenCategory.FunctionCall
                            else -> null
                        }
                    if (category != null) {
                        tokens.add(SyntaxTokenRange(i..<end, category))
                    }
                    i = end
                    continue
                }
                // 8. Operators & Punctuation
                if (ch in "=+-*/<>!&|?:") {
                    tokens.add(SyntaxTokenRange(i..i, SyntaxTokenCategory.Operator))
                } else if (ch in "{}()[].,;") {
                    tokens.add(SyntaxTokenRange(i..i, SyntaxTokenCategory.Punctuation))
                }
                i++
            }
            return tokens
        }
    }

    private object JsonTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "json",
                displayName = "JSON / JSON-LD",
                aliases = setOf("jsonld", "json-ld", "jsonl"),
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                if (ch == '"') {
                    val close = scanQuotedLiteral(text, i, '"')
                    var lookAhead = close
                    while (lookAhead < len && text[lookAhead].isWhitespace()) lookAhead++
                    val isKey = lookAhead < len && text[lookAhead] == ':'
                    val content = text.substring(i + 1, (close - 1).coerceAtLeast(i + 1))
                    val category =
                        when {
                            isKey && content.startsWith("@") ->
                                SyntaxTokenCategory.AnnotationOrDirective
                            isKey -> SyntaxTokenCategory.PropertyOrPredicate
                            else -> SyntaxTokenCategory.StringLiteral
                        }
                    tokens.add(SyntaxTokenRange(i..<close, category))
                    i = close
                    continue
                }
                if (ch == '-' || ch.isDigit()) {
                    var end = i + 1
                    while (end < len && (text[end].isDigit() || text[end] in ".eE+-")) end++
                    if (end > i + 1 || ch.isDigit()) {
                        tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.NumberLiteral))
                        i = end
                        continue
                    }
                }
                if (ch.isLetter()) {
                    var end = i + 1
                    while (end < len && text[end].isLetter()) end++
                    val word = text.substring(i, end)
                    if (word == "true" || word == "false" || word == "null") {
                        tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.BooleanOrNull))
                    }
                    i = end
                    continue
                }
                if (ch in "{}[]:,") {
                    tokens.add(SyntaxTokenRange(i..i, SyntaxTokenCategory.Punctuation))
                }
                i++
            }
            return tokens
        }
    }

    private object TurtleSparqlTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "turtle",
                displayName = "Turtle / SPARQL",
                aliases = setOf("ttl", "trig", "nt", "nquads", "sparql", "rq"),
            )

        private val sparqlKeywords =
            setOf(
                "SELECT",
                "WHERE",
                "PREFIX",
                "BASE",
                "FILTER",
                "OPTIONAL",
                "UNION",
                "GRAPH",
                "ORDER",
                "BY",
                "LIMIT",
                "OFFSET",
                "DISTINCT",
                "CONSTRUCT",
                "ASK",
                "DESCRIBE",
                "INSERT",
                "DELETE",
                "DATA",
                "BIND",
                "AS",
                "VALUES",
                "GROUP",
                "HAVING",
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                // 1. # comment
                if (ch == '#') {
                    val nl = text.indexOf('\n', i)
                    val close = if (nl >= 0) nl else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.Comment))
                    i = close
                    continue
                }
                // 2. <IRI>
                if (ch == '<') {
                    val closeIdx = text.indexOf('>', i + 1)
                    if (closeIdx > i && !text.substring(i + 1, closeIdx).contains(' ')) {
                        tokens.add(SyntaxTokenRange(i..closeIdx, SyntaxTokenCategory.IriOrCurie))
                        i = closeIdx + 1
                        continue
                    }
                }
                // 3. String literal "..." or '''...'''
                if (ch == '"' || ch == '\'') {
                    val close = scanQuotedLiteral(text, i, ch)
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.StringLiteral))
                    i = close
                    // Check for @lang or ^^datatype immediately following string literal
                    if (i < len && text[i] == '@') {
                        var end = i + 1
                        while (end < len && (text[end].isLetterOrDigit() || text[end] == '-')) end++
                        tokens.add(
                            SyntaxTokenRange(i..<end, SyntaxTokenCategory.AnnotationOrDirective),
                        )
                        i = end
                    } else if (text.startsWith("^^", i)) {
                        tokens.add(SyntaxTokenRange(i..<(i + 2), SyntaxTokenCategory.Operator))
                        i += 2
                    }
                    continue
                }
                // 4. @prefix / @base directives
                if (ch == '@') {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] == '-')) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.AnnotationOrDirective))
                    i = end
                    continue
                }
                // 5. ?var or $var in SPARQL
                if (
                    (ch == '?' || ch == '$') &&
                        i + 1 < len &&
                        (text[i + 1].isLetterOrDigit() || text[i + 1] == '_')
                ) {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.PropertyOrPredicate))
                    i = end
                    continue
                }
                // 6. CURIE `prefix:local` or `:local` or keyword `a` / SPARQL keywords
                if (ch.isLetter() || ch == '_' || ch == ':') {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] in "_-.:")) {
                        // Don't consume trailing sentence dot `.`
                        if (text[end] == '.' && (end + 1 >= len || text[end + 1].isWhitespace()))
                            break
                        end++
                    }
                    val word = text.substring(i, end)
                    when {
                        word.contains(':') ->
                            tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.IriOrCurie))
                        word == "a" ->
                            tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.Keyword))
                        word == "true" || word == "false" ->
                            tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.BooleanOrNull))
                        word.uppercase() in sparqlKeywords ->
                            tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.Keyword))
                    }
                    i = end
                    continue
                }
                if (ch.isDigit()) {
                    var end = i + 1
                    while (end < len && (text[end].isDigit() || text[end] == '.')) {
                        if (text[end] == '.' && (end + 1 >= len || text[end + 1].isWhitespace()))
                            break
                        end++
                    }
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.NumberLiteral))
                    i = end
                    continue
                }
                i++
            }
            return tokens
        }
    }

    private object MarkdownMdLdTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "markdown",
                displayName = "Markdown / MD-LD",
                aliases = setOf("md", "mdld", "markdown-ld"),
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val atLineStart = i == 0 || text[i - 1] == '\n'
                if (atLineStart && text[i] == '#') {
                    var end = i
                    while (end < len && text[end] == '#') end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.Keyword))
                    i = end
                    continue
                }
                if (text[i] == '{') {
                    val close = text.indexOf('}', i + 1)
                    if (close > i) {
                        tokens.add(
                            SyntaxTokenRange(i..close, SyntaxTokenCategory.AnnotationOrDirective),
                        )
                        i = close + 1
                        continue
                    }
                }
                if (text[i] == '[') {
                    val close = text.indexOf(']', i + 1)
                    if (close > i) {
                        tokens.add(SyntaxTokenRange(i..close, SyntaxTokenCategory.IriOrCurie))
                        i = close + 1
                        continue
                    }
                }
                if (text[i] == '`') {
                    val close = text.indexOf('`', i + 1)
                    if (close > i) {
                        tokens.add(SyntaxTokenRange(i..close, SyntaxTokenCategory.StringLiteral))
                        i = close + 1
                        continue
                    }
                }
                i++
            }
            return tokens
        }
    }

    private object SqlTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "sql",
                displayName = "SQL",
                aliases = setOf("sqlite", "postgresql"),
            )

        private val keywords =
            setOf(
                "SELECT",
                "FROM",
                "WHERE",
                "INSERT",
                "INTO",
                "VALUES",
                "UPDATE",
                "SET",
                "DELETE",
                "CREATE",
                "TABLE",
                "INDEX",
                "VIEW",
                "DROP",
                "ALTER",
                "JOIN",
                "INNER",
                "LEFT",
                "RIGHT",
                "OUTER",
                "ON",
                "AS",
                "AND",
                "OR",
                "NOT",
                "IN",
                "IS",
                "ORDER",
                "BY",
                "GROUP",
                "HAVING",
                "LIMIT",
                "OFFSET",
                "UNION",
                "ALL",
                "DISTINCT",
                "PRIMARY",
                "KEY",
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                if (ch == '-' && i + 1 < len && text[i + 1] == '-') {
                    val nl = text.indexOf('\n', i)
                    val close = if (nl >= 0) nl else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.Comment))
                    i = close
                    continue
                }
                if (ch == '\'' || ch == '"') {
                    val close = scanQuotedLiteral(text, i, ch)
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.StringLiteral))
                    i = close
                    continue
                }
                if (ch.isDigit()) {
                    var end = i + 1
                    while (end < len && (text[end].isDigit() || text[end] == '.')) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.NumberLiteral))
                    i = end
                    continue
                }
                if (ch.isLetter() || ch == '_') {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    val word = text.substring(i, end).uppercase()
                    when (word) {
                        "TRUE",
                        "FALSE",
                        "NULL" ->
                            tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.BooleanOrNull))
                        in keywords ->
                            tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.Keyword))
                    }
                    i = end
                    continue
                }
                i++
            }
            return tokens
        }
    }

    private object BashTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "bash",
                displayName = "Bash / Shell",
                aliases = setOf("sh", "zsh", "shell", "console"),
            )

        private val keywords =
            setOf(
                "if",
                "then",
                "else",
                "elif",
                "fi",
                "for",
                "in",
                "do",
                "done",
                "while",
                "case",
                "esac",
                "function",
                "return",
                "exit",
                "export",
                "local",
                "echo",
                "cd",
                "set",
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                if (ch == '#') {
                    val nl = text.indexOf('\n', i)
                    val close = if (nl >= 0) nl else len
                    val cat =
                        if (i == 0 && text.startsWith("#!")) {
                            SyntaxTokenCategory.AnnotationOrDirective
                        } else {
                            SyntaxTokenCategory.Comment
                        }
                    tokens.add(SyntaxTokenRange(i..<close, cat))
                    i = close
                    continue
                }
                if (ch == '"' || ch == '\'') {
                    val close = scanQuotedLiteral(text, i, ch)
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.StringLiteral))
                    i = close
                    continue
                }
                if (
                    ch == '$' &&
                        i + 1 < len &&
                        (text[i + 1].isLetterOrDigit() || text[i + 1] in "{_")
                ) {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] in "{}_")) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.PropertyOrPredicate))
                    i = end
                    continue
                }
                if (ch.isLetter() || ch == '_') {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] in "_-")) end++
                    val word = text.substring(i, end)
                    if (word in keywords) {
                        tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.Keyword))
                    }
                    i = end
                    continue
                }
                if (ch.isDigit()) {
                    var end = i + 1
                    while (end < len && text[end].isDigit()) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.NumberLiteral))
                    i = end
                    continue
                }
                i++
            }
            return tokens
        }
    }

    private object YamlTomlTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "yaml",
                displayName = "YAML / TOML",
                aliases = setOf("yml", "toml"),
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                if (ch == '#') {
                    val nl = text.indexOf('\n', i)
                    val close = if (nl >= 0) nl else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.Comment))
                    i = close
                    continue
                }
                if (ch == '"' || ch == '\'') {
                    val close = scanQuotedLiteral(text, i, ch)
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.StringLiteral))
                    i = close
                    continue
                }
                if (ch.isLetter() || ch == '_') {
                    var end = i + 1
                    while (end < len && (text[end].isLetterOrDigit() || text[end] in "_-")) end++
                    val word = text.substring(i, end)
                    if (end < len && (text[end] == ':' || text[end] == '=')) {
                        tokens.add(
                            SyntaxTokenRange(i..<end, SyntaxTokenCategory.PropertyOrPredicate),
                        )
                    } else if (word in setOf("true", "false", "null", "yes", "no")) {
                        tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.BooleanOrNull))
                    }
                    i = end
                    continue
                }
                if (ch.isDigit()) {
                    var end = i + 1
                    while (end < len && (text[end].isDigit() || text[end] == '.')) end++
                    tokens.add(SyntaxTokenRange(i..<end, SyntaxTokenCategory.NumberLiteral))
                    i = end
                    continue
                }
                i++
            }
            return tokens
        }
    }

    private object HtmlXmlTokenizer : SyntaxTokenizer {
        override val descriptor =
            SyntaxLanguageDescriptor(
                id = "html",
                displayName = "HTML / XML",
                aliases = setOf("xml", "svg", "xhtml"),
            )

        override fun tokenize(text: String): List<SyntaxTokenRange> {
            val tokens = ArrayList<SyntaxTokenRange>()
            var i = 0
            val len = text.length
            while (i < len) {
                if (text.startsWith("<!--", i)) {
                    val closeIdx = text.indexOf("-->", i + 4)
                    val close = if (closeIdx >= 0) closeIdx + 3 else len
                    tokens.add(SyntaxTokenRange(i..<close, SyntaxTokenCategory.Comment))
                    i = close
                    continue
                }
                if (text[i] == '<') {
                    val closeIdx = text.indexOf('>', i + 1)
                    if (closeIdx > i) {
                        var cursor = i + 1
                        if (cursor < closeIdx && text[cursor] == '/') cursor++
                        val tagStart = cursor
                        while (
                            cursor < closeIdx &&
                                (text[cursor].isLetterOrDigit() || text[cursor] in ":_-")
                        ) cursor++
                        if (cursor > tagStart) {
                            tokens.add(SyntaxTokenRange(i..<cursor, SyntaxTokenCategory.Keyword))
                        }
                        while (cursor < closeIdx) {
                            val c = text[cursor]
                            if (c == '"' || c == '\'') {
                                val strClose =
                                    scanQuotedLiteral(text, cursor, c).coerceAtMost(closeIdx)
                                tokens.add(
                                    SyntaxTokenRange(
                                        cursor..<strClose,
                                        SyntaxTokenCategory.StringLiteral,
                                    ),
                                )
                                cursor = strClose
                            } else if (c.isLetter()) {
                                val attrStart = cursor
                                while (
                                    cursor < closeIdx &&
                                        (text[cursor].isLetterOrDigit() || text[cursor] in ":_-")
                                ) cursor++
                                tokens.add(
                                    SyntaxTokenRange(
                                        attrStart..<cursor,
                                        SyntaxTokenCategory.PropertyOrPredicate,
                                    ),
                                )
                            } else {
                                cursor++
                            }
                        }
                        tokens.add(
                            SyntaxTokenRange(closeIdx..closeIdx, SyntaxTokenCategory.Keyword),
                        )
                        i = closeIdx + 1
                        continue
                    }
                }
                i++
            }
            return tokens
        }
    }

    private fun scanQuotedLiteral(text: String, startIdx: Int, quoteChar: Char): Int {
        var i = startIdx + 1
        while (i < text.length) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] == quoteChar) {
                return i + 1
            }
            i++
        }
        return text.length
    }
}
