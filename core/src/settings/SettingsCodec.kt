package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.getContextualDescriptor
import kotlinx.serialization.encoding.AbstractDecoder
import kotlinx.serialization.encoding.AbstractEncoder
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule

/**
 * Marks a settings property or nested group as local-only (stored in local DurableStore, never
 * replicated).
 */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class LocalOnly

/** Declares legacy fallback keys to check on read when the primary key is absent. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class FallbackKeys(public vararg val keys: String)

/**
 * Marks a nested object, map, set, or list property as atomic (stored as a single LWW leaf
 * [SettingValue.ObjVal] or [SettingValue.ListVal] instead of per-field CRDT nodes).
 */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Atomic

/**
 * Marks a `Map<K, V>` property as delete-wins (default for maps). Concurrent delete vs. edit
 * resolves as delete-wins via an `ORSet` of active keys (`$keys`).
 */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class DeleteWins

/** Marks a `Map<K, V>` or `Set<T>` property as add-wins (default for sets, opt-in for maps). */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class AddWins

/** Marks a `List<T>` property as an ordered list using fractional indexing instead of `@Atomic`. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class FractionalOrder

/** Marks the unique identity property of an element inside a `@FractionalOrder` list. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class ItemId

/**
 * Abstraction for reading raw [SettingValue]s from either replicated [SettingsTree] or local-only
 * storage.
 */
public interface RawSettingsReader {
    public fun getLeaf(path: List<String>, isLocalOnly: Boolean = false): SettingValue?

    public fun getSet(path: List<String>, isLocalOnly: Boolean = false): Set<SettingValue>?

    public fun getObjectKeys(path: List<String>, isLocalOnly: Boolean = false): Set<String>?

    public fun hasSubtree(path: List<String>, isLocalOnly: Boolean = false): Boolean
}

internal data class EncodedSettings(
    val replicated: Map<List<String>, SettingValue>,
    val localOnly: Map<List<String>, SettingValue>,
    val replicatedSets: Map<List<String>, Set<SettingValue>> = emptyMap(),
    val localOnlySets: Map<List<String>, Set<SettingValue>> = emptyMap(),
)

@OptIn(ExperimentalSerializationApi::class)
internal object SettingsDescriptorValidator {
    fun validate(
        descriptor: SerialDescriptor,
        serializersModule: SerializersModule = EmptySerializersModule(),
        forceLocalOnly: Boolean = false,
    ) {
        validateNode(
            descriptor = descriptor,
            serializersModule = serializersModule,
            path = emptyList(),
            inLocalOnly = forceLocalOnly,
            inAtomic = false,
            visited = mutableSetOf(),
        )
    }

    @Suppress("LongMethod")
    private fun validateNode(
        descriptor: SerialDescriptor,
        serializersModule: SerializersModule,
        path: List<String>,
        inLocalOnly: Boolean,
        inAtomic: Boolean,
        visited: MutableSet<SerialDescriptor>,
    ) {
        val resolved =
            if (descriptor.kind == SerialKind.CONTEXTUAL) {
                serializersModule.getContextualDescriptor(descriptor) ?: descriptor
            } else {
                descriptor
            }
        if (
            resolved.kind != StructureKind.CLASS &&
                resolved.kind != StructureKind.OBJECT &&
                resolved.kind != StructureKind.LIST &&
                resolved.kind != StructureKind.MAP &&
                resolved.kind != PolymorphicKind.SEALED
        ) {
            return
        }
        if (!visited.add(resolved)) return
        try {
            when (resolved.kind) {
                PolymorphicKind.SEALED ->
                    validateSealedNode(
                        resolved,
                        serializersModule,
                        path,
                        inLocalOnly,
                        inAtomic,
                        visited,
                    )
                StructureKind.LIST ->
                    validateElement(
                        elemDesc = resolved.getElementDescriptor(0),
                        annotations = emptyList(),
                        serializersModule = serializersModule,
                        path = path + "[]",
                        inLocalOnly = inLocalOnly,
                        inAtomic = inAtomic,
                        visited = visited,
                    )
                StructureKind.MAP ->
                    validateMapNode(
                        resolved,
                        serializersModule,
                        path,
                        inLocalOnly,
                        inAtomic,
                        visited,
                    )
                else ->
                    for (i in 0 until resolved.elementsCount) {
                        validateElement(
                            elemDesc = resolved.getElementDescriptor(i),
                            annotations = resolved.getElementAnnotations(i),
                            serializersModule = serializersModule,
                            path = path + resolved.getElementName(i),
                            inLocalOnly = inLocalOnly,
                            inAtomic = inAtomic,
                            visited = visited,
                        )
                    }
            }
        } finally {
            visited.remove(resolved)
        }
    }

    private fun validateMapNode(
        resolved: SerialDescriptor,
        serializersModule: SerializersModule,
        path: List<String>,
        inLocalOnly: Boolean,
        inAtomic: Boolean,
        visited: MutableSet<SerialDescriptor>,
    ) {
        validateMapKey(resolved.getElementDescriptor(0), serializersModule, path)
        validateElement(
            elemDesc = resolved.getElementDescriptor(1),
            annotations = emptyList(),
            serializersModule = serializersModule,
            path = path + "[]",
            inLocalOnly = inLocalOnly,
            inAtomic = inAtomic,
            visited = visited,
        )
    }

    private fun validateSealedNode(
        resolved: SerialDescriptor,
        serializersModule: SerializersModule,
        path: List<String>,
        inLocalOnly: Boolean,
        inAtomic: Boolean,
        visited: MutableSet<SerialDescriptor>,
    ) {
        for (subtypeDesc in resolved.getElementDescriptor(1).elementDescriptors) {
            validateNode(
                descriptor = subtypeDesc,
                serializersModule = serializersModule,
                path = path + subtypeDesc.serialName,
                inLocalOnly = inLocalOnly,
                inAtomic = inAtomic,
                visited = visited,
            )
        }
    }

    private fun validateElement(
        elemDesc: SerialDescriptor,
        annotations: List<Annotation>,
        serializersModule: SerializersModule,
        path: List<String>,
        inLocalOnly: Boolean,
        inAtomic: Boolean,
        visited: MutableSet<SerialDescriptor>,
    ) {
        val resolved =
            if (elemDesc.kind == SerialKind.CONTEXTUAL) {
                serializersModule.getContextualDescriptor(elemDesc) ?: elemDesc
            } else {
                elemDesc
            }
        val hasLocalOnly = annotations.any { it is LocalOnly }
        val hasAtomic = annotations.any { it is Atomic }
        val hasDeleteWins = annotations.any { it is DeleteWins }
        val hasAddWins = annotations.any { it is AddWins }
        val hasFractionalOrder = annotations.any { it is FractionalOrder }
        val effectiveLocalOnly = inLocalOnly || hasLocalOnly

        if (inAtomic && !inLocalOnly && hasLocalOnly) {
            throw IllegalArgumentException(
                "@LocalOnly cannot be nested inside an @Atomic subtree, replicated List/Set, " +
                    "or @Atomic Map at ${path.joinToString(".")}",
            )
        }

        if (hasAtomic) {
            validateAtomicAnnotation(resolved, path)
        }
        validateCollectionAnnotations(
            resolved = resolved,
            hasAtomic = hasAtomic,
            hasDeleteWins = hasDeleteWins,
            hasAddWins = hasAddWins,
            hasFractionalOrder = hasFractionalOrder,
            path = path,
        )
        if (hasFractionalOrder) {
            validateFractionalOrderElement(
                elemDesc = resolved.getElementDescriptor(0),
                serializersModule = serializersModule,
                path = path,
            )
        }

        val effectiveAtomic =
            inAtomic || hasAtomic || (resolved.kind == StructureKind.LIST && !hasFractionalOrder)
        validateNode(
            descriptor = resolved,
            serializersModule = serializersModule,
            path = path,
            inLocalOnly = effectiveLocalOnly,
            inAtomic = effectiveAtomic,
            visited = visited,
        )
    }

    private fun validateAtomicAnnotation(resolved: SerialDescriptor, path: List<String>) {
        val isNestedObj =
            (resolved.kind == StructureKind.CLASS || resolved.kind == StructureKind.OBJECT) &&
                !resolved.isInline
        if (
            !isNestedObj &&
                resolved.kind != StructureKind.LIST &&
                resolved.kind != StructureKind.MAP &&
                resolved.kind != PolymorphicKind.SEALED
        ) {
            throw IllegalArgumentException(
                "@Atomic can only be applied to nested objects, lists, sets, maps, or sealed types, " +
                    "found ${resolved.serialName} at ${path.joinToString(".")}",
            )
        }
    }

    private fun validateCollectionAnnotations(
        resolved: SerialDescriptor,
        hasAtomic: Boolean,
        hasDeleteWins: Boolean,
        hasAddWins: Boolean,
        hasFractionalOrder: Boolean,
        path: List<String>,
    ) {
        require(!(hasDeleteWins && hasAddWins)) {
            "@DeleteWins and @AddWins cannot be combined at ${path.joinToString(".")}"
        }
        require(!(hasAtomic && (hasDeleteWins || hasAddWins))) {
            "@Atomic cannot be combined with @DeleteWins or @AddWins at ${path.joinToString(".")}"
        }
        require(!(hasFractionalOrder && (hasAtomic || hasDeleteWins || hasAddWins))) {
            "@FractionalOrder cannot be combined with @Atomic, @DeleteWins, or @AddWins at ${path.joinToString(".")}"
        }
        val isSet = SettingsCodec.isSetDescriptor(resolved)
        val isList = resolved.kind == StructureKind.LIST && !isSet
        val isMap = resolved.kind == StructureKind.MAP
        require(!hasDeleteWins || isMap) {
            "@DeleteWins can only be applied to Map properties at ${path.joinToString(".")}"
        }
        require(!hasAddWins || isMap || isSet) {
            "@AddWins can only be applied to Map or Set properties at ${path.joinToString(".")}"
        }
        require(!hasFractionalOrder || isList) {
            "@FractionalOrder can only be applied to List properties at ${path.joinToString(".")}"
        }
    }

    private fun validateFractionalOrderElement(
        elemDesc: SerialDescriptor,
        serializersModule: SerializersModule,
        path: List<String>,
    ) {
        require(!elemDesc.isNullable) {
            "@FractionalOrder list element cannot be nullable at ${path.joinToString(".")}"
        }
        val resolved =
            if (elemDesc.kind == SerialKind.CONTEXTUAL) {
                serializersModule.getContextualDescriptor(elemDesc) ?: elemDesc
            } else {
                elemDesc
            }
        if (isScalarDescriptor(resolved, serializersModule)) {
            return
        }
        val isNestedObj =
            (resolved.kind == StructureKind.CLASS || resolved.kind == StructureKind.OBJECT) &&
                !resolved.isInline
        require(isNestedObj) {
            "@FractionalOrder list element must be a stringifiable scalar or data class with @ItemId, " +
                "found ${resolved.serialName} at ${path.joinToString(".")}"
        }
        val itemIdIndices =
            (0 until resolved.elementsCount).filter { idx ->
                resolved.getElementAnnotations(idx).any { it is ItemId }
            }
        require(itemIdIndices.size == 1) {
            "@FractionalOrder element ${resolved.serialName} must have exactly one @ItemId property, " +
                "found ${itemIdIndices.size} at ${path.joinToString(".")}"
        }
        val idIdx = itemIdIndices.single()
        val idDesc = resolved.getElementDescriptor(idIdx)
        require(!idDesc.isNullable && isScalarDescriptor(idDesc, serializersModule)) {
            "@ItemId property '${resolved.getElementName(idIdx)}' must be a non-nullable stringifiable scalar " +
                "at ${path.joinToString(".")}"
        }
    }

    private fun isScalarDescriptor(
        descriptor: SerialDescriptor,
        serializersModule: SerializersModule,
    ): Boolean {
        var current =
            if (descriptor.kind == SerialKind.CONTEXTUAL) {
                serializersModule.getContextualDescriptor(descriptor) ?: descriptor
            } else {
                descriptor
            }
        while (current.isInline) {
            current = current.getElementDescriptor(0)
        }
        return current.kind is kotlinx.serialization.descriptors.PrimitiveKind ||
            current.kind == SerialKind.ENUM
    }

    private fun validateMapKey(
        keyDesc: SerialDescriptor,
        serializersModule: SerializersModule,
        path: List<String>,
    ) {
        if (keyDesc.isNullable) {
            throw IllegalArgumentException(
                "Map key cannot be nullable at ${path.joinToString(".")}",
            )
        }
        var current =
            if (keyDesc.kind == SerialKind.CONTEXTUAL) {
                serializersModule.getContextualDescriptor(keyDesc) ?: keyDesc
            } else {
                keyDesc
            }
        while (current.isInline) {
            current = current.getElementDescriptor(0)
        }
        val isScalar =
            current.kind is kotlinx.serialization.descriptors.PrimitiveKind ||
                current.kind == SerialKind.ENUM
        if (!isScalar) {
            throw IllegalArgumentException(
                "Map key must be a stringifiable scalar (String, primitive, enum, or inline value class), " +
                    "found ${keyDesc.serialName} at ${path.joinToString(".")}",
            )
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal object SettingsCodec {
    internal const val PRESENT_KEY = "\$present"
    private const val TYPE_KEY = "\$type"
    private const val VARIANTS_KEY = "\$variants"
    private const val KEYS_KEY = "\$keys"
    private const val ITEMS_KEY = "\$items"
    internal const val ORDER_KEY = "\$order"

    internal fun isSetDescriptor(descriptor: SerialDescriptor): Boolean =
        descriptor.kind == StructureKind.LIST &&
            (descriptor.serialName == "kotlin.collections.LinkedHashSet" ||
                descriptor.serialName == "kotlin.collections.HashSet")

    private fun isNestedObject(descriptor: SerialDescriptor): Boolean =
        (descriptor.kind == StructureKind.CLASS || descriptor.kind == StructureKind.OBJECT) &&
            !descriptor.isInline

    private fun isSealed(descriptor: SerialDescriptor): Boolean =
        descriptor.kind == PolymorphicKind.SEALED

    fun <T> encode(
        strategy: SerializationStrategy<T>,
        value: T,
        basePath: List<String>,
        forceLocalOnly: Boolean = false,
        serializersModule: SerializersModule = EmptySerializersModule(),
        previousEncoded: EncodedSettings? = null,
        previousReader: RawSettingsReader? = null,
    ): EncodedSettings {
        val replicated = LinkedHashMap<List<String>, SettingValue>()
        val localOnly = LinkedHashMap<List<String>, SettingValue>()
        val replicatedSets = LinkedHashMap<List<String>, Set<SettingValue>>()
        val localOnlySets = LinkedHashMap<List<String>, Set<SettingValue>>()
        val encoder =
            SettingsTreeEncoder(
                basePath = basePath,
                forceLocalOnly = forceLocalOnly,
                replicated = replicated,
                localOnly = localOnly,
                replicatedSets = replicatedSets,
                localOnlySets = localOnlySets,
                serializersModule = serializersModule,
                previousEncoded = previousEncoded,
                previousReader = previousReader,
            )
        encoder.encodeSerializableValue(strategy, value)
        return EncodedSettings(
            replicated = replicated,
            localOnly = localOnly,
            replicatedSets = replicatedSets,
            localOnlySets = localOnlySets,
        )
    }

    fun <T> decode(
        strategy: DeserializationStrategy<T>,
        reader: RawSettingsReader,
        basePath: List<String>,
        forceLocalOnly: Boolean = false,
        serializersModule: SerializersModule = EmptySerializersModule(),
        defaultEncoded: EncodedSettings? = null,
    ): T {
        val decoder =
            SettingsTreeDecoder(
                reader = reader,
                defaultEncoded = defaultEncoded,
                basePath = basePath,
                forceLocalOnly = forceLocalOnly,
                descriptor = strategy.descriptor,
                serializersModule = serializersModule,
            )
        return decoder.decodeSerializableValue(strategy)
    }

    @Suppress("TooManyFunctions")
    private class SettingsTreeEncoder(
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val replicated: MutableMap<List<String>, SettingValue>,
        private val localOnly: MutableMap<List<String>, SettingValue>,
        private val replicatedSets: MutableMap<List<String>, Set<SettingValue>>,
        private val localOnlySets: MutableMap<List<String>, Set<SettingValue>>,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
        private val previousEncoded: EncodedSettings? = null,
        private val previousReader: RawSettingsReader? = null,
    ) : AbstractEncoder() {

        private var pendingPath: List<String> = basePath
        private var pendingLocalOnly: Boolean = forceLocalOnly
        private var pendingAtomic: Boolean = false
        private var pendingAddWins: Boolean = false
        private var pendingFractionalOrder: Boolean = false
        private var pendingElemDesc: SerialDescriptor? = null

        private fun putValueAt(path: List<String>, value: SettingValue, isLocal: Boolean) {
            if (isLocal) {
                localOnly[path] = value
            } else {
                replicated[path] = value
            }
        }

        private fun putSetAt(path: List<String>, value: Set<SettingValue>, isLocal: Boolean) {
            if (isLocal) {
                localOnlySets[path] = value
            } else {
                replicatedSets[path] = value
            }
        }

        private fun putValue(value: SettingValue) {
            putValueAt(pendingPath, value, pendingLocalOnly)
        }

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
            val name = descriptor.getElementName(index)
            val annotations = descriptor.getElementAnnotations(index)
            pendingLocalOnly = forceLocalOnly || annotations.any { it is LocalOnly }
            pendingAtomic = annotations.any { it is Atomic }
            pendingAddWins = annotations.any { it is AddWins }
            pendingFractionalOrder = annotations.any { it is FractionalOrder }
            pendingPath = basePath + name
            pendingElemDesc = descriptor.getElementDescriptor(index)
            return true
        }

        override fun encodeNotNullMark() {
            val elemDesc = pendingElemDesc
            if (
                elemDesc != null &&
                    !pendingAtomic &&
                    (isNestedObject(elemDesc) || isSealed(elemDesc))
            ) {
                putValueAt(pendingPath + PRESENT_KEY, SettingValue.Bool(true), pendingLocalOnly)
            }
        }

        override fun encodeNull() {
            val elemDesc = pendingElemDesc
            if (
                elemDesc != null &&
                    !pendingAtomic &&
                    (isNestedObject(elemDesc) || isSealed(elemDesc))
            ) {
                putValueAt(pendingPath + PRESENT_KEY, SettingValue.Bool(false), pendingLocalOnly)
            } else {
                putValue(SettingValue.Null)
            }
        }

        @Suppress("LongMethod")
        override fun beginStructure(descriptor: SerialDescriptor) =
            when {
                pendingAtomic -> AtomicValueEncoder(serializersModule) { value -> putValue(value) }
                isSetDescriptor(descriptor) ->
                    SetTreeEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        replicatedSets = replicatedSets,
                        localOnlySets = localOnlySets,
                        serializersModule = serializersModule,
                    )
                descriptor.kind == StructureKind.MAP ->
                    MapTreeEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        addWins = pendingAddWins,
                        replicated = replicated,
                        localOnly = localOnly,
                        replicatedSets = replicatedSets,
                        localOnlySets = localOnlySets,
                        serializersModule = serializersModule,
                    )
                descriptor.kind == StructureKind.LIST && pendingFractionalOrder ->
                    FractionalOrderListEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        replicatedSets = replicatedSets,
                        localOnlySets = localOnlySets,
                        serializersModule = serializersModule,
                        previousEncoded = previousEncoded,
                        previousReader = previousReader,
                    )
                descriptor.kind == StructureKind.LIST ->
                    AtomicValueEncoder(serializersModule) { value -> putValue(value) }
                isSealed(descriptor) ->
                    SealedVariantEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        replicatedSets = replicatedSets,
                        localOnlySets = localOnlySets,
                        serializersModule = serializersModule,
                    )
                isNestedObject(descriptor) ->
                    SettingsTreeEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        replicatedSets = replicatedSets,
                        localOnlySets = localOnlySets,
                        serializersModule = serializersModule,
                        previousEncoded = previousEncoded,
                        previousReader = previousReader,
                    )
                else -> this
            }

        override fun encodeBoolean(value: Boolean) = putValue(SettingValue.Bool(value))

        override fun encodeByte(value: Byte) = putValue(SettingValue.IntVal(value.toInt()))

        override fun encodeShort(value: Short) = putValue(SettingValue.IntVal(value.toInt()))

        override fun encodeInt(value: Int) = putValue(SettingValue.IntVal(value))

        override fun encodeLong(value: Long) = putValue(SettingValue.LongVal(value))

        override fun encodeFloat(value: Float) = putValue(SettingValue.DoubleVal(value.toDouble()))

        override fun encodeDouble(value: Double) = putValue(SettingValue.DoubleVal(value))

        override fun encodeChar(value: Char) = putValue(SettingValue.Str(value.toString()))

        override fun encodeString(value: String) = putValue(SettingValue.Str(value))

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) {
            putValue(SettingValue.Str(enumDescriptor.getElementName(index)))
        }
    }

    private class SealedVariantEncoder(
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val replicated: MutableMap<List<String>, SettingValue>,
        private val localOnly: MutableMap<List<String>, SettingValue>,
        private val replicatedSets: MutableMap<List<String>, Set<SettingValue>>,
        private val localOnlySets: MutableMap<List<String>, Set<SettingValue>>,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractEncoder() {
        private var lastType: String? = null

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean = true

        override fun encodeString(value: String) {
            lastType = value
            val target = if (forceLocalOnly) localOnly else replicated
            target[basePath + TYPE_KEY] = SettingValue.Str(value)
        }

        override fun beginStructure(descriptor: SerialDescriptor) =
            SettingsTreeEncoder(
                basePath = basePath + VARIANTS_KEY + checkNotNull(lastType),
                forceLocalOnly = forceLocalOnly,
                replicated = replicated,
                localOnly = localOnly,
                replicatedSets = replicatedSets,
                localOnlySets = localOnlySets,
                serializersModule = serializersModule,
            )
    }

    @Suppress("TooManyFunctions")
    private class ScalarKeyEncoder(
        override val serializersModule: SerializersModule,
        private val onKey: (String) -> Unit,
    ) : AbstractEncoder() {
        override fun encodeBoolean(value: Boolean) = onKey(value.toString())

        override fun encodeByte(value: Byte) = onKey(value.toString())

        override fun encodeShort(value: Short) = onKey(value.toString())

        override fun encodeInt(value: Int) = onKey(value.toString())

        override fun encodeLong(value: Long) = onKey(value.toString())

        override fun encodeFloat(value: Float) = onKey(value.toString())

        override fun encodeDouble(value: Double) = onKey(value.toString())

        override fun encodeChar(value: Char) = onKey(value.toString())

        override fun encodeString(value: String) = onKey(value)

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) =
            onKey(enumDescriptor.getElementName(index))
    }

    @Suppress("TooManyFunctions")
    private class SetTreeEncoder(
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val replicated: MutableMap<List<String>, SettingValue>,
        private val localOnly: MutableMap<List<String>, SettingValue>,
        private val replicatedSets: MutableMap<List<String>, Set<SettingValue>>,
        private val localOnlySets: MutableMap<List<String>, Set<SettingValue>>,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractEncoder() {
        private val items = LinkedHashSet<SettingValue>()

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean = true

        override fun beginStructure(descriptor: SerialDescriptor) =
            AtomicValueEncoder(serializersModule) { items.add(it) }

        override fun encodeBoolean(value: Boolean) {
            items.add(SettingValue.Bool(value))
        }

        override fun encodeByte(value: Byte) {
            items.add(SettingValue.IntVal(value.toInt()))
        }

        override fun encodeShort(value: Short) {
            items.add(SettingValue.IntVal(value.toInt()))
        }

        override fun encodeInt(value: Int) {
            items.add(SettingValue.IntVal(value))
        }

        override fun encodeLong(value: Long) {
            items.add(SettingValue.LongVal(value))
        }

        override fun encodeFloat(value: Float) {
            items.add(SettingValue.DoubleVal(value.toDouble()))
        }

        override fun encodeDouble(value: Double) {
            items.add(SettingValue.DoubleVal(value))
        }

        override fun encodeChar(value: Char) {
            items.add(SettingValue.Str(value.toString()))
        }

        override fun encodeString(value: String) {
            items.add(SettingValue.Str(value))
        }

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) {
            items.add(SettingValue.Str(enumDescriptor.getElementName(index)))
        }

        override fun encodeNull() {
            items.add(SettingValue.Null)
        }

        override fun endStructure(descriptor: SerialDescriptor) {
            val targetLeaves = if (forceLocalOnly) localOnly else replicated
            targetLeaves[basePath + PRESENT_KEY] = SettingValue.Bool(true)
            val targetSets = if (forceLocalOnly) localOnlySets else replicatedSets
            targetSets[basePath + ITEMS_KEY] = items
        }
    }

    @Suppress("TooManyFunctions")
    private class FractionalOrderListEncoder(
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val replicated: MutableMap<List<String>, SettingValue>,
        private val localOnly: MutableMap<List<String>, SettingValue>,
        private val replicatedSets: MutableMap<List<String>, Set<SettingValue>>,
        private val localOnlySets: MutableMap<List<String>, Set<SettingValue>>,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
        private val previousEncoded: EncodedSettings? = null,
        private val previousReader: RawSettingsReader? = null,
    ) : AbstractEncoder() {

        private data class CapturedItem(
            val id: String,
            val replicated: Map<List<String>, SettingValue>,
            val localOnly: Map<List<String>, SettingValue>,
            val replicatedSets: Map<List<String>, Set<SettingValue>>,
            val localOnlySets: Map<List<String>, Set<SettingValue>>,
        )

        private val items = mutableListOf<CapturedItem>()

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean = true

        override fun beginStructure(
            descriptor: SerialDescriptor,
        ): kotlinx.serialization.encoding.CompositeEncoder {
            val idIndex =
                (0 until descriptor.elementsCount).single { idx ->
                    descriptor.getElementAnnotations(idx).any { it is ItemId }
                }
            val idFieldName = descriptor.getElementName(idIndex)
            val itemReplicated = LinkedHashMap<List<String>, SettingValue>()
            val itemLocalOnly = LinkedHashMap<List<String>, SettingValue>()
            val itemReplicatedSets = LinkedHashMap<List<String>, Set<SettingValue>>()
            val itemLocalOnlySets = LinkedHashMap<List<String>, Set<SettingValue>>()
            val delegate =
                SettingsTreeEncoder(
                    basePath = emptyList(),
                    forceLocalOnly = forceLocalOnly,
                    replicated = itemReplicated,
                    localOnly = itemLocalOnly,
                    replicatedSets = itemReplicatedSets,
                    localOnlySets = itemLocalOnlySets,
                    serializersModule = serializersModule,
                )
            return object : kotlinx.serialization.encoding.CompositeEncoder by delegate {
                override fun endStructure(descriptor: SerialDescriptor) {
                    delegate.endStructure(descriptor)
                    val idVal =
                        itemReplicated[listOf(idFieldName)]
                            ?: itemLocalOnly[listOf(idFieldName)]
                            ?: error("Missing @ItemId '$idFieldName' in ${descriptor.serialName}")
                    items.add(
                        CapturedItem(
                            id = settingValueToKeyString(idVal),
                            replicated = itemReplicated,
                            localOnly = itemLocalOnly,
                            replicatedSets = itemReplicatedSets,
                            localOnlySets = itemLocalOnlySets,
                        ),
                    )
                }
            }
        }

        private fun addScalar(id: String) {
            items.add(
                CapturedItem(
                    id = id,
                    replicated = emptyMap(),
                    localOnly = emptyMap(),
                    replicatedSets = emptyMap(),
                    localOnlySets = emptyMap(),
                ),
            )
        }

        override fun encodeBoolean(value: Boolean) = addScalar(value.toString())

        override fun encodeByte(value: Byte) = addScalar(value.toString())

        override fun encodeShort(value: Short) = addScalar(value.toString())

        override fun encodeInt(value: Int) = addScalar(value.toString())

        override fun encodeLong(value: Long) = addScalar(value.toString())

        override fun encodeFloat(value: Float) = addScalar(value.toString())

        override fun encodeDouble(value: Double) = addScalar(value.toString())

        override fun encodeChar(value: Char) = addScalar(value.toString())

        override fun encodeString(value: String) = addScalar(value)

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) =
            addScalar(enumDescriptor.getElementName(index))

        override fun endStructure(descriptor: SerialDescriptor) {
            val seen = HashSet<String>(items.size)
            for (item in items) {
                if (!seen.add(item.id)) {
                    throw IllegalArgumentException(
                        "Duplicate identity '${item.id}' in @FractionalOrder list at ${basePath.joinToString(".")}",
                    )
                }
            }

            val ids = items.map { it.id }
            val oldOrder = resolvePreviousOrder(ids)
            val orderKeys = computeOrderKeys(ids, oldOrder)

            val targetLeaves = if (forceLocalOnly) localOnly else replicated
            targetLeaves[basePath + PRESENT_KEY] = SettingValue.Bool(true)
            val targetSets = if (forceLocalOnly) localOnlySets else replicatedSets
            targetSets[basePath + KEYS_KEY] = ids.map { SettingValue.Str(it) }.toSet()

            for (item in items) {
                val itemId = item.id
                targetLeaves[basePath + ORDER_KEY + itemId] =
                    SettingValue.Str(orderKeys.getValue(itemId))
                val itemPrefix = basePath + ITEMS_KEY + itemId
                for ((k, v) in item.replicated) replicated[itemPrefix + k] = v
                for ((k, v) in item.localOnly) localOnly[itemPrefix + k] = v
                for ((k, v) in item.replicatedSets) replicatedSets[itemPrefix + k] = v
                for ((k, v) in item.localOnlySets) localOnlySets[itemPrefix + k] = v
            }
        }

        private fun resolvePreviousOrder(ids: List<String>): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            for (id in ids) {
                val orderPath = basePath + ORDER_KEY + id
                val fromReader =
                    (previousReader?.getLeaf(orderPath, forceLocalOnly) as? SettingValue.Str)?.value
                val fromEncoded =
                    if (forceLocalOnly) {
                        (previousEncoded?.localOnly?.get(orderPath) as? SettingValue.Str)?.value
                    } else {
                        (previousEncoded?.replicated?.get(orderPath) as? SettingValue.Str)?.value
                    }
                val key = fromReader ?: fromEncoded
                if (key != null) {
                    result[id] = key
                }
            }
            return result
        }

        private fun computeOrderKeys(
            ids: List<String>,
            oldOrder: Map<String, String>,
        ): Map<String, String> {
            if (ids.isEmpty()) return emptyMap()

            // Find indices of retained items that form the Longest Increasing Subsequence (LIS)
            // of their oldOrder keys. Those items remain anchored at their existing keys.
            val retainedIndices = ids.indices.filter { ids[it] in oldOrder }
            val anchors = BooleanArray(ids.size)
            if (retainedIndices.isNotEmpty()) {
                val lisIndices =
                    longestIncreasingSubsequence(retainedIndices) { idx ->
                        oldOrder.getValue(ids[idx])
                    }
                for (idx in lisIndices) {
                    anchors[idx] = true
                }
            }

            val result = LinkedHashMap<String, String>(ids.size)
            for (i in ids.indices) {
                if (anchors[i]) {
                    result[ids[i]] = oldOrder.getValue(ids[i])
                }
            }

            // Fill in non-anchor items between consecutive anchors.
            var i = 0
            while (i < ids.size) {
                if (anchors[i]) {
                    i++
                    continue
                }
                val leftKey = if (i > 0) result.getValue(ids[i - 1]) else null
                var j = i
                while (j < ids.size && !anchors[j]) {
                    j++
                }
                val rightKey = if (j < ids.size) result.getValue(ids[j]) else null
                var prevKey = leftKey
                for (k in i until j) {
                    val newKey = FractionalIndex.between(prevKey, rightKey)
                    result[ids[k]] = newKey
                    prevKey = newKey
                }
                i = j
            }
            return result
        }

        private fun longestIncreasingSubsequence(
            indices: List<Int>,
            keyOf: (Int) -> String,
        ): List<Int> {
            val n = indices.size
            if (n == 0) return emptyList()
            val tails = IntArray(n)
            val prev = IntArray(n) { -1 }
            var length = 0
            for (i in 0 until n) {
                val key = keyOf(indices[i])
                var lo = 0
                var hi = length
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (keyOf(indices[tails[mid]]) < key) {
                        lo = mid + 1
                    } else {
                        hi = mid
                    }
                }
                tails[lo] = i
                if (lo > 0) {
                    prev[i] = tails[lo - 1]
                }
                if (lo + 1 > length) {
                    length = lo + 1
                }
            }
            val lis = ArrayList<Int>(length)
            var cur = tails[length - 1]
            while (cur != -1) {
                lis.add(indices[cur])
                cur = prev[cur]
            }
            lis.reverse()
            return lis
        }

        private fun settingValueToKeyString(value: SettingValue): String =
            when (value) {
                is SettingValue.Str -> value.value
                is SettingValue.IntVal -> value.value.toString()
                is SettingValue.LongVal -> value.value.toString()
                is SettingValue.DoubleVal -> value.value.toString()
                is SettingValue.Bool -> value.value.toString()
                else -> error("Unsupported @ItemId value: $value")
            }
    }

    @Suppress("TooManyFunctions")
    private class MapTreeEncoder(
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val addWins: Boolean,
        private val replicated: MutableMap<List<String>, SettingValue>,
        private val localOnly: MutableMap<List<String>, SettingValue>,
        private val replicatedSets: MutableMap<List<String>, Set<SettingValue>>,
        private val localOnlySets: MutableMap<List<String>, Set<SettingValue>>,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractEncoder() {
        private var expectingKey = true
        private var currentKey: String? = null
        private val keys = LinkedHashSet<SettingValue>()

        private fun valueEncoder(): SettingsTreeEncoder =
            SettingsTreeEncoder(
                basePath = basePath + ITEMS_KEY + checkNotNull(currentKey),
                forceLocalOnly = forceLocalOnly,
                replicated = replicated,
                localOnly = localOnly,
                replicatedSets = replicatedSets,
                localOnlySets = localOnlySets,
                serializersModule = serializersModule,
            )

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
            expectingKey = (index % 2 == 0)
            return true
        }

        override fun encodeBoolean(value: Boolean) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeBoolean(value)
        }

        override fun encodeByte(value: Byte) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeByte(value)
        }

        override fun encodeShort(value: Short) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeShort(value)
        }

        override fun encodeInt(value: Int) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeInt(value)
        }

        override fun encodeLong(value: Long) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeLong(value)
        }

        override fun encodeFloat(value: Float) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeFloat(value)
        }

        override fun encodeDouble(value: Double) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeDouble(value)
        }

        override fun encodeChar(value: Char) {
            if (expectingKey) recordKey(value.toString()) else valueEncoder().encodeChar(value)
        }

        override fun encodeString(value: String) {
            if (expectingKey) recordKey(value) else valueEncoder().encodeString(value)
        }

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) {
            if (expectingKey) {
                recordKey(enumDescriptor.getElementName(index))
            } else {
                valueEncoder().encodeEnum(enumDescriptor, index)
            }
        }

        override fun encodeInline(
            descriptor: SerialDescriptor,
        ): kotlinx.serialization.encoding.Encoder =
            if (expectingKey) {
                ScalarKeyEncoder(serializersModule) { recordKey(it) }
            } else {
                valueEncoder().encodeInline(descriptor)
            }

        override fun encodeNull() {
            valueEncoder().encodeNull()
        }

        override fun encodeNotNullMark() {
            valueEncoder().encodeNotNullMark()
        }

        override fun beginStructure(descriptor: SerialDescriptor) =
            valueEncoder().beginStructure(descriptor)

        private fun recordKey(key: String) {
            currentKey = key
            if (!addWins) {
                keys.add(SettingValue.Str(key))
            }
        }

        override fun endStructure(descriptor: SerialDescriptor) {
            val targetLeaves = if (forceLocalOnly) localOnly else replicated
            targetLeaves[basePath + PRESENT_KEY] = SettingValue.Bool(true)
            if (!addWins) {
                val targetSets = if (forceLocalOnly) localOnlySets else replicatedSets
                targetSets[basePath + KEYS_KEY] = keys
            }
        }
    }

    @Suppress("TooManyFunctions")
    private class AtomicValueEncoder(
        override val serializersModule: SerializersModule,
        private val onComplete: (SettingValue) -> Unit,
    ) : AbstractEncoder() {
        private var isList = false
        private var isMap = false
        private var expectingKey = false
        private val listItems = mutableListOf<SettingValue>()
        private val objEntries = LinkedHashMap<String, SettingValue>()
        private var pendingKey: String? = null

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
            when (descriptor.kind) {
                StructureKind.LIST -> isList = true
                StructureKind.MAP -> {
                    isMap = true
                    expectingKey = (index % 2 == 0)
                }
                else -> pendingKey = descriptor.getElementName(index)
            }
            return true
        }

        private fun emit(value: SettingValue) {
            if (isList) {
                listItems.add(value)
            } else if (isMap) {
                if (expectingKey) {
                    pendingKey =
                        when (value) {
                            is SettingValue.Str -> value.value
                            is SettingValue.Bool -> value.value.toString()
                            is SettingValue.IntVal -> value.value.toString()
                            is SettingValue.LongVal -> value.value.toString()
                            is SettingValue.DoubleVal -> value.value.toString()
                            else -> value.toString()
                        }
                } else {
                    objEntries[checkNotNull(pendingKey)] = value
                }
            } else {
                val key = pendingKey
                if (key != null) {
                    objEntries[key] = value
                } else {
                    onComplete(value)
                }
            }
        }

        private fun isAtRoot(): Boolean =
            !isList && !isMap && pendingKey == null && objEntries.isEmpty() && listItems.isEmpty()

        override fun beginStructure(descriptor: SerialDescriptor) =
            when {
                descriptor.kind == StructureKind.LIST ->
                    if (isAtRoot()) {
                        isList = true
                        this
                    } else {
                        AtomicValueEncoder(serializersModule) { emit(it) }
                    }
                descriptor.kind == StructureKind.MAP ->
                    if (isAtRoot()) {
                        isMap = true
                        this
                    } else {
                        AtomicValueEncoder(serializersModule) { emit(it) }
                    }
                isNestedObject(descriptor) ->
                    if (isAtRoot()) {
                        this
                    } else {
                        AtomicValueEncoder(serializersModule) { emit(it) }
                    }
                else -> this
            }

        override fun endStructure(descriptor: SerialDescriptor) {
            if (isList) {
                onComplete(SettingValue.ListVal(listItems))
            } else {
                onComplete(SettingValue.ObjVal(objEntries))
            }
        }

        override fun encodeBoolean(value: Boolean) = emit(SettingValue.Bool(value))

        override fun encodeByte(value: Byte) = emit(SettingValue.IntVal(value.toInt()))

        override fun encodeShort(value: Short) = emit(SettingValue.IntVal(value.toInt()))

        override fun encodeInt(value: Int) = emit(SettingValue.IntVal(value))

        override fun encodeLong(value: Long) = emit(SettingValue.LongVal(value))

        override fun encodeFloat(value: Float) = emit(SettingValue.DoubleVal(value.toDouble()))

        override fun encodeDouble(value: Double) = emit(SettingValue.DoubleVal(value))

        override fun encodeChar(value: Char) = emit(SettingValue.Str(value.toString()))

        override fun encodeString(value: String) = emit(SettingValue.Str(value))

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) =
            emit(SettingValue.Str(enumDescriptor.getElementName(index)))

        override fun encodeNull() = emit(SettingValue.Null)
    }

    @Suppress("TooManyFunctions")
    private class SettingsTreeDecoder(
        private val reader: RawSettingsReader,
        private val defaultEncoded: EncodedSettings?,
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val descriptor: SerialDescriptor,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractDecoder() {

        private var elementIndex: Int = 0
        private var currentPath: List<String> = basePath
        private var currentLocalOnly: Boolean = forceLocalOnly
        private var currentAtomic: Boolean = false
        private var currentAddWins: Boolean = false
        private var currentFractionalOrder: Boolean = false
        private var currentValue: SettingValue? = null
        private var resolvedSealedType: String? = null

        private fun getDefaultLeaf(path: List<String>, isLocal: Boolean): SettingValue? =
            if (isLocal) {
                defaultEncoded?.localOnly?.get(path)
            } else {
                defaultEncoded?.replicated?.get(path)
            }

        private fun hasDefaultSubtree(path: List<String>, isLocal: Boolean): Boolean {
            val map = if (isLocal) defaultEncoded?.localOnly else defaultEncoded?.replicated
            return map?.keys?.any { it.size >= path.size && it.subList(0, path.size) == path } ==
                true
        }

        private fun findValueWithFallbacks(
            primaryPath: List<String>,
            annotations: List<Annotation>,
            isLocal: Boolean,
        ): SettingValue? {
            reader.getLeaf(primaryPath, isLocal)?.let {
                return it
            }
            val fallbacks =
                annotations.filterIsInstance<FallbackKeys>().flatMap { it.keys.toList() }
            for (fb in fallbacks) {
                reader.getLeaf(basePath + fb, isLocal)?.let {
                    return it
                }
            }
            return getDefaultLeaf(primaryPath, isLocal)
        }

        private fun findSubtreePathWithFallbacks(
            primaryPath: List<String>,
            annotations: List<Annotation>,
            isLocal: Boolean,
        ): List<String>? {
            if (reader.hasSubtree(primaryPath, isLocal)) {
                return primaryPath
            }
            val fallbacks =
                annotations.filterIsInstance<FallbackKeys>().flatMap { it.keys.toList() }
            for (fb in fallbacks) {
                val fbPath = basePath + fb
                if (reader.hasSubtree(fbPath, isLocal)) {
                    return fbPath
                }
            }
            return if (hasDefaultSubtree(primaryPath, isLocal)) primaryPath else null
        }

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
            if (descriptor.kind == PolymorphicKind.SEALED) {
                return decodeSealedElementIndex(descriptor)
            }
            while (elementIndex < descriptor.elementsCount) {
                val idx = elementIndex++
                val name = descriptor.getElementName(idx)
                val annotations = descriptor.getElementAnnotations(idx)
                val isLocal = forceLocalOnly || annotations.any { it is LocalOnly }
                val isAtomic = annotations.any { it is Atomic }
                val isAddWins = annotations.any { it is AddWins }
                val isFractionalOrder = annotations.any { it is FractionalOrder }
                val elemDesc = descriptor.getElementDescriptor(idx)
                val primaryPath = basePath + name

                if (
                    !isAtomic &&
                        (isNestedObject(elemDesc) ||
                            isSealed(elemDesc) ||
                            isSetDescriptor(elemDesc) ||
                            elemDesc.kind == StructureKind.MAP ||
                            (elemDesc.kind == StructureKind.LIST && isFractionalOrder))
                ) {
                    currentAddWins = isAddWins
                    currentFractionalOrder = isFractionalOrder
                    return decodeSubtreeElement(idx, primaryPath, elemDesc, annotations, isLocal)
                }

                val rawValue = findValueWithFallbacks(primaryPath, annotations, isLocal)
                val value = resolveLeafValue(rawValue, primaryPath, elemDesc, isAtomic, isLocal)
                if (value != null && !isUnknownEnum(elemDesc, value)) {
                    currentPath = primaryPath
                    currentLocalOnly = isLocal
                    currentAtomic = isAtomic
                    currentValue = value
                    return idx
                }
            }
            return CompositeDecoder.DECODE_DONE
        }

        private fun decodeSealedElementIndex(descriptor: SerialDescriptor): Int =
            when (elementIndex) {
                0 -> {
                    elementIndex = 1
                    val rawType =
                        (reader.getLeaf(basePath + TYPE_KEY, forceLocalOnly) as? SettingValue.Str)
                            ?.value
                    val knownSubtypes = descriptor.getElementDescriptor(1).elementDescriptors
                    val typeName =
                        if (rawType != null && knownSubtypes.any { it.serialName == rawType }) {
                            rawType
                        } else {
                            (getDefaultLeaf(basePath + TYPE_KEY, forceLocalOnly)
                                    as? SettingValue.Str)
                                ?.value
                        }
                    if (typeName == null) {
                        CompositeDecoder.DECODE_DONE
                    } else {
                        resolvedSealedType = typeName
                        currentValue = SettingValue.Str(typeName)
                        0
                    }
                }
                1 -> {
                    elementIndex = 2
                    1
                }
                else -> CompositeDecoder.DECODE_DONE
            }

        private fun decodeSubtreeElement(
            idx: Int,
            primaryPath: List<String>,
            elemDesc: SerialDescriptor,
            annotations: List<Annotation>,
            isLocal: Boolean,
        ): Int {
            if (elemDesc.isNullable) {
                val presentVal =
                    findValueWithFallbacks(primaryPath + PRESENT_KEY, annotations, isLocal)
                val isPresent = (presentVal as? SettingValue.Bool)?.value == true
                currentPath =
                    if (isPresent) {
                        findSubtreePathWithFallbacks(primaryPath, annotations, isLocal)
                            ?: primaryPath
                    } else {
                        primaryPath
                    }
                currentLocalOnly = isLocal
                currentAtomic = false
                currentValue = if (isPresent) null else SettingValue.Null
                return idx
            }
            currentPath =
                findSubtreePathWithFallbacks(primaryPath, annotations, isLocal) ?: primaryPath
            currentLocalOnly = isLocal
            currentAtomic = false
            currentValue = null
            return idx
        }

        private fun resolveLeafValue(
            rawValue: SettingValue?,
            primaryPath: List<String>,
            elemDesc: SerialDescriptor,
            isAtomic: Boolean,
            isLocal: Boolean,
        ): SettingValue? {
            if (isAtomic && isSealed(elemDesc) && rawValue is SettingValue.ObjVal) {
                val typeName = (rawValue.value["type"] as? SettingValue.Str)?.value
                val isKnown =
                    typeName != null &&
                        elemDesc.getElementDescriptor(1).elementDescriptors.any {
                            it.serialName == typeName
                        }
                return if (isKnown) rawValue else getDefaultLeaf(primaryPath, isLocal)
            }
            return rawValue
        }

        private fun resolveMapKeys(
            mapPath: List<String>,
            isLocal: Boolean,
            addWins: Boolean,
        ): List<String> {
            val present = reader.getLeaf(mapPath + PRESENT_KEY, isLocal) == SettingValue.Bool(true)
            val itemsPath = mapPath + ITEMS_KEY
            val keysPath = mapPath + KEYS_KEY
            val rawKeys =
                if (!addWins) {
                    if (present || reader.getSet(keysPath, isLocal) != null) {
                        reader
                            .getSet(keysPath, isLocal)
                            .orEmpty()
                            .filterIsInstance<SettingValue.Str>()
                            .map { it.value }
                    } else {
                        val defaultSet =
                            if (isLocal) {
                                defaultEncoded?.localOnlySets?.get(keysPath)
                            } else {
                                defaultEncoded?.replicatedSets?.get(keysPath)
                            }
                        defaultSet.orEmpty().filterIsInstance<SettingValue.Str>().map { it.value }
                    }
                } else {
                    if (present || reader.hasSubtree(itemsPath, isLocal)) {
                        reader.getObjectKeys(itemsPath, isLocal).orEmpty().toList()
                    } else {
                        val defaultMap =
                            if (isLocal) defaultEncoded?.localOnly else defaultEncoded?.replicated
                        defaultMap
                            ?.keys
                            ?.filter {
                                it.size > itemsPath.size &&
                                    it.subList(0, itemsPath.size) == itemsPath
                            }
                            ?.map { it[itemsPath.size] }
                            .orEmpty()
                    }
                }
            return rawKeys.distinct().sorted()
        }

        private fun resolveFractionalOrderIds(
            listPath: List<String>,
            isLocal: Boolean,
        ): List<String> {
            val present =
                reader.getLeaf(listPath + PRESENT_KEY, isLocal) == SettingValue.Bool(true) ||
                    reader.getSet(listPath + KEYS_KEY, isLocal) != null
            val keysPath = listPath + KEYS_KEY
            val orderPath = listPath + ORDER_KEY
            val rawIds: List<String>
            val orderOf: (String) -> String
            if (present) {
                rawIds =
                    reader
                        .getSet(keysPath, isLocal)
                        .orEmpty()
                        .filterIsInstance<SettingValue.Str>()
                        .map { it.value }
                orderOf = { id ->
                    (reader.getLeaf(orderPath + id, isLocal) as? SettingValue.Str)?.value ?: ""
                }
            } else {
                val defaultSet =
                    if (isLocal) {
                        defaultEncoded?.localOnlySets?.get(keysPath)
                    } else {
                        defaultEncoded?.replicatedSets?.get(keysPath)
                    }
                rawIds = defaultSet.orEmpty().filterIsInstance<SettingValue.Str>().map { it.value }
                orderOf = { id ->
                    val defaultMap =
                        if (isLocal) defaultEncoded?.localOnly else defaultEncoded?.replicated
                    (defaultMap?.get(orderPath + id) as? SettingValue.Str)?.value ?: ""
                }
            }
            return rawIds.distinct().sortedWith(compareBy({ orderOf(it) }, { it }))
        }

        private fun isUnknownEnum(elemDesc: SerialDescriptor, value: SettingValue): Boolean =
            elemDesc.kind == SerialKind.ENUM &&
                value is SettingValue.Str &&
                elemDesc.getElementIndex(value.value) == CompositeDecoder.UNKNOWN_NAME

        private fun decodeSetStructure(): SetTreeDecoder {
            val present =
                reader.getLeaf(currentPath + PRESENT_KEY, currentLocalOnly) ==
                    SettingValue.Bool(true) ||
                    reader.getSet(currentPath + ITEMS_KEY, currentLocalOnly) != null
            val items =
                if (present) {
                    reader.getSet(currentPath + ITEMS_KEY, currentLocalOnly).orEmpty()
                } else {
                    val defaultSet =
                        if (currentLocalOnly) {
                            defaultEncoded?.localOnlySets?.get(currentPath + ITEMS_KEY)
                        } else {
                            defaultEncoded?.replicatedSets?.get(currentPath + ITEMS_KEY)
                        }
                    defaultSet.orEmpty()
                }
            return SetTreeDecoder(items.toList(), serializersModule)
        }

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            when {
                currentAtomic -> AtomicValueDecoder(currentValue, serializersModule)
                isSetDescriptor(descriptor) -> decodeSetStructure()
                descriptor.kind == StructureKind.MAP -> {
                    val sortedKeys = resolveMapKeys(currentPath, currentLocalOnly, currentAddWins)
                    MapTreeDecoder(
                        keys = sortedKeys,
                        reader = reader,
                        defaultEncoded = defaultEncoded,
                        basePath = currentPath + ITEMS_KEY,
                        forceLocalOnly = currentLocalOnly,
                        serializersModule = serializersModule,
                    )
                }
                descriptor.kind == StructureKind.LIST && currentFractionalOrder -> {
                    val sortedIds = resolveFractionalOrderIds(currentPath, currentLocalOnly)
                    FractionalOrderListDecoder(
                        ids = sortedIds,
                        reader = reader,
                        defaultEncoded = defaultEncoded,
                        basePath = currentPath + ITEMS_KEY,
                        forceLocalOnly = currentLocalOnly,
                        serializersModule = serializersModule,
                    )
                }
                descriptor.kind == StructureKind.LIST ->
                    AtomicValueDecoder(currentValue, serializersModule)
                this.descriptor.kind == PolymorphicKind.SEALED && isNestedObject(descriptor) ->
                    SettingsTreeDecoder(
                        reader = reader,
                        defaultEncoded = defaultEncoded,
                        basePath = basePath + VARIANTS_KEY + checkNotNull(resolvedSealedType),
                        forceLocalOnly = forceLocalOnly,
                        descriptor = descriptor,
                        serializersModule = serializersModule,
                    )
                isNestedObject(descriptor) || isSealed(descriptor) ->
                    if (currentPath == basePath && this.descriptor.kind == descriptor.kind) {
                        this
                    } else {
                        SettingsTreeDecoder(
                            reader = reader,
                            defaultEncoded = defaultEncoded,
                            basePath = currentPath,
                            forceLocalOnly = currentLocalOnly,
                            descriptor = descriptor,
                            serializersModule = serializersModule,
                        )
                    }
                else -> this
            }

        override fun decodeBoolean(): Boolean = (currentValue as SettingValue.Bool).value

        override fun decodeByte(): Byte = (currentValue as SettingValue.IntVal).value.toByte()

        override fun decodeShort(): Short = (currentValue as SettingValue.IntVal).value.toShort()

        override fun decodeInt(): Int = (currentValue as SettingValue.IntVal).value

        override fun decodeLong(): Long = (currentValue as SettingValue.LongVal).value

        override fun decodeFloat(): Float = (currentValue as SettingValue.DoubleVal).value.toFloat()

        override fun decodeDouble(): Double = (currentValue as SettingValue.DoubleVal).value

        override fun decodeChar(): Char = (currentValue as SettingValue.Str).value.first()

        override fun decodeString(): String = (currentValue as SettingValue.Str).value

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
            val name = (currentValue as SettingValue.Str).value
            return enumDescriptor.getElementIndex(name)
        }

        override fun decodeNotNullMark(): Boolean = currentValue !is SettingValue.Null

        override fun decodeNull(): Nothing? = null
    }

    @Suppress("TooManyFunctions")
    private class ScalarKeyDecoder(
        private val key: String,
        override val serializersModule: SerializersModule,
    ) : AbstractDecoder() {
        override fun decodeElementIndex(descriptor: SerialDescriptor): Int =
            CompositeDecoder.DECODE_DONE

        override fun decodeBoolean(): Boolean = key.toBooleanStrict()

        override fun decodeByte(): Byte = key.toByte()

        override fun decodeShort(): Short = key.toShort()

        override fun decodeInt(): Int = key.toInt()

        override fun decodeLong(): Long = key.toLong()

        override fun decodeFloat(): Float = key.toFloat()

        override fun decodeDouble(): Double = key.toDouble()

        override fun decodeChar(): Char = key.first()

        override fun decodeString(): String = key

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int =
            enumDescriptor.getElementIndex(key)
    }

    @Suppress("TooManyFunctions")
    private class SetTreeDecoder(
        private val items: List<SettingValue>,
        override val serializersModule: SerializersModule,
    ) : AbstractDecoder() {
        private var index = 0
        private var currentValue: SettingValue? = null

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int =
            if (index < items.size) {
                currentValue = items[index]
                index++
            } else {
                CompositeDecoder.DECODE_DONE
            }

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            AtomicValueDecoder(currentValue, serializersModule)

        override fun decodeBoolean(): Boolean = (currentValue as SettingValue.Bool).value

        override fun decodeByte(): Byte = (currentValue as SettingValue.IntVal).value.toByte()

        override fun decodeShort(): Short = (currentValue as SettingValue.IntVal).value.toShort()

        override fun decodeInt(): Int = (currentValue as SettingValue.IntVal).value

        override fun decodeLong(): Long = (currentValue as SettingValue.LongVal).value

        override fun decodeFloat(): Float = (currentValue as SettingValue.DoubleVal).value.toFloat()

        override fun decodeDouble(): Double = (currentValue as SettingValue.DoubleVal).value

        override fun decodeChar(): Char = (currentValue as SettingValue.Str).value.first()

        override fun decodeString(): String = (currentValue as SettingValue.Str).value

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int =
            enumDescriptor.getElementIndex((currentValue as SettingValue.Str).value)

        override fun decodeNotNullMark(): Boolean = currentValue !is SettingValue.Null

        override fun decodeNull(): Nothing? = null
    }

    @Suppress("TooManyFunctions")
    private class FractionalOrderListDecoder(
        private val ids: List<String>,
        private val reader: RawSettingsReader,
        private val defaultEncoded: EncodedSettings?,
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractDecoder() {
        private var index = 0
        private var currentId: String = ""

        override fun decodeCollectionSize(descriptor: SerialDescriptor): Int = ids.size

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
            if (index >= ids.size) return CompositeDecoder.DECODE_DONE
            currentId = ids[index]
            return index++
        }

        override fun decodeBoolean(): Boolean = currentId.toBooleanStrict()

        override fun decodeByte(): Byte = currentId.toByte()

        override fun decodeShort(): Short = currentId.toShort()

        override fun decodeInt(): Int = currentId.toInt()

        override fun decodeLong(): Long = currentId.toLong()

        override fun decodeFloat(): Float = currentId.toFloat()

        override fun decodeDouble(): Double = currentId.toDouble()

        override fun decodeChar(): Char = currentId.first()

        override fun decodeString(): String = currentId

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int =
            enumDescriptor.getElementIndex(currentId)

        override fun decodeInline(
            descriptor: SerialDescriptor,
        ): kotlinx.serialization.encoding.Decoder = ScalarKeyDecoder(currentId, serializersModule)

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            SettingsTreeDecoder(
                reader = reader,
                defaultEncoded = defaultEncoded,
                basePath = basePath + currentId,
                forceLocalOnly = forceLocalOnly,
                descriptor = descriptor,
                serializersModule = serializersModule,
            )
    }

    @Suppress("TooManyFunctions")
    private class MapTreeDecoder(
        private val keys: List<String>,
        private val reader: RawSettingsReader,
        private val defaultEncoded: EncodedSettings?,
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractDecoder() {
        private var index = 0
        private var expectingKey = true
        private var currentKey: String = ""

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
            if (index >= keys.size * 2) return CompositeDecoder.DECODE_DONE
            val entryIndex = index / 2
            expectingKey = (index % 2 == 0)
            currentKey = keys[entryIndex]
            return index++
        }

        private fun valueLeaf(): SettingValue? =
            reader.getLeaf(basePath + currentKey, forceLocalOnly)
                ?: if (forceLocalOnly) {
                    defaultEncoded?.localOnly?.get(basePath + currentKey)
                } else {
                    defaultEncoded?.replicated?.get(basePath + currentKey)
                }

        override fun decodeBoolean(): Boolean =
            if (expectingKey) currentKey.toBooleanStrict()
            else (valueLeaf() as SettingValue.Bool).value

        override fun decodeByte(): Byte =
            if (expectingKey) currentKey.toByte()
            else (valueLeaf() as SettingValue.IntVal).value.toByte()

        override fun decodeShort(): Short =
            if (expectingKey) currentKey.toShort()
            else (valueLeaf() as SettingValue.IntVal).value.toShort()

        override fun decodeInt(): Int =
            if (expectingKey) currentKey.toInt() else (valueLeaf() as SettingValue.IntVal).value

        override fun decodeLong(): Long =
            if (expectingKey) currentKey.toLong() else (valueLeaf() as SettingValue.LongVal).value

        override fun decodeFloat(): Float =
            if (expectingKey) currentKey.toFloat()
            else (valueLeaf() as SettingValue.DoubleVal).value.toFloat()

        override fun decodeDouble(): Double =
            if (expectingKey) currentKey.toDouble()
            else (valueLeaf() as SettingValue.DoubleVal).value

        override fun decodeChar(): Char =
            if (expectingKey) currentKey.first()
            else (valueLeaf() as SettingValue.Str).value.first()

        override fun decodeString(): String =
            if (expectingKey) currentKey else (valueLeaf() as SettingValue.Str).value

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
            val name = if (expectingKey) currentKey else (valueLeaf() as SettingValue.Str).value
            return enumDescriptor.getElementIndex(name)
        }

        override fun decodeInline(
            descriptor: SerialDescriptor,
        ): kotlinx.serialization.encoding.Decoder =
            if (expectingKey) {
                ScalarKeyDecoder(currentKey, serializersModule)
            } else {
                super.decodeInline(descriptor)
            }

        override fun decodeNotNullMark(): Boolean = valueLeaf() !is SettingValue.Null

        override fun decodeNull(): Nothing? = null

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            when {
                descriptor.kind == StructureKind.MAP -> {
                    val nestedPath = basePath + currentKey
                    val present =
                        reader.getLeaf(nestedPath + PRESENT_KEY, forceLocalOnly) ==
                            SettingValue.Bool(true)
                    val itemsPath = nestedPath + ITEMS_KEY
                    val keysPath = nestedPath + KEYS_KEY
                    val rawKeys =
                        if (present || reader.getSet(keysPath, forceLocalOnly) != null) {
                            reader
                                .getSet(keysPath, forceLocalOnly)
                                .orEmpty()
                                .filterIsInstance<SettingValue.Str>()
                                .map { it.value }
                        } else {
                            reader.getObjectKeys(itemsPath, forceLocalOnly).orEmpty().toList()
                        }
                    MapTreeDecoder(
                        keys = rawKeys.distinct().sorted(),
                        reader = reader,
                        defaultEncoded = defaultEncoded,
                        basePath = itemsPath,
                        forceLocalOnly = forceLocalOnly,
                        serializersModule = serializersModule,
                    )
                }
                isSetDescriptor(descriptor) -> {
                    val nestedPath = basePath + currentKey
                    val items = reader.getSet(nestedPath + ITEMS_KEY, forceLocalOnly).orEmpty()
                    SetTreeDecoder(items.toList(), serializersModule)
                }
                else ->
                    SettingsTreeDecoder(
                        reader = reader,
                        defaultEncoded = defaultEncoded,
                        basePath = basePath + currentKey,
                        forceLocalOnly = forceLocalOnly,
                        descriptor = descriptor,
                        serializersModule = serializersModule,
                    )
            }
    }

    @Suppress("TooManyFunctions")
    private class AtomicValueDecoder(
        private val rootValue: SettingValue?,
        override val serializersModule: SerializersModule,
    ) : AbstractDecoder() {
        private var index = 0
        private var currentValue: SettingValue? = rootValue

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
            if (descriptor.kind == StructureKind.LIST) {
                val list =
                    (rootValue as? SettingValue.ListVal)?.value
                        ?: return CompositeDecoder.DECODE_DONE
                return if (index < list.size) {
                    currentValue = list[index]
                    index++
                } else {
                    CompositeDecoder.DECODE_DONE
                }
            }
            if (descriptor.kind == StructureKind.MAP) {
                val entries =
                    (rootValue as? SettingValue.ObjVal)?.value?.entries?.sortedBy { it.key }
                        ?: return CompositeDecoder.DECODE_DONE
                return if (index < entries.size * 2) {
                    val entry = entries[index / 2]
                    currentValue = if (index % 2 == 0) SettingValue.Str(entry.key) else entry.value
                    index++
                } else {
                    CompositeDecoder.DECODE_DONE
                }
            }
            val map =
                (rootValue as? SettingValue.ObjVal)?.value ?: return CompositeDecoder.DECODE_DONE
            while (index < descriptor.elementsCount) {
                val idx = index++
                val name = descriptor.getElementName(idx)
                val value = map[name]
                if (value != null) {
                    val elemDesc = descriptor.getElementDescriptor(idx)
                    val isUnknownEnum =
                        elemDesc.kind == SerialKind.ENUM &&
                            value is SettingValue.Str &&
                            elemDesc.getElementIndex(value.value) == CompositeDecoder.UNKNOWN_NAME
                    if (!isUnknownEnum) {
                        currentValue = value
                        return idx
                    }
                }
            }
            return CompositeDecoder.DECODE_DONE
        }

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            when {
                descriptor.kind == StructureKind.LIST ||
                    descriptor.kind == StructureKind.MAP ||
                    isNestedObject(descriptor) ->
                    if (currentValue === rootValue && index == 0) {
                        this
                    } else {
                        AtomicValueDecoder(currentValue, serializersModule)
                    }
                else -> this
            }

        override fun decodeBoolean(): Boolean =
            (currentValue as? SettingValue.Bool)?.value
                ?: (currentValue as SettingValue.Str).value.toBooleanStrict()

        override fun decodeByte(): Byte =
            (currentValue as? SettingValue.IntVal)?.value?.toByte()
                ?: (currentValue as SettingValue.Str).value.toByte()

        override fun decodeShort(): Short =
            (currentValue as? SettingValue.IntVal)?.value?.toShort()
                ?: (currentValue as SettingValue.Str).value.toShort()

        override fun decodeInt(): Int =
            (currentValue as? SettingValue.IntVal)?.value
                ?: (currentValue as SettingValue.Str).value.toInt()

        override fun decodeLong(): Long =
            (currentValue as? SettingValue.LongVal)?.value
                ?: (currentValue as SettingValue.Str).value.toLong()

        override fun decodeFloat(): Float =
            (currentValue as? SettingValue.DoubleVal)?.value?.toFloat()
                ?: (currentValue as SettingValue.Str).value.toFloat()

        override fun decodeDouble(): Double =
            (currentValue as? SettingValue.DoubleVal)?.value
                ?: (currentValue as SettingValue.Str).value.toDouble()

        override fun decodeChar(): Char = (currentValue as SettingValue.Str).value.first()

        override fun decodeString(): String = (currentValue as SettingValue.Str).value

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
            val name = (currentValue as SettingValue.Str).value
            return enumDescriptor.getElementIndex(name)
        }

        override fun decodeNotNullMark(): Boolean = currentValue !is SettingValue.Null

        override fun decodeNull(): Nothing? = null
    }
}
