package io.github.ptitjes.lava.core.repository

import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable

/** Type-safe identifier for a Root (top-level tree hierarchy and replication boundary). */
@Serializable
@JvmInline
public value class RootId(public val value: String) : Comparable<RootId> {
    override fun compareTo(other: RootId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public fun random(): RootId = RootId("root-${Random.nextLong().toULong().toString(16)}")
    }
}

/** Converts a string to a [RootId]. */
public fun String.toRootId(): RootId = RootId(this)
