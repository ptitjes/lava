package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.document.text.TextCrdt
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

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
        val metaBytes = store.read(DurableStoreKeys.docMeta(docId))
        if (metaBytes != null) {
            val meta = runCatching {
                json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString())
            }
                .getOrNull()
            if (meta != null && meta.docTypeId.isNotBlank()) return DocTypeId(meta.docTypeId)
        }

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
        val metaBytes = store.read(DurableStoreKeys.docMeta(docId)) ?: return null
        return runCatching {
            json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString())
        }
            .getOrNull()
            ?.docTypeId
            ?.ifBlank { null }
            ?.let { DocTypeId(it) }
    }

    /** Persist or update the [docTypeId] metadata for [docId] in storage. */
    suspend fun writeDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        val meta = DocumentMetadata(docTypeId = docTypeId.value)
        store.write(
            DurableStoreKeys.docMeta(docId),
            json.encodeToString(meta).encodeToByteArray(),
        )
    }

    /** Persist or update the [docTypeId] metadata for [docId] atomically in storage. */
    suspend fun writeDocTypeIdAtomically(docId: DocId, docTypeId: DocTypeId) {
        val meta = DocumentMetadata(docTypeId = docTypeId.value)
        store.writeAtomically(
            DurableStoreKeys.docMeta(docId),
            json.encodeToString(meta).encodeToByteArray(),
        )
    }

    /**
     * Read the full plain text of an offline document (not currently in memory) from storage.
     *
     * Checks cached plain text (`docText`) first, and falls back to loading the persisted CRDT
     * state using the resolved [docTypeId] and serializing it.
     */
    suspend fun readOfflineDocumentText(docId: DocId): String {
        val bytes = store.read(DurableStoreKeys.docText(docId))
        if (bytes != null) {
            return bytes.decodeToString()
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
