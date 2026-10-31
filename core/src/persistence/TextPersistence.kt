package io.github.ptitjes.lava.core.persistence

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import io.github.ptitjes.lava.core.richtext.Text
import io.github.ptitjes.lava.core.richtext.TextCrdt
import io.github.ptitjes.lava.core.tree.DurableStore
import io.github.ptitjes.lava.core.tree.DurableStoreKeys

/**
 * Save [Text] document state, rendered text, and causal frontier to [DurableStore].
 */
@OptIn(ExperimentalSerializationApi::class)
public suspend fun Text.save(store: DurableStore, docId: String) {
    val contentKey = DurableStoreKeys.docContent(docId)
    val textKey = DurableStoreKeys.docText(docId)
    val frontierKey = DurableStoreKeys.docFrontier(docId)

    val contentBytes = TextCrdt.encode(state)
    val textBytes = text().encodeToByteArray()
    val frontierBytes = Cbor.encodeToByteArray(VersionVector.serializer(), state.causalFloor())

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
