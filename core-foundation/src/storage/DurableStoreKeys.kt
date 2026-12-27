package io.github.ptitjes.lava.core.foundation.storage

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.store.StoreKey

@OptIn(ExperimentalSerializationApi::class)
public val StoreCbor: Cbor = Cbor { ignoreUnknownKeys = true }

/** Standardized deterministic store key conventions across Lava. */
@Suppress("TooManyFunctions")
public object DurableStoreKeys {
    public const val ROOT_SYNC_METADATA_PREFIX: String = "sync/roots/"

    private val IdentityDeviceKey: StoreKey = StoreKey("identity/device-key.enc")

    private val KeyringContacts: StoreKey = StoreKey("keyring/contacts.crdt")

    public fun rootTree(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/tree.crdt")

    public fun rootNodeMeta(rootId: RootId): StoreKey =
        StoreKey("roots/${rootId.value}/node-meta.crdt")

    public fun rootKinds(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/kinds.json")

    public fun rootClock(rootId: RootId): TypedStoreKey<Long> =
        TypedStoreKey("roots/${rootId.value}/clock.meta", Long.serializer())

    public fun rootPolicy(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/policy.crdt")

    public fun rootSyncMetadata(rootId: RootId): StoreKey =
        StoreKey("${ROOT_SYNC_METADATA_PREFIX}${rootId.value}.json")

    public fun rootContentKey(rootId: RootId): StoreKey = StoreKey("keys/roots/${rootId.value}.bin")

    public fun docContent(docId: DocId): StoreKey = StoreKey("docs/${docId.value}/content.crdt")

    public fun docText(docId: DocId): TypedStoreKey<String> =
        TypedStoreKey("docs/${docId.value}/content.txt", String.serializer())

    public fun docFrontier(docId: DocId): StoreKey = StoreKey("docs/${docId.value}/frontier.clock")

    public fun identityDeviceKey(): StoreKey = IdentityDeviceKey

    public fun keyringContacts(): StoreKey = KeyringContacts
}
