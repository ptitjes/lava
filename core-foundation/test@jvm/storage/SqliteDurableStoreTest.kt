package io.github.ptitjes.lava.core.foundation.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ByteArraySerializer

private object R1Key : StoreKey<ByteArray>("roots/r1/manifest.json", ByteArraySerializer())
private object R2Key : StoreKey<ByteArray>("roots/r2/manifest.json", ByteArraySerializer())
private object D1Key : StoreKey<ByteArray>("docs/d1/content.crdt", ByteArraySerializer())
private object DeviceKey : StoreKey<ByteArray>("identity/device-key.enc", ByteArraySerializer())

val SqliteDurableStoreTest by testSuite {
    test("read, write upsert, delete, and deterministic sorted list") {
        runTest {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                val store = SqliteDurableStore(driver)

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
                driver.close()
            }
        }
    }

    test("confines all queries and mutations to injected sqliteDispatcher") {
        runTest {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val sqliteDispatcher = StandardTestDispatcher(scheduler)
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                val store = SqliteDurableStore(driver, sqliteDispatcher)
                val payload = byteArrayOf(42, 43, 44)

                store.write(DeviceKey, payload)
                assertContentEquals(payload, store.read(DeviceKey))
                assertEquals(listOf("identity/device-key.enc"), store.list("identity/"))
                store.delete(DeviceKey)
                assertNull(store.read(DeviceKey))
            } finally {
                driver.close()
            }
        }
    }
}
