package io.github.ptitjes.lava.core.editor.command

import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.CalloutFlavor
import io.github.ptitjes.lava.core.editor.model.ListItemType
import io.github.ptitjes.lava.core.editor.model.SpanStyleType
import kotlinx.serialization.Serializable

/** An action executed when a slash command menu item is selected. */
@Serializable
public sealed class SlashAction {
    @Serializable public data class ChangeBlockType(val type: BlockType) : SlashAction()

    @Serializable
    public data class InsertBlock(val type: BlockType, val initialText: String = "") : SlashAction()

    @Serializable
    public data class InsertTable(
        val headers: List<String> = listOf("Column 1", "Column 2"),
        val rows: List<List<String>> = listOf(listOf("", ""), listOf("", "")),
    ) : SlashAction()

    @Serializable
    public data class InsertSemanticPill(
        val style: SpanStyleType,
        val initialText: String = "",
    ) : SlashAction()
}

/** An item displayed in the slash command palette. */
@Serializable
public data class SlashMenuItem(
    val id: String,
    val title: String,
    val description: String,
    val icon: String,
    val category: String = "Basic Blocks",
    val action: SlashAction,
)

/** State of the active slash command popup menu. */
@Serializable
public data class SlashMenuState(
    val blockId: String,
    val triggerOffsetInBlock: Int,
    val query: String = "",
    val items: List<SlashMenuItem> = emptyList(),
    val selectedIndex: Int = 0,
) {
    public val selectedItem: SlashMenuItem?
        get() = items.getOrNull(selectedIndex)
}

/** Emitted RDF quad preview for interactive Linked Data quad inspection. */
@Serializable
public data class QuadPreview(
    val subject: String,
    val predicate: String,
    val obj: String,
    val graph: String,
)

/** State of the interactive Quad Inspector popover. */
@Serializable
public data class QuadInspectorState(
    val spanId: String,
    val blockId: String,
    val style: SpanStyleType,
    val textCarrier: String,
    val emittedQuads: List<QuadPreview> = emptyList(),
    val docId: String = "",
)

/** Catalog and fuzzy search filter for slash command palette items. */
public object SlashCommandCatalog {
    public val defaultItems: List<SlashMenuItem> =
        listOf(
            SlashMenuItem(
                "h1",
                "Heading 1",
                "Large section heading",
                "H1",
                "Headings",
                SlashAction.ChangeBlockType(BlockType.Heading(1)),
            ),
            SlashMenuItem(
                "h2",
                "Heading 2",
                "Medium section heading",
                "H2",
                "Headings",
                SlashAction.ChangeBlockType(BlockType.Heading(2)),
            ),
            SlashMenuItem(
                "h3",
                "Heading 3",
                "Small section heading",
                "H3",
                "Headings",
                SlashAction.ChangeBlockType(BlockType.Heading(3)),
            ),
            SlashMenuItem(
                "h4",
                "Heading 4",
                "Sub-section heading",
                "H4",
                "Headings",
                SlashAction.ChangeBlockType(BlockType.Heading(4)),
            ),
            SlashMenuItem(
                "h5",
                "Heading 5",
                "Minor heading",
                "H5",
                "Headings",
                SlashAction.ChangeBlockType(BlockType.Heading(5)),
            ),
            SlashMenuItem(
                "h6",
                "Heading 6",
                "Paragraph-level heading",
                "H6",
                "Headings",
                SlashAction.ChangeBlockType(BlockType.Heading(6)),
            ),
            SlashMenuItem(
                "paragraph",
                "Text",
                "Plain text paragraph",
                "¶",
                "Basic Blocks",
                SlashAction.ChangeBlockType(BlockType.Paragraph),
            ),
            SlashMenuItem(
                "bullet",
                "Bullet List",
                "Unordered bulleted list",
                "•",
                "Lists",
                SlashAction.ChangeBlockType(BlockType.ListItem(ListItemType.Bullet)),
            ),
            SlashMenuItem(
                "numbered",
                "Numbered List",
                "Ordered numbered list",
                "1.",
                "Lists",
                SlashAction.ChangeBlockType(BlockType.ListItem(ListItemType.Ordered)),
            ),
            SlashMenuItem(
                "task",
                "Task List",
                "Interactive checklist item",
                "☑",
                "Lists",
                SlashAction.ChangeBlockType(BlockType.ListItem(ListItemType.Task, checked = false)),
            ),
            SlashMenuItem(
                "code",
                "Code Block",
                "Syntax-highlighted code container",
                "</>",
                "Advanced",
                SlashAction.ChangeBlockType(BlockType.CodeBlock()),
            ),
            SlashMenuItem(
                "quote",
                "Quote",
                "Indented blockquote",
                "”",
                "Advanced",
                SlashAction.ChangeBlockType(BlockType.Blockquote),
            ),
            SlashMenuItem(
                "callout-note",
                "Callout (Note)",
                "Informational callout box",
                "ℹ",
                "Callouts",
                SlashAction.ChangeBlockType(BlockType.Callout(CalloutFlavor.Note)),
            ),
            SlashMenuItem(
                "callout-tip",
                "Callout (Tip)",
                "Helpful tip callout box",
                "💡",
                "Callouts",
                SlashAction.ChangeBlockType(BlockType.Callout(CalloutFlavor.Tip)),
            ),
            SlashMenuItem(
                "callout-warning",
                "Callout (Warning)",
                "Warning alert callout box",
                "⚠",
                "Callouts",
                SlashAction.ChangeBlockType(BlockType.Callout(CalloutFlavor.Warning)),
            ),
            SlashMenuItem(
                "callout-danger",
                "Callout (Danger)",
                "Danger alert callout box",
                "⛔",
                "Callouts",
                SlashAction.ChangeBlockType(BlockType.Callout(CalloutFlavor.Danger)),
            ),
            SlashMenuItem(
                "table",
                "Table",
                "Structured 2D grid table",
                "⊞",
                "Advanced",
                SlashAction.InsertTable(),
            ),
            SlashMenuItem(
                "subject",
                "Subject Entity",
                "Linked Data subject declaration",
                "{=",
                "Linked Data",
                SlashAction.InsertSemanticPill(SpanStyleType.Subject("lava:entity/Subject")),
            ),
            SlashMenuItem(
                "predicate",
                "Predicate Property",
                "Linked Data predicate assertion",
                "{+",
                "Linked Data",
                SlashAction.InsertSemanticPill(
                    SpanStyleType.Predicate("lava:entity/Subject", "lava:property/predicate"),
                ),
            ),
            SlashMenuItem(
                "class",
                "Class Annotation",
                "Linked Data ontology class tag",
                "{.",
                "Linked Data",
                SlashAction.InsertSemanticPill(SpanStyleType.ClassAnnotation("schema:Thing")),
            ),
        )

    public fun filter(
        query: String,
        items: List<SlashMenuItem> = defaultItems,
    ): List<SlashMenuItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items
        return items.filter { item ->
            val titleMatch = fuzzyMatch(item.title.lowercase(), q)
            val descMatch = fuzzyMatch(item.description.lowercase(), q)
            val idMatch = item.id.lowercase().contains(q)
            val categoryMatch = item.category.lowercase().contains(q)
            titleMatch || descMatch || idMatch || categoryMatch
        }
    }

    private fun fuzzyMatch(text: String, query: String): Boolean {
        if (text.contains(query)) return true
        var qIdx = 0
        for (char in text) {
            if (qIdx < query.length && char == query[qIdx]) {
                qIdx++
            }
        }
        return qIdx == query.length
    }
}
