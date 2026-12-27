package io.github.ptitjes.lava.ui.workbench.search

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val CommandPaletteCatalogTest by testSuite {
    testSuite("CommandPaletteCatalog") {
        test("filters commands by query and returns all defaults when empty.") {
            val filtered = CommandPaletteCatalog.filter("sidebar")
            assertTrue(filtered.any { it.id == "workbench:toggle-sidebar" })

            val all = CommandPaletteCatalog.filter("")
            assertEquals(CommandPaletteCatalog.DEFAULT_COMMANDS.size, all.size)
        }
    }
}
