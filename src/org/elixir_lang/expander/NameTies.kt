package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Import.Term

/** The functions a run called or applied by a name made from an atom its file writes, by that atom's range. */
internal class NameTies {
    private val byAtom = HashMap<TextRange, MutableSet<NamedFunction>>()

    /** The functions, in the order the run recorded them. */
    fun at(atom: TextRange): Set<NamedFunction> = byAtom[atom].orEmpty()

    /**
     * [node] dispatches as a call of [function]. A call the file itself writes, no macro having made it or its name, has
     * no atom for a name.
     */
    fun dispatched(node: ElixirAst, function: NamedFunction, origins: Origins) {
        val callee = (node as? ElixirAst.Call)?.callee ?: return
        val name = callee as? ElixirAst.Literal.Atom ?: dotArguments(callee)?.getOrNull(1) ?: return

        if (name.meta.built || origins.isExpanded(node.meta.origin)) {
            named(name.meta.origin, node, function, origins)
        }
    }

    /** [node], an `apply/3` whose [arguments] expanded to these, calls what they say, as [dispatched] has a call. */
    fun applies(node: ElixirAst.Call, arguments: Term.List, origins: Origins) {
        val (module, _, list) = arguments.elements
        val name = node.arguments!![1] as? ElixirAst.Literal.Atom ?: return

        if (module !is Term.Atom) return

        val arity = properLength(list) ?: return

        if (name.meta.built || origins.isExpanded(node.meta.origin)) {
            named(name.meta.origin, node, NamedFunction(module.name, name.name, arity), origins)
        }
    }

    /**
     * [call] called [function] by a name made from the node at [atom]: none, where that is [call]'s own origin, or, as
     * [origins] have it, a macro's call.
     */
    fun named(atom: TextRange, call: ElixirAst, function: NamedFunction, origins: Origins) {
        if (!atom.isEmpty && atom != call.meta.origin && !origins.isExpanded(atom)) {
            byAtom.getOrPut(atom) { LinkedHashSet(1) } += function
        }
    }

    /** The length of [list], where it is known to be a proper list: `[a | [b]]` has two elements. */
    private fun properLength(list: Term): Int? {
        var length = 0
        var rest: Term? = list

        while (rest is Term.List) {
            length += rest.elements.size
            rest = rest.tail
        }

        return length.takeIf { rest == null }
    }
}
