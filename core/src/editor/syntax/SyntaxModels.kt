package io.github.ptitjes.lava.core.editor.syntax

import io.github.ptitjes.lava.core.editor.style.IntRangeAsPairSerializer
import kotlinx.serialization.Serializable

/**
 * Syntax token category for headless code syntax highlighting.
 */
@Serializable
public enum class SyntaxTokenCategory {
    Keyword,
    TypeIdentifier,
    FunctionCall,
    StringLiteral,
    NumberLiteral,
    BooleanOrNull,
    Comment,
    AnnotationOrDirective,
    PropertyOrPredicate,
    IriOrCurie,
    Operator,
    Punctuation,
}

/**
 * Block-local syntax token range produced by `CodeSyntaxHighlighter`.
 */
@Serializable
public data class SyntaxTokenRange(
    @Serializable(with = IntRangeAsPairSerializer::class)
    public val range: IntRange,
    public val category: SyntaxTokenCategory,
)

/**
 * Descriptor for a supported syntax highlighting language and its canonical aliases.
 */
@Serializable
public data class SyntaxLanguageDescriptor(
    public val id: String,
    public val displayName: String,
    public val aliases: Set<String> = emptySet(),
)
