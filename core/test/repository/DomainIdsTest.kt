package io.github.ptitjes.lava.core.repository
import io.github.ptitjes.lava.core.text.Text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.foundation.toRootId
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId

val DomainIdsTest by testSuite {
    testSuite("RootId") {
        test("wraps and unwraps underlying string value.") {
            val rootId = RootId("root-alpha")
            assertEquals("root-alpha", rootId.value)
            assertEquals("root-alpha", rootId.toString())
        }

        test("equality and comparison operate on value.") {
            val id1 = RootId("root-1")
            val id2 = RootId("root-1")
            val id3 = RootId("root-2")

            assertEquals(id1, id2)
            assertNotEquals(id1, id3)
            assertTrue(id1 < id3)
        }

        test("random() mints unique IDs with prefix.") {
            val r1 = RootId.random()
            val r2 = RootId.random()

            assertTrue(r1.value.startsWith("root-"))
            assertTrue(r2.value.startsWith("root-"))
            assertNotEquals(r1, r2)
        }

        test("toRootId() string extension converts to RootId.") {
            val rootId = "root-custom".toRootId()
            assertEquals(RootId("root-custom"), rootId)
        }

        test("serializes and deserializes as inline JSON primitive string.") {
            val rootId = RootId("root-xyz")
            val json = Json.encodeToString(RootId.serializer(), rootId)
            assertEquals("\"root-xyz\"", json)

            val decoded = Json.decodeFromString(RootId.serializer(), json)
            assertEquals(rootId, decoded)
        }
    }

    testSuite("DocId") {
        test("wraps and unwraps underlying string value.") {
            val docId = DocId("doc-123")
            assertEquals("doc-123", docId.value)
            assertEquals("doc-123", docId.toString())
        }

        test("equality and comparison operate on value.") {
            val id1 = DocId("doc-a")
            val id2 = DocId("doc-a")
            val id3 = DocId("doc-b")

            assertEquals(id1, id2)
            assertNotEquals(id1, id3)
            assertTrue(id1 < id3)
        }

        test("random() mints unique IDs with prefix.") {
            val d1 = DocId.random()
            val d2 = DocId.random()

            assertTrue(d1.value.startsWith("doc-"))
            assertTrue(d2.value.startsWith("doc-"))
            assertNotEquals(d1, d2)
        }

        test("mint and fromFugueId produce deterministic IDs.") {
            val replica = ReplicaId("rep1")
            val minted = DocId.mint(replica, 42L)
            assertEquals("doc-rep1-42", minted.value)

            val fugueId = FugueId(1L, replica, 42L)
            val fromFugue = DocId.fromFugueId(fugueId)
            assertEquals("doc-rep1-42", fromFugue.value)
        }

        test("toDocId() string extension converts to DocId.") {
            val docId = "doc-custom".toDocId()
            assertEquals(DocId("doc-custom"), docId)
        }

        test("serializes and deserializes as inline JSON primitive string.") {
            val docId = DocId("doc-456")
            val json = Json.encodeToString(DocId.serializer(), docId)
            assertEquals("\"doc-456\"", json)

            val decoded = Json.decodeFromString(DocId.serializer(), json)
            assertEquals(docId, decoded)
        }
    }

    testSuite("DocTypeId & DocTypeIds") {
        test("wraps and unwraps underlying string value.") {
            val typeId = DocTypeId("lava:type:markdown-ld")
            assertEquals("lava:type:markdown-ld", typeId.value)
            assertEquals("lava:type:markdown-ld", typeId.toString())
        }

        test("equality and comparison operate on value.") {
            val t1 = DocTypeId("lava:type:markdown")
            val t2 = DocTypeId("lava:type:markdown")
            val t3 = DocTypeId("lava:type:text")

            assertEquals(t1, t2)
            assertNotEquals(t1, t3)
        }

        test("provides standard typed constants on DocTypeIds and DocTypeId.") {
            assertEquals("lava:type:text", DocTypeIds.TEXT)
            assertEquals("lava:type:markdown", DocTypeIds.MARKDOWN)
            assertEquals("lava:type:markdown-ld", DocTypeIds.MARKDOWN_LD)

            assertEquals(DocTypeId(DocTypeIds.TEXT), DocTypeIds.Text)
            assertEquals(DocTypeId(DocTypeIds.MARKDOWN), DocTypeIds.Markdown)
            assertEquals(DocTypeId(DocTypeIds.MARKDOWN_LD), DocTypeIds.MarkdownLd)
        }

        test("toDocTypeId() string extension converts to DocTypeId.") {
            val typeId = "lava:type:custom".toDocTypeId()
            assertEquals(DocTypeId("lava:type:custom"), typeId)
        }

        test("serializes and deserializes as inline JSON primitive string.") {
            val typeId = DocTypeIds.MarkdownLd
            val json = Json.encodeToString(DocTypeId.serializer(), typeId)
            assertEquals("\"lava:type:markdown-ld\"", json)

            val decoded = Json.decodeFromString(DocTypeId.serializer(), json)
            assertEquals(typeId, decoded)
        }
    }
}
