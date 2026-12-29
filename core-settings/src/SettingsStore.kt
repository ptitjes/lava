package io.github.ptitjes.lava.core.settings

import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.VersionVector

/** Scope for a settings slice. */
public sealed interface SettingsScope {
    /** Replicated across all enrolled devices of the user (`user/<slice>/...`). */
    public data object User : SettingsScope

    /** Replicated, scoped to a specific device (`device/<deviceId>/<slice>/...`). */
    public data class Device(public val deviceId: String) : SettingsScope

    /**
     * Replicated, scoped to the current local device. Resolved internally by [SettingsStore] to
     * `Device(localDeviceId)`.
     */
    public data object CurrentDevice : SettingsScope

    /** Stored strictly in local [us.tractat.kuilt.store.DurableStore], never replicated. */
    public data object LocalOnly : SettingsScope
}

/** Allowed scope policy for a [SettingsKey]. */
public enum class SettingsScopePolicy {
    /** Only [SettingsScope.User] is permitted. */
    User,

    /** [SettingsScope.CurrentDevice] (default) and [SettingsScope.Device] are permitted. */
    Device,

    /** Only [SettingsScope.LocalOnly] is permitted. */
    LocalOnly,
}

/** Descriptor for a typed settings slice. */
public data class SettingsKey<T : Any>(
    public val name: String,
    public val serializer: KSerializer<T>,
    public val defaultValue: T,
    public val scopePolicy: SettingsScopePolicy = SettingsScopePolicy.User,
    public val serializersModule: SerializersModule = EmptySerializersModule(),
    public val migrate: ((RawSettingsReader) -> T?)? = null,
)

/** Typed reactive handle to a `@Serializable` settings slice. */
public interface SettingsSlice<T> {
    public val state: StateFlow<T>

    public suspend fun update(transform: (T) -> T)
}

/** Replaces the entire slice value. */
public suspend fun <T> SettingsSlice<T>.set(value: T) {
    update { value }
}

/** Returns a composable typed lens over a sub-value of this [SettingsSlice]. */
internal fun <T, U> SettingsSlice<T>.lens(
    get: (T) -> U,
    set: (T, U) -> T,
): SettingsSlice<U> =
    object : SettingsSlice<U> {
        override val state: StateFlow<U> = DerivedStateFlow(this@lens.state, get)

        override suspend fun update(transform: (U) -> U) {
            this@lens.update { current -> set(current, transform(get(current))) }
        }
    }

@OptIn(kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi::class)
private class DerivedStateFlow<T, U>(
    private val parent: StateFlow<T>,
    private val transform: (T) -> U,
) : StateFlow<U> {
    override val value: U
        get() = transform(parent.value)

    override val replayCache: List<U>
        get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<U>): Nothing {
        var hasLast = false
        var lastValue: Any? = null
        parent.collect { parentValue ->
            val mapped = transform(parentValue)
            if (!hasLast || mapped != lastValue) {
                hasLast = true
                lastValue = mapped
                collector.emit(mapped)
            }
        }
    }
}

/**
 * Domain Store owning replicated `User Settings`, replicated `Device Settings`, and `Local-Only
 * Settings`.
 */
public interface SettingsStore : AutoCloseable {
    override fun close() {}

    public val patches: SharedFlow<Patch<SettingsTree>>

    public fun <T : Any> slice(
        key: SettingsKey<T>,
        scope: SettingsScope? = null,
    ): SettingsSlice<T>

    public suspend fun encodeState(): ByteArray

    public suspend fun encodeStateWithWatermark(): Pair<ByteArray, CausalWatermark> =
        encodeState() to causalWatermark()

    public suspend fun causalWatermark(): CausalWatermark = CausalWatermark()

    public suspend fun causalFloor(): VersionVector = VersionVector.EMPTY

    public suspend fun applyRemoteState(bytes: ByteArray)

    public suspend fun applyRemoteStateWithSummary(
        bytes: ByteArray,
    ): Pair<Boolean, CausalWatermark> {
        applyRemoteState(bytes)
        return true to causalWatermark()
    }

    public suspend fun applyPatch(patch: Patch<SettingsTree>)

    public suspend fun pruneDevice(deviceId: String)
}
