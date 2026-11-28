package io.github.ptitjes.lava.core.text.rope

/** Measures an individual element [E] into its monoid summary [M]. */
internal fun interface Measurer<in E, out M> {
    fun measure(element: E): M
}
