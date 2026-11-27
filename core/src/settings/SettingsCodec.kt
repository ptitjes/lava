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
 * Marks a nested object or list property as atomic (stored as a single LWW leaf
 * [SettingValue.ObjVal] or [SettingValue.ListVal] instead of per-field CRDT nodes).
 */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Atomic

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
                        inAtomic = true,
                        visited = visited,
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
        val effectiveLocalOnly = inLocalOnly || hasLocalOnly

        if (inAtomic && !inLocalOnly && hasLocalOnly) {
            throw IllegalArgumentException(
                "@LocalOnly cannot be nested inside an @Atomic subtree or replicated List at ${path.joinToString(".")}",
            )
        }

        if (hasAtomic) {
            validateAtomicAnnotation(resolved, path)
        }

        val effectiveAtomic = inAtomic || hasAtomic || resolved.kind == StructureKind.LIST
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
                resolved.kind != PolymorphicKind.SEALED
        ) {
            throw IllegalArgumentException(
                "@Atomic can only be applied to nested objects, lists, or sealed types, " +
                    "found ${resolved.serialName} at ${path.joinToString(".")}",
            )
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal object SettingsCodec {
    private const val PRESENT_KEY = "\$present"
    private const val TYPE_KEY = "\$type"
    private const val VARIANTS_KEY = "\$variants"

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
    ): EncodedSettings {
        val replicated = LinkedHashMap<List<String>, SettingValue>()
        val localOnly = LinkedHashMap<List<String>, SettingValue>()
        val encoder =
            SettingsTreeEncoder(
                basePath = basePath,
                forceLocalOnly = forceLocalOnly,
                replicated = replicated,
                localOnly = localOnly,
                serializersModule = serializersModule,
            )
        encoder.encodeSerializableValue(strategy, value)
        return EncodedSettings(replicated = replicated, localOnly = localOnly)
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
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractEncoder() {

        private var pendingPath: List<String> = basePath
        private var pendingLocalOnly: Boolean = forceLocalOnly
        private var pendingAtomic: Boolean = false
        private var pendingElemDesc: SerialDescriptor? = null

        private fun putValueAt(path: List<String>, value: SettingValue, isLocal: Boolean) {
            if (isLocal) {
                localOnly[path] = value
            } else {
                replicated[path] = value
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

        override fun beginStructure(descriptor: SerialDescriptor) =
            when {
                descriptor.kind == StructureKind.LIST || pendingAtomic ->
                    AtomicValueEncoder(serializersModule) { value -> putValue(value) }
                isSealed(descriptor) ->
                    SealedVariantEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        serializersModule = serializersModule,
                    )
                isNestedObject(descriptor) ->
                    SettingsTreeEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        serializersModule = serializersModule,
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
                serializersModule = serializersModule,
            )
    }

    @Suppress("TooManyFunctions")
    private class AtomicValueEncoder(
        override val serializersModule: SerializersModule,
        private val onComplete: (SettingValue) -> Unit,
    ) : AbstractEncoder() {
        private var isList = false
        private val listItems = mutableListOf<SettingValue>()
        private val objEntries = LinkedHashMap<String, SettingValue>()
        private var pendingKey: String? = null

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
            if (descriptor.kind == StructureKind.LIST) {
                isList = true
            } else {
                pendingKey = descriptor.getElementName(index)
            }
            return true
        }

        private fun emit(value: SettingValue) {
            if (isList) {
                listItems.add(value)
            } else {
                val key = pendingKey
                if (key != null) {
                    objEntries[key] = value
                } else {
                    onComplete(value)
                }
            }
        }

        override fun beginStructure(descriptor: SerialDescriptor) =
            when {
                descriptor.kind == StructureKind.LIST -> {
                    if (
                        !isList && pendingKey == null && objEntries.isEmpty() && listItems.isEmpty()
                    ) {
                        isList = true
                        this
                    } else {
                        AtomicValueEncoder(serializersModule) { emit(it) }
                    }
                }
                isNestedObject(descriptor) -> {
                    if (
                        !isList && pendingKey == null && objEntries.isEmpty() && listItems.isEmpty()
                    ) {
                        this
                    } else {
                        AtomicValueEncoder(serializersModule) { emit(it) }
                    }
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
                val elemDesc = descriptor.getElementDescriptor(idx)
                val primaryPath = basePath + name

                if (!isAtomic && (isNestedObject(elemDesc) || isSealed(elemDesc))) {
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

        private fun isUnknownEnum(elemDesc: SerialDescriptor, value: SettingValue): Boolean =
            elemDesc.kind == SerialKind.ENUM &&
                value is SettingValue.Str &&
                elemDesc.getElementIndex(value.value) == CompositeDecoder.UNKNOWN_NAME

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            when {
                descriptor.kind == StructureKind.LIST || currentAtomic ->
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
                descriptor.kind == StructureKind.LIST || isNestedObject(descriptor) ->
                    if (currentValue === rootValue && index == 0) {
                        this
                    } else {
                        AtomicValueDecoder(currentValue, serializersModule)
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
}
