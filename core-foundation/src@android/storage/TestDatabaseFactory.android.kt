package io.github.ptitjes.lava.core.foundation.storage

public actual object TestDatabaseFactory {
    public actual suspend fun openInMemoryDatabase(): LavaDatabase =
        LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH)

    public actual suspend fun openTempFileDatabase(prefix: String): TestTempDatabase =
        openNativeJvmTempFileDatabase(prefix)
}
