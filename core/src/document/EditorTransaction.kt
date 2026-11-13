package io.github.ptitjes.lava.core.document

/** Shared transactional editing coordinator for [Text] and [RichText]. */
internal abstract class EditorTransaction<
    S : DocumentCrdt<S>,
    R : DocumentView,
    U : UndoOperation<*>,
    E,
>(
    private val undoManager: UndoManager<U, *>,
    var forceAtomicGroup: Boolean,
) {
    internal abstract val editor: E

    val recordedEntries: ArrayList<U> = ArrayList()
    var editorMethodCallCount: Int = 0

    protected abstract fun applyTransaction()

    protected open fun shouldForceAtomicGroupForEntries(): Boolean = false

    fun commit() {
        if (recordedEntries.isEmpty()) return

        applyTransaction()

        val shouldGroupAtomically =
            forceAtomicGroup ||
                editorMethodCallCount > 1 ||
                recordedEntries.size > 1 ||
                shouldForceAtomicGroupForEntries()

        if (shouldGroupAtomically) {
            undoManager.transact {
                for (entry in recordedEntries) {
                    undoManager.record(entry)
                }
            }
        } else {
            undoManager.record(recordedEntries[0])
        }
    }
}
