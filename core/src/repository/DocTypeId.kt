package io.github.ptitjes.lava.core.repository

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

/**
 * Semantic URN specifying a Document's data model and compatible editor plugins (e.g.,
 * `lava:type:text`, `lava:type:markdown`, `lava:type:markdown-ld`).
 */
@Serializable
@JvmInline
public value class DocTypeId(public val value: String) : Comparable<DocTypeId> {
    override fun compareTo(other: DocTypeId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public val TEXT: DocTypeId = DocTypeId(DocTypeIds.TEXT)
        public val MARKDOWN: DocTypeId = DocTypeId(DocTypeIds.MARKDOWN)
        public val MARKDOWN_LD: DocTypeId = DocTypeId(DocTypeIds.MARKDOWN_LD)
    }
}

/** Converts a string to a [DocTypeId]. */
public fun String.toDocTypeId(): DocTypeId = DocTypeId(this)
