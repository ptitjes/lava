package io.github.ptitjes.lava.core.foundation

import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable

@Serializable
@JvmInline
public value class RootId(public val value: String) : Comparable<RootId> {
    override fun compareTo(other: RootId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public fun random(): RootId = RootId("root-${Random.nextLong().toULong().toString(16)}")
    }
}

public fun String.toRootId(): RootId = RootId(this)
