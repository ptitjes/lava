package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.document.Document
import io.github.ptitjes.lava.core.document.DocumentCrdt
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig

public fun <S : DocumentCrdt<S>> setupDocQuilter(
    doc: Document<S, *, *>,
    emptyState: S,
    serializer: KSerializer<S>,
    seam: Seam,
    scope: CoroutineScope,
    qConfig: QuilterConfig,
): Quilter<S> {
    val q =
        Quilter(
            seam = seam,
            initial = emptyState,
            valueSerializer = serializer,
            scope = scope,
            config = qConfig,
        )

    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        q.state.collect { remoteState ->
            if (doc.currentState != remoteState) {
                doc.piece(remoteState)
            }
        }
    }

    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        doc.patches.collect { patch ->
            q.apply(patch)
        }
    }

    val current = doc.currentState
    if (current != emptyState) {
        scope.launch {
            runSuspendCatching {
                q.apply(Patch(current))
            }
        }
    }

    return q
}
