package io.github.ptitjes.lava.core.foundation.storage

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertNull
import us.tractat.kuilt.store.InMemoryDurableStore as KuiltInMemoryDurableStore
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

val PrefixedDurableStoreTest by testSuite {
    test("reads, writes, and deletes raw bytes with default kuilt/ prefix.") {
        val underlying = KuiltInMemoryDurableStore()
        val prefixed = PrefixedDurableStore(underlying)

        val key = KuiltStoreKey("personas/active")
        assertNull(prefixed.read(key))

        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        prefixed.write(key, bytes)

        assertContentEquals(bytes, prefixed.read(key))
        // Verify underlying store contains the raw bytes at "kuilt/personas/active"
        assertContentEquals(bytes, underlying.read(KuiltStoreKey("kuilt/personas/active")))

        // Overwrite
        val updatedBytes = byteArrayOf(10, 20, 30)
        prefixed.write(key, updatedBytes)
        assertContentEquals(updatedBytes, prefixed.read(key))
        assertContentEquals(updatedBytes, underlying.read(KuiltStoreKey("kuilt/personas/active")))

        prefixed.delete(key)
        assertNull(prefixed.read(key))
        assertNull(underlying.read(KuiltStoreKey("kuilt/personas/active")))
    }

    test("namespaces keys with custom prefix and handles empty prefix.") {
        val underlying = KuiltInMemoryDurableStore()
        val customPrefixed = underlying.prefixed("app/cache/")

        val key = KuiltStoreKey("manifest.json")
        val data = byteArrayOf(42, 43, 44)

        customPrefixed.write(key, data)
        assertContentEquals(data, customPrefixed.read(key))
        assertContentEquals(data, underlying.read(KuiltStoreKey("app/cache/manifest.json")))

        val noPrefix = underlying.prefixed("")
        val directKey = KuiltStoreKey("direct.bin")
        noPrefix.write(directKey, data)
        assertContentEquals(data, noPrefix.read(directKey))
        assertContentEquals(data, underlying.read(KuiltStoreKey("direct.bin")))
    }

    test("returns null on missing key and delete on missing key is a no-op.") {
        val underlying = KuiltInMemoryDurableStore()
        val prefixed = PrefixedDurableStore(underlying)

        val missingKey = KuiltStoreKey("does/not/exist")
        assertNull(prefixed.read(missingKey))

        // Deleting non-existent key should not throw
        prefixed.delete(missingKey)
        assertNull(prefixed.read(missingKey))
    }
}
