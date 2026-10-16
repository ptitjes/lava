package io.github.ptitjes.lava.core.foundation

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

@Serializable
@JvmInline
public value class DocTypeId(public val value: String) {
    override fun toString(): String = value
}

public object DocTypeIds {
    public val Text: DocTypeId = DocTypeId("text")
    public val Whiteboard: DocTypeId = DocTypeId("whiteboard")
    public val Canvas: DocTypeId = DocTypeId("canvas")
    public val Sheet: DocTypeId = DocTypeId("sheet")
}

public fun String.toDocTypeId(): DocTypeId = DocTypeId(this)
