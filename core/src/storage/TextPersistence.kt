package io.github.ptitjes.lava.core.storage

import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.text.MdLdRichText
import io.github.ptitjes.lava.core.document.text.MdRichText
import io.github.ptitjes.lava.core.document.text.RichTextCrdt
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.TextCrdt
import io.github.ptitjes.lava.core.document.text.TextEditor
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.repository.DocTypeIds
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Persisted document text snapshot containing both unformatted plain text and formatted text. */
public data class PersistedDocumentSnapshot(
    public val plainText: String,
    public val formattedText: String,
)

/** Save [Text] document state, rendered text, and causal frontier to [DurableStore]. */
@OptIn(ExperimentalSerializationApi::class)
public suspend fun Text.save(store: DurableStore, docId: String): PersistedDocumentSnapshot {
    val contentKey = DurableStoreKeys.docContent(docId)
    val textKey = DurableStoreKeys.docText(docId)
    val frontierKey = DurableStoreKeys.docFrontier(docId)

    val contentBytes = TextCrdt.encode(currentState)
    val txt = currentRope.text()
    val textBytes = txt.encodeToByteArray()
    val frontierBytes =
        Cbor.encodeToByteArray(VersionVector.serializer(), currentState.causalFloor())

    store.writeAtomically(contentKey, contentBytes)
    store.writeAtomically(textKey, textBytes)
    store.writeAtomically(frontierKey, frontierBytes)
    return PersistedDocumentSnapshot(plainText = txt, formattedText = txt)
}

/** Load a [Text] document from [DurableStore], or return null if no content exists. */
public suspend fun loadTextDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): Text? {
    val contentKey = DurableStoreKeys.docContent(docId)
    val bytes = store.read(contentKey) ?: return null
    val crdt = runCatching { TextCrdt.decode(bytes) }.getOrNull()
    if (crdt != null) {
        return Text(
            replicaId = replicaId,
            initialState = crdt,
        )
    }
    val textBytes = store.read(DurableStoreKeys.docText(docId))
    if (textBytes != null) {
        val doc = Text(replicaId = replicaId)
        doc.edit { insert(0, textBytes.decodeToString()) }
        return doc
    }
    return null
}

public suspend fun loadTextDocument(
    store: DurableStore,
    docId: String,
    replicaId: String,
): Text? = loadTextDocument(store, docId, ReplicaId(replicaId))

/** Load or create a [Text] document from [DurableStore]. */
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

/**
 * Save a Stage 2 [MdRichText] document's CRDT state (`content.crdt`), serialized Markdown
 * (`content.txt`), and Lamport clock (`frontier.clock`) to [store].
 */
public suspend fun MdRichText.saveMd(
    store: DurableStore,
    docId: String,
): PersistedDocumentSnapshot {
    val bytes = RichTextCrdt.encode(currentState, MdBlock.serializer(), MdSpan.serializer())
    val mdText = MarkdownCodec.serialize(currentRope)
    val plainText = currentRope.text()
    store.write(DurableStoreKeys.docContent(docId), bytes)
    store.write(DurableStoreKeys.docText(docId), mdText.encodeToByteArray())
    store.write(DurableStoreKeys.docFrontier(docId), lamportClock.toString().encodeToByteArray())
    return PersistedDocumentSnapshot(plainText = plainText, formattedText = mdText)
}

/**
 * Load a Stage 2 [MdRichText] document from [store] (with graceful fallback from legacy `TextCrdt`
 * or `content.txt` via [MarkdownCodec.parse]).
 */
public suspend fun loadMdDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): MdRichText? {
    val bytes = store.read(DurableStoreKeys.docContent(docId))
    val clockBytes = store.read(DurableStoreKeys.docFrontier(docId))
    val clock = clockBytes?.decodeToString()?.trim()?.toLongOrNull() ?: 0L

    if (bytes != null) {
        val richCrdt = runCatching {
            RichTextCrdt.decode(bytes, MdBlock.serializer(), MdSpan.serializer())
        }
            .getOrNull()
        if (richCrdt != null) {
            return MdRichText(
                replicaId = replicaId,
                initialState = richCrdt,
                initialLamportClock = clock,
            )
        }
        // Fallback: legacy TextCrdt snapshot — migrate once and persist in MdRichTextCrdt format
        val legacyText = runCatching { TextCrdt.decode(bytes).text() }.getOrNull()
        if (legacyText != null) {
            val migrated = MarkdownCodec.parse(replicaId, legacyText)
            migrated.saveMd(store, docId)
            return migrated
        }
    }

    val rawTxt = store.read(DurableStoreKeys.docText(docId))?.decodeToString()
    if (rawTxt != null) {
        val migrated = MarkdownCodec.parse(replicaId, rawTxt)
        migrated.saveMd(store, docId)
        return migrated
    }
    return null
}

public suspend fun getOrLoadMdDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): MdRichText = loadMdDocument(store, docId, replicaId) ?: MdRichText(replicaId = replicaId)

public suspend fun getOrLoadMdDocument(
    store: DurableStore,
    docId: String,
    replicaId: String,
): MdRichText = getOrLoadMdDocument(store, docId, ReplicaId(replicaId))

/**
 * Save a Stage 3 [MdLdRichText] document's CRDT state (`content.crdt`), serialized MD-LD
 * (`content.txt`), and Lamport clock (`frontier.clock`) to [store].
 */
public suspend fun MdLdRichText.saveMdLd(
    store: DurableStore,
    docId: String,
): PersistedDocumentSnapshot {
    val bytes = RichTextCrdt.encode(currentState, MdLdBlock.serializer(), MdLdSpan.serializer())
    val mdldText = MDLDCodec.serialize(currentRope)
    val plainText = currentRope.text()
    store.writeAtomically(DurableStoreKeys.docContent(docId), bytes)
    store.writeAtomically(DurableStoreKeys.docText(docId), mdldText.encodeToByteArray())
    store.writeAtomically(
        DurableStoreKeys.docFrontier(docId),
        lamportClock.toString().encodeToByteArray(),
    )
    return PersistedDocumentSnapshot(plainText = plainText, formattedText = mdldText)
}

/**
 * Load a Stage 3 [MdLdRichText] document from [store] (with graceful fallback from legacy
 * `TextCrdt` or `content.txt` via [MDLDCodec.parse]).
 */
public suspend fun loadMdLdDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): MdLdRichText? {
    val bytes = store.read(DurableStoreKeys.docContent(docId))
    val clockBytes = store.read(DurableStoreKeys.docFrontier(docId))
    val clock = clockBytes?.decodeToString()?.trim()?.toLongOrNull() ?: 0L

    if (bytes != null) {
        val richCrdt = runCatching {
            RichTextCrdt.decode(bytes, MdLdBlock.serializer(), MdLdSpan.serializer())
        }
            .getOrNull()
        if (richCrdt != null) {
            return MdLdRichText(
                replicaId = replicaId,
                initialState = richCrdt,
                initialLamportClock = clock,
            )
        }
        // Fallback: legacy TextCrdt snapshot — migrate once and persist in MdLdRichTextCrdt format
        val legacyText = runCatching { TextCrdt.decode(bytes).text() }.getOrNull()
        if (legacyText != null) {
            val migrated = MDLDCodec.parse(replicaId, legacyText)
            migrated.saveMdLd(store, docId)
            return migrated
        }
    }

    val rawTxt = store.read(DurableStoreKeys.docText(docId))?.decodeToString()
    if (rawTxt != null) {
        val migrated = MDLDCodec.parse(replicaId, rawTxt)
        migrated.saveMdLd(store, docId)
        return migrated
    }
    return null
}

public suspend fun getOrLoadMdLdDocument(
    store: DurableStore,
    docId: String,
    replicaId: ReplicaId,
): MdLdRichText = loadMdLdDocument(store, docId, replicaId) ?: MdLdRichText(replicaId = replicaId)

public suspend fun getOrLoadMdLdDocument(
    store: DurableStore,
    docId: String,
    replicaId: String,
): MdLdRichText = getOrLoadMdLdDocument(store, docId, ReplicaId(replicaId))

/**
 * Load any document from [store] according to its [docTypeId] (`lava:type:text`,
 * `lava:type:markdown`, or `lava:type:markdown-ld`).
 */
public suspend fun loadDocumentByType(
    store: DurableStore,
    docId: String,
    docTypeId: String,
    replicaId: String,
): Document<*, TextRope<*>, TextEditor<*>>? =
    when (docTypeId) {
        DocTypeIds.TEXT -> loadTextDocument(store, docId, replicaId)
        DocTypeIds.MARKDOWN -> loadMdDocument(store, docId, ReplicaId(replicaId))
        else -> loadMdLdDocument(store, docId, ReplicaId(replicaId))
    } as Document<*, TextRope<*>, TextEditor<*>>?

/** Save any prose [Document] to [store] according to its [docTypeId]. */
@Suppress("UNCHECKED_CAST")
public suspend fun saveDocumentByType(
    document: Document<*, TextRope<*>, out TextEditor<*>>,
    docTypeId: String,
    store: DurableStore,
    docId: String,
): PersistedDocumentSnapshot =
    when {
        document is Text || docTypeId == DocTypeIds.TEXT || docTypeId == "text" ->
            (document as? Text)?.save(store, docId)
                ?: PersistedDocumentSnapshot(
                    document.currentRope.text(),
                    document.currentRope.text(),
                )
        docTypeId == DocTypeIds.MARKDOWN || docTypeId == "markdown" ->
            (document as? MdRichText)?.saveMd(store, docId)
                ?: (document as? Text)?.save(store, docId)
                ?: PersistedDocumentSnapshot(
                    document.currentRope.text(),
                    document.currentRope.text(),
                )
        else ->
            (document as? MdLdRichText)?.saveMdLd(store, docId)
                ?: (document as? Text)?.save(store, docId)
                ?: (document as? MdRichText)?.saveMd(store, docId)
                ?: PersistedDocumentSnapshot(
                    document.currentRope.text(),
                    document.currentRope.text(),
                )
    }
