package io.github.ptitjes.lava

/** Parsed command-line options for the desktop JVM application. */
internal data class DesktopCliOptions(
    val dataDir: String? = null,
    val multipleInstances: Boolean = false,
    val deepLinks: List<String> = emptyList(),
) {
    public companion object {
        private const val DATA_DIR_FLAG: String = "--data-dir"
        private const val DATA_DIR_PREFIX: String = "$DATA_DIR_FLAG="
        private const val MULTIPLE_INSTANCES_FLAG: String = "--multiple-instances"
        private const val DEEP_LINK_SCHEME: String = "lava:"

        public fun parse(args: Array<String>): DesktopCliOptions = parse(args.asList())

        public fun parse(args: List<String>): DesktopCliOptions {
            var dataDir: String? = null
            var multipleInstances = false
            val deepLinks = mutableListOf<String>()
            var endOfOptions = false
            var index = 0

            while (index < args.size) {
                val arg = args[index]
                if (endOfOptions) {
                    if (arg.startsWith(DEEP_LINK_SCHEME)) {
                        deepLinks.add(arg)
                    }
                    index += 1
                    continue
                }

                when {
                    arg == "--" -> {
                        endOfOptions = true
                        index += 1
                    }
                    arg == MULTIPLE_INSTANCES_FLAG -> {
                        multipleInstances = true
                        index += 1
                    }
                    arg.startsWith(DATA_DIR_PREFIX) -> {
                        val value = arg.removePrefix(DATA_DIR_PREFIX)
                        require(value.isNotBlank()) { "Missing value for $DATA_DIR_FLAG" }
                        dataDir = value
                        index += 1
                    }
                    arg == DATA_DIR_FLAG -> {
                        val next = args.getOrNull(index + 1)
                        require(next != null && next.isNotBlank() && !next.startsWith("--")) {
                            "Missing value for $DATA_DIR_FLAG"
                        }
                        dataDir = next
                        index += 2
                    }
                    arg.startsWith(DEEP_LINK_SCHEME) -> {
                        deepLinks.add(arg)
                        index += 1
                    }
                    else -> index += 1
                }
            }

            return DesktopCliOptions(
                dataDir = dataDir,
                multipleInstances = multipleInstances,
                deepLinks = deepLinks.toList(),
            )
        }
    }
}
