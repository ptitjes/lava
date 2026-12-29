package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.sync.EntityBinding
import io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary
import io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider
import io.github.ptitjes.lava.core.foundation.sync.SliceOutcome
import io.github.ptitjes.lava.core.foundation.sync.TypedEntityBinding
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.RichTextCrdt
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.DeletionRecord
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.UndoableFugue
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.kotest.assertions.nondeterministic.until
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore

private class SingleMdDocProvider(
    private val key: String,
    initial: RichTextCrdt<MdBlock, MdSpan>,
) : KeyedEntityProvider<String> {
    var state: RichTextCrdt<MdBlock, MdSpan> = initial

    private fun summarize(crdt: RichTextCrdt<MdBlock, MdSpan>): EntitySyncSummary {
        val wm = crdt.causalWatermark()
        return EntitySyncSummary(priority = 2, watermark = wm, stateRoot = wm.stateRoot())
    }

    override fun listSummaries(): Map<String, EntitySyncSummary> = mapOf(key to summarize(state))

    override suspend fun openBinding(key: String): EntityBinding? {
        if (key != this.key) return null
        return TypedEntityBinding(
            serializer = RichTextCrdt.serializer(MdBlock.serializer(), MdSpan.serializer()),
            getState = { state },
            mergeState = { incoming ->
                val merged = state.piece(incoming)
                val changed = merged != state
                state = merged
                changed
            },
            computeSummary = ::summarize,
            sliceState = { current, watermark ->
                when (val outcome = current.sliceSince(watermark)) {
                    is SliceOutcome.Delta -> outcome.slice
                    is SliceOutcome.FullState -> null
                }
            },
        )
    }
}

val WatermarkMaskRecoveryTest by testSuite {

    testSuite("End-to-end formatting and masked watermark recovery") {
        test("bold and heading formatting edits replicate completely without empty watermark collisions.") {
            InMemoryMeshLoom.reset()
            val loomA = InMemoryMeshLoom(PeerId("peer-fmt-a"))
            val loomB = InMemoryMeshLoom(PeerId("peer-fmt-b"))
            val wsA = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-fmt-a", loom = loomA)
            val wsB = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-fmt-b", loom = loomB)
            var leaseA: DocumentLease? = null
            var leaseB: DocumentLease? = null

            try {
                val identA = wsA.identityStore.getOrCreateIdentity()
                val identB = wsB.identityStore.getOrCreateIdentity()
                val rootId = RootId("root-fmt-316")
                wsA.treeStore.createRoot("Shared", rootId = rootId)
                wsA.accessPolicyStore.grantAccess(rootId, identA.userId, AccessRole.Owner)
                wsA.accessPolicyStore.grantAccess(rootId, identB.userId, AccessRole.Editor)

                val docId = DocId("doc-fmt-316")
                wsA.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Formatting Doc",
                    docTypeId = DocTypeIds.Markdown,
                )

                leaseA = wsA.documentStore.acquireLease(docId, DocTypeIds.Markdown)
                val docA = leaseA.document as MdRichText
                docA.edit(coalesce = false) {
                    insert(0, "Bahhh badaboum !")
                }
                wsA.documentStore.flush(docId)

                val inviteUri = wsA.syncCoordinator.hostSharedRoot(rootId)
                val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
                wsB.syncCoordinator.joinSharedRoot(parsedInvite)
                wsB.treeStore.createDocRef(
                    rootId = rootId,
                    docId = docId,
                    name = "Formatting Doc",
                    docTypeId = DocTypeIds.Markdown,
                )

                leaseB = wsB.documentStore.acquireLease(docId, DocTypeIds.Markdown)
                val docB = leaseB.document as MdRichText
                until(10.seconds) { docB.currentView.text() == "Bahhh badaboum !" }

                val preEditWatermark = docA.currentState.causalWatermark()

                // Apply inline bold span, split into heading level 2, and update HEAD to heading level 1
                docA.edit(coalesce = false) {
                    updateBlock(BlockId.HEAD, MdBlock.heading(1))
                    addSpan(
                        range = 6..<14,
                        attributes = MdSpan(MdSpanStyle.Bold),
                        spanId = SpanId("774b9336e9e9d69b"),
                    )
                    val newBlockId = splitBlock(length, MdBlock.heading(2))
                    insert(length, "Utilisations")
                    assertTrue(newBlockId != BlockId.HEAD)
                }
                wsA.documentStore.flush(docId)

                // Every register must carry a real (lamport, replicaId) without colliding with "" -> 0
                val postEditWatermarkA = docA.currentState.causalWatermark()
                assertFalse(
                    ReplicaId("") in postEditWatermarkA.attributeLamports,
                    "Expected no empty ReplicaId entry in attributeLamports, got ${postEditWatermarkA.attributeLamports}",
                )

                // Incremental slice from pre-edit watermark must include the new bold span and heading blocks
                val sliceOutcome = docA.currentState.sliceSince(preEditWatermark)
                val slice = assertIs<SliceOutcome.Delta<RichTextCrdt<MdBlock, MdSpan>>>(sliceOutcome).slice
                assertTrue(slice.spanAttributes.containsKey(SpanId("774b9336e9e9d69b")))
                assertTrue(slice.blockAttributes.isNotEmpty())

                // Peer B converges to the exact same text, formatting, headings, and state root
                until(10.seconds) {
                    val ropeB = docB.currentView
                    val boldSpan = ropeB.spanById(SpanId("774b9336e9e9d69b"))
                    val textOk = ropeB.text() == "Bahhh badaboum !\nUtilisations"
                    val boldOk = boldSpan?.payload?.style == MdSpanStyle.Bold
                    val blocksOk = ropeB.blockCount == 2
                    val h1Ok = ropeB.blockByIndex(0).attributes.kind == MdBlockKind.Heading(1)
                    val h2Ok = blocksOk && ropeB.blockByIndex(1).attributes.kind == MdBlockKind.Heading(2)
                    assertTrue(
                        textOk && boldOk && blocksOk && h1Ok && h2Ok,
                        "Waiting for formatting sync: textOk=$textOk (text='${ropeB.text()}'), " +
                            "boldOk=$boldOk (bold=$boldSpan), blocksOk=$blocksOk (count=${ropeB.blockCount}), " +
                            "h1Ok=$h1Ok (h1=${ropeB.blockByIndex(0).attributes}), h2Ok=$h2Ok",
                    )
                    true
                }

                assertEquals(
                    docA.currentState.causalWatermark().stateRoot(),
                    docB.currentState.causalWatermark().stateRoot(),
                )
                assertFalse(ReplicaId("") in docB.currentState.causalWatermark().attributeLamports)
            } finally {
                leaseA?.release()
                leaseB?.release()
                wsA.close()
                wsB.close()
                InMemoryMeshLoom.reset()
            }
        }

        test("peer missing older deletion and masked block attribute converges over KeyedQuilter.") {
            InMemoryMeshLoom.reset()
            val scope = CoroutineScope(SupervisorJob())
            val replicaW = ReplicaId("peer-persona:-WJyA")
            val replicaE = ReplicaId("peer-persona:-EL3D")

            try {
                // Build a base document with 3 characters and 1 non-HEAD block
                var base = RichTextCrdt.empty<MdBlock, MdSpan>()
                val ins = base.insertText(replicaW, 0, "abc")
                base = ins.state
                val blockRes = base.insertBlockBreak(replicaW, 3, MdBlock.paragraph(lamport = 1L, replicaId = replicaE))
                base = blockRes.state
                val blockId = blockRes.value
                val (idA, idB, idC) = ins.value

                // Shared high-watermark deletions (WJyA: 1985, EL3D: 2012)
                val sharedDeletions =
                    ReversibleDeletions(
                        mapOf(
                            idB to mapOf(replicaW to DeletionRecord(deleted = true, lamport = 1985L)),
                            idC to mapOf(replicaE to DeletionRecord(deleted = true, lamport = 2012L)),
                        ),
                    )
                // Peer A additionally holds an older deletion at lamport=1938 from WJyA
                val deletionsWithOlder =
                    sharedDeletions.piece(
                        ReversibleDeletions.of(idA, replicaW, DeletionRecord(deleted = true, lamport = 1938L)),
                    )

                val sharedHead = MdBlock(kind = MdBlockKind.Heading(1), wrappers = emptyList(), lamport = 1L, replicaId = replicaE)
                val sharedHighBlock =
                    MdBlock(
                        kind = MdBlockKind.Paragraph,
                        wrappers = emptyList(),
                        lamport = 1950L,
                        replicaId = replicaW,
                    )
                val extraBlockRes =
                    base.insertBlockBreak(replicaW, 0, MdBlock.paragraph(lamport = 1950L, replicaId = replicaW))
                base = extraBlockRes.state
                val highBlockId = extraBlockRes.value

                val extraWrapper = listOf<MdBlockWrapper>(MdBlockWrapper.Blockquote(WrapperId("w-masked")))
                // Peer B has sharedHead, highBlockId (lamport=1950 from WJyA), and an unstamped block on a 3rd id,
                // while missing blockId's older wrappersRegister (lamport=1923 from WJyA) masked by 1950
                val thirdBlockRes =
                    base.insertBlockBreak(replicaW, 0, MdBlock.paragraph(lamport = 0L, replicaId = ReplicaId("")))
                base = thirdBlockRes.state
                val unstampedBlockId = thirdBlockRes.value
                val unstampedBlock =
                    MdBlock(
                        kindRegister = LWWRegister(MdBlockKind.Paragraph, lamport = 0L, replicaId = ReplicaId("")),
                        wrappersRegister = LWWRegister(emptyList(), lamport = 0L, replicaId = ReplicaId("")),
                    )

                val sharedBlockAttrs =
                    AttributeMap(
                        mapOf(
                            BlockId.HEAD to sharedHead,
                            highBlockId to sharedHighBlock,
                            unstampedBlockId to unstampedBlock,
                        ),
                    )
                val blockAttrsWithMaskedWrapper =
                    AttributeMap(
                        mapOf(
                            BlockId.HEAD to sharedHead,
                            highBlockId to sharedHighBlock,
                            unstampedBlockId to unstampedBlock,
                            blockId to
                                MdBlock(
                                    kindRegister = LWWRegister(MdBlockKind.Paragraph, lamport = 1923L, replicaId = replicaW),
                                    wrappersRegister = LWWRegister(extraWrapper, lamport = 1923L, replicaId = replicaW),
                                ),
                        ),
                    )

                val stateA =
                    RichTextCrdt<MdBlock, MdSpan>(
                        fugue = UndoableFugue(base.baseSequence, deletionsWithOlder),
                        blockAttributes = blockAttrsWithMaskedWrapper,
                        spanAttributes = AttributeMap.empty(),
                    )
                val stateB =
                    RichTextCrdt<MdBlock, MdSpan>(
                        fugue = UndoableFugue(base.baseSequence, sharedDeletions),
                        blockAttributes = sharedBlockAttrs,
                        spanAttributes = AttributeMap.empty(),
                    )

                // Sanity check: exact #316 condition — equal watermarks, different digests/stateRoot
                val wmA = stateA.causalWatermark()
                val wmB = stateB.causalWatermark()
                assertEquals(wmA.delivered, wmB.delivered)
                assertEquals(wmA.deletionLamports, wmB.deletionLamports)
                assertEquals(wmA.attributeLamports, wmB.attributeLamports)
                assertNotEquals(wmA.deletionsDigest, wmB.deletionsDigest)
                assertNotEquals(wmA.blockAttrsDigest, wmB.blockAttrsDigest)
                assertNotEquals(wmA.stateRoot(), wmB.stateRoot())

                val pattern = Pattern("test-room", roomKey = "room-mask-316")
                val seamA = InMemoryMeshLoom(PeerId("peer-mask-a")).weave(Rendezvous.New(pattern))
                val seamB = InMemoryMeshLoom(PeerId("peer-mask-b")).weave(Rendezvous.New(pattern))
                val muxA = MuxSeam(seamA, scope)
                val muxB = MuxSeam(seamB, scope)

                val providerA = SingleMdDocProvider("doc:doc-6dc4433fdefd05dc", stateA)
                val providerB = SingleMdDocProvider("doc:doc-6dc4433fdefd05dc", stateB)
                val config = KeyedQuilterConfig(antiEntropyInterval = 50.milliseconds)

                val qA = KeyedQuilter(replicaW, muxA, String.serializer(), providerA, scope = scope, config = config)
                val qB = KeyedQuilter(replicaE, muxB, String.serializer(), providerB, scope = scope, config = config)

                try {
                    until(10.seconds) {
                        val hasDel = providerB.state.isDeleted(idA)
                        val hasWrapper = providerB.state.blockAttributes[blockId]?.wrappers == extraWrapper
                        val rootEq =
                            providerB.state.causalWatermark().stateRoot() ==
                                providerA.state.causalWatermark().stateRoot()
                        assertTrue(
                            hasDel && hasWrapper && rootEq,
                            "Waiting for masked recovery: hasDel=$hasDel hasWrapper=$hasWrapper rootEq=$rootEq " +
                                "wmA=${providerA.state.causalWatermark()} wmB=${providerB.state.causalWatermark()}",
                        )
                        true
                    }
                    assertEquals(providerA.state, providerB.state)
                } finally {
                    qA.close()
                    qB.close()
                }
            } finally {
                scope.cancel()
                InMemoryMeshLoom.reset()
            }
        }
    }
}
