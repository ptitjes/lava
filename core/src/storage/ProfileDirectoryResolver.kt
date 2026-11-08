package io.github.ptitjes.lava.core.storage

/**
 * Resolves the persistent application profile directory according to the specification:
 * 1. Honors `--data-dir=<path>` (or `--data-dir <path>`) CLI arguments first.
 * 2. Falls back to `$XDG_DATA_HOME/lava` when `XDG_DATA_HOME` environment variable is non-blank.
 * 3. Defaults to standard platform user data directories:
 *     - Linux / Unix: `~/.local/share/lava`
 *     - macOS: `~/Library/Application Support/lava`
 *     - Windows: `%LOCALAPPDATA%/lava`
 *
 * Explicitly ignores `LAVA_DATA_DIR` and `XDG_DATA_DIRS`.
 */
public object ProfileDirectoryResolver {

    public fun resolve(
        args: Array<String> = emptyArray(),
        env: Map<String, String> = emptyMap(),
        osName: String = "",
        userHome: String = "",
        localAppData: String = "",
    ): String {
        // 1. CLI argument parsing: --data-dir=<path> or --data-dir <path>
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            if (arg.startsWith("--data-dir=")) {
                val value = arg.substringAfter("--data-dir=").trim()
                if (value.isNotEmpty()) return value
            } else if (arg == "--data-dir" && i + 1 < args.size) {
                val value = args[i + 1].trim()
                if (value.isNotEmpty()) return value
                i++
            }
            i++
        }

        // 2. $XDG_DATA_HOME/lava fallback
        val xdgDataHome = env["XDG_DATA_HOME"]?.trim()
        if (!xdgDataHome.isNullOrEmpty()) {
            return if (xdgDataHome.endsWith("/") || xdgDataHome.endsWith("\\")) {
                "${xdgDataHome}lava"
            } else {
                "$xdgDataHome/lava"
            }
        }

        // 3. Platform user data directory fallback
        val os = osName.lowercase()
        return when {
            os.contains("win") -> {
                val base =
                    when {
                        localAppData.isNotBlank() -> localAppData.trim()
                        env["LOCALAPPDATA"]?.isNotBlank() == true -> env["LOCALAPPDATA"]!!.trim()
                        userHome.isNotBlank() ->
                            "${userHome.trim().removeSuffix("\\").removeSuffix("/")}\\AppData\\Local"
                        else -> "C:\\Users\\Default\\AppData\\Local"
                    }
                if (base.endsWith("\\") || base.endsWith("/")) "${base}lava" else "$base\\lava"
            }
            os.contains("mac") || os.contains("darwin") -> {
                val home = userHome.trim().removeSuffix("/")
                "$home/Library/Application Support/lava"
            }
            else -> {
                // Linux and standard UNIX default
                val home = userHome.trim().removeSuffix("/")
                "$home/.local/share/lava"
            }
        }
    }
}
