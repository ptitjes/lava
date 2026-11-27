package io.github.ptitjes.lava.core.settings

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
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
internal object SettingsCodec {
    private val stringListDescriptor = ListSerializer(String.serializer()).descriptor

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
    ): T {
        val decoder =
            SettingsTreeDecoder(
                reader = reader,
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
        private var collectingList: MutableList<String>? = null

        private fun putValue(value: SettingValue) {
            if (pendingLocalOnly) {
                localOnly[pendingPath] = value
            } else {
                replicated[pendingPath] = value
            }
        }

        override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
            if (descriptor.kind == StructureKind.LIST) return true
            val name = descriptor.getElementName(index)
            val isLocal =
                forceLocalOnly || descriptor.getElementAnnotations(index).any { it is LocalOnly }
            pendingPath = basePath + name
            pendingLocalOnly = isLocal
            return true
        }

        override fun beginStructure(descriptor: SerialDescriptor) =
            when (descriptor.kind) {
                StructureKind.LIST -> {
                    collectingList = mutableListOf()
                    this
                }
                StructureKind.CLASS,
                StructureKind.OBJECT ->
                    SettingsTreeEncoder(
                        basePath = pendingPath,
                        forceLocalOnly = pendingLocalOnly,
                        replicated = replicated,
                        localOnly = localOnly,
                        serializersModule = serializersModule,
                    )
                else -> this
            }

        override fun endStructure(descriptor: SerialDescriptor) {
            val list = collectingList
            if (descriptor.kind == StructureKind.LIST && list != null) {
                collectingList = null
                putValue(SettingValue.ListVal(list.map { SettingValue.Str(it) }))
            }
        }

        override fun encodeBoolean(value: Boolean) = putValue(SettingValue.Bool(value))

        override fun encodeInt(value: Int) = putValue(SettingValue.IntVal(value))

        override fun encodeLong(value: Long) = putValue(SettingValue.LongVal(value))

        override fun encodeFloat(value: Float) = putValue(SettingValue.DoubleVal(value.toDouble()))

        override fun encodeDouble(value: Double) = putValue(SettingValue.DoubleVal(value))

        override fun encodeString(value: String) {
            val list = collectingList
            if (list != null) {
                list.add(value)
            } else {
                putValue(SettingValue.Str(value))
            }
        }

        override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) {
            putValue(SettingValue.Str(enumDescriptor.getElementName(index)))
        }

        override fun encodeNull() = putValue(SettingValue.Null)
    }

    @Suppress("TooManyFunctions")
    private class SettingsTreeDecoder(
        private val reader: RawSettingsReader,
        private val basePath: List<String>,
        private val forceLocalOnly: Boolean,
        private val descriptor: SerialDescriptor,
        override val serializersModule: SerializersModule = EmptySerializersModule(),
    ) : AbstractDecoder() {

        private var elementIndex: Int = 0
        private var currentPath: List<String> = basePath
        private var currentValue: SettingValue? = null
        private var listItems: List<String>? = null
        private var listIndex: Int = 0

        override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
            if (descriptor.kind == StructureKind.LIST) {
                val items = listItems ?: return CompositeDecoder.DECODE_DONE
                return if (listIndex < items.size) listIndex++ else CompositeDecoder.DECODE_DONE
            }
            while (elementIndex < descriptor.elementsCount) {
                val idx = elementIndex++
                val name = descriptor.getElementName(idx)
                val annotations = descriptor.getElementAnnotations(idx)
                val isLocal = forceLocalOnly || annotations.any { it is LocalOnly }
                val elemDesc = descriptor.getElementDescriptor(idx)

                if (elemDesc.kind == StructureKind.CLASS || elemDesc.kind == StructureKind.OBJECT) {
                    currentPath = basePath + name
                    currentValue = null
                    return idx
                }

                val primaryPath = basePath + name
                val value = findValueWithFallbacks(primaryPath, annotations, isLocal)
                if (value != null) {
                    val isUnknownEnum =
                        elemDesc.kind == kotlinx.serialization.descriptors.SerialKind.ENUM &&
                            value is SettingValue.Str &&
                            elemDesc.getElementIndex(value.value) == CompositeDecoder.UNKNOWN_NAME
                    if (!isUnknownEnum) {
                        currentPath = primaryPath
                        currentValue = value
                        return idx
                    }
                }
            }
            return CompositeDecoder.DECODE_DONE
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
            return null
        }

        override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder =
            when (descriptor.kind) {
                StructureKind.LIST -> {
                    val items =
                        (currentValue as? SettingValue.ListVal)?.value?.mapNotNull {
                            (it as? SettingValue.Str)?.value
                        } ?: emptyList()
                    SettingsTreeDecoder(
                            reader,
                            currentPath,
                            forceLocalOnly,
                            descriptor,
                            serializersModule,
                        )
                        .apply { listItems = items }
                }
                StructureKind.CLASS,
                StructureKind.OBJECT ->
                    if (currentPath == basePath) {
                        this
                    } else {
                        SettingsTreeDecoder(reader, currentPath, forceLocalOnly, descriptor)
                    }
                else -> this
            }

        override fun decodeBoolean(): Boolean = (currentValue as SettingValue.Bool).value

        override fun decodeInt(): Int = (currentValue as SettingValue.IntVal).value

        override fun decodeLong(): Long = (currentValue as SettingValue.LongVal).value

        override fun decodeFloat(): Float = (currentValue as SettingValue.DoubleVal).value.toFloat()

        override fun decodeDouble(): Double = (currentValue as SettingValue.DoubleVal).value

        override fun decodeString(): String {
            val items = listItems
            return if (items != null) {
                items[listIndex - 1]
            } else {
                (currentValue as SettingValue.Str).value
            }
        }

        override fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
            val name = (currentValue as SettingValue.Str).value
            return enumDescriptor.getElementIndex(name)
        }

        override fun decodeNotNullMark(): Boolean = currentValue !is SettingValue.Null

        override fun decodeNull(): Nothing? = null
    }
}
