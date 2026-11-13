package io.github.ptitjes.lava.core.document.util.rope

/**
 * Algebraic monoid summarizing a subtree or sequence of items in a [MetricBTree].
 *
 * Must satisfy:
 * - Left identity: `combine(zero, a) == a`
 * - Right identity: `combine(a, zero) == a`
 * - Associativity: `combine(combine(a, b), c) == combine(a, combine(b, c))`
 */
internal interface Monoid<M> {
    val zero: M

    fun combine(a: M, b: M): M
}
