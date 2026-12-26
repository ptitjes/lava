package io.github.ptitjes.lava.ui.workbench

/** Either a preset palette slot or a custom opaque ARGB color for a document group. */
public sealed interface GroupColorSelection {
    public data class Preset(val index: Int) : GroupColorSelection

    public data class Custom(val argb: Long) : GroupColorSelection
}

/** A named, color-coded group of opened documents (inspired by Firefox for Android tab groups). */
public data class DocumentTabGroup(
    val id: String,
    val name: String,
    val color: GroupColorSelection = GroupColorSelection.Preset(0),
    val tabIds: List<String> = emptyList(),
)
