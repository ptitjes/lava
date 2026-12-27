package io.github.ptitjes.lava

/** Resolves the desktop JVM profile data directory per ADR-0015. */
internal object DesktopDataDir {
    /**
     * Resolves the effective profile data directory in priority order:
     * 1. Explicit [explicitDataDir] (from `--data-dir`).
     * 2. `$XDG_DATA_HOME/lava` when `XDG_DATA_HOME` is non-blank.
     * 3. Platform user data directory fallback (`~/.local/share/lava` on Linux,
     *    `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows).
     */
    public fun resolve(
        explicitDataDir: String? = null,
        env: (String) -> String? = System::getenv,
        osName: String = System.getProperty("os.name").orEmpty(),
        userHome: String = System.getProperty("user.home").orEmpty(),
    ): String =
        explicitDataDir
            ?: default(
                env = env,
                osName = osName,
                userHome = userHome,
            )

    /**
     * Resolves the default desktop JVM profile data directory per ADR-0015:
     * 1. `$XDG_DATA_HOME/lava` when `XDG_DATA_HOME` is non-blank.
     * 2. Platform user data directory fallback (`~/.local/share/lava` on Linux,
     *    `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows).
     */
    public fun default(
        env: (String) -> String? = System::getenv,
        osName: String = System.getProperty("os.name").orEmpty(),
        userHome: String = System.getProperty("user.home").orEmpty(),
    ): String {
        val xdgDataHome = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
        if (xdgDataHome != null) {
            return "${xdgDataHome.trimEnd('/', '\\')}/lava"
        }

        val normalizedHome = userHome.trimEnd('/', '\\')
        return when {
            osName.contains("mac", ignoreCase = true) ->
                "$normalizedHome/Library/Application Support/lava"
            osName.contains("win", ignoreCase = true) -> {
                val localAppData = env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                if (localAppData != null) {
                    "${localAppData.trimEnd('/', '\\')}/lava"
                } else {
                    "$normalizedHome/AppData/Local/lava"
                }
            }
            else -> "$normalizedHome/.local/share/lava"
        }
    }
}
