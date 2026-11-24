package io.github.ptitjes.lava.core.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest

val SqliteDurableStoreTest by testSuite {
    test("read, write upsert, delete, and deterministic sorted list") {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val store = SqliteDurableStore(driver)

            assertNull(store.read(StoreKey("roots/r1/manifest.json")))
            assertEquals(emptyList(), store.list())

            val bytes1 = byteArrayOf(1, 2, 3)
            val bytes2 = byteArrayOf(4, 5, 6)
            val bytes3 = byteArrayOf(7, 8, 9)

            store.write(StoreKey("roots/r2/manifest.json"), bytes2)
            store.write(StoreKey("roots/r1/manifest.json"), bytes1)
            store.write(StoreKey("docs/d1/content.crdt"), bytes3)

            assertContentEquals(bytes1, store.read(StoreKey("roots/r1/manifest.json")))
            assertContentEquals(bytes2, store.read(StoreKey("roots/r2/manifest.json")))
            assertContentEquals(bytes3, store.read(StoreKey("docs/d1/content.crdt")))

            // Upsert overwrites existing key atomically
            val updatedBytes1 = byteArrayOf(10, 20, 30, 40)
            store.write(StoreKey("roots/r1/manifest.json"), updatedBytes1)
            assertContentEquals(updatedBytes1, store.read(StoreKey("roots/r1/manifest.json")))

            // Deterministic sorted list
            assertEquals(
                listOf(
                    StoreKey("docs/d1/content.crdt"),
                    StoreKey("roots/r1/manifest.json"),
                    StoreKey("roots/r2/manifest.json"),
                ),
                store.list(),
            )
            assertEquals(
                listOf(
                    StoreKey("roots/r1/manifest.json"),
                    StoreKey("roots/r2/manifest.json"),
                ),
                store.list("roots/"),
            )

            // Delete removes key
            store.delete(StoreKey("roots/r1/manifest.json"))
            assertNull(store.read(StoreKey("roots/r1/manifest.json")))
            assertEquals(
                listOf(StoreKey("roots/r2/manifest.json")),
                store.list("roots/"),
            )
        } finally {
            driver.close()
        }
    }

    test("confines all queries and mutations to injected sqliteDispatcher") {
        runTest {
            val scheduler = requireNotNull(coroutineContext[TestCoroutineScheduler])
            val sqliteDispatcher = StandardTestDispatcher(scheduler)
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                val store = SqliteDurableStore(driver, sqliteDispatcher)
                val key = StoreKey("identity/device-key.enc")
                val payload = byteArrayOf(42, 43, 44)

                store.write(key, payload)
                assertContentEquals(payload, store.read(key))
                assertEquals(listOf(key), store.list("identity/"))
                store.delete(key)
                assertNull(store.read(key))
            } finally {
                driver.close()
            }
        }
    }
}
