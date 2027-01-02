package org.elixir_lang.documentation

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.declaration.ComponentAttribute
import org.elixir_lang.declaration.ComponentAttributes
import org.elixir_lang.declaration.ComponentPart
import org.elixir_lang.declaration.ComponentSlot
import org.elixir_lang.declaration.OptionList
import org.elixir_lang.psi.call.Call

/** What a function component declares, written as `Phoenix.Component.Declarative` writes it into the component's docs. */
internal object ComponentDocs {
    /** Where a component's `@doc` puts the lists; they follow it where it has none. */
    private const val PLACE = "[INSERT LVATTRDOCS]"

    /** [doc], that of [clause], with the lists of what is declared above it. */
    @RequiresReadLock
    fun withLists(doc: String?, clause: Call): String? {
        val declared = ComponentAttributes.of(clause)
        if (!declared.isDocumentedAt(clause)) return doc
        val parts = doc.orEmpty().split(PLACE)
        val (left, right) = parts.first() to parts.drop(1).joinToString("")

        return listOf(left, lists(declared), right).filter(String::isNotEmpty).joinToString("\n").ifEmpty { null }
    }

    /** The documentation of [part] itself, in [module]. */
    @RequiresReadLock
    fun of(part: ComponentPart, module: String?): FetchedDocs.ComponentPartDocumentation {
        val (written, description) = when (part) {
            is ComponentAttribute ->
                listOfNotNull("attr ${InspectAtom.literal(part.name)}", part.type).joinToString() to
                    if (part.isGlobal) listOfNotNull(global(part, ""), default(part)).joinToString("\n\n") else description(part, "")
            is ComponentSlot -> "slot ${InspectAtom.literal(part.name)}" to description(part, "")
        }

        return FetchedDocs.ComponentPartDocumentation(module, written + if (part.required) ", required: true" else "", description)
    }

    private fun lists(declared: ComponentAttributes): String {
        val (globals, named) = declared.attributes.partition(ComponentAttribute::isGlobal)
        val attributes = named.filterNot(ComponentPart::hidesDoc).map { item(it, it.type, description(it, "  ")) } + globals.take(1).map { global(it, "  ") }
        val slots = declared.slots.filterNot(ComponentPart::hidesDoc).map { item(it, null, description(it, "  ")) }

        return listOf("## Attributes" to attributes, "## Slots" to slots)
            .filter { (_, items) -> items.isNotEmpty() }
            .joinToString("\n") { (heading, items) -> "$heading\n" + items.joinToString("") { "\n* $it" } }
    }

    private fun item(part: ComponentPart, type: String?, description: String): String =
        listOfNotNull("`${part.name}`", type?.let { "(`$it`)" }, if (part.required) "(required)" else null).joinToString(" ") +
            if (description.isEmpty()) "" else " - $description"

    private fun global(attribute: ComponentAttribute, indent: String): String =
        listOfNotNull(
            "Global attributes are accepted.",
            attribute.doc?.let { sentence(it, indent, textAfter = false) },
            attribute.include?.takeUnless { it.values?.isEmpty() == true }?.let { include ->
                "Supports all globals plus: `${include.values?.joinToString(prefix = "[", postfix = "]") { it.shown } ?: include.written}`."
            },
        ).joinToString(" ")

    private fun default(attribute: ComponentAttribute): String? = attribute.default?.let { "Defaults to `${it.shown}`." }

    private fun description(attribute: ComponentAttribute, indent: String): String {
        val default = default(attribute)
        val doc = attribute.doc?.let { sentence(it, indent, textAfter = default != null) }.orEmpty()
        val described = doc + default.orEmpty()
        val values = attribute.values?.let { listed(it, "Must be one of", "or") } ?: attribute.examples?.let { listed(it, "Examples include", "and") }

        return listOfNotNull(described.ifEmpty { null }, values).joinToString(" ")
    }

    private fun description(slot: ComponentSlot, indent: String): String {
        val attributes = slot.declared.attributes.filterNot(ComponentPart::hidesDoc)
        val doc = slot.doc?.let { sentence(it, indent, textAfter = attributes.isNotEmpty()) }.orEmpty()
        if (attributes.isEmpty()) return doc

        return doc + "Accepts attributes:\n" + attributes.joinToString("") { "\n$indent* ${item(it, it.type, description(it, "$indent  "))}" }
    }

    /** [list] in words, its last value after [conjunction]; `null` where it is empty. */
    private fun listed(list: OptionList, introduction: String, conjunction: String): String? {
        val values = (list.values?.map { it.shown } ?: listOf(list.written)).map { "`$it`" }.ifEmpty { return null }

        return "$introduction " + (if (values.size == 1) values.single() else values.dropLast(1).joinToString(", ") + ", $conjunction ${values.last()}") + "."
    }

    /** `build_doc/3`: [doc] in a list item indented by [indent], with what parts it from the text after it, if there is any. */
    private fun sentence(doc: String, indent: String, textAfter: Boolean): String {
        val lines = doc.trim().lines()
        if (lines.size == 1) return lines.single().let { if (it.endsWith(".")) it else "$it." } + if (textAfter) " " else ""

        return lines.first() + lines.drop(1).joinToString("") { if (it.isEmpty()) "\n" else "\n$indent$it" } + if (textAfter) "\n\n$indent" else "\n"
    }
}
