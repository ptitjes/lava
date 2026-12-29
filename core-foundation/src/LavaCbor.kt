package io.github.ptitjes.lava.core.foundation

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor

/** Shared CBOR configuration for all Lava wire and storage serialization. */
@OptIn(ExperimentalSerializationApi::class)
public val LavaCbor: Cbor = Cbor {
    ignoreUnknownKeys = true
    alwaysUseByteString = true
}
