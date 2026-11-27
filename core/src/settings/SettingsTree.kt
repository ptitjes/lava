package io.github.ptitjes.lava.core.settings

import io.github.ptitjes.lava.core.document.util.crdt.LWWRegister
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.ORMap
import us.tractat.kuilt.crdt.ORSet
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Typed scalar or atomic-list value stored in [SettingsNode.Leaf]. */
@Serializable
public sealed interface SettingValue {
    @Serializable public data class Bool(public val value: Boolean) : SettingValue

    @Serializable public data class IntVal(public val value: Int) : SettingValue

    @Serializable public data class LongVal(public val value: Long) : SettingValue

    @Serializable public data class DoubleVal(public val value: Double) : SettingValue

    @Serializable public data class Str(public val value: String) : SettingValue

    @Serializable public data class ListVal(public val value: List<SettingValue>) : SettingValue

    @Serializable
    public data class ObjVal(public val value: Map<String, SettingValue>) : SettingValue

    @Serializable public data object Null : SettingValue
}

/**
 * Node in a [SettingsTree] CRDT.
 *
 * Cross-type conflicts resolve deterministically with fixed lattice precedence: `Object > Set >
 * Leaf`.
 */
@Serializable
public sealed interface SettingsNode : Quilted<SettingsNode> {
    @Serializable
    public data class Leaf(public val register: LWWRegister<SettingValue>) : SettingsNode {
        override fun piece(other: SettingsNode): SettingsNode =
            when (other) {
                is Leaf -> Leaf(register.piece(other.register))
                is Set,
                is Object -> other
            }

        override fun causalDots(): kotlin.collections.Set<Dot> = emptySet()

        override fun causalFloor(): VersionVector = VersionVector()

        public fun maxTimestamp(): Long = register.lamport
    }

    @Serializable
    public data class Object(public val entries: ORMap<String, SettingsNode> = ORMap.empty()) :
        SettingsNode {
        override fun piece(other: SettingsNode): SettingsNode =
            when (other) {
                is Object -> Object(entries.piece(other.entries))
                is Set,
                is Leaf -> this
            }

        override fun causalDots(): kotlin.collections.Set<Dot> = entries.causalDots()

        override fun causalFloor(): VersionVector = entries.causalFloor()

        public fun maxTimestamp(): Long {
            var max = 0L
            for (key in entries.keys) {
                val node = entries[key] ?: continue
                val childMax =
                    when (node) {
                        is Leaf -> node.maxTimestamp()
                        is Object -> node.maxTimestamp()
                        is Set -> 0L
                    }
                if (childMax > max) max = childMax
            }
            return max
        }
    }

    @Serializable
    public data class Set(public val items: ORSet<SettingValue> = ORSet.empty()) : SettingsNode {
        override fun piece(other: SettingsNode): SettingsNode =
            when (other) {
                is Set -> Set(items.piece(other.items))
                is Object -> other
                is Leaf -> this
            }

        override fun causalDots(): kotlin.collections.Set<Dot> = items.causalDots()

        override fun causalFloor(): VersionVector = items.causalFloor()
    }
}

/**
 * Custom [Quilted] CRDT for replicated user and device settings.
 *
 * Uses [ORMap] for nested objects, [LWWRegister] for scalar leaves, and [ORSet] for unordered sets,
 * with Hybrid Logical Clock (HLC) timestamps and [ReplicaId] tie-breaking.
 */
@Suppress("TooManyFunctions")
@Serializable
public data class SettingsTree(public val root: SettingsNode.Object = SettingsNode.Object()) :
    Quilted<SettingsTree> {

    override fun piece(other: SettingsTree): SettingsTree =
        SettingsTree(root.piece(other.root) as SettingsNode.Object)

    override fun causalDots(): kotlin.collections.Set<Dot> = root.causalDots()

    override fun causalFloor(): VersionVector = root.causalFloor()

    public fun maxTimestamp(): Long = root.maxTimestamp()

    public fun nextHlc(wallClockMs: Long): Long = maxOf(wallClockMs, maxTimestamp() + 1L)

    public fun getNode(path: List<String>): SettingsNode? {
        var current: SettingsNode = root
        for (segment in path) {
            val obj = current as? SettingsNode.Object ?: return null
            current = obj.entries[segment] ?: return null
        }
        return current
    }

    public fun getLeaf(path: List<String>): SettingValue? =
        (getNode(path) as? SettingsNode.Leaf)?.register?.value

    public fun getSet(path: List<String>): kotlin.collections.Set<SettingValue>? =
        (getNode(path) as? SettingsNode.Set)?.items?.elements

    public fun getObject(path: List<String>): Map<String, SettingsNode>? {
        val obj = (getNode(path) as? SettingsNode.Object) ?: return null
        return obj.entries.keys.mapNotNull { k -> obj.entries[k]?.let { k to it } }.toMap()
    }

    public fun setLeaf(
        replicaId: ReplicaId,
        path: List<String>,
        value: SettingValue,
        timestamp: Long,
    ): Patch<SettingsTree> {
        require(path.isNotEmpty()) { "Path must not be empty" }
        val leaf = SettingsNode.Leaf(LWWRegister(value, timestamp, replicaId))
        return Patch(SettingsTree(putAtPath(root, replicaId, path, 0, leaf)))
    }

    public fun removeKey(replicaId: ReplicaId, path: List<String>): Patch<SettingsTree> {
        require(path.isNotEmpty()) { "Path must not be empty" }
        return Patch(SettingsTree(removeAtPath(root, replicaId, path, 0)))
    }

    public fun addToSet(
        replicaId: ReplicaId,
        path: List<String>,
        value: SettingValue,
    ): Patch<SettingsTree> {
        require(path.isNotEmpty()) { "Path must not be empty" }
        val existingSet = (getNode(path) as? SettingsNode.Set)?.items ?: ORSet.empty()
        val setDelta = existingSet.add(replicaId, value).delta
        return Patch(SettingsTree(putAtPath(root, replicaId, path, 0, SettingsNode.Set(setDelta))))
    }

    public fun removeFromSet(
        replicaId: ReplicaId,
        path: List<String>,
        value: SettingValue,
    ): Patch<SettingsTree> {
        require(path.isNotEmpty()) { "Path must not be empty" }
        val existingSet =
            (getNode(path) as? SettingsNode.Set)?.items ?: return Patch(SettingsTree())
        val setDelta = existingSet.remove(value).delta
        return Patch(SettingsTree(putAtPath(root, replicaId, path, 0, SettingsNode.Set(setDelta))))
    }

    private fun putAtPath(
        current: SettingsNode.Object,
        replicaId: ReplicaId,
        path: List<String>,
        index: Int,
        value: SettingsNode,
    ): SettingsNode.Object {
        val key = path[index]
        if (index == path.lastIndex) {
            val deltaMap = current.entries.put(replicaId, key, value).delta
            return SettingsNode.Object(deltaMap)
        }
        val child = (current.entries[key] as? SettingsNode.Object) ?: SettingsNode.Object()
        val childDelta = putAtPath(child, replicaId, path, index + 1, value)
        val deltaMap = current.entries.put(replicaId, key, childDelta).delta
        return SettingsNode.Object(deltaMap)
    }

    private fun removeAtPath(
        current: SettingsNode.Object,
        replicaId: ReplicaId,
        path: List<String>,
        index: Int,
    ): SettingsNode.Object {
        val key = path[index]
        if (index == path.lastIndex) {
            val deltaMap = current.entries.remove(key).delta
            return SettingsNode.Object(deltaMap)
        }
        val child = (current.entries[key] as? SettingsNode.Object) ?: return SettingsNode.Object()
        val childDelta = removeAtPath(child, replicaId, path, index + 1)
        val deltaMap = current.entries.put(replicaId, key, childDelta).delta
        return SettingsNode.Object(deltaMap)
    }
}
