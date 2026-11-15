package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentCrdt
import io.github.ptitjes.lava.core.document.DocumentGcCoordinator
import io.github.ptitjes.lava.core.document.text.RichText
import io.github.ptitjes.lava.core.document.text.RichTextCrdt
import io.github.ptitjes.lava.core.document.text.Text
import io.github.ptitjes.lava.core.document.text.TextCrdt
import io.github.ptitjes.lava.core.document.text.base.NoBlock
import io.github.ptitjes.lava.core.document.util.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.RoomReplicator

/**
 * Replicates a [Document] managing [S] over a [Room] using the dedicated Content Channel
 * `"lava:doc:<docId>:content"`.
 *
 * Uses Kuilt's [RoomReplicator] and [Quilter] to replicate causal CRDT deltas, buffer out-of-order
 * frames, handle gap resends, and reconcile diverging partitions via Merkle anti-entropy digests.
 *
 * Automatically collects [Document.patches] to transmit minimal delta patches across the channel,
 * and merges remote [Quilter.state] emissions back into the document via [Document.piece].
 */
public class DocumentReplicator<S : DocumentCrdt<S>>(
    public val docId: DocId = DocId(""),
    public val document: Document<S, *, *>,
    public val room: Room,
    public val stateSerializer: KSerializer<S>,
    scope: CoroutineScope,
    config: QuilterConfig =
        QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
    private val onRemoteMerged: (suspend () -> Unit)? = null,
) {
    public val channelId: String = "lava:doc:${docId.value}:content"

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob

    private val _quilter: Quilter<S> =
        RoomReplicator(
            room = room,
            id = channelId,
            initial = document.currentState,
            stateSerializer = stateSerializer,
            scope = replicatorScope,
            config = config,
        )

    public val quilter: Quilter<S>
        get() = _quilter

    public val gcCoordinator: DocumentGcCoordinator<S> =
        DocumentGcCoordinator(
            quilter = _quilter,
            scope = replicatorScope,
        )

    init {
        // Observe Quilter state updates (applied from remote peers or local compaction) and piece
        // into document
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            _quilter.state.collect { remoteState ->
                val changed = document.piece(remoteState)
                if (changed) {
                    onRemoteMerged?.invoke()
                }
            }
        }

        // Automatically transmit local mutations as minimal delta patches
        // Document<S>.patches feeds minimal delta patches to Quilter.apply(patch)
        replicatorScope.launch(start = CoroutineStart.UNDISPATCHED) {
            document.patches.collect { patch ->
                if (replicatorJob.isActive) {
                    runSuspendCatching {
                        _quilter.apply(patch)
                    }
                }
            }
        }
    }

    /** Broadcast the current full document state to all connected peers. */
    public suspend fun broadcast() {
        broadcastFullState()
    }

    /** Broadcast the full document state to all connected peers via [Quilter]. */
    public suspend fun broadcastFullState() {
        if (replicatorJob.isActive) {
            runSuspendCatching {
                _quilter.apply(Patch(document.currentState))
            }
        }
    }

    /** Broadcast a minimal delta patch to all connected peers. */
    public suspend fun broadcastPatch(patch: Patch<S>) {
        if (replicatorJob.isActive) {
            runSuspendCatching {
                _quilter.apply(patch)
            }
        }
    }

    /** Broadcast a discrete mutation operation as an incremental delta to all connected peers. */
    public suspend fun broadcastOp(op: FugueOp<Char>) {
        if (!replicatorJob.isActive) return
        val textDoc = document as? Text ?: return
        val delta =
            when (op) {
                is FugueOp.Insert -> TextCrdt(baseSequence = Fugue.empty<Char>().apply(op))
                is FugueOp.Remove -> {
                    val (_, patch) =
                        ReversibleDeletions.empty<FugueId>()
                            .delete(textDoc.replicaId, textDoc.lamportClock, op.id)
                    TextCrdt(baseSequence = Fugue.empty(), deletions = patch.delta)
                }
                is FugueOp.Compact -> TextCrdt(baseSequence = Fugue.empty<Char>().apply(op))
            }
        runSuspendCatching {
            @Suppress("UNCHECKED_CAST") (_quilter as Quilter<TextCrdt>).apply(Patch(delta))
        }
    }

    /**
     * Broadcast after a local mutation. If an [op] is provided, broadcasts the incremental delta;
     * otherwise broadcasts full state.
     */
    public suspend fun broadcastMutation(op: FugueOp<Char>? = null) {
        if (op != null) {
            broadcastOp(op)
        } else {
            broadcastFullState()
        }
    }

    public suspend fun broadcastMutation(patch: Patch<S>) {
        broadcastPatch(patch)
    }

    public fun close() {
        gcCoordinator.close()
        replicatorJob.cancel()
        _quilter.close()
    }

    public companion object {
        public fun forText(
            docId: DocId = DocId(""),
            document: Text,
            room: Room,
            scope: CoroutineScope,
            config: QuilterConfig =
                QuilterConfig(
                    antiEntropyInterval = 50.milliseconds,
                    resendRetryInterval = 50.milliseconds,
                ),
            onRemoteMerged: (suspend () -> Unit)? = null,
        ): DocumentReplicator<TextCrdt> =
            DocumentReplicator(
                docId = docId,
                document = document,
                room = room,
                stateSerializer = TextCrdt.serializer(),
                scope = scope,
                config = config,
                onRemoteMerged = onRemoteMerged,
            )

        public fun forText(
            docId: String,
            document: Text,
            room: Room,
            scope: CoroutineScope,
            config: QuilterConfig =
                QuilterConfig(
                    antiEntropyInterval = 50.milliseconds,
                    resendRetryInterval = 50.milliseconds,
                ),
            onRemoteMerged: (suspend () -> Unit)? = null,
        ): DocumentReplicator<TextCrdt> =
            forText(
                docId = docId.toDocId(),
                document = document,
                room = room,
                scope = scope,
                config = config,
                onRemoteMerged = onRemoteMerged,
            )

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> forRichText(
            docId: DocId = DocId(""),
            richText: RichText<Block, Span>,
            room: Room,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
            scope: CoroutineScope,
            config: QuilterConfig = QuilterConfig(),
            onRemoteMerged: (suspend () -> Unit)? = null,
        ): DocumentReplicator<RichTextCrdt<Block, Span>> =
            DocumentReplicator(
                docId = docId,
                document = richText,
                room = room,
                stateSerializer = RichTextCrdt.serializer(blockSerializer, spanSerializer),
                scope = scope,
                config = config,
                onRemoteMerged = onRemoteMerged,
            )

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> forRichText(
            docId: String,
            richText: RichText<Block, Span>,
            room: Room,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
            scope: CoroutineScope,
            config: QuilterConfig = QuilterConfig(),
            onRemoteMerged: (suspend () -> Unit)? = null,
        ): DocumentReplicator<RichTextCrdt<Block, Span>> =
            forRichText(
                docId = docId.toDocId(),
                richText = richText,
                room = room,
                blockSerializer = blockSerializer,
                spanSerializer = spanSerializer,
                scope = scope,
                config = config,
                onRemoteMerged = onRemoteMerged,
            )

        public fun <Span : Quilted<Span>> forRichText(
            docId: DocId = DocId(""),
            richText: RichText<NoBlock, Span>,
            room: Room,
            payloadSerializer: KSerializer<Span>,
            scope: CoroutineScope,
            config: QuilterConfig = QuilterConfig(),
            onRemoteMerged: (suspend () -> Unit)? = null,
        ): DocumentReplicator<RichTextCrdt<NoBlock, Span>> =
            forRichText(
                docId = docId,
                richText = richText,
                room = room,
                blockSerializer = NoBlock.serializer(),
                spanSerializer = payloadSerializer,
                scope = scope,
                config = config,
                onRemoteMerged = onRemoteMerged,
            )

        public fun <Span : Quilted<Span>> forRichText(
            docId: String,
            richText: RichText<NoBlock, Span>,
            room: Room,
            payloadSerializer: KSerializer<Span>,
            scope: CoroutineScope,
            config: QuilterConfig = QuilterConfig(),
            onRemoteMerged: (suspend () -> Unit)? = null,
        ): DocumentReplicator<RichTextCrdt<NoBlock, Span>> =
            forRichText(
                docId = docId.toDocId(),
                richText = richText,
                room = room,
                payloadSerializer = payloadSerializer,
                scope = scope,
                config = config,
                onRemoteMerged = onRemoteMerged,
            )
    }
}

/** Top-level convenience constructor for creating a [DocumentReplicator] for a [Text] document. */
public fun DocumentReplicator(
    docId: DocId = DocId(""),
    document: Text,
    room: Room,
    scope: CoroutineScope,
    config: QuilterConfig =
        QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
    onRemoteMerged: (suspend () -> Unit)? = null,
): DocumentReplicator<TextCrdt> =
    DocumentReplicator.forText(
        docId = docId,
        document = document,
        room = room,
        scope = scope,
        config = config,
        onRemoteMerged = onRemoteMerged,
    )

public fun DocumentReplicator(
    docId: String,
    document: Text,
    room: Room,
    scope: CoroutineScope,
    config: QuilterConfig =
        QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
    onRemoteMerged: (suspend () -> Unit)? = null,
): DocumentReplicator<TextCrdt> =
    DocumentReplicator(
        docId = docId.toDocId(),
        document = document,
        room = room,
        scope = scope,
        config = config,
        onRemoteMerged = onRemoteMerged,
    )

public fun DocumentReplicator(
    document: Text,
    room: Room,
    scope: CoroutineScope,
    config: QuilterConfig =
        QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
): DocumentReplicator<TextCrdt> =
    DocumentReplicator.forText(
        docId = DocId(""),
        document = document,
        room = room,
        scope = scope,
        config = config,
        onRemoteMerged = null,
    )

/**
 * Top-level convenience constructor for creating a [DocumentReplicator] for a [RichText] document.
 */
public fun <Block : Quilted<Block>, Span : Quilted<Span>> DocumentReplicator(
    docId: DocId = DocId(""),
    document: RichText<Block, Span>,
    room: Room,
    blockSerializer: KSerializer<Block>,
    spanSerializer: KSerializer<Span>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
    onRemoteMerged: (suspend () -> Unit)? = null,
): DocumentReplicator<RichTextCrdt<Block, Span>> =
    DocumentReplicator.forRichText(
        docId = docId,
        richText = document,
        room = room,
        blockSerializer = blockSerializer,
        spanSerializer = spanSerializer,
        scope = scope,
        config = config,
        onRemoteMerged = onRemoteMerged,
    )

public fun <Block : Quilted<Block>, Span : Quilted<Span>> DocumentReplicator(
    docId: String,
    document: RichText<Block, Span>,
    room: Room,
    blockSerializer: KSerializer<Block>,
    spanSerializer: KSerializer<Span>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
    onRemoteMerged: (suspend () -> Unit)? = null,
): DocumentReplicator<RichTextCrdt<Block, Span>> =
    DocumentReplicator(
        docId = docId.toDocId(),
        document = document,
        room = room,
        blockSerializer = blockSerializer,
        spanSerializer = spanSerializer,
        scope = scope,
        config = config,
        onRemoteMerged = onRemoteMerged,
    )

public fun <Span : Quilted<Span>> DocumentReplicator(
    docId: DocId = DocId(""),
    document: RichText<NoBlock, Span>,
    room: Room,
    payloadSerializer: KSerializer<Span>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
    onRemoteMerged: (suspend () -> Unit)? = null,
): DocumentReplicator<RichTextCrdt<NoBlock, Span>> =
    DocumentReplicator.forRichText(
        docId = docId,
        richText = document,
        room = room,
        payloadSerializer = payloadSerializer,
        scope = scope,
        config = config,
        onRemoteMerged = onRemoteMerged,
    )

public fun <Span : Quilted<Span>> DocumentReplicator(
    docId: String,
    document: RichText<NoBlock, Span>,
    room: Room,
    payloadSerializer: KSerializer<Span>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
    onRemoteMerged: (suspend () -> Unit)? = null,
): DocumentReplicator<RichTextCrdt<NoBlock, Span>> =
    DocumentReplicator(
        docId = docId.toDocId(),
        document = document,
        room = room,
        payloadSerializer = payloadSerializer,
        scope = scope,
        config = config,
        onRemoteMerged = onRemoteMerged,
    )
