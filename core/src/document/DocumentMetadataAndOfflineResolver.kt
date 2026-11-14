package io.github.ptitjes.lava.core.document

import io.github.ptitjes.lava.core.document.text.TextCrdt
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import kotlin.jvm.JvmName
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Internal helper encapsulating document type metadata resolution/persistence, legacy [TextCrdt]
 * format fallback detection, and offline plain-text reading.
 */
internal class DocumentMetadataAndOfflineResolver(
    private val store: DurableStore,
    private val peerId: String = "peer-default",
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
        val metaBytes = store.read(DurableStoreKeys.docMeta(docId.value))
        if (metaBytes != null) {
            val meta = runCatching {
                json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString())
            }
                .getOrNull()
            if (meta != null && meta.docTypeId.isNotBlank()) return meta.docTypeId.toDocTypeId()
        }

        val contentBytes = store.read(DurableStoreKeys.docContent(docId.value))
        if (contentBytes != null) {
            val isText = runCatching {
                TextCrdt.decode(contentBytes)
            }
                .isSuccess
            if (isText) return DocTypeIds.Text
        }

        return null
    }

    @JvmName("resolvePersistedDocTypeIdOrNullByString")
    suspend fun resolvePersistedDocTypeIdOrNull(docId: String): String? =
        resolvePersistedDocTypeIdOrNull(docId.toDocId())?.value

    /** Read the explicitly persisted [docTypeId] from metadata storage (`meta.json`) if present. */
    suspend fun readPersistedDocTypeId(docId: DocId): DocTypeId? {
        val metaBytes = store.read(DurableStoreKeys.docMeta(docId.value)) ?: return null
        return runCatching {
            json.decodeFromString<DocumentMetadata>(metaBytes.decodeToString())
        }
            .getOrNull()
            ?.docTypeId
            ?.ifBlank { null }
            ?.toDocTypeId()
    }

    @JvmName("readPersistedDocTypeIdByString")
    suspend fun readPersistedDocTypeId(docId: String): String? =
        readPersistedDocTypeId(docId.toDocId())?.value

    /** Persist or update the [docTypeId] metadata for [docId] in storage. */
    suspend fun writeDocTypeId(docId: DocId, docTypeId: DocTypeId) {
        val meta = DocumentMetadata(docTypeId = docTypeId.value)
        store.write(
            DurableStoreKeys.docMeta(docId.value),
            json.encodeToString(meta).encodeToByteArray(),
        )
    }

    @JvmName("writeDocTypeIdByString")
    suspend fun writeDocTypeId(docId: String, docTypeId: String) =
        writeDocTypeId(docId.toDocId(), docTypeId.toDocTypeId())

    /** Persist or update the [docTypeId] metadata for [docId] atomically in storage. */
    suspend fun writeDocTypeIdAtomically(docId: DocId, docTypeId: DocTypeId) {
        val meta = DocumentMetadata(docTypeId = docTypeId.value)
        store.writeAtomically(
            DurableStoreKeys.docMeta(docId.value),
            json.encodeToString(meta).encodeToByteArray(),
        )
    }

    @JvmName("writeDocTypeIdAtomicallyByString")
    suspend fun writeDocTypeIdAtomically(docId: String, docTypeId: String) =
        writeDocTypeIdAtomically(docId.toDocId(), docTypeId.toDocTypeId())

    /**
     * Read the full plain text of an offline document (not currently in memory) from storage.
     *
     * Checks cached plain text (`docText`) first, and falls back to loading the persisted CRDT
     * state using the resolved [docTypeId] and serializing it.
     */
    suspend fun readOfflineDocumentText(docId: DocId): String {
        val bytes = store.read(DurableStoreKeys.docText(docId.value))
        if (bytes != null) {
            return bytes.decodeToString()
        }
        val docTypeId = resolvePersistedDocTypeIdOrNull(docId) ?: DocTypeIds.MarkdownLd
        @Suppress("UNCHECKED_CAST")
        val handler = typeRegistry.handlerFor(docTypeId) as DocumentTypeHandler<Document<*, *, *>>
        val loaded = handler.loadDocument(store, docId, ReplicaId(peerId))
        return if (loaded != null) {
            handler.serializeToText(loaded)
        } else {
            ""
        }
    }

    @JvmName("readOfflineDocumentTextByString")
    suspend fun readOfflineDocumentText(docId: String): String =
        readOfflineDocumentText(docId.toDocId())
}
