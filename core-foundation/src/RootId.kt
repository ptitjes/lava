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
        public val DEFAULT_PERSONAL: RootId = RootId("personal")

        public fun random(): RootId = RootId("root-${Random.nextLong().toULong().toString(16)}")
    }
}

public fun RootId.isDefaultPersonal(): Boolean = this == RootId.DEFAULT_PERSONAL

public fun String.toRootId(): RootId = RootId(this)
