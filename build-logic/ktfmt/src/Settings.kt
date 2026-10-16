/*
 * Copyright 2000-2025 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
 */

package org.jetbrains.amper.plugins.ktfmt

import org.jetbrains.amper.plugins.Configurable

@Configurable
interface Settings {
    /**
     * Code style to use: "meta" (default, 2-space block indent), "google" (2-space Google style),
     * or "kotlinlang" (4-space Kotlin coding conventions style).
     */
    val style: String? get() = "meta"

    /**
     * Maximum line width.
     */
    val maxWidth: Int?

    /**
     * Number of spaces for block indent.
     */
    val blockIndent: Int?

    /**
     * Number of spaces for continuation indent.
     */
    val continuationIndent: Int?

    /**
     * Whether ktfmt should remove imports that are not used. Defaults to true.
     */
    val removeUnusedImports: Boolean get() = true

    /**
     * Whether ktfmt should automatically manage trailing commas.
     */
    val manageTrailingCommas: Boolean?

    /**
     * Whether to enable .editorconfig overrides for supported formatting options. Defaults to false.
     */
    val editorConfig: Boolean get() = false

    /**
     * Suppress all non-error output. Defaults to false.
     */
    val quiet: Boolean get() = false
}
