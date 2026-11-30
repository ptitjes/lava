package io.github.ptitjes.lava.core.foundation.storage

import kotlin.js.Promise
import kotlin.random.Random
import kotlinx.coroutines.await
import org.w3c.dom.Worker

internal class WasmJsTestTempDatabase(
    override val path: String,
    private var activeDb: LavaDatabase?,
) : TestTempDatabase {
    override val database: LavaDatabase
        get() = activeDb ?: error("Database connection is currently closed on $path")

    override suspend fun exists(): Boolean {
        val worker = getOrCreateSharedWorker()
        return workerExists(worker, path).await().toBoolean()
    }

    override fun closeDatabase() {
        activeDb?.close()
        activeDb = null
    }

    override suspend fun reopenDatabase(): LavaDatabase {
        closeDatabase()
        val db = LavaDatabase.open(path)
        activeDb = db
        return db
    }

    override suspend fun cleanup() {
        closeDatabase()
        val worker = getOrCreateSharedWorker()
        workerUnlink(worker, path).await()
    }

    override fun close() {
        closeDatabase()
        val worker = getOrCreateSharedWorker()
        workerUnlink(worker, path)
    }
}

@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun workerExists(worker: Worker, fileName: String): Promise<JsBoolean> =
    js(
        """
        new Promise((resolve, reject) => {
            const id = Math.floor(Math.random() * 1000000000);
            function onMsg(e) {
                if (e.data && e.data.id === id) {
                    worker.removeEventListener('message', onMsg);
                    if (e.data.error) {
                        reject(new Error(e.data.error));
                    } else {
                        resolve(e.data.data ? !!e.data.data.exists : false);
                    }
                }
            }
            worker.addEventListener('message', onMsg);
            worker.postMessage({ id: id, data: { cmd: 'exists', fileName: fileName } });
        })
    """
    )

@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun workerUnlink(worker: Worker, fileName: String): Promise<JsAny?> =
    js(
        """
        new Promise((resolve, reject) => {
            const id = Math.floor(Math.random() * 1000000000);
            function onMsg(e) {
                if (e.data && e.data.id === id) {
                    worker.removeEventListener('message', onMsg);
                    if (e.data.error) {
                        reject(new Error(e.data.error));
                    } else {
                        resolve(e.data.data);
                    }
                }
            }
            worker.addEventListener('message', onMsg);
            worker.postMessage({ id: id, data: { cmd: 'unlink', fileName: fileName } });
        })
    """
    )

public actual object TestDatabaseFactory {
    public actual suspend fun openInMemoryDatabase(): LavaDatabase =
        LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH)

    public actual suspend fun openTempFileDatabase(prefix: String): TestTempDatabase {
        val randomSuffix = Random.nextLong().toString(16).trimStart('-')
        val fileName = "$prefix$randomSuffix.db"
        val db = LavaDatabase.open(fileName)
        return WasmJsTestTempDatabase(fileName, db)
    }
}
