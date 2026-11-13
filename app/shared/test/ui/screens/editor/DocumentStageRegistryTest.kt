package io.github.ptitjes.lava.ui.screens.editor

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocTypeIds
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DocumentStageRegistryTest by testSuite {

    testSuite("DocumentStageRegistry resolution and fallback") {
        test("resolves standard document stage adapters by docTypeId") {
            val registry = DocumentStageRegistry.INSTANCE

            val textAdapter = registry.adapterFor(DocTypeIds.TEXT)
            assertEquals(DocTypeIds.TEXT, textAdapter.docTypeId)
            assertEquals("txt", textAdapter.defaultFileExtension)

            val mdAdapter = registry.adapterFor(DocTypeIds.MARKDOWN)
            assertEquals(DocTypeIds.MARKDOWN, mdAdapter.docTypeId)
            assertEquals("md", mdAdapter.defaultFileExtension)

            val mdldAdapter = registry.adapterFor(DocTypeIds.MARKDOWN_LD)
            assertEquals(DocTypeIds.MARKDOWN_LD, mdldAdapter.docTypeId)
            assertEquals("mdld", mdldAdapter.defaultFileExtension)

            val adapterFor = registry.adapterFor(DocTypeIds.MARKDOWN_LD)
            assertEquals(DocTypeIds.MARKDOWN_LD, adapterFor.docTypeId)
        }

        test("resolves stage adapter by file extension case-insensitively") {
            val registry = DocumentStageRegistry.INSTANCE

            assertEquals(DocTypeIds.TEXT, registry.findByExtension("txt")?.docTypeId)
            assertEquals(DocTypeIds.TEXT, registry.findByExtension("TXT")?.docTypeId)
            assertEquals(DocTypeIds.MARKDOWN, registry.findByExtension("md")?.docTypeId)
            assertEquals(DocTypeIds.MARKDOWN, registry.findByExtension("MARKDOWN")?.docTypeId)
            assertEquals(DocTypeIds.MARKDOWN_LD, registry.findByExtension("mdld")?.docTypeId)
            assertNull(registry.findByExtension("unknown_ext"))
        }

        test("falls back to markdown-ld for unknown docTypeId") {
            val registry = DocumentStageRegistry.INSTANCE

            val fallback = registry.adapterFor("unknown-custom-type")
            assertNotNull(fallback)
            assertEquals(DocTypeIds.MARKDOWN_LD, fallback.docTypeId)
        }

        test("exposes all registered stage adapters") {
            val registry = DocumentStageRegistry.INSTANCE

            val all = registry.all
            assertTrue(all.any { it.docTypeId == DocTypeIds.TEXT })
            assertTrue(all.any { it.docTypeId == DocTypeIds.MARKDOWN })
            assertTrue(all.any { it.docTypeId == DocTypeIds.MARKDOWN_LD })
        }
    }
}
