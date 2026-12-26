package io.github.ptitjes.lava.core.text.rope

/**
 * Generic, immutable, persistent (path-copied) augmented B-tree parameterized by a [Monoid] summary
 * [M] and item [Measurer] for elements [E].
 *
 * Supports:
 * - $O(N)$ bottom-up bulk construction ([fromList], [build])
 * - $O(\log N)$ point insertion ([insert]) and batch insertion ([insertAll])
 * - $O(\log N)$ point removal ([removeAt]) and range removal ([removeRange])
 * - $O(\log N)$ in-place element replacement ([set], [update])
 * - $O(\log N)$ prefix metric search ([findByMetric]) and prefix summary ([prefixSummary],
 *   [rangeSummary])
 * - $O(\log N + K)$ range traversal ([forEachRange], [subList], [foldRange])
 */
internal class MetricBTree<E, M>
private constructor(
    val monoid: Monoid<M>,
    val measurer: Measurer<E, M>,
    val minDegree: Int,
    internal val root: Node<E, M>,
) : Iterable<E> {

    public val maxChildren: Int
        get() = 2 * minDegree

    /** Total number of elements stored in the tree. */
    public val size: Int
        get() = root.size

    /** Aggregate monoid summary across all elements in the tree. */
    public val summary: M
        get() = root.summary

    /** Height of the B-tree (0 for a single leaf root). */
    public val height: Int
        get() = root.height

    public fun isEmpty(): Boolean = root.size == 0

    public fun isNotEmpty(): Boolean = root.size > 0

    /** Retrieve the element at 0-based [index] in $O(\log N)$ time. */
    public operator fun get(index: Int): E {
        if (index !in 0..<size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        return getInNode(root, index)
    }

    /** Retrieve the element at 0-based [index] or `null` if out of bounds. */
    public fun getOrNull(index: Int): E? {
        if (index !in 0..<size) return null
        return getInNode(root, index)
    }

    private tailrec fun getInNode(node: Node<E, M>, index: Int): E {
        return when (node) {
            is Node.Leaf -> node.items[index]
            is Node.Internal -> {
                var rem = index
                var chosenChild: Node<E, M>? = null
                for (child in node.children) {
                    if (rem < child.size) {
                        chosenChild = child
                        break
                    }
                    rem -= child.size
                }
                getInNode(chosenChild ?: error("Corrupted B-tree size invariant"), rem)
            }
        }
    }

    /**
     * Replace the element at 0-based [index] with [element] in $O(\log N)$ time via path copying.
     */
    public fun set(index: Int, element: E): MetricBTree<E, M> {
        if (index !in 0..<size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        val newMetric = measurer.measure(element)
        val newRoot = setInNode(root, index, element, newMetric)
        return MetricBTree(monoid, measurer, minDegree, newRoot)
    }

    /**
     * Transform the element at 0-based [index] using [transform] in $O(\log N)$ time via path
     * copying.
     */
    public fun update(index: Int, transform: (E) -> E): MetricBTree<E, M> {
        if (index !in 0..<size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        val updated = transform(get(index))
        return set(index, updated)
    }

    private fun setInNode(node: Node<E, M>, index: Int, element: E, metric: M): Node<E, M> {
        return when (node) {
            is Node.Leaf -> {
                val newItems = ArrayList<E>(node.items.size)
                val newMetrics = ArrayList<M>(node.metrics.size)
                var sum = monoid.zero
                for (i in node.items.indices) {
                    if (i == index) {
                        newItems.add(element)
                        newMetrics.add(metric)
                        sum = monoid.combine(sum, metric)
                    } else {
                        val existingItem = node.items[i]
                        val existingMetric = node.metrics[i]
                        newItems.add(existingItem)
                        newMetrics.add(existingMetric)
                        sum = monoid.combine(sum, existingMetric)
                    }
                }
                Node.Leaf(newItems, newMetrics, sum)
            }
            is Node.Internal -> {
                var rem = index
                var childIdx = 0
                while (childIdx < node.children.size) {
                    val c = node.children[childIdx]
                    if (rem < c.size) break
                    rem -= c.size
                    childIdx++
                }
                val newChild = setInNode(node.children[childIdx], rem, element, metric)
                val newChildren = ArrayList<Node<E, M>>(node.children.size)
                var sum = monoid.zero
                for (i in node.children.indices) {
                    val c = if (i == childIdx) newChild else node.children[i]
                    newChildren.add(c)
                    sum = monoid.combine(sum, c.summary)
                }
                Node.Internal(newChildren, node.size, sum, node.height)
            }
        }
    }

    /** Insert a single [element] at 0-based [index] (in `0..size`) in $O(\log N)$ time. */
    public fun insert(index: Int, element: E): MetricBTree<E, M> {
        if (index !in 0..size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        val metric = measurer.measure(element)
        val splitResult = insertInNode(root, index, element, metric)
        val newRoot =
            if (splitResult.right == null) {
                splitResult.left
            } else {
                makeInternal(listOf(splitResult.left, splitResult.right))
            }
        return MetricBTree(monoid, measurer, minDegree, newRoot)
    }

    /**
     * Insert a collection of [elements] starting at 0-based [index] (in `0..size`).
     *
     * For small batches, performs $O(K \log N)$ point insertions; for larger batches, uses tree
     * split/join or bulk construction.
     */
    public fun insertAll(index: Int, elements: Collection<E>): MetricBTree<E, M> {
        if (index !in 0..size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        if (elements.isEmpty()) return this
        if (isEmpty()) {
            return fromList(elements.toList(), monoid, measurer, minDegree)
        }
        if (elements.size <= maxChildren) {
            var cur = this
            var offset = index
            for (el in elements) {
                cur = cur.insert(offset++, el)
            }
            return cur
        }
        val [leftTree, rightTree] = splitAt(index)
        val midTree = fromList(elements.toList(), monoid, measurer, minDegree)
        return leftTree.concat(midTree).concat(rightTree)
    }

    private data class InsertSplit<E, M>(
        val left: Node<E, M>,
        val right: Node<E, M>? = null,
    )

    private fun insertInNode(
        node: Node<E, M>,
        index: Int,
        element: E,
        metric: M,
    ): InsertSplit<E, M> {
        return when (node) {
            is Node.Leaf -> {
                val newItems = ArrayList<E>(node.items.size + 1)
                val newMetrics = ArrayList<M>(node.metrics.size + 1)
                for (i in 0 until index) {
                    newItems.add(node.items[i])
                    newMetrics.add(node.metrics[i])
                }
                newItems.add(element)
                newMetrics.add(metric)
                for (i in index until node.items.size) {
                    newItems.add(node.items[i])
                    newMetrics.add(node.metrics[i])
                }
                if (newItems.size <= maxChildren) {
                    InsertSplit(makeLeaf(newItems, newMetrics))
                } else {
                    val mid = newItems.size / 2
                    val leftLeaf =
                        makeLeaf(
                            ArrayList(newItems.subList(0, mid)),
                            ArrayList(newMetrics.subList(0, mid)),
                        )
                    val rightLeaf =
                        makeLeaf(
                            ArrayList(newItems.subList(mid, newItems.size)),
                            ArrayList(newMetrics.subList(mid, newMetrics.size)),
                        )
                    InsertSplit(leftLeaf, rightLeaf)
                }
            }
            is Node.Internal -> {
                var rem = index
                var childIdx = 0
                while (childIdx < node.children.size - 1) {
                    val c = node.children[childIdx]
                    if (rem <= c.size) break
                    rem -= c.size
                    childIdx++
                }
                val childResult = insertInNode(node.children[childIdx], rem, element, metric)
                val newChildren = ArrayList<Node<E, M>>(node.children.size + 1)
                for (i in 0 until childIdx) {
                    newChildren.add(node.children[i])
                }
                newChildren.add(childResult.left)
                if (childResult.right != null) {
                    newChildren.add(childResult.right)
                }
                for (i in (childIdx + 1) until node.children.size) {
                    newChildren.add(node.children[i])
                }
                if (newChildren.size <= maxChildren) {
                    InsertSplit(makeInternal(newChildren))
                } else {
                    val mid = newChildren.size / 2
                    val leftInternal = makeInternal(ArrayList(newChildren.subList(0, mid)))
                    val rightInternal =
                        makeInternal(ArrayList(newChildren.subList(mid, newChildren.size)))
                    InsertSplit(leftInternal, rightInternal)
                }
            }
        }
    }

    /**
     * Remove the element at 0-based [index] in $O(\log N)$ time, rebalancing nodes along the path.
     */
    public fun removeAt(index: Int): MetricBTree<E, M> {
        if (index !in 0..<size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        val updated = removeInNode(root, index)
        val normalizedRoot = shrinkRoot(updated)
        return MetricBTree(monoid, measurer, minDegree, normalizedRoot)
    }

    /** Remove all elements in [range] (`range.first..range.last` inclusive). */
    public fun removeRange(range: IntRange): MetricBTree<E, M> {
        if (range.isEmpty()) return this
        val start = range.first
        val endExclusive = range.last + 1
        if (start < 0 || endExclusive > size || start > endExclusive) {
            throw IndexOutOfBoundsException("Range $range out of bounds for size $size")
        }
        val count = endExclusive - start
        if (count == 0) return this
        if (count == size) return empty(monoid, measurer, minDegree)
        if (count <= maxChildren) {
            var cur = this
            repeat(count) {
                cur = cur.removeAt(start)
            }
            return cur
        }
        val [left, rest] = splitAt(start)
        val [_, right] = rest.splitAt(count)
        return left.concat(right)
    }

    private fun shrinkRoot(node: Node<E, M>): Node<E, M> {
        var cur = node
        while (cur is Node.Internal && cur.children.size == 1) {
            cur = cur.children[0]
        }
        if (cur is Node.Internal && cur.children.isEmpty()) {
            return Node.Leaf(emptyList(), emptyList(), monoid.zero)
        }
        return cur
    }

    private fun removeInNode(node: Node<E, M>, index: Int): Node<E, M> {
        return when (node) {
            is Node.Leaf -> {
                val newItems = ArrayList<E>(node.items.size - 1)
                val newMetrics = ArrayList<M>(node.metrics.size - 1)
                for (i in node.items.indices) {
                    if (i != index) {
                        newItems.add(node.items[i])
                        newMetrics.add(node.metrics[i])
                    }
                }
                makeLeaf(newItems, newMetrics)
            }
            is Node.Internal -> {
                var rem = index
                var childIdx = 0
                while (childIdx < node.children.size) {
                    val c = node.children[childIdx]
                    if (rem < c.size) break
                    rem -= c.size
                    childIdx++
                }
                val updatedChild = removeInNode(node.children[childIdx], rem)
                val newChildren = ArrayList<Node<E, M>>(node.children.size)
                for (i in node.children.indices) {
                    newChildren.add(if (i == childIdx) updatedChild else node.children[i])
                }
                rebalanceChildIfNeeded(newChildren, childIdx)
                makeInternal(newChildren)
            }
        }
    }

    private fun childCapacity(child: Node<E, M>): Int =
        when (child) {
            is Node.Leaf -> child.items.size
            is Node.Internal -> child.children.size
        }

    private fun rebalanceChildIfNeeded(children: ArrayList<Node<E, M>>, idx: Int) {
        val child = children[idx]
        if (childCapacity(child) >= minDegree) return
        if (children.size <= 1) return

        // Try borrowing from left sibling
        if (idx > 0 && childCapacity(children[idx - 1]) > minDegree) {
            val left = children[idx - 1]
            val [newLeft, newRight] = borrowFromLeft(left, child)
            children[idx - 1] = newLeft
            children[idx] = newRight
            return
        }

        // Try borrowing from right sibling
        if (idx + 1 < children.size && childCapacity(children[idx + 1]) > minDegree) {
            val right = children[idx + 1]
            val [newLeft, newRight] = borrowFromRight(child, right)
            children[idx] = newLeft
            children[idx + 1] = newRight
            return
        }

        // Merge with a sibling
        if (idx > 0) {
            val left = children[idx - 1]
            val merged = mergeNodes(left, child)
            children[idx - 1] = merged
            children.removeAt(idx)
        } else {
            val right = children[idx + 1]
            val merged = mergeNodes(child, right)
            children[idx] = merged
            children.removeAt(idx + 1)
        }
    }

    private fun borrowFromLeft(left: Node<E, M>, right: Node<E, M>): Pair<Node<E, M>, Node<E, M>> {
        return when {
            left is Node.Leaf && right is Node.Leaf -> {
                val movedItem = left.items.last()
                val movedMetric = left.metrics.last()
                val newLeftItems = ArrayList(left.items.subList(0, left.items.size - 1))
                val newLeftMetrics = ArrayList(left.metrics.subList(0, left.metrics.size - 1))
                val newRightItems =
                    ArrayList<E>(right.items.size + 1).apply {
                        add(movedItem)
                        addAll(right.items)
                    }
                val newRightMetrics =
                    ArrayList<M>(right.metrics.size + 1).apply {
                        add(movedMetric)
                        addAll(right.metrics)
                    }
                makeLeaf(newLeftItems, newLeftMetrics) to makeLeaf(newRightItems, newRightMetrics)
            }
            left is Node.Internal && right is Node.Internal -> {
                val movedChild = left.children.last()
                val newLeftChildren = ArrayList(left.children.subList(0, left.children.size - 1))
                val newRightChildren =
                    ArrayList<Node<E, M>>(right.children.size + 1).apply {
                        add(movedChild)
                        addAll(right.children)
                    }
                makeInternal(newLeftChildren) to makeInternal(newRightChildren)
            }
            else -> error("Mismatched node types at same depth")
        }
    }

    private fun borrowFromRight(left: Node<E, M>, right: Node<E, M>): Pair<Node<E, M>, Node<E, M>> {
        return when {
            left is Node.Leaf && right is Node.Leaf -> {
                val movedItem = right.items.first()
                val movedMetric = right.metrics.first()
                val newLeftItems =
                    ArrayList<E>(left.items.size + 1).apply {
                        addAll(left.items)
                        add(movedItem)
                    }
                val newLeftMetrics =
                    ArrayList<M>(left.metrics.size + 1).apply {
                        addAll(left.metrics)
                        add(movedMetric)
                    }
                val newRightItems = ArrayList(right.items.subList(1, right.items.size))
                val newRightMetrics = ArrayList(right.metrics.subList(1, right.metrics.size))
                makeLeaf(newLeftItems, newLeftMetrics) to makeLeaf(newRightItems, newRightMetrics)
            }
            left is Node.Internal && right is Node.Internal -> {
                val movedChild = right.children.first()
                val newLeftChildren =
                    ArrayList<Node<E, M>>(left.children.size + 1).apply {
                        addAll(left.children)
                        add(movedChild)
                    }
                val newRightChildren = ArrayList(right.children.subList(1, right.children.size))
                makeInternal(newLeftChildren) to makeInternal(newRightChildren)
            }
            else -> error("Mismatched node types at same depth")
        }
    }

    private fun mergeNodes(left: Node<E, M>, right: Node<E, M>): Node<E, M> {
        return when {
            left is Node.Leaf && right is Node.Leaf -> {
                val newItems =
                    ArrayList<E>(left.items.size + right.items.size).apply {
                        addAll(left.items)
                        addAll(right.items)
                    }
                val newMetrics =
                    ArrayList<M>(left.metrics.size + right.metrics.size).apply {
                        addAll(left.metrics)
                        addAll(right.metrics)
                    }
                makeLeaf(newItems, newMetrics)
            }
            left is Node.Internal && right is Node.Internal -> {
                val newChildren =
                    ArrayList<Node<E, M>>(left.children.size + right.children.size).apply {
                        addAll(left.children)
                        addAll(right.children)
                    }
                makeInternal(newChildren)
            }
            else -> error("Mismatched node types at same depth")
        }
    }

    /** Concatenate this tree with [other] in $O(\log N)$ time. */
    public fun concat(other: MetricBTree<E, M>): MetricBTree<E, M> {
        if (this.isEmpty()) return other
        if (other.isEmpty()) return this
        val joined = joinNodes(this.root, other.root)
        val joinedRoot = shrinkRoot(joined)
        return MetricBTree(monoid, measurer, minDegree, joinedRoot)
    }

    private fun joinNodes(left: Node<E, M>, right: Node<E, M>): Node<E, M> {
        return when {
            left.height == right.height -> {
                if (left is Node.Leaf && right is Node.Leaf) {
                    val total = left.items.size + right.items.size
                    if (total <= maxChildren) {
                        mergeNodes(left, right)
                    } else if (left.items.size >= minDegree && right.items.size >= minDegree) {
                        makeInternal(listOf(left, right))
                    } else {
                        val allItems =
                            ArrayList<E>(total).apply {
                                addAll(left.items)
                                addAll(right.items)
                            }
                        val allMetrics =
                            ArrayList<M>(total).apply {
                                addAll(left.metrics)
                                addAll(right.metrics)
                            }
                        val mid = total / 2
                        val l =
                            makeLeaf(
                                ArrayList(allItems.subList(0, mid)),
                                ArrayList(allMetrics.subList(0, mid)),
                            )
                        val r =
                            makeLeaf(
                                ArrayList(allItems.subList(mid, total)),
                                ArrayList(allMetrics.subList(mid, total)),
                            )
                        makeInternal(listOf(l, r))
                    }
                } else if (left is Node.Internal && right is Node.Internal) {
                    val total = left.children.size + right.children.size
                    if (total <= maxChildren) {
                        mergeNodes(left, right)
                    } else if (
                        left.children.size >= minDegree && right.children.size >= minDegree
                    ) {
                        makeInternal(listOf(left, right))
                    } else {
                        val allChildren =
                            ArrayList<Node<E, M>>(total).apply {
                                addAll(left.children)
                                addAll(right.children)
                            }
                        val mid = total / 2
                        val l = makeInternal(ArrayList(allChildren.subList(0, mid)))
                        val r = makeInternal(ArrayList(allChildren.subList(mid, total)))
                        makeInternal(listOf(l, r))
                    }
                } else {
                    error("Unreachable: identical height but different node types")
                }
            }
            left.height > right.height -> {
                left as Node.Internal
                val lastIdx = left.children.size - 1
                val mergedLast = joinNodes(left.children[lastIdx], right)
                if (mergedLast.height < left.height - 1) {
                    val leftWithoutLast =
                        if (left.children.size - 1 == 1) {
                            left.children[0]
                        } else {
                            makeInternal(left.children.subList(0, lastIdx))
                        }
                    joinNodes(leftWithoutLast, mergedLast)
                } else {
                    val newChildren = ArrayList<Node<E, M>>(left.children.size + 1)
                    for (i in 0 until lastIdx) {
                        newChildren.add(left.children[i])
                    }
                    if (mergedLast.height == left.height) {
                        mergedLast as Node.Internal
                        newChildren.addAll(mergedLast.children)
                    } else {
                        newChildren.add(mergedLast)
                        rebalanceChildIfNeeded(newChildren, newChildren.lastIndex)
                    }
                    if (newChildren.size == 1) {
                        newChildren[0]
                    } else if (newChildren.size <= maxChildren) {
                        makeInternal(newChildren)
                    } else {
                        val mid = newChildren.size / 2
                        val l = makeInternal(ArrayList(newChildren.subList(0, mid)))
                        val r = makeInternal(ArrayList(newChildren.subList(mid, newChildren.size)))
                        makeInternal(listOf(l, r))
                    }
                }
            }
            else -> {
                right as Node.Internal
                val mergedFirst = joinNodes(left, right.children[0])
                if (mergedFirst.height < right.height - 1) {
                    val rightWithoutFirst =
                        if (right.children.size - 1 == 1) {
                            right.children[1]
                        } else {
                            makeInternal(right.children.subList(1, right.children.size))
                        }
                    joinNodes(mergedFirst, rightWithoutFirst)
                } else {
                    val newChildren = ArrayList<Node<E, M>>(right.children.size + 1)
                    if (mergedFirst.height == right.height) {
                        mergedFirst as Node.Internal
                        newChildren.addAll(mergedFirst.children)
                    } else {
                        newChildren.add(mergedFirst)
                    }
                    for (i in 1 until right.children.size) {
                        newChildren.add(right.children[i])
                    }
                    if (mergedFirst.height < right.height) {
                        rebalanceChildIfNeeded(newChildren, 0)
                    }
                    if (newChildren.size == 1) {
                        newChildren[0]
                    } else if (newChildren.size <= maxChildren) {
                        makeInternal(newChildren)
                    } else {
                        val mid = newChildren.size / 2
                        val l = makeInternal(ArrayList(newChildren.subList(0, mid)))
                        val r = makeInternal(ArrayList(newChildren.subList(mid, newChildren.size)))
                        makeInternal(listOf(l, r))
                    }
                }
            }
        }
    }

    /**
     * Split the tree at 0-based [index] into `left` (`0 until index`) and `right` (`index until
     * size`) in $O(\log N)$ time.
     */
    public fun splitAt(index: Int): Pair<MetricBTree<E, M>, MetricBTree<E, M>> {
        if (index !in 0..size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $size")
        }
        if (index == 0) return empty(monoid, measurer, minDegree) to this
        if (index == size) return this to empty(monoid, measurer, minDegree)
        val [leftNode, rightNode] = splitNodeAt(root, index)
        return MetricBTree(monoid, measurer, minDegree, shrinkRoot(leftNode)) to
            MetricBTree(monoid, measurer, minDegree, shrinkRoot(rightNode))
    }

    private fun splitNodeAt(node: Node<E, M>, index: Int): Pair<Node<E, M>, Node<E, M>> {
        return when (node) {
            is Node.Leaf -> {
                val leftItems = ArrayList(node.items.subList(0, index))
                val leftMetrics = ArrayList(node.metrics.subList(0, index))
                val rightItems = ArrayList(node.items.subList(index, node.items.size))
                val rightMetrics = ArrayList(node.metrics.subList(index, node.metrics.size))
                makeLeaf(leftItems, leftMetrics) to makeLeaf(rightItems, rightMetrics)
            }
            is Node.Internal -> {
                var rem = index
                var childIdx = 0
                while (childIdx < node.children.size) {
                    val c = node.children[childIdx]
                    if (rem <= c.size) break
                    rem -= c.size
                    childIdx++
                }
                val leftSiblings = node.children.subList(0, childIdx)
                val targetChild = node.children[childIdx]
                val rightSiblings = node.children.subList(childIdx + 1, node.children.size)

                var leftAcc: Node<E, M>? =
                    when {
                        leftSiblings.isEmpty() -> null
                        leftSiblings.size == 1 -> leftSiblings[0]
                        else -> makeInternal(ArrayList(leftSiblings))
                    }
                var rightAcc: Node<E, M>? =
                    when {
                        rightSiblings.isEmpty() -> null
                        rightSiblings.size == 1 -> rightSiblings[0]
                        else -> makeInternal(ArrayList(rightSiblings))
                    }

                when {
                    rem == 0 -> {
                        rightAcc =
                            if (rightAcc == null) targetChild
                            else joinNodes(targetChild, shrinkRoot(rightAcc))
                    }
                    rem == targetChild.size -> {
                        leftAcc =
                            if (leftAcc == null) targetChild
                            else joinNodes(shrinkRoot(leftAcc), targetChild)
                    }
                    else -> {
                        val [splitL, splitR] = splitNodeAt(targetChild, rem)
                        val normL = shrinkRoot(splitL)
                        val normR = shrinkRoot(splitR)
                        if (normL.size > 0) {
                            leftAcc =
                                if (leftAcc == null) normL
                                else joinNodes(shrinkRoot(leftAcc), normL)
                        }
                        if (normR.size > 0) {
                            rightAcc =
                                if (rightAcc == null) normR
                                else joinNodes(normR, shrinkRoot(rightAcc))
                        }
                    }
                }

                val finalLeft =
                    leftAcc?.let { shrinkRoot(it) }
                        ?: Node.Leaf(emptyList(), emptyList(), monoid.zero)
                val finalRight =
                    rightAcc?.let { shrinkRoot(it) }
                        ?: Node.Leaf(emptyList(), emptyList(), monoid.zero)
                finalLeft to finalRight
            }
        }
    }

    /**
     * Find the first element position where [predicate] becomes `true` on the inclusive prefix
     * summary `combine(prefixSummary, elementMetric)` in $O(\log N)$ time.
     *
     * [predicate] must be monotonic with respect to prefix accumulation (once `true`, it remains
     * `true` for all larger prefixes).
     *
     * If [predicate] is `false` even for the entire tree's [summary], returns a [MetricLookup] with
     * `index = size`, `prefixMetric = summary`, `element = null`, and `elementMetric =
     * monoid.zero`.
     */
    public fun findByMetric(predicate: (M) -> Boolean): MetricLookup<E, M> {
        if (isEmpty()) {
            return MetricLookup(
                index = 0,
                prefixMetric = monoid.zero,
                element = null,
                elementMetric = monoid.zero,
            )
        }
        if (!predicate(root.summary)) {
            return MetricLookup(
                index = size,
                prefixMetric = root.summary,
                element = null,
                elementMetric = monoid.zero,
            )
        }
        return findInNode(root, 0, monoid.zero, predicate)
    }

    private tailrec fun findInNode(
        node: Node<E, M>,
        baseIndex: Int,
        prefixAcc: M,
        predicate: (M) -> Boolean,
    ): MetricLookup<E, M> {
        return when (node) {
            is Node.Leaf -> {
                var acc = prefixAcc
                for (i in node.items.indices) {
                    val m = node.metrics[i]
                    val nextAcc = monoid.combine(acc, m)
                    if (predicate(nextAcc)) {
                        return MetricLookup(
                            index = baseIndex + i,
                            prefixMetric = acc,
                            element = node.items[i],
                            elementMetric = m,
                        )
                    }
                    acc = nextAcc
                }
                val lastIdx = node.items.lastIndex
                val lastMetric = node.metrics[lastIdx]
                MetricLookup(
                    index = baseIndex + lastIdx,
                    prefixMetric = acc,
                    element = node.items[lastIdx],
                    elementMetric = lastMetric,
                )
            }
            is Node.Internal -> {
                var acc = prefixAcc
                var idxAcc = baseIndex
                var chosenChild: Node<E, M> = node.children.last()
                for (i in node.children.indices) {
                    val child = node.children[i]
                    val nextAcc = monoid.combine(acc, child.summary)
                    if (predicate(nextAcc) || i == node.children.lastIndex) {
                        chosenChild = child
                        break
                    }
                    acc = nextAcc
                    idxAcc += child.size
                }
                findInNode(chosenChild, idxAcc, acc, predicate)
            }
        }
    }

    /**
     * Find the first element index where the accumulated scalar [Int] metric (extracted via
     * [extract]) satisfies `next > target` (or `next >= target` when [inclusive] is `true`),
     * without invoking [Monoid.combine] on unrelated summary fields.
     */
    public fun findIndexByInt(
        target: Int,
        inclusive: Boolean = false,
        extract: (M) -> Int,
    ): Int {
        if (isEmpty()) return 0
        val rootVal = extract(root.summary)
        if (if (inclusive) rootVal < target else rootVal <= target) return size
        return findIndexByIntInNode(root, 0, 0, target, inclusive, extract)
    }

    private tailrec fun findIndexByIntInNode(
        node: Node<E, M>,
        baseIndex: Int,
        prefixAcc: Int,
        target: Int,
        inclusive: Boolean,
        extract: (M) -> Int,
    ): Int {
        return when (node) {
            is Node.Leaf -> {
                var acc = prefixAcc
                for (i in node.items.indices) {
                    val nextAcc = acc + extract(node.metrics[i])
                    if (if (inclusive) nextAcc >= target else nextAcc > target) {
                        return baseIndex + i
                    }
                    acc = nextAcc
                }
                baseIndex + node.items.lastIndex
            }
            is Node.Internal -> {
                var acc = prefixAcc
                var idxAcc = baseIndex
                var chosenChild: Node<E, M> = node.children.last()
                for (i in node.children.indices) {
                    val child = node.children[i]
                    val nextAcc = acc + extract(child.summary)
                    if (
                        (if (inclusive) nextAcc >= target else nextAcc > target) ||
                            i == node.children.lastIndex
                    ) {
                        chosenChild = child
                        break
                    }
                    acc = nextAcc
                    idxAcc += child.size
                }
                findIndexByIntInNode(chosenChild, idxAcc, acc, target, inclusive, extract)
            }
        }
    }

    /**
     * Compute the accumulated scalar [Int] metric (extracted via [extract]) for all elements in `0
     * until endExclusive` without invoking [Monoid.combine].
     */
    public fun prefixInt(endExclusive: Int, extract: (M) -> Int): Int {
        if (endExclusive !in 0..size) {
            throw IndexOutOfBoundsException(
                "endExclusive $endExclusive out of bounds for size $size",
            )
        }
        if (endExclusive == 0) return 0
        if (endExclusive == size) return extract(root.summary)
        return prefixIntInNode(root, endExclusive, 0, extract)
    }

    private tailrec fun prefixIntInNode(
        node: Node<E, M>,
        count: Int,
        acc: Int,
        extract: (M) -> Int,
    ): Int {
        return when (node) {
            is Node.Leaf -> {
                var cur = acc
                for (i in 0 until count) {
                    cur += extract(node.metrics[i])
                }
                cur
            }
            is Node.Internal -> {
                var rem = count
                var cur = acc
                var chosenChild: Node<E, M>? = null
                for (child in node.children) {
                    if (rem == 0) return cur
                    if (rem < child.size) {
                        chosenChild = child
                        break
                    }
                    cur += extract(child.summary)
                    rem -= child.size
                }
                if (chosenChild == null) cur else prefixIntInNode(chosenChild, rem, cur, extract)
            }
        }
    }

    /**
     * Compute the accumulated monoid summary of all elements in `0 until endExclusive` in $O(\log
     * N)$ time.
     */
    public fun prefixSummary(endExclusive: Int): M {
        if (endExclusive !in 0..size) {
            throw IndexOutOfBoundsException(
                "endExclusive $endExclusive out of bounds for size $size",
            )
        }
        if (endExclusive == 0) return monoid.zero
        if (endExclusive == size) return root.summary
        return prefixSummaryInNode(root, endExclusive, monoid.zero)
    }

    private tailrec fun prefixSummaryInNode(node: Node<E, M>, count: Int, acc: M): M {
        return when (node) {
            is Node.Leaf -> {
                var cur = acc
                for (i in 0 until count) {
                    cur = monoid.combine(cur, node.metrics[i])
                }
                cur
            }
            is Node.Internal -> {
                var rem = count
                var cur = acc
                var chosenChild: Node<E, M>? = null
                for (child in node.children) {
                    if (rem == 0) return cur
                    if (rem < child.size) {
                        chosenChild = child
                        break
                    }
                    cur = monoid.combine(cur, child.summary)
                    rem -= child.size
                }
                if (chosenChild == null) cur else prefixSummaryInNode(chosenChild, rem, cur)
            }
        }
    }

    /**
     * Compute the accumulated monoid summary of elements in `startIndex until endExclusive` in
     * $O(\log N)$ time.
     */
    public fun rangeSummary(startIndex: Int, endExclusive: Int): M {
        if (startIndex < 0 || endExclusive > size || startIndex > endExclusive) {
            throw IndexOutOfBoundsException(
                "Range $startIndex..<$endExclusive out of bounds for size $size",
            )
        }
        if (startIndex == endExclusive) return monoid.zero
        if (startIndex == 0 && endExclusive == size) return root.summary
        if (startIndex == 0) return prefixSummary(endExclusive)
        return rangeSummaryInNode(root, startIndex, endExclusive)
    }

    /**
     * Compute the accumulated monoid summary of elements in [range] (`range.first..range.last`
     * inclusive).
     */
    public fun rangeSummary(range: IntRange): M {
        if (range.isEmpty()) return monoid.zero
        return rangeSummary(range.first, range.last + 1)
    }

    private fun rangeSummaryInNode(node: Node<E, M>, start: Int, end: Int): M {
        if (start <= 0 && end >= node.size) return node.summary
        return when (node) {
            is Node.Leaf -> {
                val s = start.coerceAtLeast(0)
                val e = end.coerceAtMost(node.items.size)
                var sum = monoid.zero
                for (i in s until e) {
                    sum = monoid.combine(sum, node.metrics[i])
                }
                sum
            }
            is Node.Internal -> {
                var offset = 0
                var sum = monoid.zero
                for (child in node.children) {
                    val childStart = offset
                    val childEnd = offset + child.size
                    if (end <= childStart) break
                    if (start < childEnd) {
                        val subStart = (start - childStart).coerceAtLeast(0)
                        val subEnd = (end - childStart).coerceAtMost(child.size)
                        val subSum = rangeSummaryInNode(child, subStart, subEnd)
                        sum = monoid.combine(sum, subSum)
                    }
                    offset = childEnd
                }
                sum
            }
        }
    }

    /** Visit every element in `startIndex until endExclusive` in $O(\log N + K)$ time. */
    public fun forEachRange(startIndex: Int = 0, endExclusive: Int = size, action: (E) -> Unit) {
        if (startIndex < 0 || endExclusive > size || startIndex > endExclusive) {
            throw IndexOutOfBoundsException(
                "Range $startIndex..<$endExclusive out of bounds for size $size",
            )
        }
        if (startIndex == endExclusive) return
        forEachInNode(root, startIndex, endExclusive, action)
    }

    /**
     * Visit every element in [range] (`range.first..range.last` inclusive) in $O(\log N + K)$ time.
     */
    public fun forEachRange(range: IntRange, action: (E) -> Unit) {
        if (range.isEmpty()) return
        forEachRange(range.first, range.last + 1, action)
    }

    private fun forEachInNode(node: Node<E, M>, start: Int, end: Int, action: (E) -> Unit) {
        when (node) {
            is Node.Leaf -> {
                val s = start.coerceAtLeast(0)
                val e = end.coerceAtMost(node.items.size)
                for (i in s until e) {
                    action(node.items[i])
                }
            }
            is Node.Internal -> {
                var offset = 0
                for (child in node.children) {
                    val childStart = offset
                    val childEnd = offset + child.size
                    if (end <= childStart) break
                    if (start < childEnd) {
                        val subStart = (start - childStart).coerceAtLeast(0)
                        val subEnd = (end - childStart).coerceAtMost(child.size)
                        forEachInNode(child, subStart, subEnd, action)
                    }
                    offset = childEnd
                }
            }
        }
    }

    /**
     * Visit every element in `startIndex until endExclusive` along with its 0-based index and item
     * metric.
     */
    public fun forEachIndexedRange(
        startIndex: Int = 0,
        endExclusive: Int = size,
        action: (index: Int, element: E, metric: M) -> Unit,
    ) {
        if (startIndex < 0 || endExclusive > size || startIndex > endExclusive) {
            throw IndexOutOfBoundsException(
                "Range $startIndex..<$endExclusive out of bounds for size $size",
            )
        }
        if (startIndex == endExclusive) return
        forEachIndexedInNode(root, 0, startIndex, endExclusive, action)
    }

    private fun forEachIndexedInNode(
        node: Node<E, M>,
        baseIndex: Int,
        start: Int,
        end: Int,
        action: (index: Int, element: E, metric: M) -> Unit,
    ) {
        when (node) {
            is Node.Leaf -> {
                val s = start.coerceAtLeast(0)
                val e = end.coerceAtMost(node.items.size)
                for (i in s until e) {
                    action(baseIndex + i, node.items[i], node.metrics[i])
                }
            }
            is Node.Internal -> {
                var offset = 0
                for (child in node.children) {
                    val childStart = offset
                    val childEnd = offset + child.size
                    if (end <= childStart) break
                    if (start < childEnd) {
                        val subStart = (start - childStart).coerceAtLeast(0)
                        val subEnd = (end - childStart).coerceAtMost(child.size)
                        forEachIndexedInNode(
                            child,
                            baseIndex + childStart,
                            subStart,
                            subEnd,
                            action,
                        )
                    }
                    offset = childEnd
                }
            }
        }
    }

    /**
     * Prune-capable traversal over `startIndex until endExclusive`.
     *
     * [shouldVisitSubtree] receives `(subtreeStartIndex, subtreeEndExclusive, subtreeSummary)` and
     * returns `true` if the subtree should be descended into, allowing $O(\log N + K)$ filtered
     * queries.
     */
    public fun queryRange(
        startIndex: Int = 0,
        endExclusive: Int = size,
        shouldVisitSubtree: (subtreeStart: Int, subtreeEnd: Int, summary: M) -> Boolean,
        visitor: (index: Int, element: E, metric: M) -> Unit,
    ) {
        if (startIndex < 0 || endExclusive > size || startIndex > endExclusive) {
            throw IndexOutOfBoundsException(
                "Range $startIndex..<$endExclusive out of bounds for size $size",
            )
        }
        if (startIndex == endExclusive || isEmpty()) return
        queryInNode(root, 0, startIndex, endExclusive, shouldVisitSubtree, visitor)
    }

    private fun queryInNode(
        node: Node<E, M>,
        baseIndex: Int,
        start: Int,
        end: Int,
        shouldVisitSubtree: (subtreeStart: Int, subtreeEnd: Int, summary: M) -> Boolean,
        visitor: (index: Int, element: E, metric: M) -> Unit,
    ) {
        if (!shouldVisitSubtree(baseIndex, baseIndex + node.size, node.summary)) return
        when (node) {
            is Node.Leaf -> {
                val s = start.coerceAtLeast(0)
                val e = end.coerceAtMost(node.items.size)
                for (i in s until e) {
                    val itemIdx = baseIndex + i
                    val itemMetric = node.metrics[i]
                    if (shouldVisitSubtree(itemIdx, itemIdx + 1, itemMetric)) {
                        visitor(itemIdx, node.items[i], itemMetric)
                    }
                }
            }
            is Node.Internal -> {
                var offset = 0
                for (child in node.children) {
                    val childStart = offset
                    val childEnd = offset + child.size
                    if (end <= childStart) break
                    if (start < childEnd) {
                        val subStart = (start - childStart).coerceAtLeast(0)
                        val subEnd = (end - childStart).coerceAtMost(child.size)
                        queryInNode(
                            child,
                            baseIndex + childStart,
                            subStart,
                            subEnd,
                            shouldVisitSubtree,
                            visitor,
                        )
                    }
                    offset = childEnd
                }
            }
        }
    }

    /** Fold elements in `startIndex until endExclusive` into an accumulator [R]. */
    public fun <R> foldRange(
        startIndex: Int = 0,
        endExclusive: Int = size,
        initial: R,
        operation: (acc: R, element: E) -> R,
    ): R {
        var acc = initial
        forEachRange(startIndex, endExclusive) { el ->
            acc = operation(acc, el)
        }
        return acc
    }

    /** Extract a list of elements in `startIndex until endExclusive` in $O(\log N + K)$ time. */
    public fun subList(startIndex: Int, endExclusive: Int): List<E> {
        if (startIndex < 0 || endExclusive > size || startIndex > endExclusive) {
            throw IndexOutOfBoundsException(
                "Range $startIndex..<$endExclusive out of bounds for size $size",
            )
        }
        val count = endExclusive - startIndex
        if (count == 0) return emptyList()
        val result = ArrayList<E>(count)
        forEachRange(startIndex, endExclusive) { result.add(it) }
        return result
    }

    /** Return all elements in sequence order as a [List]. */
    public fun toList(): List<E> = subList(0, size)

    override fun iterator(): Iterator<E> = toList().iterator()

    /**
     * Verify all B-tree structural and monoid summary invariants (intended for tests and
     * assertions).
     */
    public fun checkInvariants() {
        checkNodeInvariants(root, isRoot = true)
    }

    private fun checkNodeInvariants(node: Node<E, M>, isRoot: Boolean) {
        when (node) {
            is Node.Leaf -> {
                check(node.items.size == node.metrics.size) {
                    "Leaf items size (${node.items.size}) != metrics size (${node.metrics.size})"
                }
                if (!isRoot) {
                    check(node.items.size in minDegree..maxChildren) {
                        "Non-root leaf size ${node.items.size} outside $minDegree..$maxChildren"
                    }
                } else {
                    check(node.items.size <= maxChildren) {
                        "Root leaf size ${node.items.size} exceeds maxChildren $maxChildren"
                    }
                }
                var expectedSummary = monoid.zero
                for (i in node.items.indices) {
                    val m = measurer.measure(node.items[i])
                    check(m == node.metrics[i]) {
                        "Cached item metric at $i (${node.metrics[i]}) != measured ($m)"
                    }
                    expectedSummary = monoid.combine(expectedSummary, m)
                }
                check(expectedSummary == node.summary) {
                    "Leaf summary (${node.summary}) != expected ($expectedSummary)"
                }
            }
            is Node.Internal -> {
                if (!isRoot) {
                    check(node.children.size in minDegree..maxChildren) {
                        "Non-root internal children size ${node.children.size} outside $minDegree..$maxChildren"
                    }
                } else {
                    check(node.children.size in 2..maxChildren) {
                        "Root internal children size ${node.children.size} outside 2..$maxChildren"
                    }
                }
                var expectedSize = 0
                var expectedSummary = monoid.zero
                for (child in node.children) {
                    check(child.height == node.height - 1) {
                        "Child height ${child.height} != parent height ${node.height} - 1"
                    }
                    checkNodeInvariants(child, isRoot = false)
                    expectedSize += child.size
                    expectedSummary = monoid.combine(expectedSummary, child.summary)
                }
                check(expectedSize == node.size) {
                    "Internal size (${node.size}) != expected ($expectedSize)"
                }
                check(expectedSummary == node.summary) {
                    "Internal summary (${node.summary}) != expected ($expectedSummary)"
                }
            }
        }
    }

    private fun makeLeaf(items: List<E>, metrics: List<M>): Node.Leaf<E, M> {
        var sum = monoid.zero
        for (m in metrics) {
            sum = monoid.combine(sum, m)
        }
        return Node.Leaf(items, metrics, sum)
    }

    private fun makeInternal(children: List<Node<E, M>>): Node.Internal<E, M> {
        var totalSize = 0
        var sum = monoid.zero
        val childHeight = children.first().height
        for (c in children) {
            totalSize += c.size
            sum = monoid.combine(sum, c.summary)
        }
        return Node.Internal(children, totalSize, sum, childHeight + 1)
    }

    internal sealed class Node<E, M> {
        abstract val size: Int
        abstract val summary: M
        abstract val height: Int

        class Leaf<E, M>(
            val items: List<E>,
            val metrics: List<M>,
            override val summary: M,
        ) : Node<E, M>() {
            override val size: Int
                get() = items.size

            override val height: Int
                get() = 0
        }

        class Internal<E, M>(
            val children: List<Node<E, M>>,
            override val size: Int,
            override val summary: M,
            override val height: Int,
        ) : Node<E, M>()
    }

    public companion object {
        public const val DEFAULT_MIN_DEGREE: Int = 16

        /** Create an empty [MetricBTree]. */
        public fun <E, M> empty(
            monoid: Monoid<M>,
            measurer: Measurer<E, M>,
            minDegree: Int = DEFAULT_MIN_DEGREE,
        ): MetricBTree<E, M> {
            require(minDegree >= 2) { "minDegree must be >= 2, got $minDegree" }
            val emptyRoot = Node.Leaf<E, M>(emptyList(), emptyList(), monoid.zero)
            return MetricBTree(monoid, measurer, minDegree, emptyRoot)
        }

        /** Construct a [MetricBTree] from [elements] in $O(N)$ bottom-up bulk construction. */
        public fun <E, M> fromList(
            elements: List<E>,
            monoid: Monoid<M>,
            measurer: Measurer<E, M>,
            minDegree: Int = DEFAULT_MIN_DEGREE,
        ): MetricBTree<E, M> {
            require(minDegree >= 2) { "minDegree must be >= 2, got $minDegree" }
            if (elements.isEmpty()) {
                return empty(monoid, measurer, minDegree)
            }

            val maxCap = 2 * minDegree
            val leaves = ArrayList<Node<E, M>>((elements.size + maxCap - 1) / maxCap)

            val leafSizes = partitionSizes(elements.size, maxCap)
            var offset = 0
            for (chunkSize in leafSizes) {
                val chunkItems = ArrayList<E>(chunkSize)
                val chunkMetrics = ArrayList<M>(chunkSize)
                var sum = monoid.zero
                for (i in 0 until chunkSize) {
                    val item = elements[offset + i]
                    val m = measurer.measure(item)
                    chunkItems.add(item)
                    chunkMetrics.add(m)
                    sum = monoid.combine(sum, m)
                }
                leaves.add(Node.Leaf(chunkItems, chunkMetrics, sum))
                offset += chunkSize
            }

            var currentLevel: List<Node<E, M>> = leaves
            while (currentLevel.size > 1) {
                val parentSizes = partitionSizes(currentLevel.size, maxCap)
                val nextLevel = ArrayList<Node<E, M>>(parentSizes.size)
                var childOffset = 0
                val childHeight = currentLevel[0].height
                for (groupSize in parentSizes) {
                    val groupChildren = ArrayList<Node<E, M>>(groupSize)
                    var totalSize = 0
                    var sum = monoid.zero
                    for (i in 0 until groupSize) {
                        val c = currentLevel[childOffset + i]
                        groupChildren.add(c)
                        totalSize += c.size
                        sum = monoid.combine(sum, c.summary)
                    }
                    nextLevel.add(Node.Internal(groupChildren, totalSize, sum, childHeight + 1))
                    childOffset += groupSize
                }
                currentLevel = nextLevel
            }

            return MetricBTree(monoid, measurer, minDegree, currentLevel[0])
        }

        /**
         * Alias for [fromList] supporting $O(N)$ bottom-up bulk construction from any [Iterable].
         */
        public fun <E, M> build(
            elements: Iterable<E>,
            monoid: Monoid<M>,
            measurer: Measurer<E, M>,
            minDegree: Int = DEFAULT_MIN_DEGREE,
        ): MetricBTree<E, M> {
            val list = elements as? List<E> ?: elements.toList()
            return fromList(list, monoid, measurer, minDegree)
        }

        /**
         * Partition [total] items into chunks where every chunk has size in `minDegree..maxCap` (or
         * a single chunk of size `total` if `total <= maxCap`).
         */
        private fun partitionSizes(total: Int, maxCap: Int): IntArray {
            if (total <= maxCap) {
                return intArrayOf(total)
            }
            val numChunks = (total + maxCap - 1) / maxCap
            val baseSize = total / numChunks
            val remainder = total % numChunks
            return IntArray(numChunks) { idx ->
                if (idx < remainder) baseSize + 1 else baseSize
            }
        }
    }
}
