package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.TextCrdt
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.DurableStore

/**
 * Internal helper encapsulating document type metadata resolution/persistence, legacy [TextCrdt]
 * format fallback detection, and offline plain-text reading.
 */
internal class DocumentMetadataAndOfflineResolver(
    private val store: DurableStore,
    private val peerId: ReplicaId = ReplicaId("peer-default"),
    private val typeRegistry: DocumentTypeRegistry = DocumentTypeRegistry.INSTANCE,
    private val json: Json = defaultJson,
) {
    companion object {
        private val defaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }

    /**
     * Resolve the persisted [docTypeId] for [docId], checking `meta.json` first and falling back to
     * legacy [TextCrdt] content inspection.
     *
     * Returns null if no metadata is found and content is not legacy [TextCrdt].
     */
    suspend fun resolvePersistedDocTypeIdOrNull(docId: DocId): DocTypeId? {
        val meta = runCatching { store.read(DurableStoreKeys.docMeta(docId)) }.getOrNull()
        if (meta != null && meta.docTypeId.isNotBlank()) return DocTypeId(meta.docTypeId)

        val contentBytes = store.read(DurableStoreKeys.docContent(docId))
        if (contentBytes != null) {
            val isText = runCatching {
                TextCrdt.decode(contentBytes)
            }
                .isSuccess
            if (isText) return DocTypeIds.Text
        }

        return null
    }

    /** Read the explicitly persisted [docTypeId] from metadata storage (`meta.json`) if present. */
    suspend fun readPersistedDocTypeId(docId: DocId): DocTypeId? {
        val meta = runCatching { store.read(DurableStoreKeys.docMeta(docId)) }.getOrNull()
        return meta?.docTypeId?.ifBlank { null }?.let { DocTypeId(it) }
    }

    /** Persist or update the [docTypeId] metadata for [docId] in storage. */
    suspend fun writeDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        val meta = DocumentMetadata(docTypeId = docTypeId.value)
        store.write(DurableStoreKeys.docMeta(docId), meta)
    }

    /** Persist or update the [docTypeId] metadata for [docId] atomically in storage. */
    suspend fun writeDocTypeIdAtomically(docId: DocId, docTypeId: DocTypeId) {
        val meta = DocumentMetadata(docTypeId = docTypeId.value)
        store.write(DurableStoreKeys.docMeta(docId), meta)
    }

    /**
     * Read the full plain text of an offline document (not currently in memory) from storage.
     *
     * Checks cached plain text (`docText`) first, and falls back to loading the persisted CRDT
     * state using the resolved [docTypeId] and serializing it.
     */
    suspend fun readOfflineDocumentText(docId: DocId): String {
        val text = store.read(DurableStoreKeys.docText(docId))
        if (text != null) {
            return text
        }
        val docTypeId = resolvePersistedDocTypeIdOrNull(docId) ?: DocTypeIds.MarkdownLd
        @Suppress("UNCHECKED_CAST")
        val handler = typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        val loaded = handler.loadDocument(store, docId, peerId)
        return if (loaded != null) {
            handler.serializeToText(loaded)
        } else {
            ""
        }
    }
}
