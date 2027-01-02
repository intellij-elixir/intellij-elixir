package org.elixir_lang.heex.xml

import com.intellij.openapi.util.TextRange

/**
 * Splits a HEEx tag name into the component or slot it refers to, mirroring
 * `Phoenix.LiveView.HTMLEngine.classify_type/1` and `decompose_remote_component_tag!/3`: a name
 * starting with `.` is a local component; a name starting with an uppercase letter whose last
 * `.`-separated segment starts lowercase is a remote component (the segments before the last dot
 * are the module alias chain, exactly as written in the source); a name starting with `:` is a
 * slot (see [HeexSlotDescriptor]). Any other name - including a bare uppercase name with no dot
 * and `:inner_block`, which Phoenix itself fails to compile - is not ours and this returns `null`.
 */
sealed class ComponentTagName {
    /** Whether the name is one Phoenix takes: written out, not only the start of one, and not reserved. */
    protected abstract val isWhole: Boolean

    /** The name of a component, its function's after [alias], the alias chain as written, where it has one. */
    sealed class Component : ComponentTagName() {
        abstract val alias: String?
        abstract val functionName: String

        /** Each part of the name, first to last: the segments of [alias], then the function's name. */
        val parts: List<Part>
            get() {
                val alias = alias ?: return listOf(Part(TextRange(0, 1 + functionName.length), null))
                val ends = alias.indices.filter { alias[it] == '.' } + alias.length
                val segments = ends.map { end -> Part(TextRange(alias.lastIndexOf('.', end - 1) + 1, end), alias.substring(0, end)) }

                return segments + Part(TextRange.from(alias.length + 1, functionName.length), null)
            }

        /** The part a caret at [offset] in the name is on, one just after a segment on that segment. */
        fun partAt(offset: Int): Part = parts.firstOrNull { offset <= it.range.endOffset } ?: parts.last()
    }

    /**
     * A part of a component's name, at [range] in it, a local function's with its `.`: a segment of its alias, [alias]
     * being the chain that ends there, or its function's name where that is `null`.
     */
    data class Part(val range: TextRange, val alias: String?)

    data class Local(override val functionName: String) : Component() {
        override val alias: String? get() = null
        override val isWhole: Boolean get() = functionName.isNotEmpty()
    }

    data class Remote(override val alias: String, override val functionName: String) : Component() {
        override val isWhole: Boolean get() = functionName.firstOrNull()?.isLowerCase() == true
    }

    data class Slot(val slotName: String) : ComponentTagName() {
        override val isWhole: Boolean get() = slotName.isNotEmpty() && slotName != INNER_BLOCK
    }

    companion object {
        /** The slot a component's own content fills. */
        private const val INNER_BLOCK = "inner_block"

        @JvmStatic
        fun parse(tagName: String): ComponentTagName? = typed(tagName)?.takeIf { it.isWhole }

        /** What the start of a tag's name, [typed] so far, goes on to name; its last part may still be empty. */
        fun typed(typed: String): ComponentTagName? = when {
            typed.startsWith(".") -> Local(typed.substring(1))
            typed.startsWith(":") -> Slot(typed.substring(1))
            '.' in typed && typed[0].isUpperCase() -> Remote(typed.substringBeforeLast('.'), typed.substringAfterLast('.'))
            else -> null
        }
    }
}
