package io.github.ptitjes.lava.core.document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DocumentTypeRegistryTest by testSuite {

    testSuite("DocumentTypeRegistry resolution and fallback") {
        test("resolves standard document type handlers by DocTypeId") {
            val registry = DocumentTypeRegistry.INSTANCE

            val textHandler = registry.handlerFor(DocTypeIds.Text)
            assertEquals(DocTypeIds.Text, textHandler.docTypeId)
            assertEquals("txt", textHandler.defaultFileExtension)

            val mdHandler = registry.handlerFor(DocTypeIds.Markdown)
            assertEquals(DocTypeIds.Markdown, mdHandler.docTypeId)
            assertEquals("md", mdHandler.defaultFileExtension)

            val mdldHandler = registry.handlerFor(DocTypeIds.MarkdownLd)
            assertEquals(DocTypeIds.MarkdownLd, mdldHandler.docTypeId)
            assertEquals("mdld", mdldHandler.defaultFileExtension)

            val handlerFor = registry.handlerFor(DocTypeIds.MARKDOWN_LD)
            assertEquals(DocTypeIds.MarkdownLd, handlerFor.docTypeId)
        }

        test("resolves handler by file extension case-insensitively") {
            val registry = DocumentTypeRegistry.INSTANCE

            assertEquals(DocTypeIds.Text, registry.findByExtension("txt")?.docTypeId)
            assertEquals(DocTypeIds.Text, registry.findByExtension("TXT")?.docTypeId)
            assertEquals(DocTypeIds.Markdown, registry.findByExtension("md")?.docTypeId)
            assertEquals(DocTypeIds.MarkdownLd, registry.findByExtension("mdld")?.docTypeId)
            assertNull(registry.findByExtension("unknown_ext"))
        }

        test("falls back to markdown-ld for unknown docTypeId") {
            val registry = DocumentTypeRegistry.INSTANCE

            val fallback = registry.handlerFor("unknown-custom-type")
            assertNotNull(fallback)
            assertEquals(DocTypeIds.MarkdownLd, fallback.docTypeId)
        }

        test("exposes all registered handlers") {
            val registry = DocumentTypeRegistry.INSTANCE

            val all = registry.all
            assertTrue(all.any { it.docTypeId == DocTypeIds.Text })
            assertTrue(all.any { it.docTypeId == DocTypeIds.Markdown })
            assertTrue(all.any { it.docTypeId == DocTypeIds.MarkdownLd })
        }
    }
}
