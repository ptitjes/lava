package io.github.ptitjes.lava.core.foundation.storage

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertContentEquals
import kotlin.test.assertNull
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

val KuiltDurableStoreAdapterTest by testSuite {
    test("SqliteKuiltDurableStoreAdapter reads, writes, and deletes via Kuilt DurableStore contract") {
        val database = TestDatabaseFactory.openInMemoryDatabase()
        try {
            val lavaStore = SqliteDurableStore(database)
            val kuiltStore = lavaStore.asKuiltDurableStore()

            val key1 = KuiltStoreKey("roots/r1/manifest.json")
            val key2 = KuiltStoreKey("docs/d1/content.crdt")

            assertNull(kuiltStore.read(key1))

            val bytes1 = byteArrayOf(1, 2, 3)
            val bytes2 = byteArrayOf(4, 5, 6)

            kuiltStore.write(key1, bytes1)
            kuiltStore.write(key2, bytes2)

            assertContentEquals(bytes1, kuiltStore.read(key1))
            assertContentEquals(bytes2, kuiltStore.read(key2))

            // Verify underlying Lava store contains the same data
            assertContentEquals(bytes1, lavaStore.read(DurableStoreKeys.rootTree(io.github.ptitjes.lava.core.foundation.RootId("r1")).let { StoreKey(key1.name, kotlinx.serialization.builtins.ByteArraySerializer()) }))

            kuiltStore.delete(key1)
            assertNull(kuiltStore.read(key1))
            assertContentEquals(bytes2, kuiltStore.read(key2))
        } finally {
            database.close()
        }
    }
}
