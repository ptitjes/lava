package io.github.ptitjes.lava.ui.workbench

/** A named, color-coded group of opened documents (inspired by Firefox for Android tab groups). */
public data class DocumentTabGroup(
    val id: String,
    val name: String,
    val colorIndex: Int = 0,
    val tabIds: List<String> = emptyList(),
)
