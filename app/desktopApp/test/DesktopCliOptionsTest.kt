package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

val DesktopCliOptionsTest by testSuite {
    testSuite("DesktopCliOptions.parse") {
        test("returns defaults when no arguments are given.") {
            assertEquals(
                DesktopCliOptions(
                    dataDir = null,
                    multipleInstances = false,
                    deepLinks = emptyList(),
                ),
                DesktopCliOptions.parse(emptyArray()),
            )
        }

        test("parses --data-dir=<path>, --multiple-instances, and lava: deep links.") {
            val options =
                DesktopCliOptions.parse(
                    arrayOf(
                        "--data-dir=/tmp/lava-device-1",
                        "--multiple-instances",
                        "lava:root?id=abc",
                    ),
                )

            assertEquals(
                DesktopCliOptions(
                    dataDir = "/tmp/lava-device-1",
                    multipleInstances = true,
                    deepLinks = listOf("lava:root?id=abc"),
                ),
                options,
            )
        }

        test("supports separate --data-dir <path> argument form.") {
            val options =
                DesktopCliOptions.parse(
                    arrayOf("--multiple-instances", "--data-dir", "/tmp/lava-device-2"),
                )

            assertEquals("/tmp/lava-device-2", options.dataDir)
            assertTrue(options.multipleInstances)
        }

        test("uses the last --data-dir argument when specified multiple times.") {
            val options =
                DesktopCliOptions.parse(
                    arrayOf("--data-dir=/tmp/first", "--data-dir", "/tmp/second"),
                )

            assertEquals("/tmp/second", options.dataDir)
        }

        test("rejects missing or blank --data-dir values.") {
            assertFailsWith<IllegalArgumentException> {
                DesktopCliOptions.parse(arrayOf("--data-dir="))
            }
            assertFailsWith<IllegalArgumentException> {
                DesktopCliOptions.parse(arrayOf("--data-dir=   "))
            }
            assertFailsWith<IllegalArgumentException> {
                DesktopCliOptions.parse(arrayOf("--data-dir"))
            }
            assertFailsWith<IllegalArgumentException> {
                DesktopCliOptions.parse(arrayOf("--data-dir", "--multiple-instances"))
            }
        }

        test("stops parsing flags after -- while keeping positional lava: deep links.") {
            val options =
                DesktopCliOptions.parse(
                    arrayOf(
                        "lava:user?id=1",
                        "--",
                        "--multiple-instances",
                        "--data-dir=/tmp/ignored",
                        "lava:root?id=2",
                    ),
                )

            assertEquals(
                DesktopCliOptions(
                    dataDir = null,
                    multipleInstances = false,
                    deepLinks = listOf("lava:user?id=1", "lava:root?id=2"),
                ),
                options,
            )
        }

        test("ignores unknown flags so framework arguments pass through.") {
            val options =
                DesktopCliOptions.parse(
                    arrayOf("--unknown-flag", "--data-dir=/tmp/lava-device-3"),
                )

            assertEquals("/tmp/lava-device-3", options.dataDir)
        }
    }

    testSuite("DesktopCliOptions + DesktopDataDir + JvmAppGraphs.create integration") {
        test("creates lava.db inside the directory parsed from --data-dir=<path>.") {
            val dir = Files.createTempDirectory("lava-cli-data-dir-eq")
            try {
                val options =
                    DesktopCliOptions.parse(
                        arrayOf("--data-dir=${dir.toAbsolutePath()}", "--multiple-instances"),
                    )
                val (coreGraph, appGraph) =
                    JvmAppGraphs.create(
                        dataDir = DesktopDataDir.resolve(explicitDataDir = options.dataDir),
                    )
                try {
                    assertTrue(
                        Files.exists(dir.resolve("lava.db")),
                        "Expected lava.db to be created in --data-dir directory $dir",
                    )
                    assertTrue(appGraph.bootstrap.isFirstLaunch())
                } finally {
                    appGraph.close()
                    coreGraph.close()
                }
            } finally {
                dir.toFile().deleteRecursively()
            }
        }

        test("creates lava.db inside the directory parsed from --data-dir <path>.") {
            val dir = Files.createTempDirectory("lava-cli-data-dir-sep")
            try {
                val options =
                    DesktopCliOptions.parse(
                        arrayOf("--data-dir", dir.toAbsolutePath().toString()),
                    )
                val (coreGraph, appGraph) =
                    JvmAppGraphs.create(
                        dataDir = DesktopDataDir.resolve(explicitDataDir = options.dataDir),
                    )
                try {
                    assertTrue(
                        Files.exists(dir.resolve("lava.db")),
                        "Expected lava.db to be created in --data-dir directory $dir",
                    )
                    assertTrue(appGraph.bootstrap.isFirstLaunch())
                } finally {
                    appGraph.close()
                    coreGraph.close()
                }
            } finally {
                dir.toFile().deleteRecursively()
            }
        }

        test(
            "preserves first-launch onboarding state after reading appearance settings and restoring geometry.",
        ) {
            val dir = Files.createTempDirectory("lava-cli-first-launch")
            try {
                val options =
                    DesktopCliOptions.parse(
                        arrayOf("--data-dir=${dir.toAbsolutePath()}", "--multiple-instances"),
                    )
                val (coreGraph, appGraph) =
                    JvmAppGraphs.create(
                        dataDir = DesktopDataDir.resolve(explicitDataDir = options.dataDir),
                    )
                try {
                    val coordinator = appGraph.workbenchWindowCoordinator
                    val appearanceSlice = coreGraph.settingsStore.slice(AppearanceSettings.Key)
                    assertEquals(ThemeMode.SYSTEM, appearanceSlice.state.value.themeMode)

                    coordinator.restoreGeometry()
                    withContext(Dispatchers.Default) { delay(500) }

                    assertTrue(
                        appGraph.bootstrap.isFirstLaunch(),
                        "Expected first launch to remain true before onboarding completes",
                    )
                    assertFalse(
                        appGraph.bootstrap.hasPersistedIdentity(),
                        "Expected no persisted identity before onboarding completes",
                    )
                } finally {
                    appGraph.close()
                    coreGraph.close()
                }
            } finally {
                dir.toFile().deleteRecursively()
            }
        }
    }
}
