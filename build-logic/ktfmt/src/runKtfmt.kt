/*
 * Copyright 2000-2025 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
 */

package org.jetbrains.amper.plugins.ktfmt

import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread
import kotlin.io.path.createParentDirectories
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.pathString
import kotlin.io.path.writeText

@TaskAction
fun runKtfmtForCheck(
    @Input commonParameters: CommonRunKtfmtSettings,
    @Output outputReport: Path,
) = runKtfmt(
    commonParameters = commonParameters,
    outputReport = outputReport,
    checkOnly = true,
)

@TaskAction
fun runKtfmtForFormat(
    @Input commonParameters: CommonRunKtfmtSettings,
    @Output outputReport: Path,
) = runKtfmt(
    commonParameters = commonParameters,
    outputReport = outputReport,
    checkOnly = false,
)

private fun runKtfmt(
    commonParameters: CommonRunKtfmtSettings,
    outputReport: Path,
    checkOnly: Boolean,
) {
    val existingSourceDirs = commonParameters.sources.sourceDirectories
        .filter { it.isDirectory() }

    if (existingSourceDirs.isEmpty()) {
        outputReport.createParentDirectories()
        outputReport.writeText("No source directories found.\n")
        return
    }

    val kotlinFiles = existingSourceDirs.flatMap { dir ->
        Files.walk(dir).use { stream ->
            stream.filter { Files.isRegularFile(it) && (it.extension == "kt" || it.extension == "kts") }
                .map { it.toAbsolutePath().pathString }
                .toList()
        }
    }

    if (kotlinFiles.isEmpty()) {
        outputReport.createParentDirectories()
        outputReport.writeText("No Kotlin source files found to format/check.\n")
        return
    }

    outputReport.createParentDirectories()

    val args = mutableListOf<String>().apply {
        when (commonParameters.settings.style?.lowercase()) {
            "google" -> add("--google-style")
            "kotlinlang" -> add("--kotlinlang-style")
            "meta", null -> add("--meta-style")
            else -> add("--meta-style")
        }

        if (checkOnly) {
            add("--dry-run")
            add("--set-exit-if-changed")
        }

        if (!commonParameters.settings.removeUnusedImports) {
            add("--do-not-remove-unused-imports")
        }

        if (commonParameters.settings.editorConfig) {
            add("--enable-editorconfig")
        }

        if (commonParameters.settings.quiet) {
            add("--quiet")
        }

        addAll(kotlinFiles)
    }

    // Write arguments to an argument file to prevent potential command line length issues
    val argFile = outputReport.resolveSibling("${outputReport.fileName}.args.txt")
    argFile.createParentDirectories()
    argFile.writeText(args.joinToString("\n"))

    val javaExecutable = resolveJavaExecutable()
    val ktfmtCp = commonParameters.ktfmtClasspath.resolvedFiles.joinToString(File.pathSeparator)
    val commandLine = buildList {
        add(javaExecutable)
        add("--add-modules")
        add("jdk.compiler")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.comp=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.jvm=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.main=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.processing=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED")
        add("--add-opens=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED")
        add("-cp")
        add(ktfmtCp)
        add(KTFMT_MAIN_CLASS)
        add("@${argFile.pathString}")
    }

    val process = ProcessBuilder(commandLine)
        .redirectError(ProcessBuilder.Redirect.PIPE)
        .redirectOutput(ProcessBuilder.Redirect.PIPE)
        .start()

    val stdoutBuffer = StringBuilder()
    val stderrBuffer = StringBuilder()

    val outThread = thread {
        process.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                stdoutBuffer.appendLine(line)
                println(line)
            }
        }
    }

    val errThread = thread {
        process.errorStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                stderrBuffer.appendLine(line)
                System.err.println(line)
            }
        }
    }

    val exitCode = process.waitFor()
    outThread.join()
    errThread.join()

    val reportContent = buildString {
        appendLine("ktfmt execution finished with exitCode = $exitCode")
        if (stdoutBuffer.isNotEmpty()) {
            appendLine("STDOUT:")
            appendLine(stdoutBuffer.toString())
        }
        if (stderrBuffer.isNotEmpty()) {
            appendLine("STDERR:")
            appendLine(stderrBuffer.toString())
        }
    }
    outputReport.writeText(reportContent)

    if (checkOnly) {
        check(exitCode == 0) {
            val misformatted = stdoutBuffer.lines().filter { it.isNotBlank() }
            if (misformatted.isNotEmpty()) {
                "ktfmt found misformatted files:\n" +
                    misformatted.joinToString("\n") { "  - $it" } +
                    "\n\nRun './kotlin do ktfmtFormat' to reformat these files."
            } else {
                "ktfmt check failed with code = $exitCode. See the log above for details."
            }
        }
    } else {
        check(exitCode == 0) {
            "ktfmt format failed with code = $exitCode. See the log above for details."
        }
    }
}

private const val KTFMT_MAIN_CLASS = "org.jetbrains.kotlinx.ktfmt.cli.Main"

private fun resolveJavaExecutable(): String {
    val javaHome = System.getenv("JAVA_HOME")
    if (!javaHome.isNullOrBlank()) {
        val candidate = Path.of(javaHome, "bin", "java")
        if (Files.isExecutable(candidate)) {
            return candidate.toAbsolutePath().pathString
        }
    }
    val defaultJava = Path.of("/usr/bin/java")
    if (Files.isExecutable(defaultJava)) {
        return defaultJava.toAbsolutePath().pathString
    }
    return "java"
}
