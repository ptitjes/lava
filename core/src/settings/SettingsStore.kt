package io.github.ptitjes.lava.core.settings

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Patch

/** Scope for a settings slice, collection, or key. */
public sealed interface SettingsScope {
    /** Replicated across all enrolled devices of the user (`user/<slice>/...`). */
    public data object User : SettingsScope

    /** Replicated, scoped to a specific device (`device/<deviceId>/<slice>/...`). */
    public data class Device(public val deviceId: String) : SettingsScope

    /**
     * Stored strictly in local [io.github.ptitjes.lava.core.storage.DurableStore], never
     * replicated.
     */
    public data object LocalOnly : SettingsScope
}

/** Typed reactive handle to a `@Serializable` settings slice. */
public interface SettingsSlice<T> {
    public val state: StateFlow<T>

    public suspend fun update(transform: (T) -> T)
}

/** Typed reactive handle to a named/keyed entity collection with delete-wins semantics. */
public interface EntityCollectionSlice<T> {
    public val items: StateFlow<Map<String, T>>

    public suspend fun put(id: String, value: T)

    public suspend fun update(id: String, transform: (T) -> T)

    public suspend fun remove(id: String)
}

/** Direct 1-cell patch handle for high-frequency scalar toggles. */
public interface SettingKey<T> {
    public val state: StateFlow<T>

    public suspend fun set(value: T)
}

/**
 * Domain Store owning replicated `User Settings`, replicated `Device Settings`, and `Local-Only
 * Settings`.
 */
public interface SettingsStore : AutoCloseable {
    override fun close() {}

    public val patches: SharedFlow<Patch<SettingsTree>>

    public fun <T : Any> slice(
        name: String,
        serializer: KSerializer<T>,
        scope: SettingsScope = SettingsScope.User,
        migrate: ((RawSettingsReader) -> T)? = null,
    ): SettingsSlice<T>

    public fun <T : Any> entityCollection(
        name: String,
        serializer: KSerializer<T>,
        scope: SettingsScope = SettingsScope.User,
        migrate: ((id: String, RawSettingsReader) -> T)? = null,
    ): EntityCollectionSlice<T>

    public fun <T> key(
        path: List<String>,
        defaultValue: T,
        toSettingValue: (T) -> SettingValue,
        fromSettingValue: (SettingValue) -> T?,
        scope: SettingsScope = SettingsScope.User,
    ): SettingKey<T>

    public suspend fun encodeState(): ByteArray

    public suspend fun applyRemoteState(bytes: ByteArray)

    public suspend fun applyPatch(patch: Patch<SettingsTree>)

    public suspend fun pruneDevice(deviceId: String)
}
