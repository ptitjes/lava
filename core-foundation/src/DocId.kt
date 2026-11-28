package io.github.ptitjes.lava.core.foundation

import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

@Serializable
@JvmInline
public value class DocId(public val value: String) {
    override fun toString(): String = value
}
