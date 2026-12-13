package io.github.ptitjes.lava.core.foundation.storage

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

val InMemoryDurableStoreTest by testSuite {
    test("copies byte arrays defensively on write and read.") {
        val store = InMemoryDurableStore()
        val key = KuiltStoreKey("data/defensive")

        val writeBuffer = byteArrayOf(1, 2, 3)
        store.write(key, writeBuffer)

        // Mutating the written buffer after write does not change store content
        writeBuffer[0] = 99
        val readBuffer1 = store.read(key)
        assertContentEquals(byteArrayOf(1, 2, 3), readBuffer1)

        // Mutating the returned read buffer does not change store content
        readBuffer1?.set(0, 88)
        val readBuffer2 = store.read(key)
        assertContentEquals(byteArrayOf(1, 2, 3), readBuffer2)
    }

    test("reads, writes, deletes, and lists keys.") {
        val store = InMemoryDurableStore()
        val key1 = KuiltStoreKey("a/1")
        val key2 = KuiltStoreKey("a/2")
        val key3 = KuiltStoreKey("b/1")

        assertNull(store.read(key1))

        store.write(key1, byteArrayOf(1))
        store.write(key2, byteArrayOf(2))
        store.write(key3, byteArrayOf(3))

        assertEquals(listOf("a/1", "a/2", "b/1"), store.list())
        assertEquals(listOf("a/1", "a/2"), store.list("a/"))

        store.delete(key1)
        assertNull(store.read(key1))
        assertEquals(listOf("a/2", "b/1"), store.list())

        // Delete non-existent key is a no-op
        store.delete(key1)
        assertNull(store.read(key1))
    }
}
