package io.github.ptitjes.lava.plugins.detekt

import io.gitlab.arturbosch.detekt.api.UnstableApi
import io.gitlab.arturbosch.detekt.cli.CliRunner
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.ModuleSources
import org.jetbrains.amper.plugins.TaskAction
import java.nio.file.Files
import java.nio.file.Path

@OptIn(UnstableApi::class)
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun runDetekt(
    moduleName: String,
    @Input sources: ModuleSources,
    @Input configFile: Path,
    @Input baselineFile: Path,
) {
    val existingSourceDirs = sources.sourceDirectories.filter { Files.exists(it) && Files.isDirectory(it) }
    if (existingSourceDirs.isEmpty()) return

    val args = mutableListOf<String>()
    args.add("--input")
    args.add(existingSourceDirs.joinToString(",") { it.toAbsolutePath().toString() })

    if (Files.exists(configFile)) {
        args.add("--config")
        args.add(configFile.toAbsolutePath().toString())
    }

    val createBaseline = System.getenv("DETEKT_CREATE_BASELINE")?.equals("true", ignoreCase = true) == true ||
        System.getProperty("detekt.create.baseline")?.equals("true", ignoreCase = true) == true

    if (createBaseline) {
        args.add("--create-baseline")
        args.add("--baseline")
        args.add(baselineFile.toAbsolutePath().toString())
    } else if (Files.exists(baselineFile)) {
        args.add("--baseline")
        args.add(baselineFile.toAbsolutePath().toString())
    }

    args.add("--build-upon-default-config")

    val result = CliRunner().run(args.toTypedArray())

    // Check for detekt errors (e.g., maxIssues exceeded, invalid config)
    val error = result.error
    if (error != null) {
        val message = error.message ?: "Detekt analysis failed"
        error("Detekt found issues in module '$moduleName': $message")
    }

    // Check for actual findings (code smells, style violations, etc.)
    // These are in result.container.findings, NOT in result.error
    val findings = result.container?.findings ?: emptyMap()
    val totalFindings = findings.values.fold(0) { acc, list -> acc + list.size }
    if (totalFindings > 0) {
        val summary = findings.map { (ruleSet, items) ->
            items.groupBy { it.issue.id }.map { (id, findings) ->
                "$id (${findings.size}x)"
            }.joinToString(", ")
        }.filter { it.isNotBlank() }.joinToString("; ")
        error("Detekt found $totalFindings issue(s) in module '$moduleName': $summary")
    }
}
