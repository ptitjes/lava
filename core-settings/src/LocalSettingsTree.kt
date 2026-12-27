package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.Serializable

/**
 * Node in a [LocalSettingsTree] for non-replicated local-only settings.
 *
 * Keyed by exact path segments so segments containing `"/"` never collide.
 */
@Serializable
public sealed interface LocalSettingsNode {
    @Serializable public data class Leaf(public val value: SettingValue) : LocalSettingsNode

    @Serializable
    public data class Object(
        public val entries: MutableMap<String, LocalSettingsNode> = LinkedHashMap(),
    ) : LocalSettingsNode

    @Serializable
    public data class Set(
        public val items: MutableSet<SettingValue> = LinkedHashSet(),
    ) : LocalSettingsNode
}

/** Lightweight non-CRDT tree for local-only settings persisted in `DurableStore`. */
@Serializable
internal data class LocalSettingsTree(
    public val root: LocalSettingsNode.Object = LocalSettingsNode.Object(),
) {
    public fun getNode(path: List<String>): LocalSettingsNode? {
        var current: LocalSettingsNode = root
        for (segment in path) {
            val obj = current as? LocalSettingsNode.Object ?: return null
            current = obj.entries[segment] ?: return null
        }
        return current
    }

    public fun getLeaf(path: List<String>): SettingValue? =
        (getNode(path) as? LocalSettingsNode.Leaf)?.value

    public fun getSet(path: List<String>): kotlin.collections.Set<SettingValue>? =
        (getNode(path) as? LocalSettingsNode.Set)?.items?.toSet()

    public fun getObjectKeys(path: List<String>): kotlin.collections.Set<String>? =
        (getNode(path) as? LocalSettingsNode.Object)?.entries?.keys?.toSet()

    public fun hasSubtree(path: List<String>): Boolean = getNode(path) != null

    public fun setLeaf(path: List<String>, value: SettingValue) {
        require(path.isNotEmpty()) { "Path must not be empty" }
        var current = root
        for (i in 0 until path.lastIndex) {
            val segment = path[i]
            val next =
                (current.entries[segment] as? LocalSettingsNode.Object)
                    ?: LocalSettingsNode.Object().also { current.entries[segment] = it }
            current = next
        }
        current.entries[path.last()] = LocalSettingsNode.Leaf(value)
    }

    public fun removeKey(path: List<String>) {
        require(path.isNotEmpty()) { "Path must not be empty" }
        var current: LocalSettingsNode.Object = root
        for (i in 0 until path.lastIndex) {
            val next = current.entries[path[i]] as? LocalSettingsNode.Object ?: return
            current = next
        }
        current.entries.remove(path.last())
    }

    public fun addToSet(path: List<String>, value: SettingValue) {
        require(path.isNotEmpty()) { "Path must not be empty" }
        var current = root
        for (i in 0 until path.lastIndex) {
            val segment = path[i]
            val next =
                (current.entries[segment] as? LocalSettingsNode.Object)
                    ?: LocalSettingsNode.Object().also { current.entries[segment] = it }
            current = next
        }
        val setNode =
            (current.entries[path.last()] as? LocalSettingsNode.Set)
                ?: LocalSettingsNode.Set().also { current.entries[path.last()] = it }
        setNode.items.add(value)
    }

    public fun removeFromSet(path: List<String>, value: SettingValue) {
        require(path.isNotEmpty()) { "Path must not be empty" }
        var current: LocalSettingsNode.Object = root
        for (i in 0 until path.lastIndex) {
            val next = current.entries[path[i]] as? LocalSettingsNode.Object ?: return
            current = next
        }
        val setNode = current.entries[path.last()] as? LocalSettingsNode.Set ?: return
        setNode.items.remove(value)
    }
}
