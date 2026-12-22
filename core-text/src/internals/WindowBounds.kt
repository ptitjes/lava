package io.github.ptitjes.lava.core.text.internals

import io.github.ptitjes.lava.core.text.rope.MetricBTree

internal data class WindowBounds(
    val windowStart: Int,
    val windowEndExclusive: Int,
    val leftTag: Long,
    val rightTag: Long,
)

internal fun <E : BaseTextEntity<E>, M : BaseTextMetric> findRelabelWindow(
    tree: MetricBTree<E, M>,
    entityIndex: Int,
    count: Int,
): WindowBounds {
    var start = entityIndex
    var end = entityIndex
    var leftTag = if (start > 0) tree[start - 1].tag else 0L
    var rightTag = if (end < tree.size) tree[end].tag else Long.MAX_VALUE
    var totalItems = (end - start) + count

    while (rightTag - leftTag <= totalItems) {
        var expanded = false
        if (start > 0) {
            start--
            expanded = true
        }
        if (end < tree.size) {
            end++
            expanded = true
        }
        check(expanded) {
            "Cannot expand window further: tree bounds [0, ${tree.size}] reached"
        }
        leftTag = if (start > 0) tree[start - 1].tag else 0L
        rightTag = if (end < tree.size) tree[end].tag else Long.MAX_VALUE
        totalItems = (end - start) + count
    }
    return WindowBounds(start, end, leftTag, rightTag)
}

internal fun <E : BaseTextEntity<E>, M : BaseTextMetric> allocateWindowEntities(
    tree: MetricBTree<E, M>,
    windowStart: Int,
    windowEndExclusive: Int,
    entityIndex: Int,
    entities: List<E>,
    leftTag: Long,
    rightTag: Long,
): List<E> {
    val count = entities.size
    val totalItems = (windowEndExclusive - windowStart) + count
    val gap = rightTag - leftTag
    val step = gap / (totalItems + 1L)
    check(step >= 1L) {
        "Calculated step $step must be >= 1 for gap $gap and totalItems $totalItems"
    }

    val windowEntities = ArrayList<E>(totalItems)
    var itemIdx = 0L

    for (idx in windowStart until entityIndex) {
        itemIdx++
        windowEntities.add(tree[idx].withTag(leftTag + step * itemIdx))
    }
    for (i in 0 until count) {
        itemIdx++
        windowEntities.add(entities[i].withTag(leftTag + step * itemIdx))
    }
    for (idx in entityIndex until windowEndExclusive) {
        itemIdx++
        windowEntities.add(tree[idx].withTag(leftTag + step * itemIdx))
    }

    var prevTag = leftTag
    for (entity in windowEntities) {
        check(entity.tag > prevTag) {
            "Monotonicity violation: tag ${entity.tag} <= prevTag $prevTag"
        }
        prevTag = entity.tag
    }
    check(prevTag < rightTag) {
        "Monotonicity violation: last tag $prevTag >= rightTag $rightTag"
    }

    return windowEntities
}

internal fun <E : BaseTextEntity<E>, M : BaseTextMetric> applyWindowUpdate(
    tree: MetricBTree<E, M>,
    windowStart: Int,
    windowEndExclusive: Int,
    entityIndex: Int,
    windowEntities: List<E>,
    count: Int,
): MetricBTree<E, M> {
    if (windowStart == entityIndex && windowEndExclusive == entityIndex) {
        return if (count == 1) {
            tree.insert(entityIndex, windowEntities[0])
        } else {
            tree.insertAll(entityIndex, windowEntities)
        }
    }
    val treeWithoutWindow =
        if (windowStart == 0 && windowEndExclusive == tree.size) {
            MetricBTree.empty(tree.monoid, tree.measurer, tree.minDegree)
        } else if (windowEndExclusive > windowStart) {
            tree.removeRange(windowStart until windowEndExclusive)
        } else {
            tree
        }
    return treeWithoutWindow.insertAll(windowStart, windowEntities)
}
