package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.web.WebWorkerSQLiteDriver
import org.w3c.dom.Worker

private var sharedWorker: Worker? = null
private var sharedDriver: WebWorkerSQLiteDriver? = null

internal fun getOrCreateSharedWorker(): Worker {
    var worker = sharedWorker
    if (worker == null) {
        worker = createWorker("lava-sqlite-worker.mjs")
        sharedWorker = worker
    }
    return worker
}

internal fun getOrCreateSharedDriver(): WebWorkerSQLiteDriver {
    var driver = sharedDriver
    if (driver == null) {
        driver = WebWorkerSQLiteDriver(getOrCreateSharedWorker())
        sharedDriver = driver
    }
    return driver
}

internal actual suspend fun openDriverConnection(fileName: String): SQLiteConnection {
    return getOrCreateSharedDriver().open(fileName)
}

@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
internal fun createWorker(scriptUrl: String): Worker =
    js("new Worker(scriptUrl, { type: 'module' })")
