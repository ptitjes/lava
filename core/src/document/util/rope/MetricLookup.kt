package io.github.ptitjes.lava.core.document.util.rope

/**
 * Result of a prefix metric search in [MetricBTree.findByMetric].
 *
 * @param index 0-based element index in `0..size` where the predicate first became true (or `size`
 *   if the predicate remained false across the entire tree)
 * @param prefixMetric the accumulated monoid summary of all elements strictly before [index] (`0
 *   until index`)
 * @param element the element at [index], or `null` if `index == size`
 * @param elementMetric the monoid summary of [element], or `monoid.zero` if `index == size`
 */
internal data class MetricLookup<out E, out M>(
    val index: Int,
    val prefixMetric: M,
    val element: E?,
    val elementMetric: M,
)
