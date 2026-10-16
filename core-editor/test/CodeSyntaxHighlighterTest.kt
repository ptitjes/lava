package io.github.ptitjes.lava.core.editor
import io.github.ptitjes.lava.core.text.TextRope

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.editor.syntax.CodeSyntaxHighlighter
import io.github.ptitjes.lava.core.editor.syntax.SyntaxHighlightingTextStyleProvider
import io.github.ptitjes.lava.core.editor.syntax.SyntaxTokenCategory
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val CodeSyntaxHighlighterTest by testSuite {

    testSuite("CodeSyntaxHighlighter 10 built-in languages and alias resolution") {
        test("resolves all 10 built-in languages and canonical aliases.") {
            val aliasesToIds = listOf(
                "kotlin" to "kotlin",
                "kt" to "kotlin",
                "kts" to "kotlin",
                "json" to "json",
                "jsonld" to "json",
                "json-ld" to "json",
                "turtle" to "turtle",
                "ttl" to "turtle",
                "sparql" to "turtle",
                "rq" to "turtle",
                "trig" to "turtle",
                "markdown" to "markdown",
                "md" to "markdown",
                "mdld" to "markdown",
                "markdown-ld" to "markdown",
                "sql" to "sql",
                "sqlite" to "sql",
                "postgresql" to "sql",
                "bash" to "bash",
                "sh" to "bash",
                "zsh" to "bash",
                "yaml" to "yaml",
                "yml" to "yaml",
                "toml" to "yaml",
                "html" to "html",
                "xml" to "html",
                "svg" to "html",
                "javascript" to "javascript",
                "js" to "javascript",
                "ts" to "javascript",
                "typescript" to "javascript",
                "python" to "python",
                "py" to "python",
            )

            assertEquals(10, CodeSyntaxHighlighter.supportedLanguages.size)
            for ((tag, expectedId) in aliasesToIds) {
                val resolved = CodeSyntaxHighlighter.resolveLanguage(tag)
                assertNotNull(resolved, "Expected language descriptor for '$tag'")
                assertEquals(expectedId, resolved.id)
                assertEquals(expectedId, CodeSyntaxHighlighter.normalizeLanguageTag(tag))
            }

            assertNull(CodeSyntaxHighlighter.resolveLanguage("unknown-custom-dsl"))
            assertTrue(CodeSyntaxHighlighter.tokenize("foo bar 123", "unknown-custom-dsl").isEmpty())
        }

        test("tokenizes Kotlin, JSON-LD, Turtle/SPARQL, Markdown/MD-LD, SQL, Bash, YAML, HTML, JS/TS, and Python.") {
            // 1. Kotlin (including multiline comment and annotation)
            val ktCode = """
                /* Block comment */
                @Serializable
                fun compute(x: Int): Boolean {
                    val msg = "Hello"
                    return x >= 42 && true
                }
            """.trimIndent()
            val ktTokens = CodeSyntaxHighlighter.tokenize(ktCode, "kt")
            val ktCategories = ktTokens.map { it.category }.toSet()
            assertTrue(SyntaxTokenCategory.Comment in ktCategories)
            assertTrue(SyntaxTokenCategory.AnnotationOrDirective in ktCategories)
            assertTrue(SyntaxTokenCategory.Keyword in ktCategories)
            assertTrue(SyntaxTokenCategory.TypeIdentifier in ktCategories)
            assertTrue(SyntaxTokenCategory.StringLiteral in ktCategories)
            assertTrue(SyntaxTokenCategory.NumberLiteral in ktCategories)
            assertTrue(SyntaxTokenCategory.BooleanOrNull in ktCategories)

            // 2. Turtle / SPARQL (IRIs, CURIEs, @prefix, literals, comments)
            val ttlCode = """
                @prefix ex: <http://example.org/> .
                # Turtle comment
                ex:Lava a ex:Project ;
                    ex:title "Lava CRDT"@en ;
                    ex:version "2"^^xsd:integer .
            """.trimIndent()
            val ttlTokens = CodeSyntaxHighlighter.tokenize(ttlCode, "ttl")
            val ttlCategories = ttlTokens.map { it.category }.toSet()
            assertTrue(SyntaxTokenCategory.AnnotationOrDirective in ttlCategories)
            assertTrue(SyntaxTokenCategory.IriOrCurie in ttlCategories)
            assertTrue(SyntaxTokenCategory.Comment in ttlCategories)
            assertTrue(SyntaxTokenCategory.StringLiteral in ttlCategories)

            // 3. JSON-LD (property keys, strings, numbers, booleans)
            val jsonCode = """{"@context": "https://schema.org", "name": "Lava", "count": 10, "active": true}"""
            val jsonTokens = CodeSyntaxHighlighter.tokenize(jsonCode, "json-ld")
            val jsonCategories = jsonTokens.map { it.category }.toSet()
            assertTrue(SyntaxTokenCategory.PropertyOrPredicate in jsonCategories)
            assertTrue(SyntaxTokenCategory.StringLiteral in jsonCategories)
            assertTrue(SyntaxTokenCategory.NumberLiteral in jsonCategories)
            assertTrue(SyntaxTokenCategory.BooleanOrNull in jsonCategories)

            // 4. SQL, Bash, YAML, HTML, JS, Python non-empty tokenization
            assertTrue(CodeSyntaxHighlighter.tokenize("SELECT id, name FROM docs WHERE id = 1 -- comment", "sql").isNotEmpty())
            assertTrue(CodeSyntaxHighlighter.tokenize("#!/bin/bash\nif [ -f \"a.txt\" ]; then echo 1; fi", "bash").isNotEmpty())
            assertTrue(CodeSyntaxHighlighter.tokenize("version: 2\nenabled: true # comment", "yaml").isNotEmpty())
            assertTrue(CodeSyntaxHighlighter.tokenize("<!-- comment --><div class=\"card\">Text</div>", "html").isNotEmpty())
            assertTrue(CodeSyntaxHighlighter.tokenize("const add = (a: number) => a + 1; // ts", "ts").isNotEmpty())
            assertTrue(CodeSyntaxHighlighter.tokenize("@decorator\ndef calc(x):\n    return None # py", "py").isNotEmpty())
            assertTrue(CodeSyntaxHighlighter.tokenize("# Heading {=ex:subj .ex:Class}\n[Alice] {+ex:alice}", "mdld").isNotEmpty())
        }

        test("SyntaxHighlightingTextStyleProvider highlights Stage 1 TextRope blocks.") {
            val doc = Text(replicaId = "peer-a")
            doc.edit(coalesce = false) {
                insert(0, "val answer = 42")
            }
            val provider = SyntaxHighlightingTextStyleProvider("kotlin")
            val runs = provider.provideStyledRuns(doc.currentView, doc.currentView.blocks.first())
            assertTrue(runs.syntaxTokens.any { it.category == SyntaxTokenCategory.Keyword })
            assertTrue(runs.syntaxTokens.any { it.category == SyntaxTokenCategory.NumberLiteral })
        }
    }
}
