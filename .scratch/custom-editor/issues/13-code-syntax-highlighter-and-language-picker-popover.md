# 13: Cross-Stage Code Block Syntax Highlighting and CodeLanguagePickerPopover

**What to build:** Provide a headless, pure-Kotlin Multiplatform `CodeSyntaxHighlighter` in `core` supporting 10 built-in languages and canonical aliases mapped to `LavaColors` Dark/Light syntax tokens, integrate whole-block syntax highlighting for `BlockKind.CodeBlock(language)` (cached per `BlockId` in `IncrementalLayoutCache`) and optional per-line highlighting for Stage 1 plain text, and add the `CodeBlock` header bar with an anchored searchable `CodeLanguagePickerPopover` in `EditorMode.Edit` and static badge + interactive **Copy Code** button in `EditorMode.View`.

**Blocked by:** 12: Stage 2b — Markdown Editor Controller, Structural Keys, Two-Step Auto-Transforms, Toolbars, and Rich Block UI

**Status:** resolved

Type shapes from design specification (`ADR 0011` / `spec.md`):

```kotlin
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

@Serializable
public data class SyntaxTokenRange(
    public val range: IntRange,
    public val category: SyntaxTokenCategory,
)

@Serializable
public data class SyntaxLanguageDescriptor(
    public val id: String,
    public val displayName: String,
    public val aliases: Set<String> = emptySet(),
)

public object CodeSyntaxHighlighter {
    public val supportedLanguages: List<SyntaxLanguageDescriptor>
    public fun resolveLanguage(languageTag: String): SyntaxLanguageDescriptor?
    public fun normalizeLanguageTag(languageTag: String): String
    public fun tokenize(text: String, languageTag: String): List<SyntaxTokenRange>
}
```

- [x] `CodeSyntaxHighlighter` is implemented in pure Kotlin Multiplatform in `core` with deterministic linear-time tokenizers and alias resolution for `kotlin` (`kt`, `kts`), `json`/`jsonld` (`json-ld`, `jsonl`), `turtle`/`sparql` (`ttl`, `trig`, `nt`, `nquads`, `rq`), `markdown`/`mdld` (`md`, `markdown-ld`), `sql` (`sqlite`, `postgresql`), `bash` (`sh`, `zsh`, `shell`, `console`), `yaml` (`yml`, `toml`), `html`/`xml` (`svg`, `xhtml`), `javascript`/`typescript` (`js`, `ts`, `jsx`, `tsx`), and `python` (`py`), returning `emptyList()` for unknown language tags.
- [x] `LavaColors.Dark` and `LavaColors.Light` define semantic syntax color tokens (`syntaxKeyword`, `syntaxType`, `syntaxFunction`, `syntaxString`, `syntaxNumber`, `syntaxComment`, `syntaxAnnotation`, `syntaxProperty`, `syntaxPunctuation`) with zero magic color literals in UI composables.
- [x] `RichTextBlockStyleProvider` tokenizes the full text of `BlockKind.CodeBlock(language)` in a single pass (handling multi-line strings and block comments across bare `\n` lines and caching the resulting `BlockStyledRuns` in `IncrementalLayoutCache` per `BlockId`), and `SyntaxHighlightingTextStyleProvider` provides optional per-line highlighting for Stage 1 `TextRope`.
- [x] Every `BlockKind.CodeBlock(language)` renders a top header bar displaying the language badge and a **Copy Code** button: in `EditorMode.Edit`, clicking the language badge opens the anchored searchable `CodeLanguagePickerPopover` (via `EditorOverlayPositionProvider` and `ActiveEditorOverlay.CodeLanguagePicker`, supporting filtering by `id`/`displayName`/`aliases` and custom fence language tags, committing via `updateBlock`); in `EditorMode.View`, the language badge is static while **Copy Code** remains interactive.
- [x] `CodeSyntaxHighlighterTest` and `MdEditorUiTest` (covering code block highlighting and `CodeLanguagePickerPopover` in `Edit` vs `View` mode) pass.

## Resolution

### Summary of Changes
- Implemented headless pure-Kotlin `CodeSyntaxHighlighter`, `SyntaxTokenizer`, and `SyntaxHighlightingTextStyleProvider` in `core/src/editor/syntax/CodeSyntaxHighlighter.kt`, covering all 10 built-in language families and their canonical aliases.
- Added syntax highlighting color tokens (`syntaxKeyword`, `syntaxType`, `syntaxFunction`, `syntaxString`, `syntaxNumber`, `syntaxComment`, `syntaxAnnotation`, `syntaxProperty`, `syntaxPunctuation`) to `LavaColors.Dark` and `LavaColors.Light` and mapped `SyntaxTokenCategory` in `BlockTextCanvas`.
- Integrated whole-block `CodeSyntaxHighlighter` tokenization for `BlockKind.CodeBlock(language)` in `MarkdownStyleProvider` and `MdldStyleProvider`, and implemented `CodeBlockHeaderBar` and `CodeLanguagePickerPopover` (`app/shared/src/ui/screens/editor/popover/CodeLanguagePickerPopover.kt`) anchored via `EditorOverlayPositionProvider`.
- Verified with `CodeSyntaxHighlighterTest` and `MdEditorUiTest`.

### Key Files Touched
- `core/src/editor/syntax/CodeSyntaxHighlighter.kt` & `core/src/editor/syntax/SyntaxModels.kt`: Headless tokenizer registry and `SyntaxHighlightingTextStyleProvider`.
- `app/shared/src/ui/theme/LavaColors.kt` & `app/shared/src/ui/screens/editor/canvas/BlockTextCanvas.kt`: Syntax color tokens and `AnnotatedString` mapping.
- `app/shared/src/ui/screens/editor/popover/CodeLanguagePickerPopover.kt`: `CodeBlockHeaderBar` and `CodeLanguagePickerPopover`.
- `core/test/editor/CodeSyntaxHighlighterTest.kt` & `app/shared/test/ui/screens/editor/MdEditorUiTest.kt`: Verification suites.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*CodeSyntaxHighlighterTest*' ./kotlin test -m core -p jvm && TESTBALLOON_INCLUDE_PATTERNS='*MdEditorUiTest*' ./kotlin test -m shared -p jvm`
- Result: All tests in `CodeSyntaxHighlighterTest` and `MdEditorUiTest` passed.
