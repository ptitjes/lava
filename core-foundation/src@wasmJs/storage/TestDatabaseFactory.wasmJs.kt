package io.github.ptitjes.lava.core.foundation.storage

public actual object TestDatabaseFactory {
    public actual suspend fun openInMemoryDatabase(): LavaDatabase {
        throw UnsupportedOperationException("wasmJs SQLite driver will be implemented in issue #167")
    }

    public actual suspend fun openTempFileDatabase(prefix: String): TestTempDatabase {
        throw UnsupportedOperationException("wasmJs SQLite driver will be implemented in issue #167")
    }
}
