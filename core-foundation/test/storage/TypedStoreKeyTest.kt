package io.github.ptitjes.lava.core.foundation.storage

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.store.InMemoryDurableStore as KuiltInMemoryDurableStore
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

@Serializable
private data class TestPayload(
    val id: String,
    val count: Int,
    val tags: List<String>,
)

val TypedStoreKeyTest by testSuite {
    test("validates path is non-blank and relative.") {
        assertFailsWith<IllegalArgumentException> {
            TypedStoreKey("", String.serializer())
        }
        assertFailsWith<IllegalArgumentException> {
            TypedStoreKey("   ", String.serializer())
        }
        assertFailsWith<IllegalArgumentException> {
            TypedStoreKey("/absolute/path", String.serializer())
        }
        assertFailsWith<IllegalArgumentException> {
            TypedStoreKey(KuiltStoreKey("/absolute/path"), String.serializer())
        }

        val validKey = TypedStoreKey("relative/path/key.json", String.serializer())
        assertEquals("relative/path/key.json", validKey.path)
        assertEquals("relative/path/key.json", validKey.key.name)
    }

    test("implements equality and hashCode based on key.") {
        val key1 = TypedStoreKey("items/1", String.serializer())
        val key2 = TypedStoreKey(KuiltStoreKey("items/1"), String.serializer())
        val key3 = TypedStoreKey("items/2", String.serializer())

        assertEquals(key1, key2)
        assertEquals(key1.hashCode(), key2.hashCode())
        assertNotEquals(key1, key3)
        assertEquals("items/1", key1.toString())
    }

    test("encodes and decodes values via CBOR.") {
        val key = TypedStoreKey("payloads/test", TestPayload.serializer())
        val original = TestPayload(id = "p-123", count = 42, tags = listOf("alpha", "beta"))

        val encoded = key.encode(original)
        val decoded = key.decode(encoded)

        assertEquals(original, decoded)
    }

    test("reads, writes, and deletes typed values over Kuilt DurableStore.") {
        val store = KuiltInMemoryDurableStore()
        val key = TypedStoreKey("records/rec1", TestPayload.serializer())

        assertNull(store.read(key))

        val payload = TestPayload(id = "rec-1", count = 99, tags = listOf("t1", "t2"))
        store.write(key, payload)

        assertEquals(payload, store.read(key))

        // Underlying store has raw CBOR bytes
        val rawBytes = store.read(key.key)
        assertNotNull(rawBytes)
        assertContentEquals(key.encode(payload), rawBytes)

        store.delete(key)
        assertNull(store.read(key))
        assertNull(store.read(key.key))
    }

    test("reads, writes, and deletes typed values over SqliteDurableStore.") {
        val database = TestDatabaseFactory.openInMemoryDatabase()
        try {
            val store = SqliteDurableStore(database)
            val key = TypedStoreKey("settings/user", TestPayload.serializer())

            assertNull(store.read(key))

            val payload = TestPayload(id = "user-1", count = 1, tags = listOf("dark-mode"))
            store.write(key, payload)

            assertEquals(payload, store.read(key))

            // Overwrite
            val updated = TestPayload(id = "user-1", count = 2, tags = listOf("light-mode"))
            store.write(key, updated)
            assertEquals(updated, store.read(key))

            store.delete(key)
            assertNull(store.read(key))
        } finally {
            database.close()
        }
    }
}
