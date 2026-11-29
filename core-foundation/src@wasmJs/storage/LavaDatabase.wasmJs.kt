package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection

internal actual fun openDriverConnection(fileName: String): SQLiteConnection {
    throw UnsupportedOperationException("wasmJs SQLite driver will be implemented in issue #167")
}
