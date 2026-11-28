package io.github.ptitjes.lava.core.storage

import io.github.ptitjes.lava.core.document.DocSyncSummary
import io.github.ptitjes.lava.core.document.DocumentMetadata
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.decode
import io.github.ptitjes.lava.core.foundation.storage.encode
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.tree.RootManifest
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.builtins.serializer

public typealias StoreKey<T> = io.github.ptitjes.lava.core.foundation.storage.StoreKey<T>

public typealias DurableStore = io.github.ptitjes.lava.core.foundation.storage.DurableStore

public typealias InMemoryDurableStore =
    io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore

public typealias CrashSimulatedDurableStore =
    io.github.ptitjes.lava.core.foundation.storage.CrashSimulatedDurableStore

public fun <T : Any> StoreKey<T>.encode(value: T): ByteArray =
    (this as io.github.ptitjes.lava.core.foundation.storage.StoreKey<T>).encode(value)

public fun <T : Any> StoreKey<T>.decode(bytes: ByteArray): T =
    (this as io.github.ptitjes.lava.core.foundation.storage.StoreKey<T>).decode(bytes)

public object DurableStoreKeys {
    public const val ROOT_SYNC_METADATA_PREFIX: String = "sync/roots/"

    public object IdentityDeviceKey :
        StoreKey<ByteArray>("identity/device-key.enc", ByteArraySerializer())

    public object KeyringContacts :
        StoreKey<ByteArray>("keyring/contacts.crdt", ByteArraySerializer())

    public fun rootManifest(rootId: RootId): StoreKey<RootManifest> =
        StoreKey("roots/${rootId.value}/manifest.json", RootManifest.serializer())

    public fun rootTree(rootId: RootId): StoreKey<ByteArray> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootTree(rootId)

    public fun rootNodeMeta(rootId: RootId): StoreKey<ByteArray> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootNodeMeta(rootId)

    public fun rootKinds(rootId: RootId): StoreKey<ByteArray> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootKinds(rootId)

    public fun rootClock(rootId: RootId): StoreKey<Long> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootClock(rootId)

    public fun rootPolicy(rootId: RootId): StoreKey<ByteArray> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootPolicy(rootId)

    public fun rootSyncMetadata(rootId: RootId): StoreKey<ByteArray> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootSyncMetadata(rootId)

    public fun rootContentKey(rootId: RootId): StoreKey<ByteArray> =
        io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys.rootContentKey(rootId)

    public fun docContent(docId: DocId): StoreKey<ByteArray> =
        StoreKey("docs/${docId.value}/content.crdt", ByteArraySerializer())

    public fun docText(docId: DocId): StoreKey<String> =
        StoreKey("docs/${docId.value}/content.txt", String.serializer())

    public fun docFrontier(docId: DocId): StoreKey<ByteArray> =
        StoreKey("docs/${docId.value}/frontier.clock", ByteArraySerializer())

    public fun docMeta(docId: DocId): StoreKey<DocumentMetadata> =
        StoreKey("docs/${docId.value}/meta.json", DocumentMetadata.serializer())

    public fun docSyncSummary(docId: DocId): StoreKey<DocSyncSummary> =
        StoreKey("docs/${docId.value}/sync-summary.cbor", DocSyncSummary.serializer())

    public fun identityDeviceKey(): StoreKey<ByteArray> = IdentityDeviceKey

    public fun keyringContacts(): StoreKey<ByteArray> = KeyringContacts
}
