package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val DesktopDataDirTest by testSuite {
    testSuite("DesktopDataDir.resolve") {
        test("prefers explicit dataDir over XDG_DATA_HOME and platform fallback.") {
            val resolved =
                DesktopDataDir.resolve(
                    explicitDataDir = "/tmp/lava-device-1",
                    env = { key -> if (key == "XDG_DATA_HOME") "/xdg/data" else null },
                    osName = "Linux",
                    userHome = "/home/alice",
                )

            assertEquals("/tmp/lava-device-1", resolved)
        }

        test("falls back to default directory when explicit dataDir is null.") {
            val resolved =
                DesktopDataDir.resolve(
                    explicitDataDir = null,
                    env = { key -> if (key == "XDG_DATA_HOME") "/custom/xdg/" else null },
                    osName = "Linux",
                    userHome = "/home/alice",
                )

            assertEquals("/custom/xdg/lava", resolved)
        }
    }

    testSuite("DesktopDataDir.default") {
        test("uses XDG_DATA_HOME/lava when XDG_DATA_HOME is non-blank.") {
            val resolved =
                DesktopDataDir.default(
                    env = { key -> if (key == "XDG_DATA_HOME") "/custom/xdg/" else null },
                    osName = "Linux",
                    userHome = "/home/alice",
                )

            assertEquals("/custom/xdg/lava", resolved)
        }

        test("falls back to ~/.local/share/lava on Linux when XDG_DATA_HOME is blank or unset.") {
            val resolvedUnset =
                DesktopDataDir.default(
                    env = { null },
                    osName = "Linux",
                    userHome = "/home/alice",
                )
            val resolvedBlank =
                DesktopDataDir.default(
                    env = { key -> if (key == "XDG_DATA_HOME") "   " else null },
                    osName = "Linux",
                    userHome = "/home/alice/",
                )

            assertEquals("/home/alice/.local/share/lava", resolvedUnset)
            assertEquals("/home/alice/.local/share/lava", resolvedBlank)
        }

        test("falls back to ~/Library/Application Support/lava on macOS.") {
            val resolved =
                DesktopDataDir.default(
                    env = { null },
                    osName = "Mac OS X",
                    userHome = "/Users/alice",
                )

            assertEquals("/Users/alice/Library/Application Support/lava", resolved)
        }

        test("falls back to LOCALAPPDATA/lava on Windows with home fallback.") {
            val resolvedLocalAppData =
                DesktopDataDir.default(
                    env = { key ->
                        if (key == "LOCALAPPDATA") "C:\\Users\\alice\\AppData\\Local\\" else null
                    },
                    osName = "Windows 11",
                    userHome = "C:\\Users\\alice",
                )
            val resolvedWithoutEnv =
                DesktopDataDir.default(
                    env = { null },
                    osName = "Windows 11",
                    userHome = "C:\\Users\\alice",
                )

            assertEquals("C:\\Users\\alice\\AppData\\Local/lava", resolvedLocalAppData)
            assertEquals("C:\\Users\\alice/AppData/Local/lava", resolvedWithoutEnv)
        }
    }
}
