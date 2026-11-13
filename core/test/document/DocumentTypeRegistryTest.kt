package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocTypeIds
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DocumentTypeRegistryTest by testSuite {

    testSuite("DocumentTypeRegistry resolution and fallback") {
        test("resolves standard document type handlers by docTypeId") {
            val registry = DocumentTypeRegistry.INSTANCE

            val textHandler = registry.handlerFor(DocTypeIds.TEXT)
            assertEquals(DocTypeIds.TEXT, textHandler.docTypeId)
            assertEquals("txt", textHandler.defaultFileExtension)

            val mdHandler = registry.handlerFor(DocTypeIds.MARKDOWN)
            assertEquals(DocTypeIds.MARKDOWN, mdHandler.docTypeId)
            assertEquals("md", mdHandler.defaultFileExtension)

            val mdldHandler = registry.handlerFor(DocTypeIds.MARKDOWN_LD)
            assertEquals(DocTypeIds.MARKDOWN_LD, mdldHandler.docTypeId)
            assertEquals("mdld", mdldHandler.defaultFileExtension)

            val handlerFor = registry.handlerFor(DocTypeIds.MARKDOWN_LD)
            assertEquals(DocTypeIds.MARKDOWN_LD, handlerFor.docTypeId)
        }

        test("resolves handler by file extension case-insensitively") {
            val registry = DocumentTypeRegistry.INSTANCE

            assertEquals(DocTypeIds.TEXT, registry.findByExtension("txt")?.docTypeId)
            assertEquals(DocTypeIds.TEXT, registry.findByExtension("TXT")?.docTypeId)
            assertEquals(DocTypeIds.MARKDOWN, registry.findByExtension("md")?.docTypeId)
            assertEquals(DocTypeIds.MARKDOWN_LD, registry.findByExtension("mdld")?.docTypeId)
            assertNull(registry.findByExtension("unknown_ext"))
        }

        test("falls back to markdown-ld for unknown docTypeId") {
            val registry = DocumentTypeRegistry.INSTANCE

            val fallback = registry.handlerFor("unknown-custom-type")
            assertNotNull(fallback)
            assertEquals(DocTypeIds.MARKDOWN_LD, fallback.docTypeId)
        }

        test("exposes all registered handlers") {
            val registry = DocumentTypeRegistry.INSTANCE

            val all = registry.all
            assertTrue(all.any { it.docTypeId == DocTypeIds.TEXT })
            assertTrue(all.any { it.docTypeId == DocTypeIds.MARKDOWN })
            assertTrue(all.any { it.docTypeId == DocTypeIds.MARKDOWN_LD })
        }
    }
}
