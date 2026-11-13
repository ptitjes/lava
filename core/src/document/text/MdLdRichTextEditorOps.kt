package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPrefixDeclaration
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.document.util.crdt.LWWRegister
import us.tractat.kuilt.crdt.ReplicaId

// =========================================================================
// Coalesced Stage 3 MD-LD Mutation Helpers on MdLdRichTextEditor
// =========================================================================

public fun MdLdRichTextEditor.setSemanticSpan(
    range: IntRange,
    payload: MdLdPayload,
    spanId: SpanId = SpanId.random(),
): SpanId {
    return addSpan(
        range = range,
        attributes = MdLdSpan.Semantic(payload),
        expand = ExpandBehavior.None,
        spanId = spanId,
    )
}

public fun MdLdRichTextEditor.updateSemanticSpan(
    spanId: SpanId,
    payload: MdLdPayload,
): Boolean {
    val existing = spanById(spanId) ?: return false
    val currentSem = existing.payload as? MdLdSpan.Semantic
    val nextLamp = (currentSem?.payloadRegister?.lamport ?: 0L) + 1L
    val repId = currentSem?.payloadRegister?.replicaId ?: ReplicaId("")
    return updateSpan(
        spanId = spanId,
        attributes = MdLdSpan.Semantic(LWWRegister(payload, nextLamp, repId)),
    )
}

public fun MdLdRichTextEditor.removeSemanticSpan(spanId: SpanId): Boolean = removeSpan(spanId)

public fun MdLdRichTextEditor.setBlockLd(
    blockId: BlockId,
    payload: MdLdPayload?,
): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withLd(payload))
}

public fun MdLdRichTextEditor.setBlockPrefix(
    blockId: BlockId,
    prefix: MdLdPrefixDeclaration?,
): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withPrefix(prefix))
}
