package io.github.ptitjes.lava.core.storage

import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextCrdt
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Save [Text] document state, rendered text, and causal frontier to [DurableStore].
 */
@OptIn(ExperimentalSerializationApi::class)
public suspend fun Text.save(store: DurableStore, docId: String) {
    val contentKey = DurableStoreKeys.docContent(docId)
    val textKey = DurableStoreKeys.docText(docId)
    val frontierKey = DurableStoreKeys.docFrontier(docId)

    val contentBytes = TextCrdt.encode(currentState)
    val textBytes = text().encodeToByteArray()
    val frontierBytes = Cbor.encodeToByteArray(VersionVector.serializer(), currentState.causalFloor())

    store.writeAtomically(contentKey, contentBytes)
    store.writeAtomically(textKey, textBytes)
    store.writeAtomically(frontierKey, frontierBytes)
}

/**
 * Load a [Text] document from [DurableStore], or return null if no content exists.
 */
public suspend fun loadTextDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): Text? {
    val contentKey = DurableStoreKeys.docContent(docId)
    val bytes = store.read(contentKey) ?: return null
    val crdt = TextCrdt.decode(bytes)
    return Text(
        replicaId = replicaId,
        initialState = crdt,
    )
}

public suspend fun loadTextDocument(
    store: DurableStore,
    docId: String,
    replicaId: String,
): Text? = loadTextDocument(store, docId, ReplicaId(replicaId))

/**
 * Load or create a [Text] document from [DurableStore].
 */
public suspend fun getOrLoadTextDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): Text {
    return loadTextDocument(store, docId, replicaId) ?: Text(replicaId = replicaId)
}

public suspend fun getOrLoadTextDocument(
    store: DurableStore,
    docId: String,
    replicaId: String,
): Text = getOrLoadTextDocument(store, docId, ReplicaId(replicaId))
