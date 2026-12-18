package io.github.ptitjes.lava.ui.editor

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createDynamicGraphFactory
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.InMemoryDurableStore

@BindingContainer
internal class FastTestBindings(
    private val userId: String = "local-user",
    private val documentEvictionTimeoutMs: Long = 0L,
    private val documentDebounceTimeoutMs: Long = 0L,
) {
    @SingleIn(CoreScope::class)
    @Provides
    fun provideFastCoreConfig(): CoreConfig =
        CoreConfig(
            documentEvictionTimeoutMs = documentEvictionTimeoutMs,
            documentDebounceTimeoutMs = documentDebounceTimeoutMs,
            userId = userId,
        )
}

internal suspend fun createTestCoreGraph(
    store: DurableStore = InMemoryDurableStore(),
    database: LavaDatabase? = null,
    peerId: String = "peer-default",
    loom: Loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId)),
    deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    personaStore: PersonaStore? = null,
    personaCache: PersonaCache? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    userId: String = "local-user",
    documentEvictionTimeoutMs: Long = 0L,
    documentDebounceTimeoutMs: Long = 0L,
    autoStart: Boolean = true,
): CoreGraph {
    val resolvedDatabase = database ?: LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH)
    val resolvedPersonaStore =
        personaStore ?: PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
    val resolvedPersonaCache =
        personaCache ?: PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
    val graph =
        createDynamicGraphFactory<CoreGraph.Factory>(
                FastTestBindings(
                    userId = userId,
                    documentEvictionTimeoutMs = documentEvictionTimeoutMs,
                    documentDebounceTimeoutMs = documentDebounceTimeoutMs,
                )
            )
            .create(
                store = store,
                database = resolvedDatabase,
                peerId = peerId,
                loom = loom,
                deviceKeyStore = deviceKeyStore,
                personaStore = resolvedPersonaStore,
                personaCache = resolvedPersonaCache,
                dispatcher = dispatcher,
                config =
                    CoreConfig(
                        documentEvictionTimeoutMs = documentEvictionTimeoutMs,
                        documentDebounceTimeoutMs = documentDebounceTimeoutMs,
                        userId = userId,
                    ),
            )
    if (autoStart) {
        graph.start()
    }
    return graph
}
