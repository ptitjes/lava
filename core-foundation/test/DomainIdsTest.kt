package io.github.ptitjes.lava.core.foundation

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

val DomainIdsTest by testSuite {
    test("DocId, RootId, and DocTypeId value class behavior and serialization") {
        val docId = DocId("doc-123")
        val rootId = RootId("root-456")
        val typeId = DocTypeId("text")

        assertEquals("doc-123", docId.value)
        assertEquals("doc-123", docId.toString())

        assertEquals("root-456", rootId.value)
        assertEquals("root-456", rootId.toString())

        assertEquals("text", typeId.value)
        assertEquals("text", typeId.toString())

        assertEquals(DocTypeId("text"), DocTypeIds.Text)
        assertEquals(DocTypeId("whiteboard"), DocTypeIds.Whiteboard)
        assertEquals(DocTypeId("canvas"), DocTypeIds.Canvas)
        assertEquals(DocTypeId("sheet"), DocTypeIds.Sheet)

        val json = Json
        assertEquals("\"doc-123\"", json.encodeToString(DocId.serializer(), docId))
        assertEquals(docId, json.decodeFromString(DocId.serializer(), "\"doc-123\""))

        assertEquals("\"root-456\"", json.encodeToString(RootId.serializer(), rootId))
        assertEquals(rootId, json.decodeFromString(RootId.serializer(), "\"root-456\""))

        assertEquals("\"text\"", json.encodeToString(DocTypeId.serializer(), typeId))
        assertEquals(typeId, json.decodeFromString(DocTypeId.serializer(), "\"text\""))
    }

    test("String.toReplicaId conversion") {
        val replicaId = "peer-abc".toReplicaId()
        assertEquals(ReplicaId("peer-abc"), replicaId)
    }
}
