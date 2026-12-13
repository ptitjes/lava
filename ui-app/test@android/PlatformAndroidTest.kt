package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.di.AndroidAppGraphs
import java.nio.file.Files
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val PlatformAndroidTest by testSuite {
    test("reports a non-blank platform app graph.") {
        val (coreGraph, appGraph) = AndroidAppGraphs.createInMemoryDefault()
        coreGraph.start()
        try {
            assertTrue(coreGraph.peerId.isNotBlank())
            assertNotNull(appGraph.circuit)
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }

    test("bootstraps persistent AndroidAppGraphs asynchronously for a filesDir.") {
        val dir = Files.createTempDirectory("lava-android-files-dir").toFile().absolutePath
        val (coreGraph, appGraph) = AndroidAppGraphs.createForFilesDir(filesDir = dir)
        coreGraph.start()
        try {
            assertTrue(coreGraph.peerId.isNotBlank())
            assertNotNull(appGraph.circuit)
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }
}
