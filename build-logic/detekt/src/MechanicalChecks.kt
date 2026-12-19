/*
 * Copyright 2000-2025 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
 */

package org.jetbrains.amper.plugins.detekt

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

private data class MechanicalRule(
    val id: String,
    val suppressName: String,
    val regex: Regex,
    val includeTests: Boolean,
    val message: String,
)

private val MECHANICAL_RULES = listOf(
    MechanicalRule(
        id = "ForbiddenPrintln",
        suppressName = "ForbiddenPrintln",
        regex = Regex("""\bprintln\s*\("""),
        includeTests = true,
        message = "Do not leave debug println(...) calls in production or test code.",
    ),
    MechanicalRule(
        id = "ForbiddenThrowableCatch",
        suppressName = "TooGenericExceptionCaught",
        regex = Regex("""\bcatch\s*\([^)]*:\s*Throwable\b"""),
        includeTests = false,
        message =
            "Do not catch Throwable in production code (it swallows CancellationException and fatal Errors). " +
                "Catch Exception after rethrowing CancellationException, or suppress with " +
                "@Suppress(\"TooGenericExceptionCaught\") if genuinely required.",
    ),
    MechanicalRule(
        id = "ForbiddenUnconfinedDispatcher",
        suppressName = "ForbiddenUnconfinedDispatcher",
        regex = Regex("""\bDispatchers\.Unconfined\b"""),
        includeTests = false,
        message =
            "Do not use Dispatchers.Unconfined in production code; use an injected CoroutineDispatcher " +
                "(see docs/agents/coroutines.md).",
    ),
    MechanicalRule(
        id = "ForbiddenTestLoomBranching",
        suppressName = "ForbiddenTestLoomBranching",
        regex = Regex("""\b(?:is|as\??)\s+InMemoryMeshLoom\b"""),
        includeTests = false,
        message = "Do not type-check or cast Loom to InMemoryMeshLoom in production code.",
    ),
)

internal fun runMechanicalChecks(
    productionDirs: List<Path>,
    testDirs: List<Path>,
) {
    val violations = mutableListOf<String>()

    val prodFiles = collectKotlinFiles(productionDirs)
    val testFiles = collectKotlinFiles(testDirs)

    for (file in prodFiles) {
        checkFile(file, isTest = false, violations = violations)
    }
    for (file in testFiles) {
        checkFile(file, isTest = true, violations = violations)
    }

    if (violations.isNotEmpty()) {
        for (violation in violations) {
            println(violation)
        }
        error("Mechanical checks failed with ${violations.size} violation(s). See the log above for details.")
    }
}

private fun collectKotlinFiles(dirs: List<Path>): List<Path> =
    dirs.flatMap { dir ->
        Files.walk(dir).use { stream ->
            stream.filter { it.isRegularFile() && it.extension == "kt" }.toList()
        }
    }.distinct().sorted()

private fun checkFile(
    file: Path,
    isTest: Boolean,
    violations: MutableList<String>,
) {
    val rawText = file.readText()
    val rawLines = rawText.lines()
    val strippedLines = stripCommentsAndStrings(rawText).lines()

    val rules = if (isTest) MECHANICAL_RULES.filter { it.includeTests } else MECHANICAL_RULES
    for (rule in rules) {
        if (isFileSuppressed(rawText, rule.suppressName)) continue
        for ((index, line) in strippedLines.withIndex()) {
            if (rule.regex.containsMatchIn(line)) {
                if (!isLocallySuppressed(rawLines, index, rule.suppressName)) {
                    violations.add("${file}:${index + 1}: ${rule.id} - ${rule.message}")
                }
            }
        }
    }
}

private fun isFileSuppressed(rawText: String, suppressName: String): Boolean {
    val pattern = Regex("""@file:Suppress\([^)]*"${Regex.escape(suppressName)}"[^)]*\)""")
    return pattern.containsMatchIn(rawText)
}

private fun isLocallySuppressed(rawLines: List<String>, lineIndex: Int, suppressName: String): Boolean {
    val pattern = Regex("""@Suppress\([^)]*"${Regex.escape(suppressName)}"[^)]*\)""")
    val start = (lineIndex - 25).coerceAtLeast(0)
    for (i in lineIndex downTo start) {
        if (pattern.containsMatchIn(rawLines[i])) {
            return true
        }
    }
    return false
}

/**
 * Replaces comments (`//`, `/* */` including nested block comments) and string/char literals
 * (`"""..."""`, `"..."`, `'...'`) with spaces while preserving newlines so line numbers remain exact.
 */
internal fun stripCommentsAndStrings(source: String): String {
    val out = StringBuilder(source.length)
    var i = 0
    val n = source.length
    while (i < n) {
        val c = source[i]
        val next = if (i + 1 < n) source[i + 1] else '\u0000'
        when {
            // Line comment
            c == '/' && next == '/' -> {
                while (i < n && source[i] != '\n') {
                    out.append(' ')
                    i++
                }
            }
            // Block comment (supports Kotlin nested block comments)
            c == '/' && next == '*' -> {
                var depth = 1
                out.append("  ")
                i += 2
                while (i < n && depth > 0) {
                    if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                        depth++
                        out.append("  ")
                        i += 2
                    } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                        depth--
                        out.append("  ")
                        i += 2
                    } else {
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
            }
            // Triple-quoted raw string
            c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                out.append("   ")
                i += 3
                while (i < n) {
                    if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                        out.append("   ")
                        i += 3
                        break
                    }
                    out.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
            }
            // Regular string literal
            c == '"' -> {
                out.append(' ')
                i++
                while (i < n) {
                    val ch = source[i]
                    if (ch == '\\' && i + 1 < n) {
                        out.append("  ")
                        i += 2
                    } else if (ch == '"') {
                        out.append(' ')
                        i++
                        break
                    } else {
                        out.append(if (ch == '\n') '\n' else ' ')
                        i++
                    }
                }
            }
            // Character literal
            c == '\'' -> {
                out.append(' ')
                i++
                while (i < n) {
                    val ch = source[i]
                    if (ch == '\\' && i + 1 < n) {
                        out.append("  ")
                        i += 2
                    } else if (ch == '\'') {
                        out.append(' ')
                        i++
                        break
                    } else {
                        out.append(if (ch == '\n') '\n' else ' ')
                        i++
                    }
                }
            }
            else -> {
                out.append(c)
                i++
            }
        }
    }
    return out.toString()
}
