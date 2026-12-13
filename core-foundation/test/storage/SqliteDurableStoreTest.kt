package io.github.ptitjes.lava.core.foundation.storage

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ByteArraySerializer
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

private object R1Key : StoreKey<ByteArray>("roots/r1/manifest.json", ByteArraySerializer())
private object R2Key : StoreKey<ByteArray>("roots/r2/manifest.json", ByteArraySerializer())
private object D1Key : StoreKey<ByteArray>("docs/d1/content.crdt", ByteArraySerializer())
private object DeviceKey : StoreKey<ByteArray>("identity/device-key.enc", ByteArraySerializer())

val SqliteDurableStoreTest by testSuite {
    test("read, write upsert, delete, and deterministic sorted list in memory.") {
        val database = TestDatabaseFactory.openInMemoryDatabase()
        try {
            val store = SqliteDurableStore(database)

            assertNull(store.read(R1Key))
            assertEquals(emptyList(), store.list())

            val bytes1 = byteArrayOf(1, 2, 3)
            val bytes2 = byteArrayOf(4, 5, 6)
            val bytes3 = byteArrayOf(7, 8, 9)

            store.write(R2Key, bytes2)
            store.write(R1Key, bytes1)
            store.write(D1Key, bytes3)

            assertContentEquals(bytes1, store.read(R1Key))
            assertContentEquals(bytes2, store.read(R2Key))
            assertContentEquals(bytes3, store.read(D1Key))

            // Upsert overwrites existing key atomically
            val updatedBytes1 = byteArrayOf(10, 20, 30, 40)
            store.write(R1Key, updatedBytes1)
            assertContentEquals(updatedBytes1, store.read(R1Key))

            // Deterministic sorted list
            assertEquals(
                listOf(
                    "docs/d1/content.crdt",
                    "roots/r1/manifest.json",
                    "roots/r2/manifest.json",
                ),
                store.list(),
            )
            assertEquals(
                listOf(
                    "roots/r1/manifest.json",
                    "roots/r2/manifest.json",
                ),
                store.list("roots/"),
            )

            // Delete removes key
            store.delete(R1Key)
            assertNull(store.read(R1Key))
            assertEquals(
                listOf("roots/r2/manifest.json"),
                store.list("roots/"),
            )
        } finally {
            database.close()
        }
    }

    test("implements Kuilt raw byte DurableStore contract.") {
        val database = TestDatabaseFactory.openInMemoryDatabase()
        try {
            val store = SqliteDurableStore(database)
            val rawKey = KuiltStoreKey("raw/bytes.bin")

            // Read returns null when absent
            assertNull(store.read(rawKey))

            val rawData = byteArrayOf(1, 3, 3, 7)
            store.write(rawKey, rawData)
            assertContentEquals(rawData, store.read(rawKey))

            // Atomic upsert
            val updatedData = byteArrayOf(9, 9, 9, 9, 9)
            store.write(rawKey, updatedData)
            assertContentEquals(updatedData, store.read(rawKey))

            // Delete removes key
            store.delete(rawKey)
            assertNull(store.read(rawKey))

            // Delete on absent key is a no-op
            store.delete(rawKey)
            assertNull(store.read(rawKey))
        } finally {
            database.close()
        }
    }

    test("persists data across database close and reopen.") {
        val tempDb = TestDatabaseFactory.openTempFileDatabase("lava_durable_store_test_")
        try {
            var store = SqliteDurableStore(tempDb.database)

            val payload1 = byteArrayOf(101, 102, 103)
            val payload2 = byteArrayOf(104, 105, 106)
            val payload3 = byteArrayOf(107, 108, 109)

            store.write(R1Key, payload1)
            store.write(D1Key, payload2)
            store.write(DeviceKey, payload3)

            assertContentEquals(payload1, store.read(R1Key))
            assertContentEquals(payload2, store.read(D1Key))
            assertContentEquals(payload3, store.read(DeviceKey))
            assertTrue(tempDb.exists(), "Temp database file should exist")

            // Reopen database connection to the same file
            val reopenedDb = tempDb.reopenDatabase()
            store = SqliteDurableStore(reopenedDb)

            assertContentEquals(payload1, store.read(R1Key))
            assertContentEquals(payload2, store.read(D1Key))
            assertContentEquals(payload3, store.read(DeviceKey))

            assertEquals(
                listOf(
                    "docs/d1/content.crdt",
                    "identity/device-key.enc",
                    "roots/r1/manifest.json",
                ),
                store.list(),
            )

            // Mutate after reopen
            store.delete(D1Key)
            val updatedPayload3 = byteArrayOf(110, 111, 112)
            store.write(DeviceKey, updatedPayload3)

            assertNull(store.read(D1Key))
            assertContentEquals(updatedPayload3, store.read(DeviceKey))
            assertEquals(
                listOf(
                    "identity/device-key.enc",
                    "roots/r1/manifest.json",
                ),
                store.list(),
            )
        } finally {
            tempDb.cleanup()
        }
    }
}
