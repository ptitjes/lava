package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

public interface DocumentRepository {
    public fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState>
    public suspend fun insertText(rootId: String, docId: String, offset: Int, text: String)
    public suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int)
    public suspend fun undo(rootId: String, docId: String): Boolean
    public suspend fun redo(rootId: String, docId: String): Boolean
    public suspend fun saveDocument(rootId: String, docId: String)
    public fun observePresence(docId: String): StateFlow<PresenceState>
    public fun observePresenceFramePaced(docId: String, frameDurationMs: Long = 16L): Flow<PresenceState>
    public suspend fun updateLocalCaret(docId: String, offset: Int, selectionStart: Int? = null, selectionEnd: Int? = null)
    public suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle
}

public class LavaDocumentRepository(
    private val engine: LavaEngine,
    public val sessionManager: DocumentSessionManager = engine.sessionManager,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DocumentRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val documentFlows = mutableMapOf<String, MutableStateFlow<DocumentState>>()
    private val presenceFlows = mutableMapOf<String, MutableStateFlow<PresenceState>>()

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        return sessionManager.acquireSession(rootId, docId)
    }

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.contentState
        }

        return documentFlows.getOrPut(docId) {
            val initial = DocumentState(
                docId = docId,
                rootId = rootId,
                title = docId,
                text = "",
                isLoaded = false,
            )
            val flow = MutableStateFlow(initial)
            scope.launch(dispatcher) {
                val docSeq = engine.openDocument(docId, rootId)
                val text = docSeq.text()
                flow.value = DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = docId,
                    text = text,
                    lamportClock = docSeq.lamportClock,
                    isLoaded = true,
                    canUndo = docSeq.undoManager.canUndo(),
                    canRedo = docSeq.undoManager.canRedo(),
                )
            }
            flow
        }.asStateFlow()
    }

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.insertText(offset, text)
            return@withContext
        }

        val docSeq = engine.openDocument(docId, rootId)
        for (i in text.indices) {
            docSeq.insertAt(offset + i, text[i])
        }
        docSeq.flushActiveGroup()
        engine.indexDocumentText(docId, rootId, docId)

        val flow = documentFlows.getOrPut(docId) {
            MutableStateFlow(DocumentState(docId = docId, rootId = rootId, title = docId, text = ""))
        }
        flow.value = DocumentState(
            docId = docId,
            rootId = rootId,
            title = docId,
            text = docSeq.text(),
            lamportClock = docSeq.lamportClock,
            isLoaded = true,
            canUndo = docSeq.undoManager.canUndo(),
            canRedo = docSeq.undoManager.canRedo(),
        )
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.deleteText(offset, length)
            return@withContext
        }

        val docSeq = engine.openDocument(docId, rootId)
        repeat(length) {
            docSeq.removeAt(offset)
        }
        docSeq.flushActiveGroup()
        engine.indexDocumentText(docId, rootId, docId)

        val flow = documentFlows.getOrPut(docId) {
            MutableStateFlow(DocumentState(docId = docId, rootId = rootId, title = docId, text = ""))
        }
        flow.value = DocumentState(
            docId = docId,
            rootId = rootId,
            title = docId,
            text = docSeq.text(),
            lamportClock = docSeq.lamportClock,
            isLoaded = true,
            canUndo = docSeq.undoManager.canUndo(),
            canRedo = docSeq.undoManager.canRedo(),
        )
    }

    override suspend fun undo(rootId: String, docId: String): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return@withContext existingSession.undo()
        }

        val docSeq = engine.openDocument(docId, rootId)
        val success = docSeq.undo()
        if (success) {
            engine.indexDocumentText(docId, rootId, docId)
            val flow = documentFlows.getOrPut(docId) {
                MutableStateFlow(DocumentState(docId = docId, rootId = rootId, title = docId, text = ""))
            }
            flow.value = DocumentState(
                docId = docId,
                rootId = rootId,
                title = docId,
                text = docSeq.text(),
                lamportClock = docSeq.lamportClock,
                isLoaded = true,
                canUndo = docSeq.undoManager.canUndo(),
                canRedo = docSeq.undoManager.canRedo(),
            )
        }
        success
    }

    override suspend fun redo(rootId: String, docId: String): Boolean = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return@withContext existingSession.redo()
        }

        val docSeq = engine.openDocument(docId, rootId)
        val success = docSeq.redo()
        if (success) {
            engine.indexDocumentText(docId, rootId, docId)
            val flow = documentFlows.getOrPut(docId) {
                MutableStateFlow(DocumentState(docId = docId, rootId = rootId, title = docId, text = ""))
            }
            flow.value = DocumentState(
                docId = docId,
                rootId = rootId,
                title = docId,
                text = docSeq.text(),
                lamportClock = docSeq.lamportClock,
                isLoaded = true,
                canUndo = docSeq.undoManager.canUndo(),
                canRedo = docSeq.undoManager.canRedo(),
            )
        }
        success
    }

    override suspend fun saveDocument(rootId: String, docId: String): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.save()
            return@withContext
        }

        val docSeq = engine.openDocument(docId, rootId)
        docSeq.save(engine.store, docId)
    }

    override fun observePresence(docId: String): StateFlow<PresenceState> {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.presenceState
        }

        return presenceFlows.getOrPut(docId) {
            val initial = PresenceState(docId = docId, localPeerId = engine.peerId)
            val flow = MutableStateFlow(initial)
            val channel = engine.getPresenceChannel(docId)
            if (channel != null) {
                scope.launch(dispatcher) {
                    channel.presence.collect { presenceMap ->
                        val remote = presenceMap.values.filter { it.peerId != engine.peerId }.map {
                            PresenceCaret(
                                peerId = it.peerId,
                                displayName = it.peerId,
                                offset = it.cursor.index,
                                selectionStart = it.selection?.start,
                                selectionEnd = it.selection?.end,
                                colorIndex = it.peerId.hashCode().mod(12),
                                lastActiveTimestamp = it.updatedAt,
                            )
                        }
                        flow.value = PresenceState(
                            docId = docId,
                            localPeerId = engine.peerId,
                            remoteCarets = remote,
                        )
                    }
                }
            }
            flow
        }.asStateFlow()
    }

    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            return existingSession.presenceState.framePaced(frameDurationMs)
        }
        return observePresence(docId).framePaced(frameDurationMs)
    }

    override suspend fun updateLocalCaret(
        docId: String,
        offset: Int,
        selectionStart: Int?,
        selectionEnd: Int?,
    ): Unit = withContext(dispatcher) {
        val existingSession = sessionManager.getSession(docId)
        if (existingSession != null && !existingSession.isDisposed) {
            existingSession.updateLocalCaret(offset, selectionStart, selectionEnd)
            return@withContext
        }

        val channel = engine.getPresenceChannel(docId) ?: return@withContext
        channel.setCursor(offset)
        if (selectionStart != null && selectionEnd != null) {
            channel.setSelection(selectionStart, selectionEnd)
        } else {
            channel.clearSelection()
        }
    }
}
