package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.sync.EntityBinding
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider
import io.github.ptitjes.lava.core.foundation.util.fnv1a64
import io.github.ptitjes.lava.core.foundation.util.splitMix64
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.RichTextCrdt
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdPredicateDirection
import io.github.ptitjes.lava.core.text.mdld.MdLdPredicateSpec
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.text.mdld.MdLdStatementPolarity
import io.github.ptitjes.lava.core.text.mdld.MdLdSubjectDeclarationKind
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.crdt.ReplicaId

private class StaticSummaryProvider<K>(
    private val entries: Map<K, EntitySyncSummary>,
) : KeyedEntityProvider<K> {
    override fun listSummaries(): Map<K, EntitySyncSummary> = entries

    override suspend fun openBinding(key: K): EntityBinding? = null
}

private class DeterministicTestSeam(
    override val selfId: PeerId,
    initialPeers: Set<PeerId> = emptySet(),
) : Seam {
    val peersFlow = MutableStateFlow(initialPeers)
    val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
    val broadcasts = mutableListOf<ByteArray>()
    val sends = mutableListOf<Pair<PeerId, ByteArray>>()

    override val peers: StateFlow<Set<PeerId>> = peersFlow.asStateFlow()
    override val state: StateFlow<SeamState> = _state.asStateFlow()
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    override suspend fun broadcast(payload: ByteArray) {
        broadcasts.add(payload)
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        sends.add(peer to payload)
    }

    override suspend fun close(reason: CloseReason) {
        _state.value = SeamState.Torn(reason)
        incomingChannel.close()
    }
}

@OptIn(ExperimentalSerializationApi::class)
private fun <K> expectedCollectionRoot(
    serializer: KSerializer<K>,
    entries: Map<K, EntitySyncSummary>,
): Long {
    var root = 0L
    for ((k, s) in entries) {
        val h1 = splitMix64(fnv1a64(LavaCbor.encodeToByteArray(serializer, k)))
        val h2 = splitMix64(s.stateRoot)
        root = root xor splitMix64(h1 xor h2)
    }
    return root
}

@OptIn(ExperimentalSerializationApi::class)
val DeterministicCollectionRootTest by testSuite {
    test("KeyedQuilter collectionRoot uses canonical CBOR key hashing for UserSyncKey and RootSyncKey.") {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val rootId = RootId("root-1")
            val docId = DocId("doc-1")
            val userEntries =
                linkedMapOf<UserSyncKey, EntitySyncSummary>(
                    UserSyncKey.Catalog to EntitySyncSummary(0, CausalWatermark(), 10L),
                    UserSyncKey.Devices to EntitySyncSummary(0, CausalWatermark(), 20L),
                    UserSyncKey.Contacts to EntitySyncSummary(0, CausalWatermark(), 30L),
                    UserSyncKey.Settings to EntitySyncSummary(0, CausalWatermark(), 40L),
                    UserSyncKey.Root.Tree(rootId) to EntitySyncSummary(1, CausalWatermark(), 50L),
                    UserSyncKey.Root.Doc(rootId, docId, DocTypeIds.MarkdownLd) to
                        EntitySyncSummary(2, CausalWatermark(), 60L),
                )
            val userReversed = userEntries.entries.reversed().associate { it.key to it.value }

            val uq1 =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("a"),
                    muxSeam = MuxSeam(DeterministicTestSeam(PeerId("a")), scope),
                    keySerializer = UserSyncKey.serializer(),
                    provider = StaticSummaryProvider(userEntries),
                    scope = scope,
                )
            val uq2 =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("a"),
                    muxSeam = MuxSeam(DeterministicTestSeam(PeerId("a")), scope),
                    keySerializer = UserSyncKey.serializer(),
                    provider = StaticSummaryProvider(userReversed),
                    scope = scope,
                )
            val expectedUserRoot = expectedCollectionRoot(UserSyncKey.serializer(), userEntries)
            until(2.seconds) {
                uq1.currentCollectionRoot() == expectedUserRoot &&
                    uq2.currentCollectionRoot() == expectedUserRoot
            }
            assertEquals(expectedUserRoot, uq1.currentCollectionRoot())
            assertEquals(expectedUserRoot, uq2.currentCollectionRoot())
            uq1.close()
            uq2.close()

            val rootEntries =
                linkedMapOf<RootSyncKey, EntitySyncSummary>(
                    RootSyncKey.Policy to EntitySyncSummary(0, CausalWatermark(), 11L),
                    RootSyncKey.Tree to EntitySyncSummary(1, CausalWatermark(), 22L),
                    RootSyncKey.Doc(docId, DocTypeIds.MarkdownLd) to
                        EntitySyncSummary(2, CausalWatermark(), 33L),
                )
            val rq =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("a"),
                    muxSeam = MuxSeam(DeterministicTestSeam(PeerId("a")), scope),
                    keySerializer = RootSyncKey.serializer(),
                    provider = StaticSummaryProvider(rootEntries),
                    scope = scope,
                )
            val expectedRoot = expectedCollectionRoot(RootSyncKey.serializer(), rootEntries)
            until(2.seconds) { rq.currentCollectionRoot() == expectedRoot }
            assertEquals(expectedRoot, rq.currentCollectionRoot())
            rq.close()
        } finally {
            scope.cancel()
        }
    }

    test("two peers holding identical enum-bearing MdLdRichText documents converge with zero mismatches.") {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val author = ReplicaId("author-1")
            val doc = MdLdRichText(replicaId = author)
            doc.edit { insert(0, "Enum test") }
            val state =
                doc.currentState.piece(
                    RichTextCrdt(
                        blockAttributes =
                            AttributeMap(
                                mapOf(
                                    BlockId.HEAD to
                                        MdLdBlock(
                                            markdown =
                                                MdBlock(
                                                    kind = MdBlockKind.Heading(2),
                                                    wrappers =
                                                        listOf(
                                                            MdBlockWrapper.ListItem(
                                                                WrapperId("w-1"),
                                                                MdListKind.Task,
                                                                checked = true,
                                                            ),
                                                            MdBlockWrapper.Callout(
                                                                WrapperId("w-2"),
                                                                MdCalloutKind.Warning,
                                                            ),
                                                        ),
                                                    lamport = 1L,
                                                    replicaId = author,
                                                ),
                                            ldRegister =
                                                LWWRegister(
                                                    MdLdPayload(
                                                        iri = "ex:item",
                                                        subjectKind =
                                                            MdLdSubjectDeclarationKind.PersistentSubject,
                                                        typeSpecs = setOf(MdLdClassSpec("ex:Task")),
                                                    ),
                                                    lamport = 2L,
                                                    replicaId = author,
                                                ),
                                        ),
                                ),
                            ),
                        spanAttributes =
                            AttributeMap(
                                mapOf(
                                    SpanId("s-1") to
                                        MdLdSpan.Formatting(
                                            MdSpan(
                                                MdSpanStyle.Highlight(MdHighlightColor.Purple),
                                                3L,
                                                author,
                                            ),
                                        ),
                                    SpanId("s-2") to
                                        MdLdSpan.Semantic(
                                            MdLdPayload(
                                                predicates =
                                                    listOf(
                                                        MdLdPredicateSpec(
                                                            "ex:p",
                                                            MdLdPredicateDirection.SubjectToObject,
                                                            "ex:o",
                                                            polarity = MdLdStatementPolarity.Assert,
                                                        ),
                                                    ),
                                            ),
                                            lamport = 4L,
                                            replicaId = author,
                                        ),
                                ),
                            ),
                    ),
                )

            val roundTripped =
                RichTextCrdt.decode(
                    RichTextCrdt.encode(state, MdLdBlock.serializer(), MdLdSpan.serializer()),
                    MdLdBlock.serializer(),
                    MdLdSpan.serializer(),
                )
            val wmA = state.causalWatermark()
            val wmB = roundTripped.causalWatermark()
            assertEquals(wmA.stateRoot(), wmB.stateRoot())

            val key = RootSyncKey.Doc(DocId("enum-doc"), DocTypeIds.MarkdownLd)
            val peerA = PeerId("peer-a")
            val peerB = PeerId("peer-b")
            val seamA = DeterministicTestSeam(peerA, setOf(peerA, peerB))
            val seamB = DeterministicTestSeam(peerB, setOf(peerA, peerB))
            val cfg = KeyedQuilterConfig(antiEntropyInterval = 60_000.milliseconds)

            val qA =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("peer-a"),
                    muxSeam = MuxSeam(seamA, scope),
                    keySerializer = RootSyncKey.serializer(),
                    provider =
                        StaticSummaryProvider(mapOf(key to EntitySyncSummary(2, wmA, wmA.stateRoot()))),
                    scope = scope,
                    config = cfg,
                )
            val qB =
                KeyedQuilter(
                    selfReplicaId = ReplicaId("peer-b"),
                    muxSeam = MuxSeam(seamB, scope),
                    keySerializer = RootSyncKey.serializer(),
                    provider =
                        StaticSummaryProvider(mapOf(key to EntitySyncSummary(2, wmB, wmB.stateRoot()))),
                    scope = scope,
                    config = cfg,
                )
            until(2.seconds) {
                qA.currentCollectionRoot() != 0L &&
                    qA.currentCollectionRoot() == qB.currentCollectionRoot()
            }

            val serializer = KeyedQuiltMessage.serializer(RootSyncKey.serializer())
            val digestFromB =
                KeyedQuiltMessage.CollectionDigest<RootSyncKey>(
                    collectionRoot = qB.currentCollectionRoot(),
                    inlineSummaries = emptyMap(),
                )
            val frame = byteArrayOf(0x00.toByte()) + LavaCbor.encodeToByteArray(serializer, digestFromB)
            seamA.incomingChannel.send(Swatch(frame, peerB))
            delay(150.milliseconds)

            val sentByA =
                seamA.sends.map { (_, bytes) ->
                    LavaCbor.decodeFromByteArray(serializer, bytes.copyOfRange(1, bytes.size))
                }
            assertTrue(sentByA.none { it is KeyedQuiltMessage.KeyDigestRequest })
            assertTrue(sentByA.none { it is KeyedQuiltMessage.SyncRequest })
            assertTrue(sentByA.none { it is KeyedQuiltMessage.SyncResponse })

            qA.close()
            qB.close()
        } finally {
            scope.cancel()
        }
    }
}
