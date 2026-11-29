package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

internal actual fun openDriverConnection(fileName: String): SQLiteConnection {
    val driver = BundledSQLiteDriver()
    return driver.open(fileName)
}
