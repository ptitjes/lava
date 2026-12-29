package io.github.ptitjes.lava

/** Parsed command-line options for the desktop JVM application. */
internal data class DesktopCliOptions(
    val dataDir: String? = null,
    val multipleInstances: Boolean = false,
    val deepLinks: List<String> = emptyList(),
    val exportTo: String? = null,
    val importFrom: String? = null,
) {
    public companion object {
        private const val DATA_DIR_FLAG: String = "--data-dir"
        private const val EXPORT_TO_FLAG: String = "--export-to"
        private const val IMPORT_FROM_FLAG: String = "--import-from"
        private const val MULTIPLE_INSTANCES_FLAG: String = "--multiple-instances"
        private const val DEEP_LINK_SCHEME: String = "lava:"

        public fun parse(args: Array<String>): DesktopCliOptions = parse(args.asList())

        public fun parse(args: List<String>): DesktopCliOptions {
            var options = DesktopCliOptions()
            val deepLinks = mutableListOf<String>()
            var endOfOptions = false
            var index = 0

            while (index < args.size) {
                val arg = args[index]
                if (endOfOptions) {
                    if (arg.startsWith(DEEP_LINK_SCHEME)) deepLinks.add(arg)
                    index += 1
                    continue
                }
                if (arg == "--") {
                    endOfOptions = true
                    index += 1
                    continue
                }
                val (updated, consumed) = applyOption(options, deepLinks, args, index)
                options = updated
                index += consumed
            }

            require(options.exportTo == null || options.importFrom == null) {
                "Cannot specify both $EXPORT_TO_FLAG and $IMPORT_FROM_FLAG"
            }
            return options.copy(deepLinks = deepLinks.toList())
        }

        private fun applyOption(
            options: DesktopCliOptions,
            deepLinks: MutableList<String>,
            args: List<String>,
            index: Int,
        ): Pair<DesktopCliOptions, Int> {
            val arg = args[index]
            return when {
                arg == MULTIPLE_INSTANCES_FLAG -> options.copy(multipleInstances = true) to 1
                matchesFlag(arg, DATA_DIR_FLAG) -> {
                    val (value, consumed) = readFlagValue(args, index, DATA_DIR_FLAG)
                    options.copy(dataDir = value) to consumed
                }
                matchesFlag(arg, EXPORT_TO_FLAG) -> {
                    val (value, consumed) = readFlagValue(args, index, EXPORT_TO_FLAG)
                    options.copy(exportTo = value) to consumed
                }
                matchesFlag(arg, IMPORT_FROM_FLAG) -> {
                    val (value, consumed) = readFlagValue(args, index, IMPORT_FROM_FLAG)
                    options.copy(importFrom = value) to consumed
                }
                arg.startsWith(DEEP_LINK_SCHEME) -> {
                    deepLinks.add(arg)
                    options to 1
                }
                else -> options to 1
            }
        }

        private fun matchesFlag(arg: String, flag: String): Boolean =
            arg == flag || arg.startsWith("$flag=")

        private fun readFlagValue(args: List<String>, index: Int, flag: String): Pair<String, Int> {
            val arg = args[index]
            val prefix = "$flag="
            return if (arg.startsWith(prefix)) {
                val value = arg.removePrefix(prefix)
                require(value.isNotBlank()) { "Missing value for $flag" }
                value to 1
            } else {
                val next = args.getOrNull(index + 1)
                require(next != null && next.isNotBlank() && !next.startsWith("--")) {
                    "Missing value for $flag"
                }
                next to 2
            }
        }
    }
}
